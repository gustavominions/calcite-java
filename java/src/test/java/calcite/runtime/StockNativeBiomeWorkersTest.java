package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Real existing ticketed stock FULL workers, overlapping admitted cuts and a withdrawn third cut. */
public final class StockNativeBiomeWorkersTest {
    private static final ChunkPos A=new ChunkPos(3,1),B=new ChunkPos(4,1),C=new ChunkPos(20,23);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final long TIME=42L;

    private static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
    private static StockWorldGeneration generator(Path assets)throws Exception{
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        String dim="minecraft:overworld";
        var source=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(dim)));
        var gen=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(dim),"biome_source",source));
        var stem=new CompoundTag(Map.of("type",new StringTag(dim),"generator",gen));
        var settings=new CompoundTag(Map.of("seed",new LongTag(0),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(dim,stem))));
        return StockWorldGeneration.open(settings,dim,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structures);
    }
    private static int stages(ChunkPos at){
        var passes=FeatureDependencyPlan.passes(at,1);var terrain=FeatureDependencyPlan.terrainFor(passes);
        var blocks=new HashSet<ChunkPos>();
        for(var q:terrain)for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)
            blocks.add(new ChunkPos((q.x()+x)>>2,(q.z()+z)>>2));
        return passes.size()+terrain.size()+blocks.size();
    }
    private static FreshStockLighting.Generated baseline(StockWorldGeneration src,ChunkPos at)throws Exception{
        var generic=src.begin(at);while(generic.advance()){}
        return FreshStockLighting.finish(at,generic.take().orElseThrow(),true,TICKS,TIME);
    }

    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var src=generator(Path.of(path));
        var expected=Map.of(A,baseline(src,A),B,baseline(src,B));
        var graph=new ChunkDistanceManager();var probe=new Probe();
        var cuts=ConcurrentHashMap.<ChunkPos>newKeySet();var results=new ConcurrentHashMap<ChunkPos,FreshStockLighting.Generated>();
        var published=new CountDownLatch(2);
        Path physical=Files.createTempDirectory("stock-biome-workers-");
        var store=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos p){return Optional.empty();}
            public List<ChunkNbtDocument> neighbors(ChunkPos p){
                check(Set.of(A,B,C).contains(p)&&cuts.add(p),"new or repeated source demand "+p);
                probe.first.set(p);
                if(Boolean.getBoolean("calcite.referenceSharedStockBiomes")&&(A.equals(p)||B.equals(p))){
                    probe.firstBlocks.countDown();Probe.await(probe.firstBlocks);
                }
                return List.of();
            }
            public synchronized Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated body,AtomicBoolean permit)throws IOException{
                check(Set.of(A,B).contains(p)&&permit.get()&&!results.containsKey(p),"wrong or withdrawn publication "+p);
                try(var region=AnvilRegionFile.open(physical,p.regionX(),p.regionZ(),true)){
                    body.document().writeTo(region,AnvilCompression.DEFLATE,(int)TIME);
                }
                results.put(p,body);published.countDown();
                return Optional.of(body.full());
            }
        };
        try{
            try(var workers=Executors.newFixedThreadPool(3);
                    var live=new TicketedStockChunks(graph,store,src,workers,true,TICKS,()->TIME,BOUNDS,p->{},p->{})){
                live.bindGenerationCpuRoom(probe.room);
                for(var at:List.of(A,B,C))graph.addTicket(at.pack(),new Ticket(Type.PREGEN,33));
                while(graph.update()){}
                for(var at:List.of(A,B,C))check(live.advance(at,true),"missing ticketed worker "+at);
                try{
                    check(probe.firstBlocks.await(60,TimeUnit.SECONDS),"two real stock workers did not reach their first stages");
                    check(probe.thirdBlock.await(60,TimeUnit.SECONDS),"third worker did not finish its first aligned stage");
                    graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}live.reap();
                }finally{probe.releaseThird.countDown();}
                check(published.await(180,TimeUnit.SECONDS),"admitted sibling did not complete");
                for(var at:List.of(A,B)){
                    var result=results.get(at);var old=expected.get(at);
                    check(Arrays.equals(result.document().bytes(),old.document().bytes()),"stock FULL changed "+at);
                    check(Arrays.equals(result.full().packet().encode(),old.full().packet().encode()),"stock packet changed "+at);
                    try(var region=AnvilRegionFile.openReadOnly(physical,at.regionX(),at.regionZ())){
                        check(Arrays.equals(result.document().bytes(),region.read(at).orElseThrow()),"cold Anvil "+at);
                    }
                    live.advance(at,false);
                }
                check(cuts.equals(Set.of(A,B,C))&&results.keySet().equals(Set.of(A,B)),"outside admitted cuts");
                if(Boolean.getBoolean("calcite.referenceSharedStockBiomes")){
                    var stats=live.sharedStockBiomeStats();
                    check(stats!=null&&stats.withdrawn()==1&&stats.leases()==0&&stats.entries()==0
                            &&stats.references()==0&&stats.inFlight()==0,"withdrawn worker leaked dependencies "+stats);
                    System.out.println("actual third worker withdrawal: "+stats);
                }
                check(probe.starts.get()==stages(A)+stages(B)+1&&probe.ends.get()==probe.starts.get(),"empty or missing actual generation stage "+probe.starts+" / "+probe.ends);
                check(probe.finishes.get()==2&&probe.finished.get()==2,"withdrawn or repeated Finish");
                check(graph.ticketsAt(C.pack()).isEmpty(),"withdrawn ticket survived");
                for(int z=-16;z<=40;z++)for(int x=-16;x<=40;x++){
                    var p=new ChunkPos(x,z);
                    check(graph.ticketsAt(p.pack()).isEmpty()||Set.of(A,B).contains(p),"new mutable ticket "+p);
                }
            }
        }finally{try(var files=Files.walk(physical)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        // The existing level-34 cut uses the same nine-column mutable
        // closure, then hands it to its stronger FULL ticket without
        // starting another biome or terrain worker.
        borderReuse(src,expected.get(A));
        System.out.println("two overlapping normal stock FULL workers, "+
                (stages(A)+stages(B))+" exact real stages, two actual Finish, byte-identical prior FULL and packets, two cold Anvil rows; third withdrawn after first aligned stage, no new source demands/tickets; level-34 cut reused "+stages(A)+" real stages then one actual Finish");
    }

    private static void borderReuse(StockWorldGeneration src,FreshStockLighting.Generated expected)throws Exception{
        var graph=new ChunkDistanceManager();var starts=new AtomicInteger();var ends=new AtomicInteger();
        var reads=new AtomicInteger();var published=new AtomicReference<FreshStockLighting.Generated>();
        var room=new GenerationCpuRoom(new GenerationCpuRoom.Meter(()->GenerationCpuRoom.Limit.NONE,()->-1),()->{
            String caller=StackWalker.getInstance().walk(f->f.skip(1).findFirst().orElseThrow().getMethodName());
            if(caller.equals("stageStarted"))starts.incrementAndGet();
            else if(caller.equals("stageFinished"))ends.incrementAndGet();
            return System.nanoTime();
        },n->{throw new AssertionError("unexpected wait");});
        Path dir=Files.createTempDirectory("stock-biome-border-");
        var store=new TicketedStockChunks.Storage(){
            public Optional<TicketedStockChunks.BorderProbe> borderProbe(){return Optional.of(A::equals);}
            public Optional<FreshStockLighting.Full> load(ChunkPos p){return Optional.empty();}
            public List<ChunkNbtDocument> neighbors(ChunkPos p){
                check(A.equals(p),"foreign border demand");reads.incrementAndGet();return List.of();
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated body,AtomicBoolean permit)throws IOException{
                check(A.equals(p)&&permit.get()&&published.compareAndSet(null,body),"bad border publication");
                try(var region=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){
                    body.document().writeTo(region,AnvilCompression.DEFLATE,(int)TIME);
                }
                return Optional.of(body.full());
            }
        };
        try{
            try(var worker=Executors.newSingleThreadExecutor();
                    var live=new TicketedStockChunks(graph,store,src,worker,true,TICKS,()->TIME,BOUNDS,p->{},p->{})){
                live.bindGenerationCpuRoom(room);
                graph.addTicket(A.pack(),new Ticket(Type.PREGEN,34));while(graph.update()){}
                check(live.advance(A,true),"border not started");worker.submit(()->{}).get(180,TimeUnit.SECONDS);
                check(live.inFlight()==0&&live.ready(A).isEmpty()&&graph.fullDemand(A.pack()).isEmpty()
                        &&published.get()==null&&starts.get()==stages(A)&&ends.get()==starts.get(),"premature border Finish/publication");
                graph.addTicket(A.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                check(live.advance(A,true),"border FULL upgrade not started");worker.submit(()->{}).get(180,TimeUnit.SECONDS);
                live.advance(A,false);var result=published.get();
                check(result!=null&&reads.get()==2&&starts.get()==stages(A)+1&&ends.get()==starts.get(),"duplicate border generation or Finish");
                check(Arrays.equals(result.document().bytes(),expected.document().bytes())
                        &&Arrays.equals(result.full().packet().encode(),expected.full().packet().encode()),"border reuse output changed");
                try(var region=AnvilRegionFile.openReadOnly(dir,A.regionX(),A.regionZ())){
                    check(Arrays.equals(result.document().bytes(),region.read(A).orElseThrow()),"cold border FULL");
                }
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static final class Probe {
        final ThreadLocal<ChunkPos> first=new ThreadLocal<>();
        final CountDownLatch firstBlocks=new CountDownLatch(2),thirdBlock=new CountDownLatch(1),releaseThird=new CountDownLatch(1);
        final AtomicInteger starts=new AtomicInteger(),ends=new AtomicInteger(),finishes=new AtomicInteger(),finished=new AtomicInteger();
        final GenerationCpuRoom room=new GenerationCpuRoom(
                new GenerationCpuRoom.Meter(()->GenerationCpuRoom.Limit.NONE,()->-1),this::clock,n->{throw new AssertionError("unexpected wait");});
        long clock(){
            var calls=StackWalker.getInstance().walk(s->s.limit(16).toList());
            boolean generation=calls.stream().anyMatch(f->f.getClassName().equals(LiveDecorationJobs.class.getName())&&f.getMethodName().equals("runClaimed"));
            for(var f:calls)if(f.getClassName().equals(GenerationCpuRoom.class.getName())){
                if(f.getMethodName().equals("stageStarted")){
                    if(generation){
                        starts.incrementAndGet();
                        var p=first.get();
                        if(A.equals(p)||B.equals(p)){
                            first.remove();
                            if(!Boolean.getBoolean("calcite.referenceSharedStockBiomes")){
                                firstBlocks.countDown();await(firstBlocks);
                            }
                        }
                    }else finishes.incrementAndGet();
                }else if(f.getMethodName().equals("stageFinished")){
                    if(generation){
                        ends.incrementAndGet();
                        if(C.equals(first.get())){
                            first.remove();thirdBlock.countDown();await(releaseThird);
                        }
                    }else finished.incrementAndGet();
                }
                break;
            }
            return System.nanoTime();
        }
        private static void await(CountDownLatch latch){
            try{check(latch.await(90,TimeUnit.SECONDS),"worker latch timeout");}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
        }
    }
}
