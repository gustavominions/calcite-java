package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import calcite.wire.NbtCodec;

/** Existing, unbatched live scheduler can read all already-running lanes before any writes. */
public final class StockParallelSnapshotTraceTest {
    private static final ChunkPos A=new ChunkPos(-33,31), B=new ChunkPos(-32,31);
    private static final String DIM="minecraft:overworld";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkTicks TICKS=ticks();
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());

    public static void main(String[] args)throws Exception {
        trial(false);
        trial(true);
    }

    private static void trial(boolean cancel)throws Exception {
        var root=Files.createTempDirectory("calcite-old-parallel-trace");
        try {
            SavedWorldStartTest.setUp(root);
            try(var world=SavedWorldStart.open(root)) {
                CompoundTag settings;
                try(var stream=new java.util.zip.GZIPInputStream(Files.newInputStream(
                        root.resolve("data/minecraft/world_gen_settings.dat")))) {
                    var envelope=(CompoundTag)NbtCodec.readNamed(stream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                    settings=(CompoundTag)envelope.children().get("data");
                }
                var delegate=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                var trace=Collections.synchronizedList(new ArrayList<String>());
                var seen=Collections.synchronizedMap(new HashMap<ChunkPos,List<ChunkNbtDocument>>());
                var permits=new ConcurrentHashMap<ChunkPos,AtomicBoolean>();
                var bothReads=new CountDownLatch(2);
                var release=new CountDownLatch(1);
                var firstCommit=new CountDownLatch(1);
                var storage=new TicketedStockChunks.Storage() {
                    public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException{return delegate.load(pos);}
                    public Optional<FreshStockLighting.Full> load(ChunkPos pos,AtomicBoolean permit,TicketedStockChunks.Generate gen)throws IOException {
                        permits.put(pos,permit);
                        var answer=delegate.load(pos,permit,gen);
                        trace.add(name(pos)+":load");
                        return answer;
                    }
                    public List<ChunkNbtDocument> neighbors(ChunkPos pos)throws IOException {
                        var answer=delegate.neighbors(pos);
                        seen.put(pos,answer);
                        trace.add(name(pos)+":read("+answer.size()+")");
                        return answer;
                    }
                    public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,
                                                                            AtomicBoolean permit)throws IOException {
                        if(pos.equals(B))await(firstCommit);
                        check(bothReads.getCount()==0,"publication started before both reads");
                        var body=delegate.publishIfAbsent(pos,data,permit);
                        trace.add(name(pos)+":publish");
                        if(pos.equals(A))firstCommit.countDown();
                        return body;
                    }
                };
                var gen=new TicketedStockChunks.Generate() {
                    public StockWorldGeneration.Cohort begin(ChunkPos pos) {
                        throw new AssertionError("worker did not dispatch its List overload");
                    }
                    public StockWorldGeneration.Cohort begin(ChunkPos pos,List<ChunkNbtDocument> neighbors)throws IOException {
                        check(neighbors==seen.get(pos),"worker did not pass its read snapshot");
                        trace.add(name(pos)+":begin");
                        bothReads.countDown(); await(release);
                        return simple(pos,neighbors.isEmpty());
                    }
                };
                var graph=new ChunkDistanceManager();
                wanted(graph,A);wanted(graph,B);
                var pool=Executors.newFixedThreadPool(2);
                var time=new java.util.concurrent.atomic.AtomicLong(100);
                try(var chunks=new TicketedStockChunks(graph,storage,gen,pool,true,TICKS,time::getAndIncrement)) {
                    check(chunks.advance(A,true)&&chunks.advance(B,true),"old scheduler did not launch both demanded workers");
                    await(bothReads);
                    check(seen.get(A).isEmpty()&&seen.get(B).isEmpty(),"old concurrent snapshots weren't empty");
                    check(permits.get(A)!=permits.get(B),"workers shared a permission");
                    if(cancel) {
                        graph.removeTicket(B.pack(),Type.PREGEN,33);settle(graph);chunks.reap();
                        check(!permits.get(B).get()&&permits.get(A).get(),"withdrawal affected the wrong lane");
                        trace.add("B:withdraw");
                        wanted(graph,B);
                        check(!chunks.advance(B,true),"replacement started before old B worker acknowledged withdrawal");
                    }
                    release.countDown();
                    pool.shutdown();
                    check(pool.awaitTermination(30,TimeUnit.SECONDS),"workers did not return");
                    chunks.advance(A,false); chunks.advance(B,false);
                    check(chunks.isReady(A),"active A wasn't admitted");
                    check(chunks.isReady(B)!=cancel,"B publication did not match per-lane withdrawal");
                    var a=delegate.load(A).orElseThrow().document();
                    check(a.tag().children().get("LastUpdate").equals(new LongTag(100)),"A game-time witness changed");
                    if(cancel)check(delegate.load(B).isEmpty(),"withdrawn B reached storage");
                    else {
                        var b=delegate.load(B).orElseThrow().document();
                        check(b.tag().children().get("LastUpdate").equals(new LongTag(101)),"B game-time witness changed");
                        check(trace.indexOf("A:publish")<trace.indexOf("B:publish"),"publication order differed");
                    }
                    // The very same read operation made after A's publication includes A.
                    // A one-worker serial execution could not reuse B's earlier empty input.
                    check(delegate.neighbors(B).stream().anyMatch(d->d.position().equals(A)),"later B read didn't see saved A");
                    System.out.println((cancel?"withdrawn ":"parallel ")+trace);
                } finally {
                    release.countDown();pool.shutdownNow();pool.awaitTermination(30,TimeUnit.SECONDS);
                }
            }
        } finally {
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    /** Small, valid synthetic generator; the test is of real scheduling/storage, not worldgen parity. */
    private static StockWorldGeneration.Cohort simple(ChunkPos center,boolean empty) {
        return new StockWorldGeneration.Cohort(){
            boolean taken;
            public boolean advance(){return false;}
            public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take(){
                if(taken)return Optional.empty();taken=true;
                var properties=ChunkProperties.vanilla26_4_1();
                var reg=VanillaWorldRegistries.v26_4_1().blockStates();
                int marker=reg.decode(new StringTag(empty?"minecraft:stone":"minecraft:diamond_block"));
                var biome=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,properties.biomeCount(),properties.plainsBiome());
                var sections=Collections.nCopies(LEVEL.height()/16,biome);
                var out=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                    var p=new ChunkPos(center.x()+dx,center.z()+dz);
                    var neighbors=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
                    for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)
                        neighbors.put(new ChunkPos(p.x()+x,p.z()+z),sections);
                    var terrain=TerrainHandoff.assembleFlat(p,LEVEL,new int[]{marker},42L,neighbors,properties);
                    out.put(p,new FreshStockDecoration.Column(terrain,EMPTY));
                }
                return Optional.of(Map.copyOf(out));
            }
        };
    }

    private static String name(ChunkPos p){return p.equals(A)?"A":"B";}
    private static void wanted(ChunkDistanceManager graph,ChunkPos pos){graph.addTicket(pos.pack(),new Ticket(Type.PREGEN,33));settle(graph);}
    private static void settle(ChunkDistanceManager graph){while(graph.update()){}}
    private static void await(CountDownLatch latch)throws IOException {
        try{if(!latch.await(30,TimeUnit.SECONDS))throw new IOException("trace latch timed out");}
        catch(InterruptedException failed){Thread.currentThread().interrupt();throw new IOException(failed);}
    }
    private static SavedChunkTicks ticks(){
        var names=new SavedChunkTicks.Names(){
            public String name(int kind){throw new AssertionError("no fixture ticks");}
            public int id(String name){throw new AssertionError("no fixture ticks");}
        };
        return new SavedChunkTicks(names,names);
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
