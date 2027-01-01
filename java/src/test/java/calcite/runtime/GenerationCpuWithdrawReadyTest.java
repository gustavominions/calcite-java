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

/** Native unwant drops a dependency not yet out. Test the actual
 * StockWorldGeneration + ticket owner, not a substitute cohort. */
public final class GenerationCpuWithdrawReadyTest {
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(0,1);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final int TERRAIN=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(A,1)).size(),
            DECORATION=FeatureDependencyPlan.passes(A,1).size();
    private record Expected(byte[] nbt,byte[] packet){}

    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS (non-dispatched fresh dependency retirement)");return;}
        var src=source(Path.of(assets));Path root=Files.createTempDirectory("withdraw-ready");
        check(FeatureDependencyPlan.passes(A,1).getFirst().equals(FeatureDependencyPlan.passes(B,1).getFirst()),"fixture must share first pass");
        try{
            var expected=new HashMap<ChunkPos,Expected>();
            for(var at:List.of(A,B)){
                var cohort=src.begin(at);while(cohort.advance()){}
                var baseline=FreshStockLighting.finish(at,cohort.take().orElseThrow(),true,TICKS,42);
                expected.put(at,new Expected(baseline.document().bytes(),baseline.full().packet().encode()));
            }
            replaceWhileBlocked(root.resolve("replace"),src,expected);
            stopWhileBlocked(root.resolve("stop"),src);
        }finally{try(var walk=Files.walk(root)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static StockWorldGeneration source(Path assets)throws IOException{
        // Select the existing ordinary fresh flat cohort; the distinct named
        // realm does not take the uniform-overworld shortcut.
        String dim="calcite:flat";
        var flat=new CompoundTag(Map.of("layers",new ListTag(10,List.of(layer(1,"bedrock"),layer(2,"dirt"),layer(1,"grass_block"))),
                "biome",new StringTag("minecraft:plains")));
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",flat));
        var stem=new CompoundTag(Map.of("type",new StringTag("minecraft:overworld"),"generator",generator));
        return StockWorldGeneration.open(new CompoundTag(Map.of("seed",new LongTag(42),"generate_structures",new ByteTag((byte)0),
                        "dimensions",new CompoundTag(Map.of(dim,stem)))),dim,
                SurfaceAssets.open(assets.resolve("surface.json.gz")),null,assets.resolve("features.gz"),null);
    }
    private static Tag layer(int height,String name){return new CompoundTag(Map.of("height",new IntTag(height),"block",new StringTag("minecraft:"+name)));}

    private static final class Probe{
        final AtomicLong now=new AtomicLong(),used=new AtomicLong();
        final AtomicInteger starts=new AtomicInteger(),ends=new AtomicInteger(),naps=new AtomicInteger();
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        final GenerationCpuRoom room;
        Probe(){
            room=new GenerationCpuRoom(new GenerationCpuRoom.Meter(()->new GenerationCpuRoom.Limit("fixture",1,used::get),()->-1),
                    this::clock,this::nap);
            room.ticking(true);
        }
        long clock(){
            String caller=StackWalker.getInstance().walk(s->s.skip(1).findFirst().orElseThrow().getMethodName());
            if(caller.equals("stageStarted"))starts.incrementAndGet();
            else if(caller.equals("stageFinished")){
                int n=ends.incrementAndGet();
                long after=now.addAndGet(6_000_000L);
                if(n==TERRAIN)used.set(100_000_000L); // the blocker has its actual first DECORATE ready
                return after;
            }
            return now.get();
        }
        void nap(long ns){
            check(naps.incrementAndGet()==1&&ns==3_000_000L&&ends.get()==TERRAIN&&starts.get()==TERRAIN,
                    "unexpected generation nap or stage "+ns+"/"+starts+"/"+ends);
            now.addAndGet(ns);room.ticking(false);entered.countDown();
            try{check(release.await(30,TimeUnit.SECONDS),"blocked granted job timed out");}
            catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new AssertionError(stopped);}
        }
    }

    private static final class Store implements TicketedStockChunks.Storage{
        final Path path;
        final Map<ChunkPos,FreshStockLighting.Generated> committed=new ConcurrentHashMap<>();
        Store(Path path)throws IOException{this.path=Files.createDirectories(path);}
        public Optional<FreshStockLighting.Full> load(ChunkPos at){
            var got=committed.get(at);return got==null?Optional.empty():Optional.of(got.full());
        }
        public synchronized Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated body,AtomicBoolean permitted)throws IOException{
            check(permitted.get()&&body.document().position().equals(at)&&!committed.containsKey(at),"stale or duplicate generated publication");
            try(var file=AnvilRegionFile.open(path,at.regionX(),at.regionZ(),true)){
                check(file.read(at).isEmpty(),"physical overwrite");
                body.document().writeTo(file,AnvilCompression.DEFLATE,42);
            }
            committed.put(at,body);return Optional.of(body.full());
        }
        void empty()throws IOException{
            try(var rows=Files.list(path)){check(committed.isEmpty()&&rows.findAny().isEmpty(),"undispatched stage wrote the world");}
        }
        void exact(Map<ChunkPos,Expected> expected)throws IOException{
            check(committed.keySet().equals(expected.keySet()),"unexpected publication set");
            for(var entry:expected.entrySet()){
                var at=entry.getKey();var before=entry.getValue();var got=committed.get(at);
                try(var f=AnvilRegionFile.openReadOnly(path,at.regionX(),at.regionZ())){
                    check(Arrays.equals(before.nbt,got.document().bytes())&&Arrays.equals(before.nbt,f.read(at).orElseThrow())
                            &&Arrays.equals(before.packet,got.full().packet().encode()),"new holder changed cold FULL "+at);
                }
            }
        }
    }
    private static TicketedStockChunks live(ChunkDistanceManager graph,Store store,StockWorldGeneration src,ExecutorService pool,Probe probe){
        var live=new TicketedStockChunks(graph,store,src,pool,true,TICKS,()->42L,BOUNDS,p->{},p->{});
        live.bindGenerationCpuRoom(probe.room);return live;
    }
    private static void demand(ChunkDistanceManager graph,ChunkPos at){
        graph.addTicket(at.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
    }
    private static void startBlocker(ChunkDistanceManager graph,TicketedStockChunks live,Probe probe)throws Exception{
        demand(graph,A);check(live.advance(A,true),"blocker not launched");
        check(probe.entered.await(30,TimeUnit.SECONDS),"blocker never reached real DECORATE reservation");
    }
    private static void startWaiting(ChunkDistanceManager graph,TicketedStockChunks live,Probe probe,ExecutorService pool,int n)throws Exception{
        demand(graph,B);check(live.advance(B,true),"fresh waiting holder not launched");
        // A is still holding the first pass in its synthetic room nap. The
        // only other worker must return from the newly blocked cohort.
        pool.submit(()->{}).get(30,TimeUnit.SECONDS);
        check(live.inFlight()==2&&probe.starts.get()==n*TERRAIN&&probe.ends.get()==n*TERRAIN,
                "waiting holder dispatched decoration or consumed worker");
    }
    private static void drain(ChunkDistanceManager graph,TicketedStockChunks live)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(40);
        while(live.inFlight()!=0){
            live.advance(A,false);live.advance(B,false);live.reapWithdrawals();
            if(System.nanoTime()>=deadline)throw new AssertionError("generation did not drain");
            Thread.sleep(1);
        }
        live.advance(A,false);live.advance(B,false);
    }
    private static void replaceWhileBlocked(Path path,StockWorldGeneration src,Map<ChunkPos,Expected> expected)throws Exception{
        var graph=new ChunkDistanceManager();var probe=new Probe();var store=new Store(path);
        try(var pool=Executors.newFixedThreadPool(2);var chunks=live(graph,store,src,pool,probe)){
            try{
                startBlocker(graph,chunks,probe);startWaiting(graph,chunks,probe,pool,2);
                var old=graph.fullDemand(B.pack()).orElseThrow();
                graph.removeTicket(B.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                store.empty();check(chunks.inFlight()==1&&chunks.ready(B).isEmpty(),"undispatched holder not returned immediately");
                startWaiting(graph,chunks,probe,pool,3);
                check(!old.equals(graph.fullDemand(B.pack()).orElseThrow()),"old holder epoch reused");
                store.empty();
            }finally{probe.release.countDown();}
            drain(graph,chunks);store.exact(expected);
            int wanted=3*TERRAIN+2*(DECORATION+1);
            check(probe.starts.get()==wanted&&probe.ends.get()==wanted&&probe.naps.get()==1,"withdrawn old epoch ran a stage");
            System.out.println("native unwant cut: old ready dependency gone while grant held, replacement epoch prepared before release; "+wanted+
                    " actual CPU stages, two exact cold FULL/packets, no stale write");
        }
    }
    private static void stopWhileBlocked(Path path,StockWorldGeneration src)throws Exception{
        var graph=new ChunkDistanceManager();var probe=new Probe();var store=new Store(path);
        try(var pool=Executors.newFixedThreadPool(2);var chunks=live(graph,store,src,pool,probe)){
            try{
                startBlocker(graph,chunks,probe);startWaiting(graph,chunks,probe,pool,2);
                chunks.stopLaunching();
                check(chunks.inFlight()==1,"stop removed an already granted job or kept an unissued job");
                store.empty();
            }finally{probe.release.countDown();}
            drain(graph,chunks);store.empty();
            check(probe.starts.get()==2*TERRAIN&&probe.ends.get()==2*TERRAIN&&probe.naps.get()==1,"shutdown advanced withdrawn decoration");
            System.out.println("native stop cut: unissued dependency returned immediately, granted job drained before dropping holder; no publication");
        }
    }
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
}
