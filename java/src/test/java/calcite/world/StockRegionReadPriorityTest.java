package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.runtime.TicketedStockChunks.Storage;
import calcite.runtime.TicketedStockChunks.Storage.RegionWrite;
import calcite.runtime.TicketedStockChunks.Storage.SaveRequest;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class StockRegionReadPriorityTest {
    private static final String OVER="minecraft:overworld",DEEP="fixture:deep";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0),C=new ChunkPos(-1,-1),D=new ChunkPos(-2,-1),
            INDEPENDENT=new ChunkPos(0,-1);
    private static final StockRegionInbox.Region FIRST=new StockRegionInbox.Region(OVER,0,0),
            SECOND=new StockRegionInbox.Region(DEEP,-1,-1),OTHER=new StockRegionInbox.Region(OVER,0,-1);
    private static Storage disk(SavedWorldStart owner,Path root,String dimension)throws Exception{
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        return owner.openStockChunkStorage(dimension,(CompoundTag)settings.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
    }
    private static SaveRequest edit(Storage disk,ChunkPos at,long time)throws Exception{
        var before=disk.load(at).orElseThrow().document();var tags=new LinkedHashMap<>(before.tag().children());
        tags.put("LastUpdate",new LongTag(time));tags.put("InhabitedTime",new LongTag(time));
        return new SaveRequest(at,before,before.withTag(new CompoundTag(tags)),new AtomicBoolean(true));
    }
    private static byte[] raw(Path root,String dim,ChunkPos at)throws IOException{
        try(var reg=AnvilRegionFile.openReadOnly(root.resolve("dimensions/"+dim.replace(':','/')+"/region"),at.regionX(),at.regionZ())){
            return reg.read(at).orElseThrow();
        }
    }
    private static RegionWrite held(RegionWrite capture,CountDownLatch entered,CountDownLatch release){
        return new RegionWrite(){
            public void publish()throws IOException{
                entered.countDown();
                try{if(!release.await(10,TimeUnit.SECONDS))throw new IOException("fixture gate timed out");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                capture.publish();
            }
            public void close(){capture.close();}
        };
    }
    private static void waitReads(StockRegionInbox inbox,int count)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(inbox.pendingReads()<count&&System.nanoTime()<until)Thread.sleep(1);
        assert inbox.pendingReads()==count:"read was not queued under actual world lease";
    }
    private static void physical(Path root,Path logs)throws Exception{
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var clients=Executors.newFixedThreadPool(5)){
            var over=disk(owner,root,OVER);var deep=disk(owner,root,DEEP);
            var a=edit(over,A,111);var b=edit(over,B,111);var c=edit(deep,C,222);var d=edit(deep,D,222);
            byte[] unaffected=raw(root,OVER,INDEPENDENT);
            boolean expectedStarts=over.savedStarts(INDEPENDENT).isPresent();
            var first=over.stageOrdinaryRegion(List.of(b,a)).orElseThrow();
            var second=deep.stageOrdinaryRegion(List.of(d,c)).orElseThrow();
            var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
            var secondEntered=new CountDownLatch(1);var secondRelease=new CountDownLatch(1);
            var readEntered=new CountDownLatch(1);var readRelease=new CountDownLatch(1);
            var inbox=owner.stockRegionInbox;
            var pending1=inbox.submit(FIRST,10,held(first,entered,release));
            try{
                assert entered.await(5,TimeUnit.SECONDS);
                var pending2=inbox.submit(SECOND,10,held(second,secondEntered,secondRelease));
                // Same-region asks are intentionally submitted first. They must
                // not overtake the earlier prospective region save.
                var same=clients.submit(()->deep.load(C).orElseThrow().document().bytes());
                waitReads(inbox,1);
                var independent=clients.submit(()->over.load(INDEPENDENT).orElseThrow().document().bytes());
                var starts=clients.submit(()->over.locateStarts(INDEPENDENT));
                var probe=clients.submit(()->over.borderProbe().orElseThrow().inspect(INDEPENDENT));
                var savedStarts=clients.submit(()->over.savedStarts(INDEPENDENT).isPresent());
                waitReads(inbox,5);
                var heldRead=inbox.ask(OTHER,()->{
                    readEntered.countDown();
                    try{if(!readRelease.await(5,TimeUnit.SECONDS))throw new IOException("read diagnostic gate");}
                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                    return over.load(INDEPENDENT).orElseThrow().document().bytes();
                });
                assert heldRead!=null;waitReads(inbox,6);
                // Diagnostics must be available even when the real storage and inbox
                // monitors are held by another thread.
                synchronized(owner){synchronized(inbox){
                    var diagnostic=new CompletableFuture<SavedWorldStart.RegionWaitDetails>();
                    Thread.ofVirtual().start(()->diagnostic.complete(owner.regionWaitDetails()));
                    var details=diagnostic.get(1,TimeUnit.SECONDS);var cut=details.total();
                    assert cut.equals(new SavedWorldStart.RegionWaitCounts(1,6,true,false)):cut;
                    assert cut.total()==8;
                    assert details.dimensions().equals(List.of(
                            new SavedWorldStart.DimensionRegionWait(DEEP,new SavedWorldStart.RegionWaitCounts(1,1,false,false)),
                            new SavedWorldStart.DimensionRegionWait(OVER,new SavedWorldStart.RegionWaitCounts(0,5,true,false)))):details;
                    assert owner.regionReceiptWait().staged()==2;
                }}
                assert Arrays.equals(raw(root,DEEP,C),c.expected().bytes());
                assert !independent.isDone()&&!same.isDone();
                release.countDown();pending1.await();assert readEntered.await(5,TimeUnit.SECONDS);
                var duringRead=owner.regionWaitDetails();
                assert duringRead.total().equals(new SavedWorldStart.RegionWaitCounts(1,1,false,true)):duringRead;
                assert duringRead.dimensions().equals(List.of(
                        new SavedWorldStart.DimensionRegionWait(DEEP,new SavedWorldStart.RegionWaitCounts(1,1,false,false)),
                        new SavedWorldStart.DimensionRegionWait(OVER,new SavedWorldStart.RegionWaitCounts(0,0,false,true)))):duringRead;
                readRelease.countDown();assert Arrays.equals(heldRead.await(),unaffected);
                assert secondEntered.await(5,TimeUnit.SECONDS);
                var duringWrite=owner.regionWaitDetails();
                assert duringWrite.total().equals(new SavedWorldStart.RegionWaitCounts(0,1,true,false)):duringWrite;
                assert duringWrite.dimensions().equals(List.of(
                        new SavedWorldStart.DimensionRegionWait(DEEP,new SavedWorldStart.RegionWaitCounts(0,1,true,false)))):duringWrite;
                assert Arrays.equals(independent.get(1,TimeUnit.SECONDS),unaffected);
                assert starts.get(1,TimeUnit.SECONDS).read().isPresent();
                assert probe.get(1,TimeUnit.SECONDS)==calcite.runtime.TicketedStockChunks.BorderSlot.OCCUPIED;
                assert savedStarts.get(1,TimeUnit.SECONDS)==expectedStarts; // no admission, no writes
                assert !same.isDone()&&Arrays.equals(raw(root,DEEP,C),c.expected().bytes());
                secondRelease.countDown();pending2.await();
                assert Arrays.equals(same.get(5,TimeUnit.SECONDS),c.updated().bytes());
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(1);
                while(owner.regionWaitCounts().total()!=0&&System.nanoTime()<until)Thread.sleep(1);
                assert owner.regionWaitCounts().total()==0;
                assert owner.regionWaitDetails().dimensions().isEmpty();
                assert owner.regionReceiptWait().equals(new SavedWorldStart.RegionReceiptWait(0,0));
                assert Arrays.equals(raw(root,OVER,A),a.updated().bytes())&&Arrays.equals(raw(root,DEEP,D),d.updated().bytes());
                assert Arrays.equals(raw(root,OVER,INDEPENDENT),unaffected);
                var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                assert journal.problem()==null&&journal.torn()==0&&journal.batches().size()==2;
                assert journal.batches().get(0).records().getFirst().key().contains("/minecraft/overworld/");
                assert journal.batches().get(1).records().getFirst().key().contains("/fixture/deep/");
            }finally{release.countDown();readRelease.countDown();secondRelease.countDown();}
        }
    }
    /** Clock-controlled policy checks still use actual saved-world stage
     * receipts and real disk reads, rather than running fake writes. */
    private static void due(Path root,Path logs)throws Exception{
        var now=new AtomicLong();
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var inbox=new StockRegionInbox(now::get)){
            var over=disk(owner,root,OVER);var deep=disk(owner,root,DEEP);
            var a=edit(over,A,333);var b=edit(over,B,333);var c=edit(deep,C,444);var d=edit(deep,D,444);
            var first=over.stageOrdinaryRegion(List.of(b,a)).orElseThrow();
            var second=deep.stageOrdinaryRegion(List.of(d,c)).orElseThrow();
            var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
            var enterSecond=new CountDownLatch(1);var releaseSecond=new CountDownLatch(1);
            var didRead=new AtomicBoolean();
            var w1=inbox.submit(FIRST,10,held(first,entered,release));
            try{
                assert entered.await(5,TimeUnit.SECONDS);
                var w2=inbox.submit(SECOND,10,held(second,enterSecond,releaseSecond));
                var read=inbox.ask(OTHER,()->{didRead.set(true);return over.load(INDEPENDENT).orElseThrow().document().bytes();});
                assert read!=null;
                now.set(StockRegionInbox.WRITE_WAIT_NS);release.countDown();w1.await();
                assert enterSecond.await(5,TimeUnit.SECONDS)&&didRead.get():"read waiting at first region completion missed its due turn";
                assert Arrays.equals(read.await(),raw(root,OVER,INDEPENDENT));
                releaseSecond.countDown();w2.await();
            }finally{release.countDown();releaseSecond.countDown();}
        }
    }
    private static Optional<FreshStockLighting.Full> ticket(Storage disk,ChunkPos at,AtomicBoolean permit,
            TicketedStockChunks.SavedBorder hint)throws IOException{
        var read=disk.readForTicket(at,permit,p->{throw new AssertionError("unexpected terrain generation");},hint);
        assert read instanceof TicketedStockChunks.SavedRead.Loaded:"ordinary ticket was promoted";
        return ((TicketedStockChunks.SavedRead.Loaded)read).body();
    }
    /** The production ticket worker requests readForTicket, not load(at).
     * Two actual saved regions held on the physical queue: a stale border
     * hint must not bypass their durable source; unrelated FULL, absent and
     * withdrawn requests use the same read-priority boundary. */
    private static void ticketReads(Path root,Path logs)throws Exception{
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var clients=Executors.newFixedThreadPool(4)){
            var over=disk(owner,root,OVER);var deep=disk(owner,root,DEEP);
            var a=edit(over,A,610);var b=edit(over,B,610);var c=edit(deep,C,620);var d=edit(deep,D,620);
            var expected=over.load(INDEPENDENT).orElseThrow();
            var absent=new ChunkPos(320,320);
            var staleHint=new TicketedStockChunks.SavedSpawn(c.expected());
            var withdrawn=new AtomicBoolean(true);
            var first=over.stageOrdinaryRegion(List.of(b,a)).orElseThrow();
            var second=deep.stageOrdinaryRegion(List.of(d,c)).orElseThrow();
            var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
            var secondEntered=new CountDownLatch(1);var secondRelease=new CountDownLatch(1);
            var inbox=owner.stockRegionInbox;
            var log=logs.resolve("journal-1.bin");
            int priorBatches=RescueJournalFrames.read(Files.readAllBytes(log)).batches().size();
            var pending1=inbox.submit(FIRST,10,held(first,entered,release));
            try{
                assert entered.await(5,TimeUnit.SECONDS);
                var pending2=inbox.submit(SECOND,10,held(second,secondEntered,secondRelease));
                var same=clients.submit(()->ticket(deep,C,new AtomicBoolean(true),staleHint).orElseThrow());
                waitReads(inbox,1);
                var independent=clients.submit(()->ticket(over,INDEPENDENT,new AtomicBoolean(true),null).orElseThrow());
                waitReads(inbox,2);
                var missing=clients.submit(()->ticket(over,absent,new AtomicBoolean(true),null));
                waitReads(inbox,3);
                var canceled=clients.submit(()->ticket(over,INDEPENDENT,withdrawn,null));
                waitReads(inbox,4);
                withdrawn.set(false);
                assert !same.isDone()&&!independent.isDone()&&!missing.isDone()&&!canceled.isDone();
                release.countDown();pending1.await();
                assert secondEntered.await(5,TimeUnit.SECONDS);
                var loaded=independent.get(1,TimeUnit.SECONDS);
                assert Arrays.equals(loaded.document().bytes(),expected.document().bytes());
                assert Arrays.equals(loaded.packet().encode(),expected.packet().encode())&&loaded.ticks().equals(expected.ticks());
                assert missing.get(1,TimeUnit.SECONDS).isEmpty()&&canceled.get(1,TimeUnit.SECONDS).isEmpty();
                assert !same.isDone()&&Arrays.equals(raw(root,DEEP,C),c.expected().bytes());
                secondRelease.countDown();pending2.await();
                var current=same.get(5,TimeUnit.SECONDS);
                assert Arrays.equals(current.document().bytes(),c.updated().bytes());
                assert Arrays.equals(current.packet().encode(),deep.load(C).orElseThrow().packet().encode());
                assert !Files.exists(root.resolve("dimensions/minecraft/overworld/region").resolve(absent.regionFilename()));
                assert Arrays.equals(raw(root,OVER,INDEPENDENT),expected.document().bytes());
                var journal=RescueJournalFrames.read(Files.readAllBytes(log));
                assert journal.problem()==null&&journal.torn()==0&&journal.batches().size()==priorBatches+2;
                var tail=journal.batches().subList(priorBatches,journal.batches().size())
                        .stream().flatMap(f->f.records().stream()).toList();
                assert tail.size()==4;
                assert tail.get(0).key().endsWith("/c.1.0.chunk")&&tail.get(1).key().endsWith("/c.0.0.chunk")
                        &&tail.get(2).key().endsWith("/c.-2.-1.chunk")&&tail.get(3).key().endsWith("/c.-1.-1.chunk");
            }finally{release.countDown();secondRelease.countDown();}
        }
    }
    private static void sameInputs(List<ChunkNbtDocument> expected,List<ChunkNbtDocument> actual)throws IOException{
        assert expected.size()==actual.size():"neighborhood lost a saved input";
        for(int i=0;i<expected.size();i++){
            assert expected.get(i).position().equals(actual.get(i).position()):"input order changed";
            assert Arrays.equals(expected.get(i).bytes(),actual.get(i).bytes()):"input bytes changed";
        }
    }
    /** A fresh generation worker needs a single ordered cut across four
     * physical regions. The center in region (0,0) also opens region (1,0)
     * and must wait for that earlier write; another center (0,0) whose scan
     * does not reach region (1,0) should pass it. */
    private static void neighborhoodReads(Path root,Path logs)throws Exception{
        var x=new ChunkPos(32,0);var y=new ChunkPos(33,0);var center=new ChunkPos(31,0);
        var region=root.resolve("dimensions/minecraft/overworld/region");
        try(var file=AnvilRegionFile.open(region,1,0,true)){
            for(var at:List.of(x,y)){
                var original=ChunkNbtDocument.createFull(at,-4);
                var tags=new LinkedHashMap<>(original.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                original.withTag(new CompoundTag(tags)).writeTo(file,AnvilCompression.DEFLATE,1811);
            }
        }
        var otherRegion=root.resolve("dimensions/fixture/deep/region");
        byte[] otherRaw;
        try(var file=AnvilRegionFile.open(otherRegion,1,0,true)){
            var original=ChunkNbtDocument.createFull(x,0);
            var tags=new LinkedHashMap<>(original.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
            var body=original.withTag(new CompoundTag(tags));body.writeTo(file,AnvilCompression.DEFLATE,1811);
            otherRaw=body.bytes();
        }
        List<ChunkNbtDocument> durable;
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var clients=Executors.newFixedThreadPool(3)){
            var over=disk(owner,root,OVER);var deep=disk(owner,root,DEEP);
            var c=edit(deep,C,710);var d=edit(deep,D,710);var e=edit(over,x,720);var f=edit(over,y,720);
            var before=over.neighbors(center);var independentBefore=over.neighbors(A);
            var otherBefore=deep.neighbors(center);
            assert otherBefore.stream().anyMatch(b->b.position().equals(x));
            assert before.stream().anyMatch(b->b.position().equals(x))&&before.stream().anyMatch(b->b.position().equals(y));
            assert !independentBefore.isEmpty()&&independentBefore.stream().noneMatch(b->b.position().regionX()==1);
            durable=before.stream().map(b->b.position().equals(x)?e.updated():b.position().equals(y)?f.updated():b).toList();
            var first=deep.stageOrdinaryRegion(List.of(d,c)).orElseThrow();
            var second=over.stageOrdinaryRegion(List.of(f,e)).orElseThrow();
            var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
            var secondEntered=new CountDownLatch(1);var secondRelease=new CountDownLatch(1);
            var inbox=owner.stockRegionInbox;
            var log=logs.resolve("journal-1.bin");
            int priorBatches=RescueJournalFrames.read(Files.readAllBytes(log)).batches().size();
            var pending1=inbox.submit(SECOND,10,held(first,entered,release));
            try{
                assert entered.await(5,TimeUnit.SECONDS);
                var pending2=inbox.submit(new StockRegionInbox.Region(OVER,1,0),10,held(second,secondEntered,secondRelease));
                var overlapping=clients.submit(()->over.neighbors(center));waitReads(inbox,1);
                var disjoint=clients.submit(()->over.neighbors(A));waitReads(inbox,2);
                // The same coordinate in the other dimension is not a
                // conflict with an Overworld write.
                var otherDimension=clients.submit(()->deep.neighbors(center));waitReads(inbox,3);
                assert !overlapping.isDone()&&!disjoint.isDone()&&!otherDimension.isDone();
                release.countDown();pending1.await();
                assert secondEntered.await(5,TimeUnit.SECONDS);
                sameInputs(independentBefore,disjoint.get(1,TimeUnit.SECONDS));
                sameInputs(otherBefore,otherDimension.get(1,TimeUnit.SECONDS));
                assert !overlapping.isDone()&&Arrays.equals(raw(root,OVER,x),e.expected().bytes());
                secondRelease.countDown();pending2.await();
                sameInputs(durable,overlapping.get(5,TimeUnit.SECONDS));
                var journal=RescueJournalFrames.read(Files.readAllBytes(log));
                assert journal.problem()==null&&journal.torn()==0&&journal.batches().size()==priorBatches+2;
                var latest=journal.batches().getLast().records();
                assert latest.size()==2&&latest.getFirst().key().endsWith("/c.33.0.chunk")
                        &&latest.getLast().key().endsWith("/c.32.0.chunk");
                assert Arrays.equals(raw(root,OVER,x),e.updated().bytes())&&Arrays.equals(raw(root,OVER,y),f.updated().bytes());
                assert Arrays.equals(raw(root,DEEP,x),otherRaw);
            }finally{release.countDown();secondRelease.countDown();}
        }
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
            sameInputs(durable,disk(owner,root,OVER).neighbors(center));
        }
    }
    private static void closedAsk(Path root,Path logs)throws Exception{
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var client=Executors.newSingleThreadExecutor()){
            var disk=disk(owner,root,OVER);var a=edit(disk,A,555);var b=edit(disk,B,555);
            var capture=disk.stageOrdinaryRegion(List.of(a,b)).orElseThrow();
            var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
            var inbox=owner.stockRegionInbox;var pending=inbox.submit(FIRST,10,held(capture,entered,release));
            byte[] beforeA=raw(root,OVER,A),beforeB=raw(root,OVER,B);
            try{
                assert entered.await(5,TimeUnit.SECONDS);
                var ask=client.submit(()->disk.load(INDEPENDENT));waitReads(inbox,1);
                owner.close();release.countDown();
                try{pending.await();throw new AssertionError("closed queued stage published");}
                catch(IOException|IllegalStateException expected){}
                try{ask.get(5,TimeUnit.SECONDS);throw new AssertionError("closed queued ask entered old owner");}
                catch(ExecutionException expected){assert expected.getCause() instanceof IllegalStateException;}
                assert Arrays.equals(beforeA,raw(root,OVER,A))&&Arrays.equals(beforeB,raw(root,OVER,B));
            }finally{release.countDown();}
        }
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("stock-region-read-priority");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));var logs=Files.createDirectory(scratch.resolve("logs"));
            SavedWorldStartTest.setUp(root);physical(root,logs);due(root,logs);ticketReads(root,logs);neighborhoodReads(root,logs);closedAsk(root,logs);
            System.out.println("stock region read priority: four actual disjoint reads overtake queued second region; same-region read and actual ticket FULL see only committed image; ticket absent/withdrawn do not publish; four-region neighborhood waits for overlapping durable image, disjoint reads pass; completion-due read precedes next overdue region at exact native one-second boundary; closed lease refuses queued ask");
        }finally{try(var walk=Files.walk(scratch)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
