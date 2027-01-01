package calcite.world;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

/** Authored complete cave root around the actual stock native cave references. */
public final class NativeCaveVolumeTest {
    private static final float POISON=Float.intBitsToFloat(0x7fc04a17);
    private static final String[] NOISE={"cave_entrance","spaghetti_roughness_modulator","spaghetti_roughness",
            "spaghetti_3d_rarity","spaghetti_3d_1","spaghetti_3d_2","spaghetti_3d_thickness","cave_layer",
            "cave_cheese","spaghetti_2d_modulator","spaghetti_2d","spaghetti_2d_thickness","spaghetti_2d_elevation",
            "pillar","pillar_rareness","pillar_thickness"};
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static int bits(float f){return Float.floatToRawIntBits(f);}
    private static void reject(Runnable r){try{r.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("invalid cave volume admitted");}
    private static void word(MessageDigest hash,float f){int i=bits(f);hash.update((byte)(i>>>24));hash.update((byte)(i>>>16));hash.update((byte)(i>>>8));hash.update((byte)i);}
    public static void main(String[] args)throws Exception{
        long[] seeds={0,42,7691288805808601729L};int[][] places={{-48,80},{1200,-1200},{20096,20112}};
        float[] terrainValues={-.75f,1.5f,1.5625f,3f};
        float[] mixed={-1000001f,-1000000f,-2f,-0f,0f,1.5f,Math.nextDown(1.5625f),1.5625f,8f};
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        var scratch=new StockCaveDensity.VolumeScratch();
        long values=0,mixedValues=0,untouched=0,deepValues=0;
        boolean bound=args.length==1&&args[0].equals("--shallow-min");
        if(args.length>0&&!bound)throw new IllegalArgumentException("[--shallow-min]");
        long omitted=0,eligible=0,shallow=0;

        for(int c=0;c<seeds.length;c++){
            long seed=seeds[c];
            var noises=new TerrainNoise[NOISE.length];
            for(int n=0;n<NOISE.length;n++)noises[n]=ClimateRouter.stockNoise("minecraft:"+NOISE[n],seed,false);
            var owner=new StockCaveDensity(i->noises[i-7]);
            StockCaveDensity.Elevation elevation=(x,y,z)->noises[12].volumePoint(x,y,z,1,0,1f);
            var vs=new TerrainNoise.Volume[]{
                new TerrainNoise.Volume(5,49,5,places[c][0],-64,places[c][1],4,8,4),
                new TerrainNoise.Volume(3,9,4,-16777219+c,-80,33554427-c,7,16,5)};
            for(float t:terrainValues)for(var v:vs){
                int n=v.size();var terrain=new float[n];Arrays.fill(terrain,t);var active=new byte[n];Arrays.fill(active,(byte)1);
                var out=new float[n];Arrays.fill(out,POISON);int[] touched={0};
                owner.fill(v,terrain,active,out,(x,y,z)->{touched[0]++;return elevation.sample(x,y,z);},scratch,bound);
                var count=scratch.shallowCounts();eligible+=count.active();shallow+=count.shallow();omitted+=count.omitted();
                if(bound&&v.width()==3)check(count.active()==0,"foreign volume used stock finite bound");
                check(touched[0]==(t>=1.5625f?n:0),"deep branch elevation selection");
                int at=0;
                for(int x=0;x<v.width();x++)for(int z=0;z<v.depth();z++)for(int y=0;y<v.height();y++){
                    float expected=owner.sample(t,v.x()+x*v.stepX(),v.y()+y*v.stepY(),v.z()+z*v.stepZ(),elevation),got=out[at++];
                    check(bits(expected)==bits(got),"direct scalar cave word "+c+" "+t+" "+at);
                    word(hash,got);values++;
                }
            }
            // Alternating owner/extent and branch masks; no live scratch
            // value from the previous root/volume can affect these lanes.
            for(var v:vs){
                int n=v.size();var terrain=new float[n];var active=new byte[n];var out=new float[n];
                Arrays.fill(out,POISON);
                int deep=0;for(int i=0;i<n;i++){
                    active[i]=(byte)(i%7!=0&&i/v.height()%3!=0?1:0);terrain[i]=mixed[i%mixed.length];
                    if(active[i]!=0&&!DensitySelector.inRange(terrain[i],-1_000_000f,1.5625f))deep++;
                }
                int[] touched={0};owner.fill(v,terrain,active,out,(x,y,z)->{touched[0]++;return elevation.sample(x,y,z);},scratch,bound);
                var count=scratch.shallowCounts();eligible+=count.active();shallow+=count.shallow();omitted+=count.omitted();
                if(bound&&v.width()==3)check(count.active()==0,"foreign volume used stock finite bound");
                check(touched[0]==deep,"mixed deep branch selected exactly");deepValues+=deep;
                int at=0;
                for(int x=0;x<v.width();x++)for(int z=0;z<v.depth();z++)for(int y=0;y<v.height();y++,at++){
                    if(active[at]==0){check(bits(out[at])==bits(POISON),"inactive lane overwritten");untouched++;}
                    else {check(bits(out[at])==bits(owner.sample(terrain[at],v.x()+x*v.stepX(),v.y()+y*v.stepY(),v.z()+z*v.stepZ(),elevation)),"mixed scalar cave word");mixedValues++;}
                }
                Arrays.fill(active,(byte)0);Arrays.fill(out,POISON);
                owner.fill(v,terrain,active,out,(x,y,z)->{throw new AssertionError("inactive branch read");},scratch,bound);
                check(scratch.shallowCounts().active()==0,"inactive bound lanes");
                for(float f:out)check(bits(f)==bits(POISON),"all inactive changed");
                reject(()->owner.fill(v,terrain,active,terrain,elevation,scratch));
                reject(()->owner.fill(v,new float[n-1],active,out,elevation,scratch));
            }
            var tooWide=new TerrainNoise.Volume(6,1,1,0,0,0,1,1,1);
            reject(()->owner.fill(tooWide,new float[6],new byte[6],new float[6],elevation,scratch));
        }
        String digest=HexFormat.of().formatHex(hash.digest());
        check(values==15996&&digest.equals("91c9656a5cc8e265e972766673d0ef5dd2deab19ebcc5cd36a2cd5b73f7fabc3"),"native cave digest "+digest);
        System.out.printf("%d independently native cave f32 (12 cases / 24 volumes), SHA-256 %s; %d exact mixed active lanes (%d deep), %d poison masked lanes; all-inactive and bounded refusals%n",
                values,digest,mixedValues,deepValues,untouched);
        if(bound){
            check(omitted>0&&omitted<=shallow&&shallow<=eligible,"strict bound omitted no eligible lanes");
            System.out.printf("bounded stock cave: %d/%d active lanes omitted (%d shallow); foreign volumes/poison unchanged%n",
                    omitted,eligible,shallow);
            // Arbitrary source: requested proof must decline before skipping.
            var unsupported=new StockCaveDensity(i->TerrainNoise.perlin(TerrainNoise.RandomKind.XOROSHIRO,i));
            var v=new TerrainNoise.Volume(1,2,1,0,0,0,1,1,1);
            var raw=new float[]{-.75f,1.5f};var mask=new byte[]{1,1};var a=new float[2];var b=new float[2];
            unsupported.fill(v,raw,mask,a,(x,y,z)->0f,scratch,false);
            unsupported.fill(v,raw,mask,b,(x,y,z)->0f,scratch,true);
            check(scratch.shallowCounts().active()==0&&bits(a[0])==bits(b[0])&&bits(a[1])==bits(b[1]),"unproved finite source changed");
        }
    }
}
