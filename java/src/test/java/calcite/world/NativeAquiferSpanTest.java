package calcite.world;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/** Direct native learned-stock carve trace, guarded span reuse and
 * independent vertical-dominance distance inequalities. */
public final class NativeAquiferSpanTest {
    private static final int AIR=SurfaceAssets.state("minecraft:air"),STONE=SurfaceAssets.state("minecraft:stone"),
            WATER=SurfaceAssets.state("minecraft:water"),LAVA=SurfaceAssets.state("minecraft:lava");
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void word(MessageDigest hash,int n){hash.update((byte)n);hash.update((byte)(n>>>8));hash.update((byte)(n>>>16));hash.update((byte)(n>>>24));}
    private static TerrainAquifer owner(String preset,long seed,int bx,int bz){
        return new TerrainAquifer(new TerrainDensity(preset,seed,false),seed,63,AIR,WATER,LAVA,STONE,bx,-64,bz,bx+15,319,bz+15,null);
    }
    private static int dist(int y,int ny,int xz){int d=ny-y;return d*d+xz;}
    private static void math(){
        int[] nearY=new int[12],xz=new int[12],keys=new int[12];long checked=0,positive=0;
        for(int i=0;i<65536;i++){
            int y=i%12-1;
            // Native neighbourhood contains 4 locations in each
            // adjacent vertical grid band, offset 0 through 8.
            for(int k=0;k<12;k++){
                nearY[k]=(k%3-1)*12+(i*13+k*7)%9;
                int dx=(i*17+k*7)%31-15,dz=(i*37+k*13)%31-15;
                xz[k]=dx*dx+dz*dz;
            }
            int nearMin=Arrays.stream(nearY).min().orElseThrow();
            long pair=TerrainAquifer.nearestKeys(nearY,xz,y,keys);
            int k1=(int)pair,k2=(int)(pair>>32),d1=k1>>4,d2=k2>>4,i1=15-(k1&15),i2=15-(k2&15),
                    d3=TerrainAquifer.nextKey(keys,k2)>>4;
            int limit=y+1;
            for(int threshold:new int[]{45,25})if(d2-d1>=threshold){
                int span=TerrainAquifer.spanOne(nearY,keys,nearMin,i1,d1,threshold,limit);
                check(span>=0&&span<=limit,"one-cell span outside band");
                if(span>0)positive++;
                for(int shift=0;shift<=span;shift++)for(int k=0;k<12;k++)if(k!=i1){
                    check(dist(y-shift,nearY[k],xz[k])-dist(y-shift,nearY[i1],xz[i1])>=threshold,"one-cell dominance");checked++;
                }
            }
            if(d3-d2>=45){
                for(boolean checkAll:new boolean[]{true,false}){
                    int span=TerrainAquifer.spanPair(nearY,keys,nearMin,i1,i2,d2,limit,checkAll);
                    check(span>=0&&span<=limit,"two-cell span outside band");
                    if(span>0)positive++;
                    for(int shift=0;shift<=span;shift++)for(int k=0;k<12;k++)if(k!=i1&&k!=i2){
                        int dk=dist(y-shift,nearY[k],xz[k]);
                        check(dk-dist(y-shift,nearY[i1],xz[i1])>=45&&dk-dist(y-shift,nearY[i2],xz[i2])>=45,"two-cell margin");checked++;
                    }
                }
            }
            if(d3-d2>=25){
                int span=TerrainAquifer.spanDry(nearY,keys,nearMin,i1,i2,d1,d2,limit);
                check(span>=0&&span<=limit,"dry span outside band");
                if(span>0)positive++;
                for(int shift=0;shift<=span;shift++)for(int k=0;k<12;k++)if(k!=i1&&k!=i2){
                    int dk=dist(y-shift,nearY[k],xz[k]);
                    check(dk-dist(y-shift,nearY[i1],xz[i1])>=25&&dk-dist(y-shift,nearY[i2],xz[i2])>=25,"dry margin");checked++;
                }
            }
        }
        check(positive>0&&checked>0,"incomplete span arithmetic");
        System.out.printf("65536 bounded near-cell layouts, %d conservative dominance spans, %d integer distance checks%n",positive,checked);
    }
    public static void main(String[] args)throws Exception{
        math();var hash=MessageDigest.getInstance("SHA-256");long count=0,hits=0,marks=0,created=0;
        long[] seeds={0,42,7691288805808601729L};int[][] places={{-3,5},{75,-75},{1256,1257}};
        for(String preset:List.of("overworld","amplified","large_biomes"))for(int i=0;i<3;i++){
            int bx=places[i][0]<<4,bz=places[i][1]<<4;var a=owner(preset,seeds[i],bx,bz);
            for(int x=bx;x<bx+16;x+=5)for(int z=bz;z<bz+16;z+=5)for(int y=319;y>=-64;y--){
                var before=a.safeSpan();
                // Positive density must select stone without reading or
                // modifying a previously established negative span.
                check(a.substance(x,y,z,.125f)==STONE&&!a.marksFluid()&&a.safeSpan().equals(before),"positive span consulted");
                int id=a.substance(x,y,z,0f);boolean mark=a.marksFluid();
                if(before.contains(x,y,z)){
                    check(id==(y<before.level()?before.fluid():AIR)&&!mark,"span hit disagrees");hits++;
                }
                var after=a.safeSpan();
                if(!after.equals(before)&&after.high()==y&&after.low()<y&&after.x()==x&&after.z()==z){
                    check(after.low()>=-64&&after.high()<320,"span escaped original cut");created++;
                }
                word(hash,id|(mark?Integer.MIN_VALUE:0));count++;if(mark)marks++;
            }
            var prior=a.safeSpan();
            // A foreign coordinate is never admitted to the span owner.
            a.substance(bx+16,0,bz,0f);
            check(a.safeSpan().equals(prior),"foreign coordinate changed safe span");
        }
        String digest=HexFormat.of().formatHex(hash.digest());boolean enabled=Boolean.getBoolean("calcite.referenceNativeAquiferSpan");
        check(count==55296&&marks==398&&digest.equals("d3333efe8187aaa11358252bcfc3220e9d610731ce03173f5100d8760fd72a46"),"native learned carve trace "+digest+" marks "+marks);
        check(enabled?created>0&&hits>0:created==0&&hits==0,"unexpected span owner");
        // Actual excluded owner types. A nonchunk query, explicit
        // legacy source, blended source and supplied cell bank keep
        // an empty span even when the property is enabled.
        var modern=new TerrainDensity("overworld",42,false);
        var legacy=new TerrainDensity("overworld",42,true);
        var blend=new ClimateRouter.BlendAccess(){
            public float alpha(int x,int z){return .75f;}
            public float offset(int x,int z){return .05f;}
            public float density(int x,int y,int z,float in){return in+.025f;}
        };
        var shape=new NoiseTerrain.Level(-64,384);
        var given=new NoiseTerrain("overworld",42).cpuFillReference(-3,5,shape);
        for(var a:new TerrainAquifer[]{
                new TerrainAquifer(modern,42,63,AIR,WATER,LAVA,STONE,-48,-64,80,-34,319,95,null),
                new TerrainAquifer(legacy,42,63,AIR,WATER,LAVA,STONE,-48,-64,80,-33,319,95,null),
                new TerrainAquifer(modern,42,63,AIR,WATER,LAVA,STONE,-48,-64,80,-33,319,95,blend),
                new TerrainAquifer(modern,42,63,AIR,WATER,LAVA,STONE,-48,-64,80,-33,319,95,null,given)}){
            for(int y=319;y>=-64;y--)a.substance(-48,y,80,0f);
            check(a.safeSpan().high()<a.safeSpan().low(),"excluded span owner");
        }
        System.out.printf("%d exact actual native stock carve states, %d flow marks, %d Java spans/ %d hits; positive, foreign-cut and four excluded-owner controls; SHA-256 %s%n",count,marks,created,hits,digest);
    }
}
