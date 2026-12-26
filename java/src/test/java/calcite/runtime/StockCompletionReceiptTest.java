package calcite.runtime;

import calcite.game.ChunkTickets;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class StockCompletionReceiptTest {
    private static final String REALM="minecraft:the_nether";
    private static final ChunkPos A=new ChunkPos(-7,-3),B=new ChunkPos(8,5);
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(0,16,false);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());

    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("stock-completion-replay");
        try{
            Path live=root.resolve("live"),copy=root.resolve("private"),log=root.resolve("work.input");
            Files.createDirectory(live);write(live,A,0);write(live,B,7);
            ReplayWorldSnapshot.capture(live,ReplayWorldSnapshot.beside(log));
            ReplayWorldSnapshot.materialize(ReplayWorldSnapshot.beside(log),copy);
            var recorded=new ArrayList<Cut>();var replayed=new ArrayList<Cut>();
            try(var tape=ReplayInputTape.recordStockViewAudit(log);var owner=new Owner(live,tape)){
                for(int t=1;t<=3;t++){
                    tape.tick(t);
                    if(t>1)owner.work.take().run();
                    recorded.add(owner.advance(2));
                }
                if(owner.work.submitted!=2||recorded.get(0).full().size()!=0
                        ||recorded.get(1).full().size()!=1||recorded.get(2).full().size()!=2)
                    throw new AssertionError("wrong real work schedule");
            }
            var inputs=CalciteInputLog.decode(Files.readAllBytes(log)).records();
            int jobs=0,turns=0,issued=0,admitted=0,observations=0;
            for(var raw:inputs)if(raw.tag()==StockCompletionReceipt.TAG){
                var receipt=StockCompletionReceipt.decode(raw.body());
                switch(receipt.state()){
                    case ISSUED->issued++;
                    case ADMITTED->admitted++;
                    default->observations++;
                }
                if(!StockCompletionReceipt.decode(receipt.encode()).equals(receipt))throw new AssertionError("completion receipt roundtrip");
            }
            if(issued!=2||admitted!=2||observations==0)throw new AssertionError("wrong actual job observation count");
            for(var raw:inputs)if(raw.tag()==StockWorkReceipt.TAG){
                var receipt=StockWorkReceipt.decode(raw.body());
                if(receipt.cut() instanceof StockWorkReceipt.Job)jobs++;
                if(receipt.cut() instanceof StockWorkReceipt.End)turns++;
                if(!StockWorkReceipt.decode(receipt.encode()).equals(receipt))throw new AssertionError("receipt roundtrip");
            }
            if(jobs!=2||turns!=3)throw new AssertionError("wrong recorded work count");
            try(var tape=ReplayInputTape.replay(log);var owner=new Owner(copy,tape)){
                tape.replayTicks((now,in)->{
                    if(now==1){replayed.add(owner.advance(2));return;}
                    if(now==3){replayed.add(owner.advance(2));return;}
                    // The *second* accepted job returns first in replay. It cannot
                    // release capacity or publish a body until the owner observed it done.
                    owner.work.takeLast().run();
                    var job=owner.work.take();Thread lane=Thread.currentThread();
                    var waited=new AtomicBoolean();
                    var delayed=Thread.ofPlatform().start(()->{
                        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
                        while(System.nanoTime()<until&&lane.getState()!=Thread.State.TIMED_WAITING)
                            java.util.concurrent.locks.LockSupport.parkNanos(100_000L);
                        waited.set(lane.getState()==Thread.State.TIMED_WAITING);job.run();
                    });
                    try{replayed.add(owner.advance(2));}
                    finally{try{delayed.join();}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}}
                    if(!waited.get())throw new AssertionError("did not observe the owner await a real worker");
                });
                if(tape.differences()!=0||owner.work.submitted!=2||!recorded.equals(replayed))
                    throw new AssertionError("real completion replay differed");
            }
            completionFailures(root);
            withdrawal(root,live,copy);
            var receipt=new StockCompletionReceipt(REALM,1,StockWorkReceipt.JobKind.FULL,A,1,2,StockCompletionReceipt.State.PENDING);
            var bytes=receipt.encode();for(int i=0;i<bytes.length;i++)bad(Arrays.copyOf(bytes,i));bad(Arrays.copyOf(bytes,bytes.length+1));
            int bytesCompared=recorded.stream().mapToInt(c->(c.aPacket().length()+c.bPacket().length())/2).sum();
            System.out.println("actual completion: 3 equal ordered FULL cuts, 2 workers return in reversed order, one real bounded wait, "+
                    bytesCompared+" identical rebuilt bytes, "+observations+" Future observations, terminal mismatch/nonmonotonicity refused");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void withdrawal(Path root,Path live,Path copy)throws Exception{
        Path log=root.resolve("withdraw.input");String packet;
        try(var tape=ReplayInputTape.recordStockViewAudit(log);var owner=new Withdrawn(live,tape)){
            tape.tick(1);owner.withdraw(false);
            tape.tick(2);owner.work.take().run();packet=owner.replacement();
        }
        try(var tape=ReplayInputTape.replay(log);var owner=new Withdrawn(copy,tape)){
            tape.replayTicks((now,in)->{
                if(now==1)owner.withdraw(true);
                else if(!packet.equals(owner.replacement()))throw new AssertionError("replacement FULL body differs");
            });
            if(tape.differences()!=0)throw new AssertionError("withdrawal replay differed");
        }
        var accepted=new ArrayList<StockCompletionReceipt>();
        for(var r:CalciteInputLog.decode(Files.readAllBytes(log)).records())if(r.tag()==StockCompletionReceipt.TAG){
            var receipt=StockCompletionReceipt.decode(r.body());
            if(receipt.state()==StockCompletionReceipt.State.ADMITTED)accepted.add(receipt);
        }
        if(accepted.size()!=2||accepted.get(0).serial()==accepted.get(1).serial()
                ||accepted.get(0).epoch()==accepted.get(1).epoch())
            throw new AssertionError("replacement lost its distinct job/demand identity");
        System.out.println("withdrawn worker still occupied its recorded slot despite early return; fresh epoch rebuilt "+packet.length()/2+" exact bytes");
    }
    private static final class Withdrawn implements AutoCloseable {
        final Workers work=new Workers();final calcite.game.ChunkDistanceManager graph=new calcite.game.ChunkDistanceManager();
        final TicketedStockChunks chunks;
        Withdrawn(Path path,ReplayInputTape tape){
            chunks=new TicketedStockChunks(graph,storage(path),
                    at->{throw new AssertionError("unexpected generation");},work,false,TICKS,()->0L,DIM,at->{},e->{});
            chunks.bindStockReadyAudit(tape,REALM);chunks.bindStockCompletionAudit();
        }
        void wanted(){graph.addTicket(A.pack(),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33));while(graph.update()){}}
        void withdraw(boolean early)throws IOException{
            wanted();
            if(!chunks.advance(A,true))throw new AssertionError("first job not submitted");
            if(early)work.take().run();
            graph.removeTicket(A.pack(),ChunkTickets.Type.PREGEN,33);while(graph.update()){}chunks.reap();
            wanted();
            if(chunks.advance(A,true)||chunks.ready(A).isPresent()||work.submitted!=1||chunks.inFlight()!=1)
                throw new AssertionError("withdrawing real job no longer occupies its recorded slot");
        }
        String replacement()throws IOException{
            chunks.reapWithdrawals();
            if(!chunks.advance(A,true)||work.submitted!=2)throw new AssertionError("new live demand not admitted");
            work.take().run();chunks.advance(A,false);
            if(chunks.lastReadyOrder()!=1)throw new AssertionError("old body was published");
            return HexFormat.of().formatHex(chunks.ready(A).orElseThrow().encode());
        }
        public void close(){chunks.close();}
    }
    private static void completionFailures(Path root)throws Exception{
        var demand=new calcite.game.ChunkDistanceManager.Demand(7,8);
        Path wrong=root.resolve("wrong.input");
        try(var tape=ReplayInputTape.recordStockViewAudit(wrong)){
            tape.tick(1);
            var audit=new StockCompletionAudit(tape,REALM);
            var issued=audit.issue(StockWorkReceipt.JobKind.FULL,A,demand);
            var f=audit.own(issued,CompletableFuture.failedFuture(new IOException("physical read failed")));
            if(!audit.done(f))throw new AssertionError("failed worker not terminal");
        }
        try(var tape=ReplayInputTape.replay(wrong)){
            try{
                tape.replayTicks((now,in)->{
                    var audit=new StockCompletionAudit(tape,REALM);
                    var issued=audit.issue(StockWorkReceipt.JobKind.FULL,A,demand);
                    audit.done(audit.own(issued,CompletableFuture.completedFuture(null)));
                });throw new AssertionError("substitution of a successful worker for failed worker accepted");
            }catch(UncheckedIOException expected){if(!expected.getCause().getMessage().contains("terminal state"))throw expected;}
        }
        Path backwards=root.resolve("backwards.input");
        var receipt=new StockCompletionReceipt(REALM,1,StockWorkReceipt.JobKind.FULL,A,7,8,StockCompletionReceipt.State.ISSUED);
        try(var tape=ReplayInputTape.recordStockViewAudit(backwards)){
            tape.tick(1);
            for(var state:List.of(StockCompletionReceipt.State.ISSUED,StockCompletionReceipt.State.ADMITTED,
                    StockCompletionReceipt.State.SUCCEEDED,StockCompletionReceipt.State.PENDING))
                tape.stockCompletion(receipt.state(state));
        }
        try(var tape=ReplayInputTape.replay(backwards)){
            try{
                tape.replayTicks((now,in)->{
                    var audit=new StockCompletionAudit(tape,REALM);
                    var f=audit.own(audit.issue(StockWorkReceipt.JobKind.FULL,A,demand),CompletableFuture.completedFuture(null));
                    if(!audit.done(f))throw new AssertionError("successful worker hidden");
                    audit.done(f);
                });throw new AssertionError("nonmonotonic observation accepted");
            }catch(UncheckedIOException expected){if(!expected.getCause().getMessage().contains("nonmonotonic"))throw expected;}
        }
        Path partial=root.resolve("partial.input");
        try(var tape=ReplayInputTape.recordStockViewAudit(partial)){tape.tick(1);tape.stockCompletion(receipt);}
        try(var tape=ReplayInputTape.replay(partial)){
            try{
                tape.replayTicks((now,in)->{
                    var audit=new StockCompletionAudit(tape,REALM);
                    audit.issue(StockWorkReceipt.JobKind.FULL,A,demand);
                    throw new AssertionError("partial admission would permit launch");
                });
                throw new AssertionError("partial admission accepted");
            }catch(UncheckedIOException expected){if(!expected.getCause().getMessage().contains("admission missing"))throw expected;}
        }
        Path untouched=root.resolve("not-materialized");
        try{
            ReplayDriver.run(wrong,untouched,null,(w,t)->{throw new AssertionError("opened unsupported replay");});
            throw new AssertionError("whole replay accepted");
        }catch(IOException expected){if(!expected.getMessage().contains("authoritative chunk readiness"))throw expected;}
        if(Files.exists(untouched))throw new AssertionError("whole replay copied world");
    }
    private static void bad(byte[] bytes)throws Exception{
        try{StockCompletionReceipt.decode(bytes);throw new AssertionError("malformed completion receipt accepted");}
        catch(ProtocolException expected){}
    }
    private record Cut(List<ChunkPos> full,String aPacket,String bPacket){}
    private static void write(Path folder,ChunkPos at,int stoneX)throws Exception{
        var names=VanillaWorldRegistries.v26_4_1().blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,names.size(),names.decode(new StringTag("minecraft:air")));
        palette.set(stoneX,15,7,names.decode(new StringTag("minecraft:netherrack")));
        var doc=ChunkNbtDocument.createFull(at,0).withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,names,palette));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),false)){
            doc.withTag(new CompoundTag(fields)).writeTo(region,AnvilCompression.DEFLATE,17);
        }
    }
    private static TicketedStockChunks.Storage storage(Path path){
        var reader=SavedChunkFeed.vanilla(path,DIM,FreshStockLighting::project);
        return new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
                try(var region=AnvilRegionFile.open(path,at.regionX(),at.regionZ(),false)){
                    var doc=ChunkNbtDocument.readFrom(region,at).orElseThrow();
                    return Optional.of(new FreshStockLighting.Full(reader.fromDocument(doc),EMPTY,doc));
                }
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated generated,AtomicBoolean permit){
                throw new AssertionError("must read genuine saved body");
            }
        };
    }
    private static final class Owner implements AutoCloseable {
        final Workers work=new Workers();final TicketedStockLevel level;final PlayerChunkWorkQueue queue;
        Owner(Path path,ReplayInputTape tape){
            level=new TicketedStockLevel(2,2,storage(path),at->{throw new AssertionError("unexpected generation");},
                    work,false,TICKS,()->0L,DIM);
            level.bindStockReadyAudit(tape,REALM);
            level.bindStockCompletionAudit();
            level.restoreTickets(List.of(new TicketSavedData.Restored(A,new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)),
                    new TicketSavedData.Restored(B,new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33))));
            queue=new PlayerChunkWorkQueue(level);
        }
        Cut advance(int budget)throws IOException{
            var full=queue.advance(budget,(at,cause)->{throw new UncheckedIOException(cause);});
            return new Cut(List.copyOf(full),packet(A),packet(B));
        }
        String packet(ChunkPos at)throws IOException{
            var body=level.full(at);return body.isEmpty()?"":HexFormat.of().formatHex(body.orElseThrow().packet().encode());
        }
        public void close(){level.close();}
    }
    private static final class Workers extends AbstractExecutorService {
        final ArrayDeque<Runnable> jobs=new ArrayDeque<>();int submitted;
        Runnable take(){return jobs.removeFirst();}
        Runnable takeLast(){return jobs.removeLast();}
        public void execute(Runnable r){jobs.addLast(r);submitted++;}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
}
