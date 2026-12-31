package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.IntStream;

/** Actual authored flora placement roots; setup/cold hash outside timing.
 * The exact same entrypoint is compiled against either implementation. */
public final class Place {
    private static final String[] NAMES={"minecraft:flower_plain","minecraft:patch_grass_plain","minecraft:wildflowers_meadow"};
    private static final String[] BIOMES={"minecraft:plains","minecraft:plains","minecraft:meadow"};
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-16,64);
    private static final CarverProviders.Bounds BOUNDS=new CarverProviders.Bounds(-16,64,0);
    private static volatile long sink;
    private static final java.lang.reflect.Method NATIVE;
    static {
        java.lang.reflect.Method method;
        try{method=FeatureRegion.class.getDeclaredMethod("withNativePlacementPlan");}
        catch(NoSuchMethodException before){method=null;}
        NATIVE=method;
    }
    private static NoiseTerrain.Chunk body(){
        int[] states=new int[64*256],height=new int[256];Arrays.fill(height,1);
        Arrays.fill(states,0,256,SurfaceAssets.state("minecraft:bedrock"));
        Arrays.fill(states,256,16*256,SurfaceAssets.state("minecraft:dirt"));
        Arrays.fill(states,16*256,17*256,SurfaceAssets.state("minecraft:grass_block"));
        return new NoiseTerrain.Chunk(LEVEL,states,height,height,Collections.nCopies(4,List.of()));
    }
    private static FeatureRegion region(FeatureFacts facts,NoiseTerrain.Chunk body,String biome){
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(body)).toList();
        var w=new FeatureRegion(0,0,facts,chunks,1L,null,null,0,64).withBlockBiomes((x,y,z)->biome);
        if(NATIVE!=null)try{NATIVE.invoke(w);}catch(ReflectiveOperationException bad){throw new AssertionError(bad);}
        return w;
    }
    private static long[] batch(FeatureFacts facts,NoiseTerrain.Chunk body,PlacedBlockFeature[] plans,
                                FeatureSchedule[] schedules,com.sun.management.ThreadMXBean bean,int seed){
        int n=48;var regions=new FeatureRegion[n];var random=new WorldgenRandom[n];
        for(int i=0;i<n;i++){
            regions[i]=region(facts,body,BIOMES[i%3]);random[i]=WorldgenRandom.xoroshiro(seed*1000L+i);
        }
        var middle=new Pos(8,1,8);var corner=new Pos(0,1,0);
        int success=0;
        long a=bean.getCurrentThreadAllocatedBytes(),c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
        for(int i=0;i<n;i++){
            int k=i%3;
            boolean placed=k==0?plans[k].place(regions[i],random[i],middle)
                    :plans[k].registered(regions[i],random[i],corner,schedules[k],NAMES[k]);
            if(placed)success++;
        }
        long elapsed=System.nanoTime()-t,cpu=bean.getCurrentThreadCpuTime()-c,allocated=bean.getCurrentThreadAllocatedBytes()-a;
        long hash=success;
        for(int i=0;i<n;i++){
            hash=hash*31+random[i].nextLong();
            for(int cz=-1;cz<=1;cz++)for(int cx=-1;cx<=1;cx++)hash=hash*31+Arrays.hashCode(regions[i].chunk(cx<<4,cz<<4).blocks);
        }
        sink=hash;
        return new long[]{elapsed,cpu,allocated,hash,success};
    }
    public static void main(String[] args)throws Exception{
        var facts=FeatureFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_FEATURE_FACTS"))));
        var body=body();var catalog=new StockFeatureCatalog(facts,BOUNDS);var plans=new PlacedBlockFeature[3];
        var schedules=new FeatureSchedule[3];
        for(int i=0;i<3;i++){plans[i]=PlacedBlockFeature.withStockCatalog(NAMES[i],catalog);schedules[i]=new FeatureSchedule(Map.of(BIOMES[i],List.of(List.of(NAMES[i]))));}
        var bean=ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        for(int i=0;i<5;i++)batch(facts,body,plans,schedules,bean,i);
        var data=new long[3][5];long hash=0,positive=0;
        for(int i=0;i<5;i++){
            var b=batch(facts,body,plans,schedules,bean,20+i);
            for(int j=0;j<3;j++)data[j][i]=b[j];
            hash=hash*31+b[3];positive+=b[4];
        }
        for(var values:data)Arrays.sort(values);
        System.out.printf(Locale.ROOT,"48 actual flora placements p50 of 5 batches wall_ms=%.3f cpu_ms=%.3f alloc=%d positive=%d exact_result=%d%n",
                data[0][2]/1e6,data[1][2]/1e6,data[2][2],positive,hash);
    }
}
