package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.runtime.TicketedStockChunks.Storage.SaveRequest;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Actual ordinary saved terrain owner, journal-before-body and exactly one
 * final same-descriptor force before the definitive stock region receipt. */
public final class StockOrdinaryRegionExplicitFenceTest {
    private static final String FOLDER="dimensions/minecraft/overworld/region",LOG="journal-1.bin";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0),C=new ChunkPos(2,0);
    private static final List<ChunkPos> SLOTS=List.of(B,A);
    private record Fixture(Path world,Path logs,Path path,byte[] original,byte[] neighbor,Map<ChunkPos,byte[]> intended){}
    private static Storage storage(SavedWorldStart owner,Path world)throws IOException{
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        return owner.openStockChunkStorage("minecraft:overworld",(CompoundTag)settings.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
    }
    private static SaveRequest edit(Storage disk,ChunkPos at,long ticks)throws IOException{
        var doc=disk.load(at).orElseThrow().document();var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("LastUpdate",new LongTag(ticks));fields.put("InhabitedTime",new LongTag(ticks+1000));
        return new SaveRequest(at,doc,doc.withTag(new CompoundTag(fields)),new AtomicBoolean(true));
    }
    private static List<SaveRequest> requests(Storage disk)throws IOException{return List.of(edit(disk,B,37),edit(disk,A,39));}
    private static byte[] read(Path world,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(world.resolve(FOLDER),at.regionX(),at.regionZ())){
            check(file.diagnostics().isEmpty(),"damaged physical region");return file.read(at).orElseThrow();
        }
    }
    private static Fixture fixture(Path root)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Path path=world.resolve(FOLDER).resolve(A.regionFilename());
        var rows=new LinkedHashMap<ChunkPos,byte[]>();
        try(var owner=SavedWorldStart.open(world)){
            for(var row:requests(storage(owner,world)))rows.put(row.position(),row.updated().bytes());
        }
        return new Fixture(world,logs,path,Files.readAllBytes(path),read(world,C),rows);
    }
    private static void journal(Fixture f,long tick)throws IOException{
        var decoded=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve(LOG)));
        check(decoded.problem()==null&&decoded.torn()==0&&decoded.batches().size()==1,"durable exact region journal absent");
        var batch=decoded.batches().getFirst();
        check(batch.tick()==tick&&batch.records().size()==2,"durable ordered batch differs");
        for(int i=0;i<SLOTS.size();i++){
            var at=SLOTS.get(i);var record=batch.records().get(i);var raw=record.payload();
            check(record.key().equals(FOLDER+"/c."+at.x()+"."+at.z()+".chunk")&&ByteBuffer.wrap(raw).getInt()==raw.length-4
                    &&raw[4]==2&&Arrays.equals(f.intended.get(at),AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(raw,5,raw.length))),"durable exact ordered source differs");
        }
    }
    private static void verify(Fixture f)throws IOException{
        for(var at:SLOTS)check(Arrays.equals(f.intended.get(at),read(f.world,at)),"cold terrain body differs: "+at);
        check(Arrays.equals(f.neighbor,read(f.world,C)),"untargeted neighbor changed");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var disk=storage(owner,f.world);
            for(var at:SLOTS)check(Arrays.equals(f.intended.get(at),disk.load(at).orElseThrow().document().bytes()),"cold actual storage owner differs");
        }
        verify(f);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path root=Files.createTempDirectory("ordinary-region-final-fence");
        try{
            var normal=fixture(root.resolve("default"));var coalesced=fixture(root.resolve("coalesced"));var direct=fixture(root.resolve("direct"));
            Path capture=root.resolve("force.jfr");var phases=new ArrayList<SavedWorldStart.OrdinaryRegionFencePhase>();
            var physical=List.of(normal.path,coalesced.path,direct.path);var wanted=new LinkedHashMap<Path,Integer>();
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                save(normal,false,phases);wanted.put(normal.path,3);
                save(coalesced,true,phases);wanted.put(coalesced.path,1);
                try(var owner=SavedWorldStart.openWithRescueJournal(direct.world,direct.logs,"world",16L<<20)){
                    check(owner.coalesceJournaledOrdinaryRegionSync(),"journaled actual owner didn't enable final sync");
                    var disk=storage(owner,direct.world);var row=edit(disk,A,39);owner.rescueTick(27);
                    disk.save(row.position(),row.expected(),row.updated(),row.permit());
                }wanted.put(direct.path,1);
                recording.stop();recording.dump(capture);
            }
            var got=new HashMap<Path,Integer>();for(var event:RecordingFile.readAllEvents(capture)){
                if(!event.getEventType().getName().equals("jdk.FileForce"))continue;
                Path path=Path.of(event.getString("path")).toAbsolutePath().normalize();
                if(physical.contains(path)){check(event.getBoolean("metaData"),"nonmetadata file force");got.merge(path,1,Integer::sum);}
            }
            check(got.equals(wanted),"actual same-held region force counts differ: "+got+" expected "+wanted);
            check(phases.equals(List.of(SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED,SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN,
                    SavedWorldStart.OrdinaryRegionFencePhase.SYNCED)),"actual fence order differs");
            verify(normal);verify(coalesced);start(normal);start(coalesced);
            for(String cut:List.of("journaled","written","synced","receipt","resurfaced"))killed(fixture(root.resolve(cut)),cut);
            failed(fixture(root.resolve("failed")));
            refused(fixture(root.resolve("refused")));
            System.out.println("StockOrdinaryRegionExplicitFenceTest: actual default 3 forces, journaled coalesced 1, eligible direct 1; same held descriptor and exact ordered journal/bytes, five killed JVMs, actual descriptor failure and clean admission fences");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void save(Fixture f,boolean coalesced,List<SavedWorldStart.OrdinaryRegionFencePhase> phases)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            if(coalesced){
                check(owner.coalesceJournaledOrdinaryRegionSync(),"actual journaled storage couldn't enable final sync");
                var same=new AtomicReference<AnvilRegionFile>();
                owner.observeOrdinaryRegionFence((phase,held)->{
                    phases.add(phase);journal(f,27);
                    if(phase==SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED){
                        same.set(held);check(!held.late()&&Arrays.equals(f.original,Files.readAllBytes(f.path)),"journal wasn't before physical body");
                    }else{
                        check(same.get()==held,"force used a different descriptor");
                        for(var at:SLOTS)check(Arrays.equals(f.intended.get(at),held.read(at).orElseThrow()),"held final body differs");
                        check(held.late()==(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN),"explicit native late state differs");
                    }
                });
            }
            var disk=storage(owner,f.world);owner.rescueTick(27);
            check(disk.beginOrdinaryRegion(requests(disk)).orElseThrow().await(),"actual receipt absent");
            journal(f,27);verify(f);
        }
    }
    private static void child(Path world,Path logs,String cut)throws Exception{
        Path path=world.resolve(FOLDER).resolve(A.regionFilename());byte[] original=Files.readAllBytes(path),neighbor=read(world,C);
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"child couldn't select real region owner");
            var witness=new AtomicReference<Fixture>();
            owner.observeOrdinaryRegionFence((phase,held)->{
                journal(witness.get(),27);
                if(cut.equals(phase.name().toLowerCase(Locale.ROOT))||cut.equals("resurfaced")&&phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN)
                    Runtime.getRuntime().halt(90);
            });
            var disk=storage(owner,world);var requests=requests(disk);var rows=new LinkedHashMap<ChunkPos,byte[]>();
            for(var row:requests)rows.put(row.position(),row.updated().bytes());
            witness.set(new Fixture(world,logs,path,original,neighbor,rows));owner.rescueTick(27);
            check(disk.beginOrdinaryRegion(requests).orElseThrow().await(),"child receipt absent");
            if(cut.equals("receipt"))Runtime.getRuntime().halt(90);
        }
    }
    private static void killed(Fixture f,String cut)throws Exception{
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var p=new ProcessBuilder(executable,"-ea","-Xmx350m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                StockOrdinaryRegionExplicitFenceTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(p.waitFor(45,java.util.concurrent.TimeUnit.SECONDS)&&p.exitValue()==90,"actual JVM cut absent: "+cut);
        journal(f,27);byte[] source=Files.readAllBytes(f.logs.resolve(LOG));
        if(cut.equals("journaled"))check(Arrays.equals(f.original,Files.readAllBytes(f.path)),"journaled cut changed physical body");
        else verify(f);
        if(cut.equals("resurfaced"))Files.write(f.path,f.original); // intentional observed older-file recovery cut, not power-loss simulation
        start(f);
        if(cut.equals("journaled")||cut.equals("resurfaced")){
            try(var names=Files.list(f.logs)){
                var archive=names.filter(p2->p2.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();
                check(Arrays.equals(source,Files.readAllBytes(archive.resolve(LOG))),"differing source journal did not archive exact bytes");
            }
        }else{
            // An exact matched recovered body is durability-reissued and
            // may then use the ordinary no-op journal retirement.
            for(byte[] active:OfflineWorldRecovery.journals(f.logs).values())
                check(RescueJournalFrames.read(active).batches().isEmpty(),"matched source still active after cold durability retirement");
        }
    }
    private static void failed(Fixture f)throws Exception{
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        try{
            check(owner.coalesceJournaledOrdinaryRegionSync(),"actual failed fence setup");
            owner.observeOrdinaryRegionFence((phase,held)->{
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN){
                    journal(f,27);check(held.late(),"actual failed file not late");
                    // A real closed descriptor makes the next FileChannel.force
                    // fail. Do not call AnvilRegionFile.close, which would sync.
                    try{var field=AnvilRegionFile.class.getDeclaredField("file");field.setAccessible(true);((FileChannel)field.get(held)).close();}
                    catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
                }
            });
            var disk=storage(owner,f.world);owner.rescueTick(27);
            try{disk.beginOrdinaryRegion(requests(disk)).orElseThrow().await();throw new AssertionError("failed explicit sync yielded definitive receipt");}
            catch(IOException expected){}
            journal(f,27);
            try{owner.checkpointDrainedRescue();throw new AssertionError("failed descriptor retired exact source journal");}catch(IOException expected){}
        }finally{try{owner.close();throw new AssertionError("failed storage close was reported healthy");}catch(IOException expected){}}
        journal(f,27);Files.write(f.path,f.original);start(f);
    }
    private static void refused(Fixture f)throws Exception{
        try(var plain=SavedWorldStart.open(f.world)){
            check(!plain.coalesceJournaledOrdinaryRegionSync(),"unjournaled owner accepted deferred body/header");
        }
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"coalesced refusal setup did not bind");
            owner.observeOrdinaryRegionFence((phase,held)->{throw new AssertionError("withdrawn pass entered physical fence");});
            var disk=storage(owner,f.world);
            try{owner.coalesceJournaledOrdinaryRegionSync();throw new AssertionError("late policy activation allowed");}catch(IOException expected){}
            var rows=requests(disk);var staged=disk.stageOrdinaryRegion(rows).orElseThrow();var log=Files.readAllBytes(f.logs.resolve(LOG));
            rows.getFirst().permit().set(false);
            try{staged.publish();throw new AssertionError("withdrawn permit published");}catch(IOException expected){}
            check(Arrays.equals(log,Files.readAllBytes(f.logs.resolve(LOG)))&&Arrays.equals(f.original,Files.readAllBytes(f.path)),"preflight refused source changed");
        }
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
