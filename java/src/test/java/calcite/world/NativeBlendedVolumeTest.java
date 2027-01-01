package calcite.world;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

/** Native per-octave axis/run and masked old-blended volume owner. */
public final class NativeBlendedVolumeTest {
    private static final float POISON=Float.intBitsToFloat(0x7fc04a17);
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int bits(float f){return Float.floatToRawIntBits(f);}
    private static void reject(Runnable work){try{work.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("unexpected native volume admission");}
    private static void word(MessageDigest hash,float f){
        int i=Float.floatToIntBits(f);hash.update((byte)(i>>>24));hash.update((byte)(i>>>16));hash.update((byte)(i>>>8));hash.update((byte)i);
    }
    private static void stock()throws Exception{
        long[] seeds={0,42,7691288805808601729L};int[][] places={{-48,80},{1200,-1200},{20096,20112}};
        var settings=new DensityBlended.Parameters[]{
                new DensityBlended.Parameters(.25,.125,80,160,8),
                new DensityBlended.Parameters(.25,.375,80,60,8),
                new DensityBlended.Parameters(.25,.25,80,160,4)};
        var nativeHash=MessageDigest.getInstance("SHA-256");int samples=0;
        for(int c=0;c<seeds.length;c++)for(var setting:settings){
            var d=new DensityBlended(new WorldgenRandom.Xoroshiro(seeds[c]).forkPositional().fromHashOf("minecraft:terrain"),setting);
            var v0=new TerrainNoise.Volume(5,49,5,places[c][0],-64,places[c][1],4,8,4);
            var v1=new TerrainNoise.Volume(3,9,4,-16777219+c,-80,33554427-c,7,16,5);
            var first=d.new VolumeLoan(v0);var second=d.new VolumeLoan(v1);
            // Independent owned volumes remain valid across interleaved requests.
            float retained=first.get(v0.x(),v0.y(),v0.z());second.get(v1.x(),v1.y(),v1.z());
            check(bits(retained)==bits(first.get(v0.x(),v0.y(),v0.z())),"another loan invalidated the source");
            for(var v:new TerrainNoise.Volume[]{v0,v1}){
                float[] volume=d.fill(v);var owned=v==v0?first:second;
                int at=0;
                for(int x=0;x<v.width();x++)for(int z=0;z<v.depth();z++)for(int y=0;y<v.height();y++){
                    int bx=v.x()+x*v.stepX(),by=v.y()+y*v.stepY(),bz=v.z()+z*v.stepZ();
                    float got=volume[at++],scalar=d.inVolume(bx,by,bz);
                    check(bits(got)==bits(scalar)&&bits(owned.get(bx,by,bz))==bits(scalar),"stock blended column/mask changed");
                    word(nativeHash,got);samples++;
                }
                check(!owned.contains(v.x()+v.width()*v.stepX(),v.y(),v.z()),"foreign volume point admitted");
                reject(()->owned.get(v.x(),v.y()-v.stepY(),v.z()));
            }
        }
        String digest=HexFormat.of().formatHex(nativeHash.digest());
        check(samples==11997&&digest.equals("996540f7af2eb7bc65e6ba41af32ec5a869f7f02fcd6480b9d53fce8ecc821d4"),"native twelve-thousand blended values "+digest);
        System.out.println(samples+" independently native blended-volume f32 (9 cases / 18 volumes), scalar + interleaved loan bits exact, SHA-256 "+digest);
    }
    private static void masked(){
        var models=new TerrainNoise[]{
            TerrainNoise.perlin(TerrainNoise.RandomKind.XOROSHIRO,42),
            TerrainNoise.perlin(TerrainNoise.RandomKind.LEGACY,3),
            TerrainNoise.smeared(TerrainNoise.RandomKind.LEGACY,23,0.015625),
            TerrainNoise.smeared(TerrainNoise.RandomKind.XOROSHIRO,5,2.5),
            TerrainNoise.fbm(TerrainNoise.RandomKind.XOROSHIRO,-2,-7,2.5,12.75),
            TerrainNoise.fbm(TerrainNoise.RandomKind.LEGACY,7,-15,.015625,.99998474f),
            TerrainNoise.normal(TerrainNoise.RandomKind.XOROSHIRO,-42,
                    new TerrainNoise.NormalParameters(1,-4,5,TerrainNoise.Normalization.ENABLED,java.util.List.of(1.0,0.0,1.0,0.5,1.0)),false)};
        var shapes=new TerrainNoise.Volume[]{
            new TerrainNoise.Volume(5,49,5,-16777219,-64,33554427,4,8,4),
            new TerrainNoise.Volume(2,384,3,-7,-2032,30000000,3,1,4),
            new TerrainNoise.Volume(16,1,16,-33554432,33,33554431,1,1,1),
            new TerrainNoise.Volume(3,9,4,17,-80,-19,7,16,5)};
        var scratch=new NoiseLattice.VolumeScratch();
        long states=0,untouched=0,runs=0;
        for(int i=0;i<models.length;i++)for(int j=0;j<shapes.length;j++){
            var model=models[i];var shape=shapes[j];double xs=j==0?1.0:.375,ys=j==1?.001953125:j==2?0:1.0;float amp=.75f;
            int n=shape.size();var scalar=model.volume(shape,xs,ys,amp);var full=new float[n];model.addNativeVolume(shape,xs,ys,amp,full,null,scratch);
            byte[] mask=new byte[n];float[] sparse=new float[n];Arrays.fill(sparse,POISON);
            for(int k=0;k<n;k++)if((k/shape.height())%3!=0&&k%7!=0){mask[k]=1;sparse[k]=0;}
            model.addNativeVolume(shape,xs,ys,amp,sparse,mask,scratch);
            for(int k=0;k<n;k++){
                check(bits(full[k])==bits(scalar[k]),"native axis/run scalar bits differ");
                if(mask[k]!=0)check(bits(sparse[k])==bits(scalar[k]),"native mask active value differs");
                else {check(bits(sparse[k])==bits(POISON),"native mask changed untouched value");untouched++;}
                states++;
            }
            for(int y=0;y<shape.height();){int end=scratch.runEnd[y];if(end>y+1)runs++;y=end;}
        }
        var direct=models[0];var v=shapes[3];float[] nonzero=new float[v.size()];Arrays.fill(nonzero,1.25f);
        float[] add=direct.volume(v,1,.5,.75f);direct.addNativeVolume(v,1,.5,.75f,nonzero,null,scratch);
        for(int k=0;k<nonzero.length;k++)check(bits(nonzero[k])==bits(1.25f+add[k]),"native adds to caller buffer");
        reject(()->direct.addNativeVolume(v,1,1,1,new float[v.size()-1],null,scratch));
        reject(()->direct.addNativeVolume(v,1,1,1,new float[v.size()],new byte[1],scratch));
        var tooWide=new TerrainNoise.Volume(17,1,1,0,0,0,1,1,1);
        check(!TerrainNoise.nativeVolumeEligible(tooWide),"oversize volume admitted");
        reject(()->direct.addNativeVolume(tooWide,1,1,1,new float[17],null,scratch));
        var wrapped=new TerrainNoise.Volume(2,1,1,Integer.MAX_VALUE,0,0,1,1,1);
        check(!TerrainNoise.nativeVolumeEligible(wrapped),"overflowing volume admitted");
        check(runs>0&&untouched>0,"missing native vertical run/mask witness");
        System.out.printf("%d exact independent scalar volume f32, %d untouched masked slots, %d repeated Y-cell runs; direct accumulation and bounded fallback controls%n",states,untouched,runs);
    }
    public static void main(String[] args)throws Exception{stock();masked();}
}
