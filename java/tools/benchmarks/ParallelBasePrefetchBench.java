package calcite.world;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

/** Detached four-center same-JVM benchmark. Real full-height stock, no saved input or publication. */
public final class ParallelBasePrefetchBench {
    private static final List<ChunkPos> CENTERS=List.of(new ChunkPos(-33,31),new ChunkPos(-32,31),
            new ChunkPos(-33,32),new ChunkPos(-32,32));
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final long SEED=42;
    private record Trial(Map<ChunkPos,FreshStockLighting.Generated> rows,List<ChunkPos> order,
                         OverworldBatchHistories.Stats histories,FreshUnstructuredBatch.AnchorReuse reuse) {}
    public static void main(String[] args)throws Exception {
        String order=args.length==0?"ABBA":args[0];
        int workers=args.length==2?Integer.parseInt(args[1]):3;
        var surfaces=SurfaceAssets.open(asset("SURFACE_ASSETS"));
        var carvers=CarverAssets.open(asset("CARVER_ASSETS"));
        var facts=FeatureFacts.open(asset("FEATURE_FACTS"));
        var templates=StockStructureTemplates.open(asset("VANILLA_BUNDLE"));
        var codec=RankPrefixBatchBench.codec();
        var times=new LinkedHashMap<ChunkPos,Long>();
        for(var c:CENTERS)times.put(c,100L);
        var os=ManagementFactory.getPlatformMXBean(com.sun.management.OperatingSystemMXBean.class);
        var threads=ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        try(var pool=(ThreadPoolExecutor)Executors.newFixedThreadPool(workers)){
            pool.prestartAllCoreThreads();
            rawBaseChecks(pool,workers);
            Trial reference=null;
            for(char mode:order.toCharArray()){
                if(mode!='A'&&mode!='B')throw new IllegalArgumentException("bad order");
                var rows=new LinkedHashMap<ChunkPos,FreshStockLighting.Generated>();
                long[] first={0};
                long cpu=os.getProcessCpuTime(),allocated=threads.getTotalThreadAllocatedBytes();
                long start=System.nanoTime();
                var batch=FreshUnstructuredBatch.overworld(CENTERS,SEED,LEVEL,surfaces,carvers,facts,templates);
                java.util.function.BiConsumer<ChunkPos,FreshStockLighting.Generated> ready=(at,value)->{
                    if(rows.putIfAbsent(at,value)!=null)throw new AssertionError("duplicate output");
                    if(first[0]==0)first[0]=System.nanoTime()-start;
                };
                if(mode=='B')batch.generateAnchorReusePrefetched(true,codec,times,ready,pool,workers);
                else batch.generateAnchorReuse(true,codec,times,ready);
                long elapsed=System.nanoTime()-start;
                long cost=os.getProcessCpuTime()-cpu,bytes=threads.getTotalThreadAllocatedBytes()-allocated;
                if(!rows.keySet().equals(times.keySet()))throw new AssertionError("missing output");
                var trial=new Trial(rows,List.copyOf(rows.keySet()),batch.historyStats(),batch.anchorReuseStats());
                if(reference==null)reference=trial;
                for(var c:CENTERS)RankPrefixBatchBench.check(c,LEVEL,reference.rows().get(c),rows.get(c));
                if(!trial.order().equals(reference.order())||!trial.histories().equals(reference.histories())
                        ||!trial.reuse().equals(reference.reuse()))throw new AssertionError("order/history/reuse differs");
                var prefetch=batch.prefetchStats();
                if(mode=='B')for(var p:List.of(prefetch.anchor(),prefetch.union())) {
                    if(p.peakPending()>workers||p.submitted()!=p.taken()+p.drained()||p.failed()!=0)
                        throw new AssertionError("prefetch lifetime "+p);
                }
                if(pool.getActiveCount()!=0||!pool.getQueue().isEmpty())throw new AssertionError("helpers escaped reservation");
                System.out.printf(Locale.ROOT,"mode=%s helpers=%d raw_exact=4/4 first_ms=%.3f total_ms=%.3f cpu_ms=%.3f allocated_B=%d history=%s reuse=%s prefetch=%s%n",
                        mode,mode=='B'?workers:0,first[0]/1e6,elapsed/1e6,cost/1e6,bytes,batch.historyStats(),batch.anchorReuseStats(),batch.prefetchStats());
            }
        }
    }
    private static Path asset(String key){return Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_"+key)));}

    private static void rawBaseChecks(ExecutorService pool,int workers) {
        var plan=List.of(new ChunkPos(-33,31),new ChunkPos(0,0),new ChunkPos(1,-5),new ChunkPos(-200,77),
                new ChunkPos(1_874_997,-1_874_997),new ChunkPos(-32,31));
        var ordinary=new NoiseTerrain("minecraft:overworld",SEED);
        try(var ahead=new StockBasePrefetch(SEED,LEVEL,plan,pool,workers)){
            for(var p:plan){
                var token=ahead.take(p);
                try{token.take("minecraft:overworld",SEED+1,p.x(),p.z(),LEVEL);throw new AssertionError("foreign seed");}
                catch(IllegalArgumentException expected){}
                var a=ordinary.chunk(p.x(),p.z(),LEVEL);var b=token.take("minecraft:overworld",SEED,p.x(),p.z(),LEVEL);
                if(!OverworldBatchHistories.sameBase(FeatureRegion.Chunk.owned(a),FeatureRegion.Chunk.owned(b)))
                    throw new AssertionError("pure base mismatch "+p);
                try{token.take("minecraft:overworld",SEED,p.x(),p.z(),LEVEL);throw new AssertionError("body reused");}
                catch(IllegalArgumentException expected){}
            }
        }
        var drain=new StockBasePrefetch(SEED,LEVEL,plan,pool,workers);
        drain.close();
        if(drain.stats().drained()!=workers||drain.stats().submitted()!=workers)throw new AssertionError("early close ownership");
        System.out.println("6 raw pure base checks; wrong seed, double consumption and early drain verified");
    }
}
