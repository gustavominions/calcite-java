package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.runtime.TicketedStockChunks.Storage.RegionWrite;
import calcite.runtime.TicketedStockChunks.Storage.SaveRequest;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Exercise the actual stage receipt and the same bounded inbox used by
 * stock checkpoints. Held asks model a worker occupied by a slow region. */
public final class StockRegionInboxTest {
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0);
    private static final ChunkPos C=new ChunkPos(-1,-1),D=new ChunkPos(-2,-1);
    private static final String OVER="minecraft:overworld",DEEP="fixture:deep";
    private static Storage disk(SavedWorldStart owner,Path root,String dimension)throws IOException{
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        return owner.openStockChunkStorage(dimension,(CompoundTag)settings.children().get("data"),
                SavedChunkTicks.stockOwner(),FreshStockLighting::project);
    }
    private static SaveRequest edit(Storage disk,ChunkPos at,long tick)throws Exception{
        var before=disk.load(at).orElseThrow().document();var fields=new LinkedHashMap<>(before.tag().children());
        fields.put("LastUpdate",new LongTag(tick));fields.put("InhabitedTime",new LongTag(tick+1000));
        return new SaveRequest(at,before,before.withTag(new CompoundTag(fields)),new AtomicBoolean(true));
    }
    private static byte[] read(Path root,String dimension,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(root.resolve("dimensions/"+dimension.replace(':','/')+"/region"),at.regionX(),at.regionZ())){
            return f.read(at).orElseThrow();
        }
    }
    private static void matches(Path root,String dimension,boolean saved,SaveRequest... cuts)throws IOException{
        for(var cut:cuts)assert Arrays.equals(read(root,dimension,cut.position()),(saved?cut.updated():cut.expected()).bytes());
    }
    private static RegionWrite hold(RegionWrite actual,CountDownLatch entered,CountDownLatch released,List<String> order,String label){
        return new RegionWrite(){
            @Override public void publish()throws IOException{
                assert Thread.currentThread().getName().equals("calcite-stock-region-write");
                order.add(label);entered.countDown();
                try{if(!released.await(10,TimeUnit.SECONDS))throw new IOException("fixture release expired");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                actual.publish();
            }
            @Override public void close(){actual.close();}
        };
    }
    private static void refused(StockRegionInbox.Pending pending)throws Exception{
        try{pending.await();throw new AssertionError("invalid region accepted");}
        catch(IOException|IllegalStateException expected){}
    }
    private static void run(Path root,Path logs)throws Exception{
        var order=Collections.synchronizedList(new ArrayList<String>());
        var aHolder=new AtomicReference<Throwable>();var awaited=new CountDownLatch(1);var released=new CountDownLatch(1);
        SaveRequest finalA,finalB,finalC,finalD;
        byte[] oldOver=Files.readAllBytes(root.resolve("dimensions/minecraft/overworld/region").resolve(A.regionFilename()));
        byte[] oldDeep=Files.readAllBytes(root.resolve("dimensions/fixture/deep/region").resolve(C.regionFilename()));
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);var inbox=new StockRegionInbox()){
            var over=disk(owner,root,OVER);var deep=disk(owner,root,DEEP);
            var a=edit(over,A,111);var b=edit(over,B,111);var c=edit(deep,C,222);var d=edit(deep,D,222);
            owner.rescueTick(91);
            var list=new ArrayList<>(List.of(b,a));
            var region1=over.stageOrdinaryRegion(list).orElseThrow();list.clear();
            var entered=new CountDownLatch(1);
            var first=inbox.submit(new StockRegionInbox.Region(OVER,A.regionX(),A.regionZ()),0,hold(region1,entered,released,order,"overworld"));
            assert entered.await(5,TimeUnit.SECONDS);
            var region2=deep.stageOrdinaryRegion(List.of(d,c)).orElseThrow();
            var second=inbox.submit(new StockRegionInbox.Region(DEEP,C.regionX(),C.regionZ()),0,hold(region2,new CountDownLatch(0),new CountDownLatch(0),order,"deep"));
            var log=logs.resolve("journal-1.bin");var initialLog=Files.readAllBytes(log);
            assert order.equals(List.of("overworld"));
            matches(root,OVER,false,a,b);matches(root,DEEP,false,c,d);
            var waiting=Thread.ofPlatform().start(()->{
                try{Thread.currentThread().interrupt();awaited.countDown();first.await();
                    assert Thread.currentThread().isInterrupted():"interruption not restored after commit";
                }catch(Throwable problem){aHolder.set(problem);}
            });
            assert awaited.await(5,TimeUnit.SECONDS);
            assert waiting.isAlive();
            c.permit().set(false); // Withdraw only the second queued pass.
            released.countDown();waiting.join(10_000);assert !waiting.isAlive()&&aHolder.get()==null:aHolder.get();
            refused(second);
            assert order.equals(List.of("overworld","deep"));
            matches(root,OVER,true,a,b);matches(root,DEEP,false,c,d);
            var parsed=RescueJournalFrames.read(Files.readAllBytes(log));
            assert parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==1;
            assert Files.readAllBytes(log).length>initialLog.length;
            var rows=parsed.batches().getFirst().records();assert rows.size()==2;
            assert rows.getFirst().key().endsWith("/c.1.0.chunk")&&rows.getLast().key().endsWith("/c.0.0.chunk");
            c.permit().set(true);
            finalC=c;finalD=d;
            var ready=deep.beginOrdinaryRegion(List.of(d,c)).orElseThrow(); // ordinary actual owner's own worker path
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(!ready.done()&&System.nanoTime()<until)Thread.sleep(1);
            assert ready.done()&&!owner.checkpointDrainedRescue(); // uncollected physical receipt holds the base barrier
            assert owner.regionReceiptWait().equals(new SavedWorldStart.RegionReceiptWait(0,1));
            assert ready.await();
            assert owner.regionReceiptWait().equals(new SavedWorldStart.RegionReceiptWait(0,0));
            matches(root,DEEP,true,c,d);
            finalA=edit(over,A,333);finalB=edit(over,B,333);
            synchronized(owner){ // Nested calls must not wait for a worker needing this monitor.
                assert over.saveOrdinaryRegion(List.of(finalB,finalA));
            }
            matches(root,OVER,true,finalA,finalB);
            // A queued capture can be retired while waiting without opening
            // an old file lease or modifying the rescue journal after close.
            var cut=over.stageOrdinaryRegion(List.of(edit(over,A,444),edit(over,B,444))).orElseThrow();
            var nextEntered=new CountDownLatch(1);var nextRelease=new CountDownLatch(1);
            var late=inbox.submit(new StockRegionInbox.Region(OVER,A.regionX(),A.regionZ()),0,hold(cut,nextEntered,nextRelease,order,"closing"));
            assert nextEntered.await(5,TimeUnit.SECONDS);
            owner.close();nextRelease.countDown();refused(late);
            matches(root,OVER,true,finalA,finalB);matches(root,DEEP,true,finalC,finalD);
        }finally{released.countDown();}
        // Replaying exact accepted frames restores both separate region
        // headers, excluding the withdrawn and closed receipts.
        Files.write(root.resolve("dimensions/minecraft/overworld/region").resolve(A.regionFilename()),oldOver);
        Files.write(root.resolve("dimensions/fixture/deep/region").resolve(C.regionFilename()),oldDeep);
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
            matches(root,OVER,true,finalA,finalB);matches(root,DEEP,true,finalC,finalD);
        }
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-region-inbox");
        try{
            var world=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(world);run(world,logs);
            System.out.println("stock region inbox: two real dimension regions in FIFO, interruption drains accepted result, withdrawn/closed receipts excluded, physical cold replay");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
