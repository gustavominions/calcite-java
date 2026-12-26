package calcite.runtime;

import calcite.world.*;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class StockReadyReceiptTest {
    private static final String REALM="minecraft:the_nether";
    private static final ChunkPos A=new ChunkPos(-1,-2),B=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(0,16,false);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());

    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("ready-replay");
        try{
            Path live=root.resolve("live"),copy=root.resolve("private"),log=root.resolve("ready.input");
            Files.createDirectory(live);
            write(live,A,0);write(live,B,7);
            ReplayWorldSnapshot.capture(live,ReplayWorldSnapshot.beside(log));
            ReplayWorldSnapshot.materialize(ReplayWorldSnapshot.beside(log),copy);
            var recorded=new ArrayList<Cut>();var replayed=new ArrayList<Cut>();
            try(var tape=ReplayInputTape.recordStockViewAudit(log);var driver=new Owner(live,tape)){
                for(int t=1;t<=4;t++){tape.tick(t);driver.turn(t,false);recorded.add(driver.cut());}
            }
            var full=new ArrayList<StockReadyReceipt>();
            for(var r:CalciteInputLog.decode(Files.readAllBytes(log)).records())if(r.tag()==StockReadyReceipt.TAG)
                full.add(StockReadyReceipt.decode(r.body()));
            if(full.size()!=3||!full.get(0).position().equals(A)||!full.get(1).position().equals(B)
                    ||!full.get(2).position().equals(A)||full.get(0).epoch()==full.get(2).epoch())
                throw new AssertionError("expected three genuine ready publications with renewed demand, got "+full);
            var refused=root.resolve("not-materialized");
            try{
                ReplayDriver.run(log,refused,null,(w,t)->{throw new AssertionError("opened unsupported whole replay");});
                throw new AssertionError("whole server replay should be refused");
            }catch(IOException expected){if(!expected.getMessage().contains("authoritative chunk readiness"))throw expected;}
            if(Files.exists(refused))throw new AssertionError("unsupported replay copied world");
            try(var tape=ReplayInputTape.replay(log);var driver=new Owner(copy,tape)){
                tape.replayTicks((now,in)->{driver.turn((int)now,true);replayed.add(driver.cut());});
                if(tape.differences()!=0)throw new AssertionError("unexpected tape differences");
            }
            if(!recorded.equals(replayed))throw new AssertionError("owner cuts differ "+recorded+" / "+replayed);
            // The first real chunk is late; no output substitution or publishing another chunk instead.
            try(var tape=ReplayInputTape.replay(log);var driver=new Owner(copy,tape)){
                try{
                    tape.replayTicks((now,in)->{
                        driver.begin();
                        driver.work.takeLast().run();
                        driver.chunks.advance(B,false);
                        if(driver.chunks.ready(B).isPresent())throw new AssertionError("unrecorded early body escaped");
                    });throw new AssertionError("missing publication accepted");
                }catch(ProtocolException expected){
                    if(!expected.getMessage().contains("was not available"))throw expected;
                }
            }
            var encoded=new StockReadyReceipt(REALM,A,1,2,3).encode();
            for(int i=0;i<encoded.length;i++)bad(Arrays.copyOf(encoded,i));
            bad(Arrays.copyOf(encoded,encoded.length+1));
            // A real body must not satisfy another holder, epoch or next ordinal.
            var first=full.getFirst();
            for(var invalid:List.of(new StockReadyReceipt(REALM,A,first.holder()+1,first.epoch(),1),
                    new StockReadyReceipt(REALM,A,first.holder(),first.epoch()+1,1),
                    new StockReadyReceipt(REALM,A,first.holder(),first.epoch(),2))){
                var wrong=root.resolve("wrong.input");
                try(var tape=ReplayInputTape.recordStockViewAudit(wrong)){
                    tape.tick(1);tape.stockReady(invalid);
                }
                try(var tape=ReplayInputTape.replay(wrong);var driver=new Owner(copy,tape)){
                    try{
                        tape.replayTicks((now,in)->driver.turn(1,false));
                        throw new AssertionError("wrong receipt accepted");
                    }catch(ProtocolException expected){
                        if(!expected.getMessage().contains("different stock FULL holder"))throw expected;
                        if(driver.chunks.ready(A).isPresent())throw new AssertionError("wrong holder became visible");
                    }
                }
                Files.delete(wrong);
            }
            System.out.println("3 real Anvil FULL publications, reversed worker completion; 4 identical owner cuts; late/mismatched receipts refused");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void bad(byte[] bytes)throws Exception{
        try{StockReadyReceipt.decode(bytes);throw new AssertionError("malformed FULL receipt accepted");}
        catch(ProtocolException expected){}
    }
    private record Cut(List<ChunkPos> order,long a,long b,String aPacket,String bPacket){}
    private static void write(Path folder,ChunkPos at,int stoneX)throws Exception {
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
        final ChunkDistanceManager graph=new ChunkDistanceManager();
        final Workers work=new Workers();
        final List<ChunkPos> published=new ArrayList<>();
        final TicketedStockChunks chunks;
        Owner(Path folder,ReplayInputTape tape){
            var reader=SavedChunkFeed.vanilla(folder,DIM,FreshStockLighting::project);
            chunks=new TicketedStockChunks(graph,new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
                    try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),false)){
                        var doc=ChunkNbtDocument.readFrom(region,at).orElseThrow();
                        return Optional.of(new FreshStockLighting.Full(reader.fromDocument(doc),EMPTY,doc));
                    }
                }
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated generated,AtomicBoolean permit){
                    throw new AssertionError("must read authoritative physical body");
                }
                public void save(ChunkPos pos,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException {
                    if(!permit.get())throw new IOException("withdrawn save");
                    try(var region=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),false)){
                        if(!Arrays.equals(ChunkNbtDocument.readFrom(region,pos).orElseThrow().bytes(),before.bytes()))throw new IOException("stale write");
                        after.writeTo(region,AnvilCompression.DEFLATE,17);
                    }
                }
            },at->{throw new AssertionError("unexpected generation");},work,false,TICKS,()->0L,DIM,published::add,e->{});
            chunks.bindStockReadyAudit(tape,REALM);
        }
        void wanted(ChunkPos at){graph.addTicket(at.pack(),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33));settle();}
        void settle(){while(graph.update()){}}
        void begin()throws IOException{
            wanted(A);wanted(B);
            if(!chunks.advance(A,true)||!chunks.advance(B,true))throw new AssertionError("work not launched");
        }
        void turn(int t,boolean replay)throws IOException{
            switch(t){
                case 1->{
                    begin();
                    if(replay){
                        work.takeLast().run();chunks.advance(B,false);
                        if(chunks.ready(B).isPresent())throw new AssertionError("early B escaped its recorded tick");
                    }
                    work.takeFirst().run();chunks.advance(A,false);
                    if(chunks.ready(A).isEmpty()||chunks.ready(B).isPresent())throw new AssertionError("wrong first cut");
                }
                case 2->{
                    if(!replay)work.takeFirst().run();
                    chunks.advance(B,false);
                    if(chunks.ready(B).isEmpty())throw new AssertionError("B missing at recorded tick");
                }
                case 3->{
                    graph.removeTicket(A.pack(),ChunkTickets.Type.PREGEN,33);settle();chunks.reap();
                    if(chunks.ready(A).isPresent())throw new AssertionError("withdrawn body escaped");
                }
                case 4->{
                    wanted(A);
                    if(!chunks.advance(A,true))throw new AssertionError("new demand not launched");
                    work.takeFirst().run();chunks.advance(A,false);
                    if(chunks.readyOrder(A)!=3)throw new AssertionError("epoch/ready order not renewed");
                }
                default->throw new AssertionError(t);
            }
        }
        Cut cut()throws IOException{
            return new Cut(List.copyOf(published),chunks.readyOrder(A),chunks.readyOrder(B),packet(A),packet(B));
        }
        String packet(ChunkPos at)throws IOException{
            var body=chunks.ready(at);
            return body.isEmpty()?"":HexFormat.of().formatHex(body.orElseThrow().encode());
        }
        public void close(){chunks.close();}
    }
    private static final class Workers extends AbstractExecutorService {
        private final ArrayDeque<Runnable> jobs=new ArrayDeque<>();
        Runnable takeFirst(){return jobs.removeFirst();}
        Runnable takeLast(){return jobs.removeLast();}
        public void execute(Runnable r){jobs.addLast(r);}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
}
