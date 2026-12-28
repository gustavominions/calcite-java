package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

/** CAL-2659's one-owner equivalent: a bounded step may leave an eligible
 * FULL body awaiting light. Losing its own ticket or its halo must not
 * discard that already-runnable light before the real saved document.
 *
 * Stage a bulk arrival directly at the owner's existing light seam:
 * the ordinary per-position loader currently installs much smaller groups.
 * This is not a reproduction of the upstream multi-thread ghost protocol.
 */
public final class ReadyLightWithdrawalSaveTest {
    private static final String DIM="fixture:deep";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,16,false);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos LAST=new ChunkPos(112,104), CORNER=new ChunkPos(113,105);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private enum Mode { SELF, HALO, FAIL_RETRY, INCOMPLETE }

    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("calcite-ready-light-retire");
        try {
            for(var mode:List.of(Mode.SELF,Mode.HALO,Mode.FAIL_RETRY)){
                var expected=trial(Files.createDirectories(root.resolve(mode+"-control")),mode,true);
                var result=trial(Files.createDirectories(root.resolve(mode+"-owner")),mode,false);
                check(savedLit(result),"ready FULL light discarded at "+mode+" withdrawal");
                check(Arrays.equals(expected.bytes(),result.bytes()),"withdrawal light differs from normal explicit completion "+mode);
                var loaded=SavedChunkFeed.decodeStock(result,BOUNDS);
                check(loaded.block().get(1).get(15,8,8)==15,"saved source light lost");
            }
            var baseline=retryTrial(Files.createDirectories(root.resolve("pregen-control")),0);
            var retried=retryTrial(Files.createDirectories(root.resolve("pregen-retry")),1);
            var reheld=retryTrial(Files.createDirectories(root.resolve("pregen-rehold")),2);
            check(Arrays.equals(baseline.bytes(),retried.bytes())&&Arrays.equals(baseline.bytes(),reheld.bytes()),
                    "pregen retries changed persisted light");
            System.out.println("ok: real PREGEN pending halo retries and canceled-worker rehold preserve physical FULL bytes");
            var ghostControl=retainedRetryTrial(Files.createDirectories(root.resolve("ghost-control")),false);
            var ghostOwner=retainedRetryTrial(Files.createDirectories(root.resolve("ghost-owner")),true);
            check(ghostControl.equals(ghostOwner),"retained auxiliary generation changed cold FULL receipts");
            System.out.println("ok: retained physical ghost rehold and canceled read receipts "+ghostOwner);
            var incomplete=trial(Files.createDirectories(root.resolve("incomplete")),Mode.INCOMPLETE,false);
            check(!savedLit(incomplete),"incomplete halo was incorrectly made lit");
            System.out.println("ready FULL withdrawal: exact explicit-completion bytes on self/halo removal and durable retry; missing halo remains unlit");
        }finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }

    private static ChunkNbtDocument trial(Path root,Mode mode,boolean control)throws Exception {
        SavedWorldStartTest.setUp(root);
        var centers=new ArrayList<ChunkPos>();
        var area=new LinkedHashSet<ChunkPos>();
        for(int z=100;z<=104;z++)for(int x=100;x<=112;x++){
            var p=new ChunkPos(x,z);centers.add(p);
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)area.add(new ChunkPos(x+dx,z+dz));
        }
        check(centers.size()==65&&centers.getLast().equals(LAST),"fixture order");
        if(mode==Mode.INCOMPLETE)area.remove(CORNER);
        var wanted=new HashSet<>(centers);
        var folder=Files.createDirectories(root.resolve("dimensions/fixture/deep/region"));
        for(var p:area)write(folder,doc(p,!wanted.contains(p)));
        var settings=settings(root);
        try(var world=SavedWorldStart.open(root)) {
            var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var fail=new java.util.concurrent.atomic.AtomicBoolean(mode==Mode.FAIL_RETRY&&!control);
            var gated=new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{return storage.load(at);}
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated generated,
                        java.util.concurrent.atomic.AtomicBoolean permit){throw new AssertionError("saved FULL regeneration");}
                public void save(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,
                        java.util.concurrent.atomic.AtomicBoolean permit)throws IOException{
                    if(at.equals(LAST)&&savedLit(after)&&fail.getAndSet(false))
                        throw new IOException("fixture refused light write before storage");
                    storage.save(at,before,after,permit);
                }
            };
            var graph=new ChunkDistanceManager();
            var departing=mode==Mode.HALO?CORNER:LAST;
            var tickets=new LinkedHashSet<>(List.of(LAST,departing));
            for(var p:tickets)graph.addTicket(p.pack(),new Ticket(Type.PREGEN,33));
            settle(graph);
            try(var chunks=new TicketedStockChunks(graph,gated,p->{throw new AssertionError("existing FULL body generated");},
                    new Immediate(),false,TICKS,()->0L,BOUNDS,p->{},e->{})){
                // All bodies are owned before a bulk light arrival. The
                // worker queue hasn't launched new generation in this state.
                var arrivals=new ArrayList<LiveChunkLighting.Admission>();
                for(var p:centers)stage(chunks,graph,storage,p,arrivals);
                for(var p:area)if(!wanted.contains(p))stage(chunks,graph,storage,p,arrivals);
                chunks.lighting().arriveMixed(arrivals);
                step(chunks);
                for(int i=0;i<64;i++)check(savedLit(storage.load(centers.get(i)).orElseThrow().document()),"first bounded step did not finish");
                check(chunks.lighting().isAwaitingLight(LAST)&&!savedLit(storage.load(LAST).orElseThrow().document()),"target not pending after 64");
                for(var p:tickets)graph.removeTicket(p.pack(),Type.PREGEN,33);
                settle(graph);
                // Control uses the ordinary light owner step first, at the
                // same current ticket epochs. The tested path simply retires.
                if(control)step(chunks);
                if(mode==Mode.FAIL_RETRY&&!control){
                    try{chunks.advance(departing,false);throw new AssertionError("failed light write did not stop withdrawal");}
                    catch(java.io.UncheckedIOException expected){
                        check(expected.getCause().getMessage().equals("fixture refused light write before storage"),"wrong withdrawal failure");
                        check(chunks.lighting().column(LAST).isPresent()&&!savedLit(storage.load(LAST).orElseThrow().document()),
                                "failed save removed owner or changed disk");
                    }
                }
                chunks.advance(departing,false);
                if(!departing.equals(LAST))chunks.advance(LAST,false);
                check(chunks.ready(LAST).isEmpty(),"withdrawn body became sendable");
            }
        }
        // Release and reopen the real exclusive save lease. Read only its
        // existing physical FULL record, not a fresh generation projection.
        try(var reopened=SavedWorldStart.open(root)){
            var storage=reopened.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var result=storage.load(LAST).orElseThrow().document();
            check(result.tag().children().get("fixture").equals(new IntTag(2659)),"unrelated NBT changed");
            check(result.status().orElseThrow().equals("minecraft:full"),"changed saved stage");
            return result;
        }
    }

    private static ChunkNbtDocument retryTrial(Path root,int mode)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=Files.createDirectories(root.resolve("dimensions/fixture/deep/region"));
        var missing=new ChunkPos(LAST.x()+1,LAST.z()+1);
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var at=new ChunkPos(LAST.x()+dx,LAST.z()+dz);
            if(mode==0||!at.equals(missing))write(folder,doc(at,!at.equals(LAST)));
        }
        var settings=settings(root);
        var queue=new Queued();var loads=new java.util.concurrent.atomic.AtomicInteger();
        try(var world=SavedWorldStart.open(root)){
            var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var gated=new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
                    if(p.equals(missing))loads.incrementAndGet();
                    return storage.load(p);
                }
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated data,
                        java.util.concurrent.atomic.AtomicBoolean permit){throw new AssertionError("saved pregen regenerated terrain");}
                public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,
                        java.util.concurrent.atomic.AtomicBoolean permit)throws IOException{storage.save(p,before,after,permit);}
            };
            var graph=new ChunkDistanceManager();graph.addTicket(LAST.pack(),new Ticket(Type.PREGEN,33));settle(graph);
            var original=graph.fullDemand(LAST.pack()).orElseThrow();
            try(var chunks=new TicketedStockChunks(graph,gated,p->{throw new AssertionError("unexpected PREGEN generation");},
                    queue,false,TICKS,()->0L,BOUNDS,p->{},e->{})){
                check(chunks.advance(LAST,true),"initial FULL task not launched");queue.runAll();
                chunks.advance(LAST,false);
                if(mode!=0){
                    check(chunks.ready(LAST).isEmpty()&&!savedLit(storage.load(LAST).orElseThrow().document()),"missing halo became READY");
                    // Sixteen ordinary owner polls must not launch an unbounded
                    // missing-halo retry on every call.
                    for(int i=0;i<16;i++){chunks.advance(LAST,true);queue.runAll();}
                    check(loads.get()<=7&&loads.get()>=2,"no bounded retry backoff: "+loads);
                    if(mode==2){
                        for(int i=0;queue.jobs.isEmpty()&&i<128;i++)chunks.advance(LAST,true);
                        check(!queue.jobs.isEmpty(),"no outstanding halo read to cancel");
                        graph.removeTicket(LAST.pack(),Type.PREGEN,33);settle(graph);chunks.reap();
                        graph.addTicket(LAST.pack(),new Ticket(Type.PREGEN,33));settle(graph);
                        check(!original.equals(graph.fullDemand(LAST.pack()).orElseThrow()),"holder generation reused");
                        check(!chunks.advance(LAST,true)&&chunks.ready(LAST).isEmpty(),"successor ran before revoked read returned");
                        // The old worker can see the newly published physical
                        // neighbor but cannot publish a receipt for this holder.
                        write(folder,doc(missing,true));queue.runAll();
                        check(chunks.ready(LAST).isEmpty(),"stale worker marked successor ready");
                    }else write(folder,doc(missing,true));
                }
                for(int i=0;i<256&&chunks.ready(LAST).isEmpty();i++){chunks.advance(LAST,true);queue.runAll();}
                check(chunks.ready(LAST).isPresent(),"reheld/pending PREGEN never became sendable");
                check(savedLit(storage.load(LAST).orElseThrow().document()),"ready before durable light save");
            }
        }
        try(var reopened=SavedWorldStart.open(root)){
            var storage=reopened.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var result=storage.load(LAST).orElseThrow().document();
            check(savedLit(result)&&SavedChunkFeed.decodeStock(result,BOUNDS).block().get(1).get(15,8,8)==15,"cold FULL light invalid");
            return result;
        }
    }

    private static final class Queued extends AbstractExecutorService{
        final ArrayDeque<Runnable> jobs=new ArrayDeque<>();
        void runAll(){while(!jobs.isEmpty())jobs.removeFirst().run();}
        public void execute(Runnable r){jobs.addLast(r);}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }

    private static String retainedRetryTrial(Path root,boolean retained)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=Files.createDirectories(root.resolve("dimensions/fixture/deep/region"));
        var east=new ChunkPos(LAST.x()+1,LAST.z());
        var missing=new ChunkPos(LAST.x()+1,LAST.z()+1);
        var area=new LinkedHashSet<ChunkPos>();
        for(var center:List.of(LAST,east))for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)area.add(new ChunkPos(center.x()+dx,center.z()+dz));
        for(var at:area)if(!retained||!at.equals(missing))write(folder,doc(at,!at.equals(LAST)&&!at.equals(east)));
        var settings=settings(root);var queue=new Queued();var reads=new java.util.concurrent.atomic.AtomicInteger();
        try(var world=SavedWorldStart.open(root)){
            var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var gated=new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
                    reads.incrementAndGet();return storage.load(p);
                }
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated data,
                        java.util.concurrent.atomic.AtomicBoolean permit){throw new AssertionError("ghost regenerated terrain");}
                public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,
                        java.util.concurrent.atomic.AtomicBoolean permit)throws IOException{storage.save(p,before,after,permit);}
            };
            var graph=new ChunkDistanceManager();
            for(var at:List.of(LAST,east))graph.addTicket(at.pack(),new Ticket(Type.PREGEN,33));
            settle(graph);
            try(var chunks=new TicketedStockChunks(graph,gated,p->{throw new AssertionError("unexpected PREGEN generation");},
                    queue,false,TICKS,()->0L,BOUNDS,p->{},e->{})){
                // Normal owner admits LAST plus its unlit auxiliary east.
                check(chunks.advance(LAST,true),"initial owner missing");queue.runAll();chunks.advance(LAST,false);
                chunks.advance(east,true);queue.runAll();chunks.advance(east,false);
                if(retained){
                    check(chunks.ready(LAST).isEmpty()&&chunks.ready(east).isEmpty(),"incomplete halo escaped");
                    var old=graph.fullDemand(LAST.pack()).orElseThrow();
                    var body=chunks.lighting().column(LAST).orElseThrow().world();
                    for(int i=0;queue.jobs.isEmpty()&&i<128;i++)chunks.advance(LAST,true);
                    check(!queue.jobs.isEmpty(),"expected outstanding private halo read");
                    // EAST keeps LAST installed as its needed ghost, while LAST's
                    // direct FULL epoch is revoked. The body isn't the read permit.
                    graph.removeTicket(LAST.pack(),Type.PREGEN,33);settle(graph);chunks.reap();
                    check(graph.fullDemand(LAST.pack()).isEmpty()&&chunks.lighting().column(LAST).orElseThrow().world()==body,"needed auxiliary body retired");
                    graph.addTicket(LAST.pack(),new Ticket(Type.PREGEN,33));settle(graph);
                    check(!old.equals(graph.fullDemand(LAST.pack()).orElseThrow()),"stale epoch reused");
                    check(!chunks.advance(LAST,true)&&chunks.ready(LAST).isEmpty(),"successor advanced before ghost read returned");
                    write(folder,doc(missing,true));
                    int before=reads.get();queue.runAll();
                    check(reads.get()==before,"revoked ghost read touched storage");
                    check(chunks.ready(LAST).isEmpty(),"revoked ghost receipt published");
                    check(chunks.advance(LAST,true),"successor didn't reproduce detached read");
                    queue.runAll();
                }
                for(int i=0;i<256&&(chunks.ready(LAST).isEmpty()||chunks.ready(east).isEmpty());i++){
                    chunks.advance(LAST,true);queue.runAll();chunks.advance(east,true);queue.runAll();
                }
                for(var at:List.of(LAST,east)){
                    check(chunks.ready(at).isPresent()&&savedLit(storage.load(at).orElseThrow().document()),"retained ghost never became durably FULL");
                }
            }
        }
        var digest=java.security.MessageDigest.getInstance("SHA-256");
        try(var reopened=SavedWorldStart.open(root)){
            var storage=reopened.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            for(var at:List.of(LAST,east)){
                var doc=storage.load(at).orElseThrow().document();check(savedLit(doc),"cold ghost unlit");
                digest.update(doc.bytes());
            }
        }
        return java.util.HexFormat.of().formatHex(digest.digest());
    }

    private static void stage(TicketedStockChunks chunks,ChunkDistanceManager graph,TicketedStockChunks.Storage storage,
            ChunkPos p,List<LiveChunkLighting.Admission> arrivals)throws Exception {
        var full=storage.load(p).orElseThrow();
        var loaded=savedLit(full.document())?SavedChunkFeed.decodeStock(full.document(),BOUNDS)
                :SavedChunkFeed.decodeStockForLighting(full.document(),BOUNDS);
        // Deliberately control this pre-existing owned batch seam instead of
        // imposing artificial 65+ arrivals on the normal per-position loader.
        var type=Class.forName("calcite.runtime.TicketedStockChunks$Work");
        var ctor=type.getDeclaredConstructor(ChunkDistanceManager.Demand.class);ctor.setAccessible(true);
        var body=ctor.newInstance(graph.fullDemand(p.pack()).orElse(null));
        for(var field:List.of("full","editable","job")){
            var f=type.getDeclaredField(field);f.setAccessible(true);
            f.set(body,switch(field){
                case "full"->full;case "editable"->loaded;
                default->CompletableFuture.completedFuture(Optional.of(full));
            });
        }
        var map=TicketedStockChunks.class.getDeclaredField("work");map.setAccessible(true);
        @SuppressWarnings("unchecked") var work=(Map<ChunkPos,Object>)map.get(chunks);
        check(work.put(p,body)==null,"duplicate fixture owner");
        arrivals.add(new LiveChunkLighting.Admission(loaded,savedLit(full.document())));
    }

    private static void step(TicketedStockChunks chunks)throws Exception {
        for(var name:List.of("collectLighting","flushLighting")){
            var m=TicketedStockChunks.class.getDeclaredMethod(name);m.setAccessible(true);
            try{m.invoke(chunks);}
            catch(InvocationTargetException e){
                if(e.getCause() instanceof Exception ex)throw ex;
                if(e.getCause() instanceof Error ex)throw ex;
                throw new AssertionError(e.getCause());
            }
        }
    }
    private static CompoundTag settings(Path root)throws IOException{
        try(var stream=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            return (CompoundTag)((CompoundTag)NbtCodec.readNamed(stream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
        }
    }
    private static ChunkNbtDocument doc(ChunkPos p,boolean lit){
        var doc=ChunkNbtDocument.createFull(p,0);
        if(p.equals(LAST)){
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            blocks.set(15,8,8,REG.blockStates().decode(new StringTag("minecraft:glowstone")));
            doc=doc.withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),blocks));
        }
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)(lit?1:0)));fields.put("fixture",new IntTag(2659));
        return doc.withTag(new CompoundTag(fields));
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException {
        var p=doc.position();
        try(var file=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),false)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
    }
    private static boolean savedLit(ChunkNbtDocument doc){return doc.tag().children().get("isLightOn") instanceof ByteTag b&&b.value()!=0;}
    private static void settle(ChunkDistanceManager graph){while(graph.update()){}}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
