package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/** CAL-2657: drive the real level's work queue with an early withdrawal,
 * not direct calls which accidentally allow the retry to bypass its budget. */
public final class PregenLiveWorkQueueTest {
    private static final String DIM="fixture:deep";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,16,false);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos WEST=new ChunkPos(111,104), EAST=new ChunkPos(112,104), MISSING=new ChunkPos(112,105);
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("calcite-pregen-live-queue");
        try{
            var control=trial(Files.createDirectory(root.resolve("control")),false);
            var actual=trial(Files.createDirectory(root.resolve("withdraw")),true);
            check(Arrays.equals(control,actual),"cold PREGEN differs after early withdrawal");
            System.out.println("ok: real bounded PREGEN work queue, both seam FULL saves byte-exact, SHA-256 "+
                    HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(actual)));
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static byte[] trial(Path root,boolean delayed)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=Files.createDirectories(root.resolve("dimensions/fixture/deep/region"));
        var area=new LinkedHashSet<ChunkPos>();
        for(var center:List.of(WEST,EAST))for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)area.add(new ChunkPos(center.x()+dx,center.z()+dz));
        for(var at:area)if(!delayed||!at.equals(MISSING))write(folder,doc(at,!at.equals(WEST)&&!at.equals(EAST)));
        CompoundTag settings;
        try(var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            settings=(CompoundTag)((CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
        }
        var workers=new Queued();var reads=new java.util.concurrent.atomic.AtomicInteger();
        try(var world=SavedWorldStart.open(root)){
            var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var observed=new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException{reads.incrementAndGet();return storage.load(pos);}
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                    throw new AssertionError("saved PREGEN regenerated "+pos);}
                public void save(ChunkPos pos,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{storage.save(pos,before,after,permit);}
            };
            try(var level=new TicketedStockLevel(2,2,observed,p->{throw new AssertionError("unexpected terrain generation");},workers,false,TICKS,()->0L,BOUNDS)){
                var queue=new PlayerChunkWorkQueue(level);
                java.util.function.BiConsumer<ChunkPos,IOException> unavailable=(p,e)->{throw new AssertionError(p.toString(),e);};
                check(level.holdPregen(WEST)&&level.holdPregen(EAST)&&!level.holdPregen(WEST),"direct native Holds ownership");
                level.settleBetweenTicks();
                for(int i=0;i<96&&(delayed?(!level.hasWork(WEST)||!level.hasWork(EAST)):(!level.available(WEST)||!level.available(EAST)));i++){
                    queue.advance(1,unavailable);check(workers.jobs.size()<=1,"exceeded one launch slot");workers.runAll();
                }
                if(delayed){
                    // Let both initial real reads get accepted with a zero start budget.
                    for(int i=0;i<96;i++)queue.advance(0,unavailable);
                    check(level.lighting().column(WEST).isPresent()&&level.lighting().column(EAST).isPresent(),"missing actual installed bodies");
                    check(!level.available(WEST)&&!level.available(EAST)&&workers.jobs.isEmpty(),"zero budget published or launched pending halo");
                    check(level.duePregenHaloRetry(WEST)&&level.duePregenHaloRetry(EAST),"both owner retries must be due");
                    var chosen=level.fullDemand().stream().filter(level::duePregenHaloRetry).findFirst().orElseThrow();
                    queue.advance(1,unavailable);
                    check(workers.jobs.size()==1&&level.inFlight()==1,"pending FULL failed to reissue one bounded halo worker");
                    var body=level.lighting().column(chosen).orElseThrow().world();
                    check(level.unholdPregen(chosen)&&!level.unholdPregen(chosen),"old generation release");level.settleBetweenTicks();
                    check(level.lighting().column(chosen).orElseThrow().world()==body&&!level.available(chosen),"neighbor lost retained unlit ghost");
                    check(level.holdPregen(chosen),"successor hold missing");level.settleBetweenTicks();
                    queue.advance(0,unavailable);write(folder,doc(MISSING,true));
                    int prior=reads.get();workers.runAll();
                    check(reads.get()==prior&&!level.available(chosen),"revoked generation touched storage or published FULL");
                    for(int i=0;i<256&&(!level.available(WEST)||!level.available(EAST));i++){
                        queue.advance(1,unavailable);check(workers.jobs.size()<=1,"retry exceeded bounded launch slot");workers.runAll();
                    }
                }
                for(var at:List.of(WEST,EAST)){
                    check(level.available(at)&&lit(storage.load(at).orElseThrow().document()),"pregen never became durably FULL "+at);
                    check(level.unholdPregen(at),"finished pregen hold not released");
                }
                level.settleBetweenTicks();
                check(!level.available(WEST)&&!level.available(EAST),"released pregen remained sendable");
            }
        }
        try(var world=SavedWorldStart.open(root)){
            var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var out=new java.io.ByteArrayOutputStream();
            for(var at:List.of(WEST,EAST)){
                var doc=storage.load(at).orElseThrow().document();check(lit(doc),"cold FULL not lit");
                var block=SavedChunkFeed.decodeStock(doc,BOUNDS).block().get(1);
                check(block.get(at.equals(WEST)?15:0,8,8)==(at.equals(WEST)?15:14),"cold seam propagated light differs");out.write(doc.bytes());
            }
            return out.toByteArray();
        }
    }
    private static ChunkNbtDocument doc(ChunkPos p,boolean lit){
        var doc=ChunkNbtDocument.createFull(p,0);
        if(p.equals(WEST)){
            var blocks=VanillaWorldRegistries.v26_4_1().blockStates();
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blocks.size(),0);
            palette.set(15,8,8,blocks.decode(new StringTag("minecraft:glowstone")));
            doc=doc.withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,blocks,palette));
        }
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)(lit?1:0)));fields.put("fixture",new IntTag(2657));
        return doc.withTag(new CompoundTag(fields));
    }
    private static boolean lit(ChunkNbtDocument doc){return doc.tag().children().get("isLightOn") instanceof ByteTag b&&b.value()!=0;}
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var p=doc.position();try(var file=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),false)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static final class Queued extends AbstractExecutorService{
        final ArrayDeque<Runnable> jobs=new ArrayDeque<>();
        void runAll(){while(!jobs.isEmpty())jobs.removeFirst().run();}
        public void execute(Runnable r){jobs.addLast(r);} public void shutdown(){} public List<Runnable> shutdownNow(){var out=List.copyOf(jobs);jobs.clear();return out;}
        public boolean isShutdown(){return false;} public boolean isTerminated(){return jobs.isEmpty();} public boolean awaitTermination(long n,TimeUnit unit){return jobs.isEmpty();}
    }
}
