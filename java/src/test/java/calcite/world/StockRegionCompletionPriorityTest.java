package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.runtime.TicketedStockChunks.Storage.RegionWrite;
import calcite.runtime.TicketedStockChunks.Storage.SaveRequest;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** D2679 exact completion-time due-ask cut, with actual staged MCA forces. */
public final class StockRegionCompletionPriorityTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos OTHER=new ChunkPos(0,-1);
    private static void check(boolean yes,String reason){if(!yes)throw new AssertionError(reason);}
    private static byte[] raw(Path root,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),at.regionX(),at.regionZ())){return f.read(at).orElseThrow();}
    }
    private static void fixture(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);
        var dir=root.resolve("dimensions/minecraft/overworld/region");
        for(int r=1;r<=4;r++)try(var f=AnvilRegionFile.open(dir,r,0,true)){
            for(int x:new int[]{r*32,r*32+1}){
                var doc=ChunkNbtDocument.createFull(new ChunkPos(x,0),-4);
                var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
                doc.withTag(new CompoundTag(fields)).writeTo(f,AnvilCompression.DEFLATE,1);
            }
        }
    }
    private static Storage storage(SavedWorldStart owner,Path world)throws IOException{
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        return owner.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
    }
    private static SaveRequest edit(Storage disk,ChunkPos at,long time)throws IOException{
        var before=disk.load(at).orElseThrow().document();var tags=new LinkedHashMap<>(before.tag().children());
        tags.put("LastUpdate",new LongTag(time));tags.put("InhabitedTime",new LongTag(time));
        return new SaveRequest(at,before,before.withTag(new CompoundTag(tags)),new AtomicBoolean(true));
    }
    private static void wait(CountDownLatch gate,String why)throws IOException{
        try{if(!gate.await(8,TimeUnit.SECONDS))throw new IOException(why);}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
    }
    private static void phases(Path root,Path logs,boolean pressure)throws Exception{
        var now=new AtomicLong();var order=Collections.synchronizedList(new ArrayList<String>());
        var force1=new CountDownLatch(1);var letForce1=new CountDownLatch(1);
        var force2=new CountDownLatch(1);var letForce2=new CountDownLatch(1);
        var read1=new CountDownLatch(1);var letRead1=new CountDownLatch(1);
        var forceNumber=new AtomicInteger();
        var allRows=new ArrayList<List<SaveRequest>>();
        int total=pressure?5:4;
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var inbox=new StockRegionInbox(now::get)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"actual held-file force policy");
            owner.observeOrdinaryRegionFence((phase,file)->{
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN){
                    int n=forceNumber.incrementAndGet();order.add("w"+n+"-body");
                    check(file.late(),"not actual written but unfenced descriptor");
                    if(n==1){force1.countDown();wait(letForce1,"first actual physical force gate");}
                    if(n==2){force2.countDown();wait(letForce2,"second actual physical force gate");}
                }else if(phase==SavedWorldStart.OrdinaryRegionFencePhase.SYNCED){
                    order.add("w"+forceNumber.get()+"-sync");check(!file.late(),"same descriptor did not force");
                }
            });
            var disk=storage(owner,root);byte[] unaffected=raw(root,OTHER);
            var stages=new ArrayList<RegionWrite>();
            for(int r=0;r<total;r++){
                var rows=List.of(edit(disk,new ChunkPos(r*32,0),111+r),edit(disk,new ChunkPos(r*32+1,0),111+r));
                allRows.add(rows);stages.add(disk.stageOrdinaryRegion(rows).orElseThrow());
            }
            long bytes=pressure?16L<<20:10;var pending=new ArrayList<StockRegionInbox.Pending>();
            try{
                pending.add(inbox.submit(new StockRegionInbox.Region(DIM,0,0),bytes,stages.getFirst()));
                wait(force1,"actual first force not entered");
                // All subsequently queued writes reach the exact one-second
                // overdue boundary while the first real physical force is held.
                int initial=pressure?total:3;
                for(int i=1;i<initial;i++)pending.add(inbox.submit(new StockRegionInbox.Region(DIM,i,0),bytes,stages.get(i)));
                var due1=inbox.ask(new StockRegionInbox.Region(DIM,0,-1),()->{
                    order.add("r1");read1.countDown();wait(letRead1,"due read gate");
                    return disk.load(OTHER).orElseThrow().document().bytes();
                });
                var due2=inbox.ask(new StockRegionInbox.Region(DIM,0,0),()->{
                    order.add("r2");return disk.load(new ChunkPos(0,0)).orElseThrow().document().bytes();
                });
                check(due1!=null&&due2!=null&&inbox.pendingReads()==2,"reads did not arrive during actual first force");
                now.set(StockRegionInbox.WRITE_WAIT_NS);letForce1.countDown();pending.getFirst().await();
                if(pressure){
                    // Modeled exact 64MiB of ready encoded ownership (four
                    // real physical region stages, accounting not payload
                    // size): write priority must still override due reads.
                    wait(force2,"64MiB pressure did not choose next overdue region");check(read1.getCount()==1,"due read bypassed exact 64MiB priority");
                    letForce2.countDown();pending.get(1).await();
                }
                wait(read1,"read arriving during first force missed completion due cut");
                check(pressure?forceNumber.get()==2:forceNumber.get()==1,"next region crossed earlier due read");
                // This new read arrives AFTER the completion snapshot. A
                // late encoded write submission likewise cannot consume an
                // earlier read's due turn or change oldest order.
                var later=inbox.ask(new StockRegionInbox.Region(DIM,0,-1),()->{order.add("r3");return disk.load(OTHER).orElseThrow().document().bytes();});
                check(later!=null,"newer read not queued");
                if(!pressure)pending.add(inbox.submit(new StockRegionInbox.Region(DIM,3,0),bytes,stages.get(3)));
                letRead1.countDown();
                check(Arrays.equals(due1.await(),unaffected)&&Arrays.equals(due2.await(),allRows.getFirst().getFirst().updated().bytes()),"due physical source differs");
                if(!pressure){
                    wait(force2,"late read starved next overdue region");
                    check(!order.contains("r3"),"newer read consumed earlier completion cut");
                    letForce2.countDown();pending.get(1).await();
                }
                check(Arrays.equals(later.await(),unaffected),"later physical read differs");
                for(var w:pending)w.await();
                for(var rows:allRows)for(var row:rows)check(Arrays.equals(raw(root,row.position()),row.updated().bytes()),"physical final slot differs");
                check(Arrays.equals(raw(root,OTHER),unaffected),"unselected physical read mutated source");
                var expected=new ArrayList<String>();
                expected.addAll(List.of("w1-body","w1-sync"));
                if(pressure)expected.addAll(List.of("w2-body","w2-sync","r1","r2","w3-body","w3-sync","r3"));
                else expected.addAll(List.of("r1","r2","w2-body","w2-sync","r3","w3-body","w3-sync"));
                for(int i=4;i<=total;i++)expected.addAll(List.of("w"+i+"-body","w"+i+"-sync"));
                check(order.equals(expected),"actual exact physical completion/read order "+order+" != "+expected);
                var frames=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                check(frames.problem()==null&&frames.torn()==0&&frames.batches().size()==total,"exact ordered real durable region batches");
                for(int i=0;i<total;i++)check(frames.batches().get(i).records().getFirst().key().endsWith("/c."+(i*32)+".0.chunk"),"native region write order changed");
            }finally{letForce1.countDown();letForce2.countDown();letRead1.countDown();for(var stage:stages)stage.close();}
        }
        try(var cold=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
            for(var rows:allRows)for(var row:rows)check(Arrays.equals(raw(root,row.position()),row.updated().bytes()),"exact cold physical region");
        }
        System.out.println((pressure?"exact 64MiB modeled ready-byte override":"completion-time due reads, later read and late ready encoding cannot starve oldest write")+": "+order+"; "+(total*2)+" actual physical/cold FULLs");
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-region-completion-priority");
        try{
            for(boolean pressure:new boolean[]{false,true}){
                var base=Files.createDirectory(tmp.resolve(pressure?"pressure":"ordinary"));var world=Files.createDirectory(base.resolve("world"));var logs=Files.createDirectory(base.resolve("logs"));
                fixture(world);phases(world,logs,pressure);
            }
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
