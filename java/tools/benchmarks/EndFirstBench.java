package calcite.world;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Map;

/** StructureStarts.first after warmed owners. Separate near/outer/void for early-exit coverage. */
public final class EndFirstBench {
    private static volatile long sink;
    public static void main(String[] args) throws Exception {
        if(args.length!=3) throw new IllegalArgumentException("SURFACE STRUCTURES near|outer|void");
        var surface=SurfaceAssets.open(Path.of(args[0]));
        var assets=StructureAssets.open(Path.of(args[1]));
        var biome=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:end_highlands"));
        long seed=-6093050540935248300L;
        String setting="minecraft:end";
        var placements=new StructurePlacements(assets,setting,seed,biome);
        var starts=new StructureStarts(surface,assets,placements,seed,setting,new NoiseTerrain.Level(0,256),biome);
        int[] xs=new int[512],zs=new int[512];
        for(int i=0;i<xs.length;i++) {
            int u=i/4,v=i%4;
            switch(args[2]) {
                case "near" -> { xs[i]=((u&15)*6)-48+(v&1)*5; zs[i]=(u>>4)*8-32+(v>>1)*5; }
                case "outer" -> { xs[i]=1024+(u&15)*91+(v&1)*5; zs[i]=-2072-(u>>4)*97+(v>>1)*5; }
                case "void" -> { xs[i]=448+(u&15)*11+(v&1)*5; zs[i]=352+(u>>4)*11+(v>>1)*5; }
                default -> throw new IllegalArgumentException(args[2]);
            }
        }
        var bean=ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long thread=Thread.currentThread().threadId(),digest=0;
        int rounds=24,batches=12;
        for(int round=0;round<rounds;round++) {
            long bytes=bean.getThreadAllocatedBytes(thread);
            long start=System.nanoTime();
            for(int b=0;b<batches;b++) for(int i=0;i<xs.length;i++) digest=31*digest+starts.first(xs[i],zs[i],false);
            long elapsed=System.nanoTime()-start;
            long allocated=bean.getThreadAllocatedBytes(thread)-bytes;
            sink=digest;
            if(round>=12) System.out.printf(java.util.Locale.ROOT,"%.3f %.3f%n",
                    elapsed/(double)(batches*xs.length),allocated/(double)(batches*xs.length));
        }
        System.out.println("digest "+sink);
    }
}
