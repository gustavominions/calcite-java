package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Actual grouped clock save after the newest level already reached disk. */
public final class RescueTimedStockClockMetadataRecoveryTest {
    private static final String CLOCK_LEVEL="level.dat",CLOCK_BACKUP="level.dat_old",CLOCK_BANK="data/minecraft/world_clocks.dat";
    private static final String OVER="minecraft:overworld",END="minecraft:the_end",LOG="journal-1.bin";
    private static final FileTime MARK=FileTime.fromMillis(99_000),BACKUP_TIME=FileTime.fromMillis(97_000);
    private static final String PIN="calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n";
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] level,byte[] backup,
                           byte[] priorLevel,byte[] first,byte[] last,Map<String,byte[]> untouched,List<String> older){}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-timed-clock-metadata");
        try{
            for(long time:List.of(98_000L,99_000L,100_000L))direct(root.resolve("time-"+time),time);
            verifySingle(root.resolve("single-checkpoint"));
            resumed(root.resolve("resume-current"),false,false);
            resumed(root.resolve("resume-resurfaced"),false,true);
            resumed(root.resolve("resume-partial"),true,false);
            for(String kind:List.of("level-earlier","level-equal","level-prior","level-foreign","level-missing","level-damaged",
                    "backup-missing","backup-older","backup-unknown","clock-alias","clock-type","clock-default","clock-nonfinite",
                    "clock-extra","clock-missing-name","clock-missing","clock-empty","journal-level-only","journal-clock-only",
                    "journal-mixed","journal-level-change","journal-unknown","all","pin","unknown-current","unknown-retained-level",
                    "backup-resume","backup-kept","unknown-after-apply","lost-before-image","changed-before-image","witness",
                    "backup-during-cut","level-during-cut"))
                refused(root.resolve(kind),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedStockClockMetadataRecoveryTest: two actual grouped clock checkpoints + single-header prior, exact newest already-later level/previous backup witnesses, earlier/equal/later clock, copy/cold/resumed actual publication, 34 strict integrity controls");
    }
    private static Map<String,byte[]> untouched(Path world)throws IOException{
        var out=new LinkedHashMap<String,byte[]>();
        for(String key:List.of("data/minecraft/world_gen_settings.dat","data/minecraft/game_rules.dat","data/minecraft/world_border.dat",
                "dimensions/minecraft/overworld/region/r.0.0.mca"))
            out.put(key,Files.readAllBytes(world.resolve(key)));
        return out;
    }
    private static Fixture fixture(Path parent,long clockTime)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        byte[] priorLevel=Files.readAllBytes(world.resolve(CLOCK_LEVEL));
        byte[] first,last,level,backup;
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var save=owner.prepareStockClockSave();var start=save.start();
            var a=start.clocks().tick(true,true);owner.rescueTick(11);
            save.checkpoint(start.metadata().time()+1,a,30001,null);
            first=Files.readAllBytes(world.resolve(CLOCK_BANK));byte[] firstLevel=Files.readAllBytes(world.resolve(CLOCK_LEVEL));
            check(Arrays.equals(priorLevel,Files.readAllBytes(world.resolve(CLOCK_BACKUP))),"first stock level backup differs");
            // Actual native named clock state with different partial/rate,
            // paused clock and no permission/metadata override change.
            var changed=a.global().withRate(OVER,1.25f).withPause(END,false).withRate(END,.5f).withTime(END,241,true);
            var b=new WorldClockBanks(changed,a.overrides()).tick(true,true);
            owner.rescueTick(21);save.checkpoint(start.metadata().time()+2,b,30002,null);
            last=Files.readAllBytes(world.resolve(CLOCK_BANK));level=Files.readAllBytes(world.resolve(CLOCK_LEVEL));
            backup=Files.readAllBytes(world.resolve(CLOCK_BACKUP));
            check(Arrays.equals(firstLevel,backup),"real newest level backup is not immediately preceding primary");
            check(data(first).equals(a.global().pack())&&data(last).equals(b.global().pack()),"actual clock owner bytes differ");
        }
        Path log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        var parsed=RescueJournalFrames.read(journal);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==2,"actual complete stock clock journal differs");
        for(int i=0;i<2;i++){
            var row=parsed.batches().get(i).records();
            check(row.size()==2&&row.get(0).key().equals(CLOCK_LEVEL)&&row.get(1).key().equals(CLOCK_BANK),"clock cut was not real level-first paired saver");
            check(Arrays.equals(row.get(0).payload(),i==0?backup:level)&&Arrays.equals(row.get(1).payload(),i==0?first:last),"journal not actual paired physical bodies");
        }
        check(parsed.header().levelHash().equals(SavedWorldWritePlan.digest(priorLevel)),"original actual level hash missing");
        // Native physical cut after latest level+backup publication, before
        // the matching clock file. The newest complete actual source journal
        // remains unchanged. Selection must keep the exact level image.
        Files.write(world.resolve(CLOCK_BANK),first);Files.setLastModifiedTime(world.resolve(CLOCK_BANK),FileTime.fromMillis(clockTime));
        Files.setLastModifiedTime(world.resolve(CLOCK_LEVEL),FileTime.fromMillis(100_000));
        Files.setLastModifiedTime(world.resolve(CLOCK_BACKUP),BACKUP_TIME);
        var mark=world.resolve("rescue-past-"+parsed.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        var older=clockTime>MARK.toMillis()?List.of(CLOCK_LEVEL,CLOCK_BANK):List.of(CLOCK_LEVEL);
        return new Fixture(world,logs,log,mark,journal,level,backup,priorLevel,first,last,untouched(world),older);
    }
    private static void verifySingle(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        // Materialize the current canonical clock bank under the real
        // owner before opening the new journal and sealing its one pair.
        try(var owner=SavedWorldStart.open(world)){
            var save=owner.prepareStockClockSave();var start=save.start();
            save.checkpoint(start.metadata().time()+1,start.clocks().tick(true,true),30001,null);
        }
        byte[] prior=Files.readAllBytes(world.resolve(CLOCK_LEVEL)),first=Files.readAllBytes(world.resolve(CLOCK_BANK));
        byte[] level,last;
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var save=owner.prepareStockClockSave();var start=save.start();owner.rescueTick(22);
            save.checkpoint(start.metadata().time()+1,start.clocks().tick(true,true),30002,null);
            level=Files.readAllBytes(world.resolve(CLOCK_LEVEL));last=Files.readAllBytes(world.resolve(CLOCK_BANK));
            check(Arrays.equals(prior,Files.readAllBytes(world.resolve(CLOCK_BACKUP))),"single real immediate prior backup differs");
        }
        var log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log);var read=RescueJournalFrames.read(journal);
        check(read.problem()==null&&read.torn()==0&&read.batches().size()==1&&
                read.header().levelHash().equals(SavedWorldWritePlan.digest(prior)),"single physical header does not bind prior level");
        var records=read.batches().getFirst().records();
        check(records.size()==2&&records.get(0).key().equals(CLOCK_LEVEL)&&records.get(1).key().equals(CLOCK_BANK)
                &&Arrays.equals(records.get(0).payload(),level)&&Arrays.equals(records.get(1).payload(),last),"single actual pair differs");
        Files.write(world.resolve(CLOCK_BANK),first);Files.setLastModifiedTime(world.resolve(CLOCK_BANK),FileTime.fromMillis(98_000));
        Files.setLastModifiedTime(world.resolve(CLOCK_LEVEL),FileTime.fromMillis(100_000));
        Files.setLastModifiedTime(world.resolve(CLOCK_BACKUP),BACKUP_TIME);
        var mark=world.resolve("rescue-past-"+read.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        var f=new Fixture(world,logs,log,mark,journal,level,prior,prior,first,last,untouched(world),List.of(CLOCK_LEVEL));
        preview(f);start(f);archive(f);
    }
    private static CompoundTag data(byte[] bytes)throws IOException{
        return (CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(bytes),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==(f.older.contains(CLOCK_BANK)?0:1)&&p.records()==0&&p.older().equals(f.older),"native retained level/clock choice differs");
        check(p.timedFiles().equals(Map.of(CLOCK_LEVEL,SavedWorldWritePlan.digest(f.level),CLOCK_BACKUP,SavedWorldWritePlan.digest(f.backup),
                CLOCK_BANK,SavedWorldWritePlan.digest(f.first))),"clock-level+backup raw witnesses differ");
        return p;
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        byte[] expected=f.older.contains(CLOCK_BANK)?f.first:f.last;
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve(CLOCK_LEVEL))),"clock cut rewrote level body");
        check(Arrays.equals(f.backup,Files.readAllBytes(world.resolve(CLOCK_BACKUP)))&&
                (!world.equals(f.world)||Files.getLastModifiedTime(world.resolve(CLOCK_BACKUP)).equals(BACKUP_TIME)),"clock cut rewrote level backup");
        check(Arrays.equals(expected,Files.readAllBytes(world.resolve(CLOCK_BANK))),"cold exact clock bank differs");
        check(owner.stockClockStart().clocks().global().pack().equals(data(expected))&&owner.stockClockStart().clocks().overrides().isEmpty(),"cold stock clock states differ");
        var levelData=(CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(f.level),NbtCodec.DEFAULT_LIMITS).tag()).children().get("Data");
        check(owner.metadata().equals(LevelData.parse(levelData)),"retained level metadata changed");
        for(var row:f.untouched.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(world.resolve(row.getKey()))),"unrelated metadata/terrain changed");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive absent");archive=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"original journal changed");
        var witness=Files.readString(archive.resolve("timed-past.bin"));check(witness.contains("clock-metadata-sha256="),"clock witness checksum missing");
        for(var row:Map.of(CLOCK_LEVEL,f.level,CLOCK_BACKUP,f.backup,CLOCK_BANK,f.first).entrySet())
            check(witness.contains("clock="+SavedWorldWritePlan.digest(row.getValue())+" "+row.getKey()+"\n"),"clock raw witness row differs");
        for(var row:Map.of(CLOCK_LEVEL,f.level,CLOCK_BANK,f.first).entrySet())
            check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("replaced").resolve(row.getKey()))),"retained level or clock before-image differs");
        check(Files.notExists(archive.resolve("replaced").resolve(CLOCK_BACKUP)),"level backup is not a replacement target");
        return archive;
    }
    private static void direct(Path parent,long clockTime)throws Exception{
        var f=fixture(parent,clockTime);preview(f);var copy=parent.resolve("private");
        check(OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",120).files()==(f.older.contains(CLOCK_BANK)?0:1),"private clock count");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        check(Arrays.equals(f.first,Files.readAllBytes(f.world.resolve(CLOCK_BANK)))&&Arrays.equals(f.journal,Files.readAllBytes(f.log)),"private clock recovery changed source");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));
            check(attempt!=null,"clock attempt absent");return attempt;
        }
    }
    private static void apply(Fixture f,StockRescueReplay.Preview p,Path attempt,boolean interrupt)throws Exception{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);keep.setAccessible(true);
            var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
            try{
                var report=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                    // The only differing file has been physically
                    // published when the retained level is kept for
                    // the final marked re-sync. Interrupt there.
                    if(interrupt&&target.equals(f.world.resolve(CLOCK_LEVEL)))throw new IOException("fixture interrupted after clock publication");
                    try{keep.invoke(null,f.world,attempt.resolve("replaced"),target);}
                    catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
                    catch(ReflectiveOperationException e){throw new AssertionError(e);}
                },selection);
                check(!interrupt&&report.older().equals(f.older),"completed selection differs");
            }catch(IOException failure){if(!interrupt||!failure.getMessage().contains("fixture interrupted"))throw failure;}
        }
    }
    private static void split(Fixture f,Path attempt)throws IOException{
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.logs);
    }
    private static void resumed(Path parent,boolean interrupt,boolean resurfaced)throws Exception{
        var f=fixture(parent,98_000);var p=preview(f);var attempt=begin(f);
        byte[] intent=Files.readAllBytes(attempt.resolve("attempt.bin")),proof=Files.readAllBytes(attempt.resolve("timed-past.bin"));
        apply(f,p,attempt,interrupt);
        check(Arrays.equals(f.last,Files.readAllBytes(f.world.resolve(CLOCK_BANK))),"actual clock publication missing before cut");
        if(resurfaced){Files.write(f.world.resolve(CLOCK_BANK),f.first);Files.setLastModifiedTime(f.world.resolve(CLOCK_BANK),FileTime.fromMillis(200_000));}
        split(f,attempt);start(f);var archived=archive(f);
        check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resumed clock witness changed");
    }
    private static byte[] packed(CompoundTag data)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data)))));
    }
    private static byte[] changedClock(Fixture f,String kind)throws IOException{
        var fields=new LinkedHashMap<>(data(f.first).children());
        var state=new LinkedHashMap<>(((CompoundTag)fields.get(OVER)).children());
        switch(kind){
            case "clock-alias" -> {fields.put("overworld",fields.remove(OVER));}
            case "clock-type" -> state.put("total_ticks",new IntTag(5));
            case "clock-default" -> state.put("paused",new ByteTag((byte)0));
            case "clock-nonfinite" -> state.put("rate",new FloatTag(Float.NaN));
            case "clock-extra" -> state.put("unknown",new IntTag(1));
            case "clock-missing-name" -> fields.remove(END);
            case "unknown-current","unknown-after-apply" -> state.put("total_ticks",new LongTag(999999));
            default -> throw new AssertionError(kind);
        }
        if(fields.containsKey(OVER))fields.put(OVER,new CompoundTag(state));
        return packed(new CompoundTag(fields));
    }
    private static byte[] changedLevel(byte[] original)throws IOException{
        var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(original),NbtCodec.DEFAULT_LIMITS);
        var fields=new LinkedHashMap<>(((CompoundTag)((CompoundTag)doc.tag()).children().get("Data")).children());
        fields.put("LevelName",new StringTag("Foreign immutable world"));
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(Map.of("Data",new CompoundTag(fields))))));
    }
    private static void rewrite(Fixture f,String kind)throws IOException{
        var parsed=RescueJournalFrames.read(f.journal);Files.delete(f.log);
        try(var out=RescueJournalFile.create(f.log,parsed.header())){
            for(var frame:parsed.batches()){
                var rows=new ArrayList<>(frame.records());
                switch(kind){
                    case "journal-level-only" -> rows.removeIf(row->row.key().equals(CLOCK_BANK));
                    case "journal-clock-only" -> rows.removeIf(row->row.key().equals(CLOCK_LEVEL));
                    case "journal-mixed" -> rows.add(new RescueJournalFrames.Record(1,frame.tick(),"data/minecraft/stopwatches.dat",packed(new CompoundTag(Map.of("stopwatches",new CompoundTag(Map.of()))))));
                    case "journal-level-change" -> {}
                    case "journal-unknown" -> {
                        if(frame.sequence()==2){
                            rows.set(1,new RescueJournalFrames.Record(1,frame.tick(),CLOCK_BANK,changedClock(f,"clock-nonfinite")));
                        }
                    }
                    default -> throw new AssertionError(kind);
                }
                if(kind.equals("journal-level-change")&&frame.sequence()==2){
                    byte[] changed=changedLevel(f.level);
                    rows.set(0,new RescueJournalFrames.Record(1,frame.tick(),CLOCK_LEVEL,changed));
                    Files.write(f.world.resolve(CLOCK_LEVEL),changed);
                    Files.setLastModifiedTime(f.world.resolve(CLOCK_LEVEL),FileTime.fromMillis(100_000));
                }
                out.append(frame.tick(),rows);
            }
        }
    }
    private static void refused(Path parent,String kind)throws Exception{
        var f=fixture(parent,98_000);Path attempt=null;
        var level=f.world.resolve(CLOCK_LEVEL);var backup=f.world.resolve(CLOCK_BACKUP);var clock=f.world.resolve(CLOCK_BANK);
        switch(kind){
            case "level-earlier" -> Files.setLastModifiedTime(level,FileTime.fromMillis(98_000));
            case "level-equal" -> Files.setLastModifiedTime(level,MARK);
            case "level-prior" -> {Files.write(level,f.backup);Files.setLastModifiedTime(level,FileTime.fromMillis(100_000));}
            case "level-foreign" -> Files.write(level,changedLevel(f.level));
            case "level-missing" -> Files.delete(level);
            case "level-damaged" -> Files.write(level,new byte[]{31,(byte)139,8,0});
            case "backup-missing" -> Files.delete(backup);
            case "backup-older" -> Files.write(backup,f.priorLevel);
            case "backup-unknown" -> Files.write(backup,changedLevel(f.backup));
            case "clock-alias","clock-type","clock-default","clock-nonfinite","clock-extra","clock-missing-name" -> Files.write(clock,changedClock(f,kind));
            case "clock-missing" -> Files.delete(clock);
            case "clock-empty" -> Files.write(clock,new byte[0]);
            case "journal-level-only","journal-clock-only","journal-mixed","journal-level-change","journal-unknown" -> rewrite(f,kind);
            case "all" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-100","-all")));
            case "pin" -> Files.writeString(Files.createDirectories(f.world.resolve("storage")).resolve("pin.txt"),PIN);
            case "backup-during-cut","level-during-cut" -> {
                var p=preview(f);attempt=begin(f);
                try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
                    var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
                    reject(()->StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                        check(target.equals(clock),"unexpected differing level/backup publication");
                        Files.write(kind.equals("backup-during-cut")?backup:level,kind.equals("backup-during-cut")?f.priorLevel:f.backup);
                    },selection));
                }
                check(Arrays.equals(f.first,Files.readAllBytes(clock)),"clock changed after concurrent level/backup witness drift");
                split(f,attempt);
            }
            case "unknown-current","unknown-retained-level","backup-resume","backup-kept","unknown-after-apply","lost-before-image","changed-before-image","witness" -> {
                var p=preview(f);attempt=begin(f);
                if(kind.equals("unknown-current"))Files.write(clock,changedClock(f,kind));
                else if(kind.equals("unknown-retained-level"))Files.write(level,f.backup);
                else if(kind.equals("backup-resume"))Files.write(backup,f.priorLevel);
                else if(kind.equals("backup-kept"))Files.write(Files.createDirectories(attempt.resolve("replaced")).resolve(CLOCK_BACKUP),f.backup);
                else if(kind.equals("witness")){
                    var file=attempt.resolve("timed-past.bin");
                    Files.writeString(file,Files.readString(file).replace(SavedWorldWritePlan.digest(f.backup),SavedWorldWritePlan.digest(f.priorLevel)));
                }else{
                    apply(f,p,attempt,false);var kept=attempt.resolve("replaced").resolve(CLOCK_BANK);
                    if(kind.equals("lost-before-image"))Files.move(kept,parent.resolve("kept.dat"));
                    else if(kind.equals("changed-before-image"))Files.write(kept,f.last);
                    else Files.write(clock,changedClock(f,kind));
                }
                split(f,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var current=new LinkedHashMap<String,byte[]>();for(var key:List.of(CLOCK_LEVEL,CLOCK_BACKUP,CLOCK_BANK))if(Files.exists(f.world.resolve(key)))current.put(key,Files.readAllBytes(f.world.resolve(key)));
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,parent.resolve("private"),"world",120));
            check(Files.notExists(parent.resolve("private")),"refusal made private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(var key:List.of(CLOCK_LEVEL,CLOCK_BACKUP,CLOCK_BANK)){
            var path=f.world.resolve(key);check(current.containsKey(key)==Files.exists(path),"refused metadata presence changed");
            if(current.containsKey(key))check(Arrays.equals(current.get(key),Files.readAllBytes(path)),"refused metadata changed");
        }
        check(Arrays.equals(journal,Files.readAllBytes(log)),"refused journal changed");
        for(var row:f.untouched.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(row.getKey()))),"refused metadata changed unrelated physical files");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported timed clock cut admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
