package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.runtime.TicketedStockChunks.Storage.SaveRequest;
import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.world.PeriodicQueueRegionGateTest.*;

/** Exact typed ordinary queue journal, refusal/failure and cold recovery
 * at the real existing physical region owner. */
public final class StockJournaledQueueRegionGateTest {
    private static final String FOLDER="dimensions/minecraft/overworld/region",LOG="journal-1.bin";
    private static final List<ChunkPos> ORDER=List.of(B,A);
    private record Fixture(Path world,Path logs,Path folder,byte[] original){}
    private static Fixture prepare(Path root)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("logs"));
        SavedWorldStartTest.setUp(world);
        var folder=world.resolve(FOLDER);put(folder,row(A));put(folder,row(B));
        return existing(world,logs);
    }
    private static Fixture existing(Path world,Path logs)throws IOException{
        var folder=world.resolve(FOLDER);
        return new Fixture(world,logs,folder,Files.readAllBytes(folder.resolve(A.regionFilename())));
    }
    private static Storage storage(SavedWorldStart owner,Fixture f)throws IOException{
        owner.enableTicketedBootstrap();
        var doc=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(f.world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        return owner.openStockChunkStorage(DIM,(CompoundTag)doc.children().get("data"),CODEC,FreshStockLighting::project);
    }
    private static ChunkNbtDocument next(ChunkNbtDocument doc){
        var at=doc.position();var tags=new LinkedHashMap<>(doc.tag().children());
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        tags.putAll(CODEC.pack(20,new SavedChunkTicks.Queues(List.of(new Saved(stone,new BlockPos(at.x()*16+2,64,at.z()*16+1),99,-1)),
                List.of(new Saved(1,new BlockPos(at.x()*16+1,64,at.z()*16+1),100,0)))).children());
        return doc.withTag(new CompoundTag(tags));
    }
    private static List<SaveRequest> requests(Storage store)throws IOException{
        var out=new ArrayList<SaveRequest>();for(var at:ORDER){
            var before=store.load(at).orElseThrow().document();out.add(new SaveRequest(at,before,next(before),new AtomicBoolean(true)));
        }
        return out;
    }
    private static byte[] framed(byte[] nbt)throws IOException{
        var packed=AnvilCompression.DEFLATE.compress(nbt);
        return ByteBuffer.allocate(packed.length+5).putInt(packed.length+1).put((byte)2).put(packed).array();
    }
    private static List<byte[]> journal(Fixture f,List<SaveRequest> rows)throws IOException{
        var read=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve(LOG)));
        check(read.problem()==null&&read.torn()==0&&read.batches().size()==1,"complete exact native queue journal");
        var batch=read.batches().getFirst();check(batch.tick()==20&&batch.records().size()==rows.size(),"actual ordered queue frame");
        var exact=new ArrayList<byte[]>();
        for(int i=0;i<rows.size();i++){
            var row=rows.get(i);var record=batch.records().get(i);byte[] payload=framed(row.updated().bytes());
            check(record.tick()==20&&record.key().equals(FOLDER+"/c."+row.position().x()+"."+row.position().z()+".chunk")
                    &&Arrays.equals(record.payload(),payload),"exact saved queue spatial body");
            exact.add(payload);
        }
        return exact;
    }
    private static boolean journaled(Fixture f)throws IOException{
        Path log=f.logs.resolve(LOG);
        return Files.exists(log)&&!RescueJournalFrames.read(Files.readAllBytes(log)).batches().isEmpty();
    }
    private static void verify(Fixture f,List<byte[]> exact)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(f.folder,A.regionX(),A.regionZ())){
            for(int i=0;i<ORDER.size();i++)check(Arrays.equals(file.readJournalRecord(ORDER.get(i)).orElseThrow(),exact.get(i)),"physical exact queue frame");
        }
    }
    private static List<byte[]> source(Fixture f)throws IOException{
        var frames=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve(LOG)));
        check(frames.problem()==null&&frames.torn()==0&&frames.batches().size()==1,"complete retained source");
        return frames.batches().getFirst().records().stream().map(RescueJournalFrames.Record::payload).toList();
    }
    private static void cold(Fixture f,List<byte[]> expected)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var disk=storage(owner,f);
            for(var at:ORDER){var q=CODEC.read(at,disk.load(at).orElseThrow().document().tag());
                check(q.blocks().size()==1&&q.fluids().size()==1&&q.blocks().getFirst().delay()==99&&q.fluids().getFirst().delay()==100,"cold actual queue source");
            }
        }
        verify(f,expected);
    }
    private static void controls(Fixture f)throws Exception{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var disk=storage(owner,f);check(!disk.groupsPeriodicQueueRegion(),"default rescue offered new group");
        }
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"selected canonical queue policy");var disk=storage(owner,f);
            owner.rescueTick(20);var rows=requests(disk);var last=rows.getLast();var fields=new LinkedHashMap<>(last.updated().tag().children());
            var ticks=(ListTag)fields.get("fluid_ticks");var extra=new LinkedHashMap<>(((CompoundTag)ticks.elements().getFirst()).children());
            extra.put("fixture:unknown",new IntTag(172));fields.put("fluid_ticks",new ListTag(10,List.of(new CompoundTag(extra))));
            check(!disk.savePeriodicQueueRegion(List.of(rows.getFirst(),new SaveRequest(last.position(),last.expected(),
                    last.updated().withTag(new CompoundTag(fields)),last.permit()))),"unknown queue field selected");
            fields.put("fluid_ticks",ticks);fields.put("fixture:other",new IntTag(9));
            check(!disk.savePeriodicQueueRegion(List.of(rows.getFirst(),new SaveRequest(last.position(),last.expected(),
                    last.updated().withTag(new CompoundTag(fields)),last.permit()))),"unrelated root selected");
            check(disk.beginPeriodicQueueRegion(rows).isEmpty(),"journaled lane exposed asynchronous queue staging");
            check(!disk.saveOrdinaryRegion(rows),"nonperiodic route broadened");
            check(!journaled(f)&&Arrays.equals(f.original,Files.readAllBytes(f.folder.resolve(A.regionFilename()))),"refused queue changed durable source");
            check(disk.savePeriodicQueueRegion(rows),"actual valid canonical queue group refused");
            var exact=journal(f,rows);verify(f,exact);
            check(owner.regionReceiptWait().staged()==0&&owner.regionReceiptWait().uncollectedResults()==0,"queue receipt not settled");
            check(owner.checkpointDrainedRescue()&&!Files.exists(f.logs.resolve(LOG)),"healthy exact queue checkpoint not retired");
        }
    }
    /** The actual synchronous entry point stages the region on the holder,
     * then waits on its worker. Advance the real owner while a disjoint
     * prior inbox job holds that worker and verify the three clocks/cut. */
    private static void staged(Fixture f,boolean withdraw)throws Exception{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
            var pool=java.util.concurrent.Executors.newSingleThreadExecutor()){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"actual queue policy");
            var disk=storage(owner,f);var rows=requests(disk);owner.rescueTick(20);
            var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
            var prior=owner.stockRegionInbox.submit(new StockRegionInbox.Region(DIM,123,123),0,new Storage.RegionWrite(){
                public void publish()throws IOException{
                    entered.countDown();
                    try{if(!release.await(15,TimeUnit.SECONDS))throw new IOException("fixture timed out");}
                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                }
                public void close(){}
            });
            check(entered.await(5,TimeUnit.SECONDS),"prior worker job");
            var write=pool.submit(()->disk.savePeriodicQueueRegion(rows));
            try{
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while(owner.regionWaitCounts().queuedWrites()==0&&System.nanoTime()<until)Thread.sleep(1);
                check(owner.regionWaitCounts().queuedWrites()==1&&!write.isDone()&&!journaled(f),"source not held independently of journal");
                owner.rescueTick(41);
                if(withdraw)rows.getLast().permit().set(false);
            }finally{release.countDown();}
            prior.await();
            if(withdraw){
                try{write.get(5,TimeUnit.SECONDS);throw new AssertionError("withdrawn cut accepted");}
                catch(java.util.concurrent.ExecutionException e){check(e.getCause() instanceof IOException,"wrong withdrawal failure");}
                check(!journaled(f)&&Arrays.equals(f.original,Files.readAllBytes(f.folder.resolve(A.regionFilename()))),"withdrawn cut published");
            }else{
                check(write.get(5,TimeUnit.SECONDS),"staged queue failed after tick changed");
                var exact=journal(f,rows);verify(f,exact);
                check(owner.checkpointDrainedRescue(),"accepted queue retained debt");
            }
        }
    }
    private static void cut(Fixture f,String cut)throws Exception{
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        try{
            check(owner.coalesceJournaledOrdinaryRegionSync(),"actual queue failure policy");
            var intents=new ArrayList<SaveRequest>();
            owner.observeOrdinaryRegionFence((phase,file)->{
                var exact=journal(f,intents);
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED){
                    check(!file.late()&&Arrays.equals(f.original,Files.readAllBytes(f.folder.resolve(A.regionFilename()))),"queue journal after body");
                    if(cut.equals("journaled"))Runtime.getRuntime().halt(90);
                }
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN){
                    check(file.late(),"actual queue file not late");
                    for(int i=0;i<ORDER.size();i++)check(Arrays.equals(exact.get(i),file.readJournalRecord(ORDER.get(i)).orElseThrow()),"queue body before force");
                    if(cut.equals("written"))Runtime.getRuntime().halt(90);
                    try{var fd=AnvilRegionFile.class.getDeclaredField("file");fd.setAccessible(true);((FileChannel)fd.get(file)).close();}
                    catch(ReflectiveOperationException e){throw new AssertionError(e);}
                }
            });
            var disk=storage(owner,f);owner.rescueTick(20);intents.addAll(requests(disk));
            try{disk.savePeriodicQueueRegion(intents);throw new AssertionError("failed queue physical force accepted");}
            catch(SavedWorldStart.SaveWriteUncertain expected){}
            try{owner.checkpointDrainedRescue();throw new AssertionError("failed queue retired source");}catch(IOException expected){}
        }finally{try{owner.close();throw new AssertionError("failed queue closed healthy");}catch(IOException expected){}}
    }
    private static void killed(Fixture f,String phase)throws Exception{
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var p=new ProcessBuilder(java,"-ea","-Xmx350m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                StockJournaledQueueRegionGateTest.class.getName(),f.world.toString(),f.logs.toString(),phase).inheritIO().start();
        check(p.waitFor(45,TimeUnit.SECONDS)&&p.exitValue()==90,"missing actual halted queue cut "+phase);
        var exact=source(f);
        if(phase.equals("journaled"))check(Arrays.equals(f.original,Files.readAllBytes(f.folder.resolve(A.regionFilename()))),"premature queue body");
        else Files.write(f.folder.resolve(A.regionFilename()),f.original);
        cold(f,exact);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3){cut(existing(Path.of(args[0]),Path.of(args[1])),args[2]);return;}
        Path root=Files.createTempDirectory("journaled-queue-region");
        try{
            controls(prepare(root.resolve("controls")));
            staged(prepare(root.resolve("held")),false);staged(prepare(root.resolve("withdrawn")),true);
            for(var phase:List.of("journaled","written"))killed(prepare(root.resolve(phase)),phase);
            var failure=prepare(root.resolve("failure"));cut(failure,"failed");
            var exact=source(failure);Files.write(failure.folder.resolve(A.regionFilename()),failure.original);cold(failure,exact);
            System.out.println("journaled canonical queue gates: held source tick 20 across tick 41, withdrawn before physical CAS, no async/nonperiodic/unknown/root admission, 2 actual halted cuts, failed force and cold replay");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
