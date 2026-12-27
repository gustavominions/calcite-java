package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Timed cold recovery of the actual canonical stock stopwatch saver. */
public final class RescueTimedStopwatchesRecoveryTest {
    private static final String KEY="data/minecraft/stopwatches.dat",COMMAND="data/fixture/command_storage.dat",LOG="journal-1.bin";
    private static final FileTime MARK=FileTime.fromMillis(99_000);
    private static final CompoundTag EARLY_COMMAND=new CompoundTag(Map.of("turn",new IntTag(1))),
            LATE_COMMAND=new CompoundTag(Map.of("turn",new IntTag(2)));
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] level,
                           Map<String,byte[]> old,Map<String,byte[]> next,List<String> older,boolean emptyFinal){}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-timed-stopwatches");
        try{
            for(long time:List.of(98_000L,99_000L,100_000L))direct(root.resolve("time-"+time),time,false);
            direct(root.resolve("empty-contents"),98_000,true);
            resumed(root.resolve("resume"),false);
            resumed(root.resolve("mixed-command"),true);
            for(String kind:List.of("current-alias","current-numeric","current-id","journal-alias","missing","empty","other","all",
                    "unknown","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness"))
                refused(root.resolve(kind),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedStopwatchesRecoveryTest: 2 actual monotonic stopwatch checkpoints per fixture; native earlier/equal/later, copy and cold owner, resumable mixed command cut, 14 exact policy/integrity refusals");
    }

    private static Fixture fixture(Path parent,long mtime,boolean mixed)throws Exception{
        return fixture(parent,mtime,mixed,false);
    }
    private static Fixture fixture(Path parent,long mtime,boolean mixed,boolean emptyFinal)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        var old=new LinkedHashMap<String,byte[]>();var next=new LinkedHashMap<String,byte[]>();
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            SavedWorldStart.StockCommandStorage command=mixed?owner.stockCommandStorage(world):null;
            if(command!=null){owner.rescueTick(10);command.write("fixture","clock",EARLY_COMMAND);old.put(COMMAND,Files.readAllBytes(world.resolve(COMMAND)));}
            var watches=owner.prepareStockStopwatches();watches.handedMillis(1000);
            check(watches.create("fixture:race")&&watches.create("minecraft:lap"),"real stopwatch create failed");
            watches.handedMillis(1250);owner.rescueTick(11);watches.checkpoint();
            old.put(KEY,Files.readAllBytes(world.resolve(KEY)));
            if(command!=null){owner.rescueTick(20);command.write("fixture","clock",LATE_COMMAND);next.put(COMMAND,Files.readAllBytes(world.resolve(COMMAND)));}
            watches.handedMillis(1500);
            check(watches.remove("minecraft:lap"),"real stopwatch remove failed");
            if(emptyFinal)check(watches.remove("fixture:race"),"real last stopwatch remove failed");
            owner.rescueTick(21);watches.checkpoint();next.put(KEY,Files.readAllBytes(world.resolve(KEY)));
        }
        Path log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log),level=Files.readAllBytes(world.resolve("level.dat"));
        var read=RescueJournalFrames.read(journal);
        check(read.problem()==null&&read.torn()==0&&read.batches().size()==(mixed?4:2),"actual stopwatch journal incomplete");
        var latest=new LinkedHashMap<String,byte[]>();
        for(var frame:read.batches())for(var row:frame.records())latest.put(row.key(),row.payload());
        for(var row:next.entrySet())check(Arrays.equals(row.getValue(),latest.get(row.getKey())),"journal not actual saved after-image");
        for(var row:old.entrySet()){
            Files.write(world.resolve(row.getKey()),row.getValue());
            Files.setLastModifiedTime(world.resolve(row.getKey()),FileTime.fromMillis(row.getKey().equals(KEY)?mtime:98_000));
        }
        Path mark=world.resolve("rescue-past-"+read.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,journal,level,old,next,mtime>MARK.toMillis()?List.of(KEY):List.of(),emptyFinal);
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==f.old.size()-f.older.size()&&p.records()==0&&p.older().equals(f.older),"stopwatch native mtime threshold differs");
        check(p.timedFiles().size()==f.old.size(),"stopwatch witnesses incomplete");
        for(var row:f.old.entrySet())check(SavedWorldWritePlan.digest(row.getValue()).equals(p.timedFiles().get(row.getKey())),"stopwatch witness not exact");
        return p;
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        for(var key:f.old.keySet())check(Arrays.equals((f.older.contains(key)?f.old:f.next).get(key),
                Files.readAllBytes(world.resolve(key))),"wrong stopwatch/command file "+key);
        var watches=owner.prepareStockStopwatches();
        // Actual new process monotonic clock origin; stopped time is not
        // added and the read itself must not rewrite the saved bytes.
        watches.handedMillis(90_000);
        long initial=f.older.contains(KEY)?250:500;
        if(!f.older.contains(KEY)&&f.emptyFinal){
            check(watches.ids().isEmpty(),"empty canonical saved map lost");
            watches.handedMillis(90_100);
            check(watches.ids().isEmpty(),"new process invented removed watches");
        }else{
            check(watches.elapsedMillis("fixture:race").orElseThrow()==initial,"wrong cold stopwatch value");
            if(f.older.contains(KEY))check(watches.elapsedMillis("minecraft:lap").orElseThrow()==250,"retained lap gone");
            else check(watches.elapsedMillis("minecraft:lap").isEmpty(),"removed lap returned");
            watches.handedMillis(90_100);
            check(watches.elapsedMillis("fixture:race").orElseThrow()==initial+100,"new process elapsed differs");
        }
        if(f.old.containsKey(COMMAND))check(owner.stockCommandStorage(world).read("fixture","clock").equals(LATE_COMMAND),"mixed command owner differs");
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat"))),"level changed");
        check(Arrays.equals((f.older.contains(KEY)?f.old:f.next).get(KEY),Files.readAllBytes(world.resolve(KEY))),"read rewrote stopwatch");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;
        try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive missing");archive=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"original journal changed");
        String witness=Files.readString(archive.resolve("timed-past.bin"));
        check(witness.contains("stopwatches-sha256=")&&witness.contains("stopwatch="+SavedWorldWritePlan.digest(f.old.get(KEY))+" "+KEY+"\n"),"stopwatch witness differs");
        for(var row:f.old.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("replaced").resolve(row.getKey()))),"original before-image differs");
        if(f.old.containsKey(COMMAND))check(witness.contains("command-storage-sha256="),"mixed command checksum missing");
        return archive;
    }
    private static void direct(Path parent,long mtime,boolean emptyFinal)throws Exception{
        var f=fixture(parent,mtime,false,emptyFinal);preview(f);
        var copy=parent.resolve("copy");
        var applied=OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",120);
        check(applied.files()==(mtime>MARK.toMillis()?0:1),"copy count");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        check(Arrays.equals(f.old.get(KEY),Files.readAllBytes(f.world.resolve(KEY)))&&Arrays.equals(f.journal,Files.readAllBytes(f.log)),"copy mutated source");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));
            check(attempt!=null,"missing timed stopwatch attempt");return attempt;
        }
    }
    private static void apply(Fixture f,StockRescueReplay.Preview p,Path attempt,boolean interrupt)throws Exception{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);keep.setAccessible(true);
            var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
            try{
                var applied=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                    if(interrupt&&target.getFileName().toString().equals("stopwatches.dat"))throw new IOException("fixture interrupted before stopwatch");
                    try{keep.invoke(null,f.world,attempt.resolve("replaced"),target);}
                    catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
                    catch(ReflectiveOperationException e){throw new AssertionError(e);}
                },selection);
                check(!interrupt&&applied.older().equals(f.older),"incorrect completed selection");
            }catch(IOException failure){if(!interrupt||!failure.getMessage().contains("fixture interrupted"))throw failure;}
        }
    }
    private static void split(Fixture f,Path attempt)throws IOException{
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.logs);
    }
    private static void resumed(Path parent,boolean mixed)throws Exception{
        var f=fixture(parent,98_000,mixed);var preview=preview(f);var attempt=begin(f);
        byte[] intent=Files.readAllBytes(attempt.resolve("attempt.bin")),proof=Files.readAllBytes(attempt.resolve("timed-past.bin"));
        apply(f,preview,attempt,mixed);
        if(mixed){
            check(Arrays.equals(f.next.get(COMMAND),Files.readAllBytes(f.world.resolve(COMMAND))),"mixed command was not durable");
            check(Arrays.equals(f.old.get(KEY),Files.readAllBytes(f.world.resolve(KEY))),"interrupted cut wrote stopwatch");
        }else{
            Files.write(f.world.resolve(KEY),f.old.get(KEY));Files.setLastModifiedTime(f.world.resolve(KEY),FileTime.fromMillis(200_000));
        }
        split(f,attempt);start(f);var archived=archive(f);
        check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resume changed witness");
    }
    private static byte[] watchBytes(String id,Tag value)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",
                new CompoundTag(Map.of("stopwatches",new CompoundTag(Map.of(id,value)))))))));
    }
    private static void rewrite(Fixture f,String kind)throws IOException{
        var read=RescueJournalFrames.read(f.journal);var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var frame:read.batches())rows.addAll(frame.records());
        if(kind.equals("journal-alias"))rows.add(new RescueJournalFrames.Record(1,35,KEY,watchBytes("race",new LongTag(7))));
        else rows.add(new RescueJournalFrames.Record(1,35,"data/minecraft/fictional_stopwatches.dat",f.next.get(KEY)));
        Files.delete(f.log);
        try(var log=RescueJournalFile.create(f.log,read.header())){log.append(35,rows);}
    }
    private static void refused(Path parent,String kind)throws Exception{
        var f=fixture(parent,kind.equals("unknown-retained")?100_000:98_000,false);Path attempt=null;
        switch(kind){
            case "current-alias" -> Files.write(f.world.resolve(KEY),watchBytes("race",new LongTag(7)));
            case "current-numeric" -> Files.write(f.world.resolve(KEY),watchBytes("fixture:race",new IntTag(7)));
            case "current-id" -> Files.write(f.world.resolve(KEY),watchBytes("FIXTURE:race",new LongTag(7)));
            case "journal-alias","other" -> rewrite(f,kind);
            case "missing" -> Files.delete(f.world.resolve(KEY));
            case "empty" -> Files.write(f.world.resolve(KEY),new byte[0]);
            case "all" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-100","-all")));
            case "unknown","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness" -> {
                var p=preview(f);attempt=begin(f);
                if(kind.equals("unknown"))Files.write(f.world.resolve(KEY),watchBytes("fixture:race",new LongTag(999)));
                else if(kind.equals("unknown-retained"))Files.write(f.world.resolve(KEY),f.next.get(KEY));
                else if(kind.equals("witness")){
                    var witness=attempt.resolve("timed-past.bin");Files.writeString(witness,Files.readString(witness).replace(
                            SavedWorldWritePlan.digest(f.old.get(KEY)),SavedWorldWritePlan.digest(f.next.get(KEY))));
                }else{
                    apply(f,p,attempt,false);
                    Path kept=attempt.resolve("replaced").resolve(KEY);
                    if(kind.equals("lost-before-image"))Files.move(kept,parent.resolve("kept.dat"));
                    else if(kind.equals("changed-before-image"))Files.write(kept,f.next.get(KEY));
                    else Files.write(f.world.resolve(KEY),watchBytes("fixture:race",new LongTag(999)));
                }
                split(f,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var path=f.world.resolve(KEY);byte[] prior=Files.exists(path)?Files.readAllBytes(path):null;
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,parent.resolve("copy"),"world",120));
            check(Files.notExists(parent.resolve("copy")),"refusal created copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        check(prior==null?Files.notExists(path):Arrays.equals(prior,Files.readAllBytes(path)),"refused stopwatch changed");
        check(Arrays.equals(journal,Files.readAllBytes(log)),"refused stopwatch journal changed");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported timed stopwatch state admitted");}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
