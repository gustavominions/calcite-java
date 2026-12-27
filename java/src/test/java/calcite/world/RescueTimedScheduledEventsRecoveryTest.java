package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.pack.ServerFunctions;
import calcite.runtime.StockFunctionCommands;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Timed cold recovery of the actual canonical stock schedule saver. */
public final class RescueTimedScheduledEventsRecoveryTest {
    private static final String FUNCTION="minecraft:function",TAG="minecraft:function_tag";
    private record Event(long time,String name,String type,String id){}
    private static final List<Event> EARLY=List.of(event(105,"fixture:beta"),event(105,"#fixture:group"),
            event(105,"fixture:alpha"),event(107,"fixture:alpha"),event(113,"fixture:late"));
    private static final List<Event> LATE=List.of(event(105,"#fixture:group"),event(105,"fixture:alpha"),
            event(107,"fixture:alpha"),event(111,"#fixture:group"),event(112,"fixture:late"),event(113,"fixture:alpha"));
    private static Event event(long time,String name){return new Event(time,name,name.startsWith("#")?TAG:FUNCTION,
            name.startsWith("#")?name.substring(1):name);}
    private static final String KEY="data/minecraft/scheduled_events.dat",COMMAND="data/fixture/command_storage.dat",LOG="journal-1.bin";
    private static final FileTime MARK=FileTime.fromMillis(99_000);
    private static final CompoundTag EARLY_COMMAND=new CompoundTag(Map.of("turn",new IntTag(1))),
            LATE_COMMAND=new CompoundTag(Map.of("turn",new IntTag(2)));
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] level,
                           Map<String,byte[]> old,Map<String,byte[]> next,List<String> older,List<Event> expectedEarly,List<Event> expectedLate){}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-timed-scheduled-events");
        try{
            for(long time:List.of(98_000L,99_000L,100_000L))direct(root.resolve("time-"+time),time,false);
            direct(root.resolve("empty-queue"),98_000,true);
            resumed(root.resolve("resume"),false);
            resumed(root.resolve("mixed-command"),true);
            for(String kind:List.of("current-alias","current-numeric","current-id","tag-type","callback-type","mismatch","duplicate","order",
                    "unknown-field","callback-extra","empty-id","journal-alias","missing","empty","other","all","pinned",
                    "unknown","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness"))
                refused(root.resolve(kind),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedScheduledEventsRecoveryTest: 2 actual stock schedule-command checkpoints per fixture; ordered equal-time function/tag references, empty queue, native earlier/equal/later, copy/cold/resumable mixed command, 23 exact policy/integrity refusals");
    }

    private static Fixture fixture(Path parent,long mtime,boolean mixed)throws Exception{
        return fixture(parent,mtime,mixed,false);
    }
    private static Fixture fixture(Path parent,long mtime,boolean mixed,boolean emptyFinal)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        // Actual selected world datapack, parsed by the saved world's
        // stock function catalogue. No function is executed by recovery.
        Path pack=world.resolve("datapacks/timed-schedule");
        put(pack,"pack.mcmeta","""
                {"pack":{"description":"timed schedule fixture","min_format":[129,0],"max_format":[129,0]}}
                """);
        for(String name:List.of("alpha","beta","late"))put(pack,"data/fixture/function/"+name+".mcfunction","say fixture\n");
        put(pack,"data/fixture/tags/function/group.json","""
                {"values":["fixture:alpha","fixture:beta"]}
                """);
        var expectedEarly=emptyFinal?EARLY.stream().filter(e->!e.type.equals(TAG)).toList():EARLY;
        var expectedLate=emptyFinal?List.<Event>of():LATE;
        var old=new LinkedHashMap<String,byte[]>();var next=new LinkedHashMap<String,byte[]>();
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            SavedWorldStart.StockCommandStorage command=mixed?owner.stockCommandStorage(world):null;
            if(command!=null){owner.rescueTick(10);command.write("fixture","clock",EARLY_COMMAND);old.put(COMMAND,Files.readAllBytes(world.resolve(COMMAND)));}
            var scheduled=owner.prepareStockFunctionSchedule();
            var catalog=ServerFunctions.load(owner.dataPacks());
            check(catalog.resolve("fixture:alpha").isPresent()&&catalog.resolve("#fixture:group").orElseThrow().size()==2,
                    "actual fixture datapack unavailable");
            var commands=new StockFunctionCommands();var q=scheduled.events();
            command(commands,catalog,q,"schedule function fixture:late 13t",100);
            command(commands,catalog,q,"schedule function fixture:beta 5t",100);
            if(!emptyFinal)command(commands,catalog,q,"schedule function #fixture:group 5t",100);
            command(commands,catalog,q,"schedule function fixture:alpha 5t",100);
            command(commands,catalog,q,"schedule function fixture:alpha 7t append",100);
            command(commands,catalog,q,"schedule function fixture:alpha 7t append",100); // native duplicate
            check(q.packed().equals(events(expectedEarly)),"actual earliest source order differs");
            // No weakened scheduling permission to build the physical proof.
            check(commands.schedule("schedule clear fixture:alpha",1,false,Optional.of(catalog),Optional.of(q),100).isEmpty()
                    &&q.packed().equals(events(expectedEarly)),"non-op schedule changed actual queue");
            owner.rescueTick(11);scheduled.checkpoint();old.put(KEY,Files.readAllBytes(world.resolve(KEY)));
            if(command!=null){owner.rescueTick(20);command.write("fixture","clock",LATE_COMMAND);next.put(COMMAND,Files.readAllBytes(world.resolve(COMMAND)));}
            command(commands,catalog,q,"schedule clear fixture:beta",110);
            if(emptyFinal){
                command(commands,catalog,q,"schedule clear fixture:alpha",110);
                command(commands,catalog,q,"schedule clear fixture:late",110);
            }else{
                command(commands,catalog,q,"schedule function fixture:late 2t replace",110);
                command(commands,catalog,q,"schedule function #fixture:group 1t append",110);
                command(commands,catalog,q,"schedule function fixture:alpha 3t append",110);
            }
            check(q.packed().equals(events(expectedLate)),"actual second source order differs");
            owner.rescueTick(21);scheduled.checkpoint();next.put(KEY,Files.readAllBytes(world.resolve(KEY)));
        }
        Path log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log),level=Files.readAllBytes(world.resolve("level.dat"));
        var read=RescueJournalFrames.read(journal);
        check(read.problem()==null&&read.torn()==0&&read.batches().size()==(mixed?4:2),"actual schedule journal incomplete");
        var first=new LinkedHashMap<String,byte[]>();var latest=new LinkedHashMap<String,byte[]>();
        for(var frame:read.batches()){
            check(frame.records().size()==1,"stock schedule checkpoint not independently journaled");
            var row=frame.records().getFirst();first.putIfAbsent(row.key(),row.payload());latest.put(row.key(),row.payload());
        }
        check(first.keySet().equals(old.keySet())&&latest.keySet().equals(next.keySet()),"unexpected stock journal owner");
        for(var row:old.entrySet())check(Arrays.equals(row.getValue(),first.get(row.getKey())),"journal not actual first saved image");
        for(var row:next.entrySet())check(Arrays.equals(row.getValue(),latest.get(row.getKey())),"journal not actual saved after-image");
        for(var row:old.entrySet()){
            Files.write(world.resolve(row.getKey()),row.getValue());
            Files.setLastModifiedTime(world.resolve(row.getKey()),FileTime.fromMillis(row.getKey().equals(KEY)?mtime:98_000));
        }
        Path mark=world.resolve("rescue-past-"+read.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,journal,level,old,next,mtime>MARK.toMillis()?List.of(KEY):List.of(),expectedEarly,expectedLate);
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==f.old.size()-f.older.size()&&p.records()==0&&p.older().equals(f.older),"schedule native mtime threshold differs");
        check(p.timedFiles().size()==f.old.size(),"schedule witnesses incomplete");
        for(var row:f.old.entrySet())check(SavedWorldWritePlan.digest(row.getValue()).equals(p.timedFiles().get(row.getKey())),"schedule witness not exact");
        return p;
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        for(var key:f.old.keySet())check(Arrays.equals((f.older.contains(key)?f.old:f.next).get(key),
                Files.readAllBytes(world.resolve(key))),"wrong schedule/command file "+key);
        var scheduled=owner.prepareStockFunctionSchedule();var q=scheduled.events();
        var expected=f.older.contains(KEY)?f.expectedEarly:f.expectedLate;
        check(q.packed().equals(events(expected)),"wrong exact cold timer queue");
        check(q.ids().equals(expected.stream().map(Event::name).collect(java.util.stream.Collectors.toSet())),
                "cold schedule names differ");
        // This is only a reference observation, not a dispatcher or
        // live callback execution. The physical owner is never checkpointed
        // after it, and its raw saved data must stay intact.
        var observed=new ArrayList<SavedScheduledFunctions.Callback>();
        for(var e:expected.stream().map(Event::time).distinct().toList()){
            int prior=observed.size();
            q.runDue(e-1,observed::add);
            check(observed.size()==prior,"reference delivered earlier than its trigger");
            q.runDue(e,observed::add);
        }
        var ordered=observed.stream().map(ref->(ref.kind()==SavedScheduledFunctions.Kind.FUNCTION_TAG?"#":"")+ref.id()).toList();
        check(ordered.equals(expected.stream().map(Event::name).toList()),"cold callback reference order differs");
        check(q.packed().equals(events(List.of())),"cold reference observation left queued events");
        if(f.old.containsKey(COMMAND))check(owner.stockCommandStorage(world).read("fixture","clock").equals(LATE_COMMAND),"mixed command owner differs");
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat"))),"level changed");
        check(Arrays.equals((f.older.contains(KEY)?f.old:f.next).get(KEY),Files.readAllBytes(world.resolve(KEY))),"reference observation rewrote schedule");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;
        try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive missing");archive=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"original journal changed");
        String witness=Files.readString(archive.resolve("timed-past.bin"));
        check(witness.contains("scheduled-events-sha256=")&&witness.contains("schedule="+SavedWorldWritePlan.digest(f.old.get(KEY))+" "+KEY+"\n"),"schedule witness differs");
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
            check(attempt!=null,"missing timed schedule attempt");return attempt;
        }
    }
    private static void apply(Fixture f,StockRescueReplay.Preview p,Path attempt,boolean interrupt)throws Exception{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);keep.setAccessible(true);
            var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
            try{
                var applied=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                    if(interrupt&&target.getFileName().toString().equals("scheduled_events.dat"))throw new IOException("fixture interrupted before schedule");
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
            check(Arrays.equals(f.old.get(KEY),Files.readAllBytes(f.world.resolve(KEY))),"interrupted cut wrote schedule");
        }else{
            Files.write(f.world.resolve(KEY),f.old.get(KEY));Files.setLastModifiedTime(f.world.resolve(KEY),FileTime.fromMillis(200_000));
        }
        split(f,attempt);start(f);var archived=archive(f);
        check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resume changed witness");
    }
    private static void put(Path root,String name,String text)throws IOException{
        Path file=root.resolve(name);Files.createDirectories(file.getParent());Files.writeString(file,text);
    }
    private static void command(StockFunctionCommands commands,ServerFunctions catalog,SavedScheduledFunctions q,
                                String command,long now)throws IOException{
        check(commands.schedule(command,2,false,Optional.of(catalog),Optional.of(q),now).isPresent(),"actual schedule command not admitted");
    }
    private static CompoundTag events(List<Event> events){
        List<Tag> rows=events.stream().<Tag>map(e->new CompoundTag(Map.of("trigger_time",new LongTag(e.time),
                "id",new StringTag(e.name),"callback",new CompoundTag(Map.of("type",new StringTag(e.type),"id",new StringTag(e.id)))))).toList();
        return new CompoundTag(Map.of("events",new ListTag(rows.isEmpty()?0:10,rows)));
    }
    private static byte[] packed(CompoundTag data)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data)))));
    }
    private static byte[] corrupted(String kind)throws IOException{
        var rows=new ArrayList<>(((ListTag)events(EARLY).children().get("events")).elements());
        var first=new LinkedHashMap<>(((CompoundTag)rows.getFirst()).children());
        var callback=new LinkedHashMap<>(((CompoundTag)first.get("callback")).children());
        switch(kind){
            case "current-alias","journal-alias" -> callback.put("id",new StringTag("beta"));
            case "current-numeric" -> first.put("trigger_time",new IntTag(105));
            case "current-id" -> callback.put("id",new StringTag("Fixture:beta"));
            case "tag-type" -> callback.put("type",new StringTag(TAG));
            case "callback-type" -> callback.put("type",new StringTag("minecraft:timer"));
            case "mismatch" -> first.put("id",new StringTag("fixture:not_beta"));
            case "duplicate" -> rows.add(1,rows.getFirst());
            case "order" -> Collections.swap(rows,0,rows.size()-1);
            case "unknown-field" -> first.put("extra",new IntTag(1));
            case "callback-extra" -> callback.put("extra",new IntTag(1));
            case "empty-id" -> {callback.put("id",new StringTag("fixture:"));first.put("id",new StringTag("fixture:"));}
            default -> throw new AssertionError(kind);
        }
        if(!kind.equals("order")){
            first.put("callback",new CompoundTag(callback));rows.set(0,new CompoundTag(first));
        }
        return packed(new CompoundTag(Map.of("events",new ListTag(10,rows))));
    }
    private static byte[] unknownBytes()throws IOException{return packed(events(List.of(event(888,"fixture:alpha"))));}
    private static void rewrite(Fixture f,String kind)throws IOException{
        var read=RescueJournalFrames.read(f.journal);var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var frame:read.batches())rows.addAll(frame.records());
        if(kind.equals("journal-alias"))rows.add(new RescueJournalFrames.Record(1,35,KEY,corrupted("journal-alias")));
        else rows.add(new RescueJournalFrames.Record(1,35,"data/minecraft/fictional_scheduled_events.dat",f.next.get(KEY)));
        Files.delete(f.log);
        try(var log=RescueJournalFile.create(f.log,read.header())){log.append(35,rows);}
    }
    private static void refused(Path parent,String kind)throws Exception{
        var f=fixture(parent,kind.equals("unknown-retained")?100_000:98_000,false);Path attempt=null;
        switch(kind){
            case "current-alias","current-numeric","current-id","tag-type","callback-type","mismatch","duplicate","order",
                    "unknown-field","callback-extra","empty-id" -> Files.write(f.world.resolve(KEY),corrupted(kind));
            case "journal-alias","other" -> rewrite(f,kind);
            case "missing" -> Files.delete(f.world.resolve(KEY));
            case "empty" -> Files.write(f.world.resolve(KEY),new byte[0]);
            case "all" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-100","-all")));
            case "pinned" -> Files.writeString(Files.createDirectories(f.world.resolve("storage")).resolve("pin.txt"),
                    "calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n");
            case "unknown","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness" -> {
                var p=preview(f);attempt=begin(f);
                if(kind.equals("unknown"))Files.write(f.world.resolve(KEY),unknownBytes());
                else if(kind.equals("unknown-retained"))Files.write(f.world.resolve(KEY),f.next.get(KEY));
                else if(kind.equals("witness")){
                    var witness=attempt.resolve("timed-past.bin");Files.writeString(witness,Files.readString(witness).replace(
                            SavedWorldWritePlan.digest(f.old.get(KEY)),SavedWorldWritePlan.digest(f.next.get(KEY))));
                }else{
                    apply(f,p,attempt,false);
                    Path kept=attempt.resolve("replaced").resolve(KEY);
                    if(kind.equals("lost-before-image"))Files.move(kept,parent.resolve("kept.dat"));
                    else if(kind.equals("changed-before-image"))Files.write(kept,f.next.get(KEY));
                    else Files.write(f.world.resolve(KEY),unknownBytes());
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
        check(prior==null?Files.notExists(path):Arrays.equals(prior,Files.readAllBytes(path)),"refused schedule changed");
        check(Arrays.equals(journal,Files.readAllBytes(log)),"refused schedule journal changed");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported timed schedule state admitted");}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
