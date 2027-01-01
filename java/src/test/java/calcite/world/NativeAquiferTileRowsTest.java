package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.HexFormat;
import java.security.MessageDigest;

/** Native D310 tile layer proofs must imply the separately initialized
 * stock scalar aquifer's complete state and schedule result. */
public final class NativeAquiferTileRowsTest {
    private static final int AIR=SurfaceAssets.state("minecraft:air"),WATER=SurfaceAssets.state("minecraft:water"),
            LAVA=SurfaceAssets.state("minecraft:lava"),SOLID=SurfaceAssets.state("minecraft:stone");
    private static final String[] PRESETS={"overworld","amplified","large_biomes"};
    private static final long[] SEEDS={0,42,7691288805808601729L};
    private static final int[][] CHUNKS={{-3,5},{75,-75},{1256,1257}};
    private static final NoiseTerrain.Level FULL=new NoiseTerrain.Level(-64,384);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static TerrainAquifer owner(String preset,long seed,int bx,int bz,ClimateRouter.BlendAccess blend){
        return new TerrainAquifer(new TerrainDensity(preset,seed,false),seed,63,AIR,WATER,LAVA,SOLID,bx,-64,bz,bx+15,319,bz+15,blend);
    }
    private static void proof(){
        int uniform=0,mixed=0,missing=0,proven=0,unknown=0,dry=0,water=0,lava=0,checked=0;
        for(String preset:PRESETS)for(int c=0;c<CHUNKS.length;c++){
            int bx=CHUNKS[c][0]*16,bz=CHUNKS[c][1]*16;long seed=SEEDS[c];
            var proof=owner(preset,seed,bx,bz,null);var scalar=owner(preset,seed,bx,bz,null);
            int[] rows=new int[8];
            for(int z=0;z<16;z+=4)for(int x=0;x<16;x+=4)for(int y=-64;y<320;y+=8){
                var box=proof.boxUniformOrMax(bx+x,y,bz+z,bx+x+3,y+7,bz+z+3);
                if(box.kind()==2)uniform++;else if(box.kind()==1)mixed++;else missing++;
                proof.proveRows(rows,0,bx+x,y,bz+z,y+8);
                for(int dy=0;dy<8;dy++){
                    int f=rows[dy];if(f<0){unknown++;continue;}
                    proven++;if(f==AIR)dry++;else if(f==WATER)water++;else if(f==LAVA)lava++;
                    for(int dz=0;dz<4;dz++)for(int dx=0;dx<4;dx++)
                        for(float d:new float[]{-0.9f,-0.125f,0f}){
                            int state=scalar.substance(bx+x+dx,y+dy,bz+z+dz,d);
                            check(state==f&&!scalar.marksFluid(),"unsound tile proof "+preset+"/"+c+"/"+x+"/"+y+"/"+z+" dy="+dy+" d="+d);
                            checked++;
                        }
                }
            }
            check(proof.boxUniformOrMax(bx-32,-64,bz,bx-29,-57,bz+3).kind()==0,"off-bank proof admitted");
        }
        var blended=owner("overworld",42,-48,80,new ClimateRouter.BlendAccess(){
            public float alpha(int x,int z){return .75f;}
            public float offset(int x,int z){return .05f;}
            public float density(int x,int y,int z,float input){return input+.025f;}
        });
        int[] disabled=new int[8];blended.proveRows(disabled,0,-48,0,80,8);
        check(Arrays.stream(disabled).allMatch(x->x==TerrainAquifer.UNKNOWN_ROW),"blended proof admitted");
        check(uniform>0&&mixed>0&&unknown>0&&dry>0&&water>0&&lava>0,"incomplete proof coverage");
        System.out.printf("Native tile owners: %d uniform boxes, %d mixed, %d off-bank; %d proven rows (%d air, %d water, %d lava), %d scalar rows; %d exact scalar state/schedule controls%n",
                uniform,mixed,missing,proven,dry,water,lava,unknown,checked);
    }
    private static List<NoiseTerrain.Chunk> run(NoiseTerrain[] models,int rounds){
        var cuts=new ArrayList<NoiseTerrain.Chunk>(rounds*models.length*4);
        for(int r=0;r<rounds;r++)for(int i=0;i<models.length;i++)
            for(int j=0;j<4;j++)
                cuts.add(models[i].chunk(CHUNKS[i][0]+j%2,CHUNKS[i][1]+j/2,FULL));
        return cuts;
    }
    private static void word(MessageDigest digest,int v){
        digest.update((byte)(v>>>24));digest.update((byte)(v>>>16));digest.update((byte)(v>>>8));digest.update((byte)v);
    }
    private static String digest(List<NoiseTerrain.Chunk> cuts){
        try{
            var hash=MessageDigest.getInstance("SHA-256");
            for(var cut:cuts){
                for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    word(hash,cut.worldSurface(x,z));word(hash,cut.oceanFloor(x,z));
                }
                for(int sy=-4;sy<20;sy++){
                    var marks=cut.fluidUpdates(sy);word(hash,marks.size());
                    for(int m:marks)word(hash,m);
                }
                for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    word(hash,cut.state(x,y,z));
            }
            return HexFormat.of().formatHex(hash.digest());
        }catch(java.security.NoSuchAlgorithmException unavailable){throw new AssertionError(unavailable);}
    }
    private static void bench(){
        var models=new NoiseTerrain[PRESETS.length];
        for(int i=0;i<models.length;i++)models[i]=new NoiseTerrain(PRESETS[i],SEEDS[i]);
        final int rounds=4;String warm=digest(run(models,rounds));
        int warmups=Integer.getInteger("calcite.tileBenchWarmups",1);
        if(warmups<1||warmups>20)throw new IllegalArgumentException("invalid tile benchmark warmup count");
        for(int i=1;i<warmups;i++)check(digest(run(models,rounds)).equals(warm),"warm bench differed");
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        for(int i=0;i<3;i++){
            long alloc=bean.getCurrentThreadAllocatedBytes(),cpu=bean.getCurrentThreadCpuTime(),start=System.nanoTime();
            var made=run(models,rounds);long elapsed=System.nanoTime()-start;cpu=bean.getCurrentThreadCpuTime()-cpu;alloc=bean.getCurrentThreadAllocatedBytes()-alloc;
            String hash=digest(made);
            check(hash.equals(warm),"unstable whole terrain batch");
            System.out.printf("elapsed_ns=%d cpu_ns=%d allocated_bytes=%d sha256=%s%n",elapsed,cpu,alloc,hash);
        }
    }
    public static void main(String[] args){if(args.length==1&&args[0].equals("bench"))bench();else proof();}
}
