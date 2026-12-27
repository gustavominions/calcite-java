package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.runtime.TicketedStockChunks.Storage.SaveRequest;
import calcite.runtime.TicketedStockChunks.Storage.RegionWrite;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Several disjoint ordinary region captures belong to the same physical
 * stock dimension and the same ordered journal, not separate test stores. */
public final class SameDimensionRegionQueueTest {
    private static final String DIM="minecraft:overworld",FOLDER="dimensions/minecraft/overworld/region";
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private record Pair(ChunkPos a,ChunkPos b,StockRegionInbox.Region key){}
    @FunctionalInterface private interface Action{void run()throws Exception;}

    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("calcite-same-dimension-queue");
        try{
            Path world=Files.createDirectory(root.resolve("world")),logs=Files.createDirectory(root.resolve("logs"));
            SavedWorldStartTest.setUp(world);
            Path region=world.resolve(FOLDER);
            var pairs=new ArrayList<Pair>();
            for(int r=0;r<9;r++){
                var a=new ChunkPos(r*32+4,4);var b=new ChunkPos(r*32+5,4);
                pairs.add(new Pair(a,b,new StockRegionInbox.Region(DIM,r,0)));
                try(var file=AnvilRegionFile.open(region,r,0,true)){
                    body(a).writeTo(file,AnvilCompression.DEFLATE,10+r);
                    body(b).writeTo(file,AnvilCompression.DEFLATE,10+r);
                }
            }
            var settings=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                    world.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
            Map<ChunkPos,byte[]> durable=new LinkedHashMap<>();
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);
                var clients=Executors.newFixedThreadPool(2)){
                var disk=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                var first=pairs.get(0);var second=pairs.get(1);var third=pairs.get(2);var independent=pairs.get(3);
                var inbox=owner.stockRegionInbox;
                CountDownLatch firstIn=new CountDownLatch(1),firstOut=new CountDownLatch(1),
                        secondIn=new CountDownLatch(1),secondOut=new CountDownLatch(1);
                var edits1=edits(disk,first,111);
                var edits2=edits(disk,second,222);
                var edits3=edits(disk,third,333);
                var inline=edits(disk,independent,444);
                owner.rescueTick(11);
                var pass1=disk.stageOrdinaryRegion(edits1).orElseThrow();
                var write1=inbox.submit(first.key,8,held(pass1,firstIn,firstOut));
                try{
                    require(firstIn.await(5,TimeUnit.SECONDS),"first worker never entered");
                    owner.rescueTick(22);
                    var pass2=disk.stageOrdinaryRegion(edits2).orElseThrow();
                    var write2=inbox.submit(second.key,8,held(pass2,secondIn,secondOut));
                    owner.rescueTick(33);
                    // This is the ordinary production begin path, rather
                    // than another hand-built inbox capture.
                    var write3=disk.beginOrdinaryRegion(edits3).orElseThrow();
                    require(!write3.done()&&!owner.checkpointDrainedRescue(),"queued receipt not held");
                    refused(()->disk.stageOrdinaryRegion(edits2),"same region admitted twice");
                    synchronized(owner){
                        refused(()->disk.saveOrdinaryRegion(inline),
                                "inline save jumped queued same-dimension work");
                    }
                    var untouched=read(region,independent.a);
                    var same=clients.submit(()->disk.load(second.a).orElseThrow().document().bytes());
                    waitReads(inbox,1);
                    var other=clients.submit(()->disk.load(independent.a).orElseThrow().document().bytes());
                    waitReads(inbox,2);
                    require(!same.isDone()&&!other.isDone(),"read escaped held worker");
                    firstOut.countDown();write1.await();
                    require(secondIn.await(5,TimeUnit.SECONDS),"second disjoint write did not follow first");
                    require(Arrays.equals(other.get(1,TimeUnit.SECONDS),untouched),"independent read failed to pass queued region");
                    require(!same.isDone(),"same-region read overtook its write");
                    require(Arrays.equals(read(region,second.a),edits2.getLast().expected().bytes()),"second changed before acceptance");
                    secondOut.countDown();write2.await();
                    require(Arrays.equals(same.get(5,TimeUnit.SECONDS),edits2.getLast().updated().bytes()),"same-region read saw old bytes");
                    // Third completion cannot be pruned until its live owner
                    // collects the definitive receipt.
                    long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                    while(!write3.done()&&System.nanoTime()<until)Thread.sleep(1);
                    require(write3.done()&&!owner.checkpointDrainedRescue(),"uncollected successful receipt lost its barrier");
                    require(write3.await(),"third disjoint region superseded by successful sibling");
                    for(var edit:concat(edits1,edits2,edits3)){
                        durable.put(edit.position(),edit.updated().bytes());
                        require(Arrays.equals(read(region,edit.position()),edit.updated().bytes()),"physical disjoint write lost");
                    }
                    require(Arrays.equals(read(region,independent.a),untouched),"independent sibling changed");
                    // Exact before-images still fail together if a direct
                    // save changes the owner-wide mutation epoch.
                    var pending1=disk.stageOrdinaryRegion(edits(disk,first,555)).orElseThrow();
                    var pending2=disk.stageOrdinaryRegion(edits(disk,second,555)).orElseThrow();
                    owner.rescueTick(44);
                    var direct=edit(disk,independent.a,444);
                    disk.save(direct.position(),direct.expected(),direct.updated(),direct.permit());
                    refused(pending1::publish,"direct save did not supersede first capture");
                    refused(pending2::publish,"direct save did not supersede second capture");
                    durable.put(direct.position(),direct.updated().bytes());

                    // Bounded detached captures share the exact same global
                    // write capacity; refusing the ninth never touches disk.
                    var beforeLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                    var held=new ArrayList<RegionWrite>();
                    try{
                        for(int i=0;i<StockRegionInbox.WRITE_CAPACITY;i++)
                            held.add(disk.stageOrdinaryRegion(edits(disk,pairs.get(i),777)).orElseThrow());
                        refused(()->disk.stageOrdinaryRegion(edits(disk,pairs.get(8),777)),"ninth capture exceeded bound");
                    }finally{for(var pass:held)pass.close();}
                    require(Arrays.equals(beforeLog,Files.readAllBytes(logs.resolve("journal-1.bin"))),"refused capture wrote journal");
                    var journal=RescueJournalFrames.read(beforeLog);
                    require(journal.problem()==null&&journal.torn()==0&&journal.batches().size()==4,"incorrect durable batch count");
                    int i=0;
                    for(var group:List.of(edits1,edits2,edits3,List.of(direct))){
                        var batch=journal.batches().get(i);
                        require(batch.tick()==11L*(++i)&&batch.records().size()==group.size(),"queue order changed");
                        for(int j=0;j<group.size();j++){
                            var row=batch.records().get(j);
                            var edit=group.get(j);
                            require(row.key().equals(key(edit.position()))&&Arrays.equals(AnvilCompression.DEFLATE.decompress(
                                    Arrays.copyOfRange(row.payload(),5,row.payload().length)),edit.updated().bytes()),"journal row order/body changed");
                        }
                    }
                }finally{firstOut.countDown();secondOut.countDown();}
            }
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var disk=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                for(var row:durable.entrySet())
                    require(Arrays.equals(disk.load(row.getKey()).orElseThrow().document().bytes(),row.getValue()),"cold disjoint pass changed");
            }
            System.out.println("SameDimensionRegionQueueTest: 3 disjoint FIFO region passes, read priority/same-region fence, exact 7 cold records, direct invalidation and 8-capture bound");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static List<SaveRequest> edits(Storage disk,Pair pair,long tick)throws Exception{
        return List.of(edit(disk,pair.b,tick),edit(disk,pair.a,tick));
    }
    @SafeVarargs private static List<SaveRequest> concat(List<SaveRequest>... groups){
        var result=new ArrayList<SaveRequest>();for(var group:groups)result.addAll(group);return result;
    }
    private static SaveRequest edit(Storage disk,ChunkPos at,long time)throws Exception{
        var doc=disk.load(at).orElseThrow().document();
        var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("LastUpdate",new LongTag(time));tags.put("InhabitedTime",new LongTag(time));
        return new SaveRequest(at,doc,doc.withTag(new CompoundTag(tags)),new AtomicBoolean(true));
    }
    private static ChunkNbtDocument body(ChunkPos at){
        var source=ChunkNbtDocument.createFull(at,-4);
        var tags=new LinkedHashMap<>(source.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));tags.put("fixture",new IntTag(1811));
        return source.withTag(new CompoundTag(tags));
    }
    private static RegionWrite held(RegionWrite capture,CountDownLatch entered,CountDownLatch release){
        return new RegionWrite(){
            public void publish()throws IOException{
                entered.countDown();
                try{if(!release.await(10,TimeUnit.SECONDS))throw new IOException("fixture timed out");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                capture.publish();
            }
            public void close(){capture.close();}
        };
    }
    private static void waitReads(StockRegionInbox inbox,int count)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(inbox.pendingReads()<count&&System.nanoTime()<until)Thread.sleep(1);
        require(inbox.pendingReads()==count,"read not queued");
    }
    private static byte[] read(Path region,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static String key(ChunkPos at){return FOLDER+"/c."+at.x()+"."+at.z()+".chunk";}
    private static void refused(Action operation,String message)throws Exception{
        try{operation.run();throw new AssertionError(message);}catch(IOException expected){}
    }
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
