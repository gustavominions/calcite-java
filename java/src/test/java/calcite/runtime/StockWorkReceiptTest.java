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

public final class StockWorkReceiptTest {
    private static final String REALM="minecraft:the_nether";
    private static final ChunkPos A=new ChunkPos(-7,-3),B=new ChunkPos(8,5);
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(0,16,false);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());

    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("stock-work-replay");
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
            int jobs=0,turns=0;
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
                    // Release the already queued real job only once the offline owner
                    // is actually waiting for that receipt. No production sleeps.
                    var job=owner.work.take();Thread lane=Thread.currentThread();
                    var waited=new AtomicBoolean();
                    var delayed=Thread.ofPlatform().start(()->{
                        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
                        while(System.nanoTime()<until&&lane.getState()!=Thread.State.TIMED_WAITING)java.util.concurrent.locks.LockSupport.parkNanos(100_000L);
                        waited.set(lane.getState()==Thread.State.TIMED_WAITING);job.run();
                    });
                    try{replayed.add(owner.advance(2));}
                    finally{try{delayed.join();}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}}
                    if(!waited.get())throw new AssertionError("did not observe the owner await a real worker");
                });
                if(tape.differences()!=0||owner.work.submitted!=2||!recorded.equals(replayed))
                    throw new AssertionError("real queue replay differed");
            }
            // A mismatch in the begin cut must fail before any job submission.
            try(var tape=ReplayInputTape.replay(log);var owner=new Owner(copy,tape)){
                reject(()->tape.replayTicks((now,in)->owner.advance(1)),"Begin/Begin");
                if(owner.work.submitted!=0)throw new AssertionError("unrecorded budget launched a worker");
            }
            // An incorrect Job receipt cannot authorize even the first executor submission.
            Path forged=root.resolve("wrong.input");
            try(var tape=ReplayInputTape.recordStockViewAudit(forged)){
                tape.tick(1);
                for(var r:inputs){
                    if(r.tag()!=StockWorkReceipt.TAG)continue;
                    var x=StockWorkReceipt.decode(r.body());
                    if(x.cut() instanceof StockWorkReceipt.Job j){
                        tape.stockWork(new StockWorkReceipt(REALM,new StockWorkReceipt.Job(j.kind(),j.position(),j.holder()+1,j.epoch())));
                        break;
                    }
                    tape.stockWork(x);
                }
            }
            try(var tape=ReplayInputTape.replay(forged);var owner=new Owner(copy,tape)){
                reject(()->tape.replayTicks((now,in)->owner.advance(2)),"Job/Job");
                if(owner.work.submitted!=0)throw new AssertionError("wrong receipt launched a worker");
            }
            // Both jobs finish early: despite the FULL gate holding the second publication,
            // the observed available-flight count differs. Do not widen the real queue budget.
            try(var tape=ReplayInputTape.replay(log);var owner=new Owner(copy,tape)){
                reject(()->tape.replayTicks((now,in)->{
                    if(now==2){owner.work.take().run();owner.work.take().run();}
                    owner.advance(2);
                }),"Capacity/Capacity");
                if(owner.work.submitted!=2)throw new AssertionError("capacity mismatch launched more work");
            }
            Path unopened=root.resolve("not-materialized");
            try{
                ReplayDriver.run(forged,unopened,null,(w,t)->{throw new AssertionError("opened unsupported whole replay");});
                throw new AssertionError("work audit whole replay accepted");
            }catch(IOException expected){if(!expected.getMessage().contains("authoritative chunk readiness"))throw expected;}
            if(Files.exists(unopened))throw new AssertionError("unsupported replay copied world");
            var receipt=new StockWorkReceipt(REALM,new StockWorkReceipt.Attempt(StockWorkReceipt.Stage.POLL_FULL,A,1,2));
            var bytes=receipt.encode();
            for(int i=0;i<bytes.length;i++)bad(Arrays.copyOf(bytes,i));
            bad(Arrays.copyOf(bytes,bytes.length+1));
            int bytesCompared=recorded.stream().mapToInt(c->(c.aPacket().length()+c.bPacket().length())/2).sum();
            System.out.println("actual queue: 3 equal ordered FULL cuts, 2 real delayed worker waits, "+bytesCompared+
                    " identical rebuilt packet bytes, wrong begin/job/capacity refused");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    @FunctionalInterface interface Check{void run()throws IOException;}
    private static void reject(Check c,String kind)throws Exception{
        try{c.run();throw new AssertionError("invalid stock work cut accepted");}
        catch(UncheckedIOException expected){if(!expected.getCause().getMessage().contains("different stock work cut")||!expected.getCause().getMessage().contains(kind))throw expected;}
    }
    private static void bad(byte[] bytes)throws Exception{
        try{StockWorkReceipt.decode(bytes);throw new AssertionError("malformed cut accepted");}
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
    private static final class Owner implements AutoCloseable {
        final Workers work=new Workers();final TicketedStockLevel level;final PlayerChunkWorkQueue queue;
        Owner(Path path,ReplayInputTape tape){
            var reader=SavedChunkFeed.vanilla(path,DIM,FreshStockLighting::project);
            level=new TicketedStockLevel(2,2,new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
                    try(var region=AnvilRegionFile.open(path,at.regionX(),at.regionZ(),false)){
                        var doc=ChunkNbtDocument.readFrom(region,at).orElseThrow();
                        return Optional.of(new FreshStockLighting.Full(reader.fromDocument(doc),EMPTY,doc));
                    }
                }
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated generated,AtomicBoolean permit){
                    throw new AssertionError("must read genuine saved body");
                }
            },at->{throw new AssertionError("unexpected generation");},work,false,TICKS,()->0L,DIM);
            level.bindStockReadyAudit(tape,REALM);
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
        public void execute(Runnable r){jobs.addLast(r);submitted++;}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
}
