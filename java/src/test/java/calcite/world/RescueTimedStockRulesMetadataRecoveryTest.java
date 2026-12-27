package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.runtime.StockGameRuleCommands;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.TicketedStockWorld;
import calcite.world.PreparedOverworldEnvironment.Weather;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Actual grouped vegetation rule save after the newest level already reached disk. */
public final class RescueTimedStockRulesMetadataRecoveryTest {
    private static final String CLOCK_LEVEL="level.dat",CLOCK_BACKUP="level.dat_old",RULES_BANK="data/minecraft/game_rules.dat",CLOCK_BANK="data/minecraft/world_clocks.dat",WEATHER_BANK="data/minecraft/weather.dat";
    private static final String OVER="minecraft:overworld",LOG="journal-1.bin";
    private static final FileTime MARK=FileTime.fromMillis(99_000),BACKUP_TIME=FileTime.fromMillis(97_000),CLOCK_TIME=FileTime.fromMillis(96_000),WEATHER_TIME=FileTime.fromMillis(95_000);
    private static final String PIN="calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n";
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] level,byte[] backup,
                           byte[] priorLevel,byte[] first,byte[] last,Map<String,byte[]> untouched,List<String> older){}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-timed-rules-metadata");
        try{
            for(long time:List.of(98_000L,99_000L,100_000L))direct(root.resolve("time-"+time),time);
            verifySingle(root.resolve("single-checkpoint"));
            resumed(root.resolve("resume-current"),false,false);
            resumed(root.resolve("resume-resurfaced"),false,true);
            resumed(root.resolve("resume-partial"),true,false);
            for(String kind:List.of("level-earlier","level-equal","level-prior","level-foreign","level-missing","level-damaged",
                    "backup-missing","backup-older","backup-unknown","rules-type","rules-boolean-type","rules-boolean-value",
                    "rules-extra","rules-missing-field","rules-alias","rules-feature","rules-range","rules-authority","rules-missing","rules-empty","journal-level-only","journal-rules-only",
                    "journal-mixed","journal-cross-family","journal-reversed","journal-dimension-path","journal-level-change","journal-feature-level","journal-authority","journal-unknown","all","pin","unknown-current","unknown-retained-level",
                    "backup-resume","backup-kept","unknown-after-apply","lost-before-image","changed-before-image","witness",
                    "backup-during-cut","level-during-cut","rules-during-cut"))
                refused(root.resolve(kind),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedStockRulesMetadataRecoveryTest: two actual grouped vegetation-rule checkpoints + single-header prior, exact newest already-later level/previous backup witnesses, clean untouched clocks/weather, earlier/equal/later rules, copy/cold/resumed actual publication, 43 strict integrity controls");
    }
    private static Map<String,byte[]> untouched(Path world)throws IOException{
        var out=new LinkedHashMap<String,byte[]>();
        for(String key:List.of(CLOCK_BANK,WEATHER_BANK,"data/minecraft/world_gen_settings.dat","data/minecraft/world_border.dat",
                "dimensions/minecraft/overworld/region/r.0.0.mca"))
            out.put(key,Files.readAllBytes(world.resolve(key)));
        return out;
    }
    private static final PreparedCohortService.Player PLAYER=new PreparedCohortService.Player(new UUID(3,4),"fixture",71,OVER,null,0,20,5,0,20);
    private static final PreparedCohortService.CommandAccess ACCESS=(peers,stack,count)->{throw new AssertionError("unexpected item grant");};
    private static void warm(Path world)throws Exception{
        SavedWorldStartTest.setUp(world);
        StockWeatherPersistence.capture(world.resolve(WEATHER_BANK),Map.of()).checkpoint(
                new SavedWorldWeather.Banks(new Weather(2,3,4,false,false,true),Map.of()),()->{});
        // Materialize all ordinary stock rule defaults and current
        // clocks through their actual owner before the marked journal.
        try(var owner=SavedWorldStart.open(world)){
            var save=owner.prepareStockClockSave();var start=save.start();save.bindRules(owner.stockGameRules());
            save.checkpoint(start.metadata().time()+1,start.clocks().tick(true,true),25000,null);
        }
        Files.setLastModifiedTime(world.resolve(CLOCK_BANK),CLOCK_TIME);
        Files.setLastModifiedTime(world.resolve(WEATHER_BANK),WEATHER_TIME);
    }
    private static void command(TicketedStockWorld.MultiDimension world,StockGameRules rules,String command)throws IOException{
        check(StockGameRuleCommands.execute(command,2,false,PLAYER,world,ACCESS,rules).isPresent(),"actual stock gamerule command refused");
    }
    private static CompoundTag expected(CompoundTag original,int speed,boolean vines,int snow){
        var fields=new LinkedHashMap<>(original.children());
        fields.put("minecraft:random_tick_speed",new IntTag(speed));
        fields.put("minecraft:spread_vines",new ByteTag((byte)(vines?1:0)));
        fields.put("minecraft:max_snow_accumulation_height",new IntTag(snow));
        return new CompoundTag(fields);
    }
    private static Fixture fixture(Path parent,long rulesTime)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        warm(world);
        byte[] priorLevel=Files.readAllBytes(world.resolve(CLOCK_LEVEL)),originalClock=Files.readAllBytes(world.resolve(CLOCK_BANK)),
                originalWeather=Files.readAllBytes(world.resolve(WEATHER_BANK));
        var originalRules=data(Files.readAllBytes(world.resolve(RULES_BANK)));
        byte[] first,last,level,backup;
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);
            var live=StockClockAliasSaveTest.openRealms(world,owner)){
            var save=owner.prepareStockClockSave();var start=save.start();var clean=start.clocks();
            var rules=owner.stockGameRules();live.bindRules(rules);save.bindRules(rules);
            check(!clean.global().dirty()&&clean.overrides().isEmpty()&&!rules.needsInitialSave()
                    &&rules.snapshot().values().size()==58,"ordinary stock game rule owner is not ready");
            // Existing command permission is unchanged, and the real
            // command tree's numeric range still refuses invalid input.
            check(StockGameRuleCommands.execute("gamerule command_blocks_work false",1,true,PLAYER,live,ACCESS,rules).isEmpty()
                    &&StockGameRuleCommands.execute("gamerule max_snow_accumulation_height 9",2,true,PLAYER,live,ACCESS,rules).isEmpty()
                    &&rules.snapshot().pack().equals(originalRules),"unsupported rule command mutated owner");
            command(live,rules,"gamerule random_tick_speed 7");
            command(live,rules,"gamerule spread_vines false");
            command(live,rules,"gamerule max_snow_accumulation_height 3");
            var a=expected(originalRules,7,false,3);check(rules.snapshot().pack().equals(a),"first actual rule snapshot differs");
            owner.rescueTick(11);save.checkpoint(start.metadata().time()+1,clean,30001,null);
            first=Files.readAllBytes(world.resolve(RULES_BANK));byte[] firstLevel=Files.readAllBytes(world.resolve(CLOCK_LEVEL));
            check(Arrays.equals(priorLevel,Files.readAllBytes(world.resolve(CLOCK_BACKUP))),"first stock level backup differs");
            command(live,rules,"gamerule random_tick_speed 0");
            command(live,rules,"gamerule spread_vines true");
            command(live,rules,"gamerule max_snow_accumulation_height 8");
            var b=expected(originalRules,0,true,8);check(rules.snapshot().pack().equals(b),"second actual rule snapshot differs");
            owner.rescueTick(21);save.checkpoint(start.metadata().time()+2,clean,30002,null);
            last=Files.readAllBytes(world.resolve(RULES_BANK));level=Files.readAllBytes(world.resolve(CLOCK_LEVEL));
            backup=Files.readAllBytes(world.resolve(CLOCK_BACKUP));
            check(Arrays.equals(firstLevel,backup),"real newest level backup is not immediately preceding primary");
            check(data(first).equals(a)&&data(last).equals(b),"actual rule owner bytes differ");
            check(!clean.global().dirty()&&Files.getLastModifiedTime(world.resolve(CLOCK_BANK)).equals(CLOCK_TIME)
                    &&Arrays.equals(originalClock,Files.readAllBytes(world.resolve(CLOCK_BANK)))
                    &&Files.getLastModifiedTime(world.resolve(WEATHER_BANK)).equals(WEATHER_TIME)
                    &&Arrays.equals(originalWeather,Files.readAllBytes(world.resolve(WEATHER_BANK))),"isolated rule checkpoint touched clock/weather");
        }
        Path log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        var parsed=RescueJournalFrames.read(journal);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==2,"actual complete stock rules journal differs");
        for(int i=0;i<2;i++){
            var row=parsed.batches().get(i).records();
            check(row.size()==2&&row.get(0).key().equals(CLOCK_LEVEL)&&row.get(1).key().equals(RULES_BANK),"rule cut was not real level-first paired saver");
            check(Arrays.equals(row.get(0).payload(),i==0?backup:level)&&Arrays.equals(row.get(1).payload(),i==0?first:last),"journal not actual paired physical bodies");
        }
        check(parsed.header().levelHash().equals(SavedWorldWritePlan.digest(priorLevel)),"original actual level hash missing");
        // Native physical cut after latest level+backup publication, before
        // the matching rule file. The newest complete actual source journal
        // remains unchanged. Selection must keep the exact level image.
        Files.write(world.resolve(RULES_BANK),first);Files.setLastModifiedTime(world.resolve(RULES_BANK),FileTime.fromMillis(rulesTime));
        Files.setLastModifiedTime(world.resolve(CLOCK_LEVEL),FileTime.fromMillis(100_000));
        Files.setLastModifiedTime(world.resolve(CLOCK_BACKUP),BACKUP_TIME);
        var mark=world.resolve("rescue-past-"+parsed.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        var older=rulesTime>MARK.toMillis()?List.of(CLOCK_LEVEL,RULES_BANK):List.of(CLOCK_LEVEL);
        return new Fixture(world,logs,log,mark,journal,level,backup,priorLevel,first,last,untouched(world),older);
    }
    private static void verifySingle(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        warm(world);
        byte[] prior=Files.readAllBytes(world.resolve(CLOCK_LEVEL)),first=Files.readAllBytes(world.resolve(RULES_BANK)),
                originalClock=Files.readAllBytes(world.resolve(CLOCK_BANK)),originalWeather=Files.readAllBytes(world.resolve(WEATHER_BANK));
        byte[] level,last;
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);
            var live=StockClockAliasSaveTest.openRealms(world,owner)){
            var save=owner.prepareStockClockSave();var start=save.start();var rules=owner.stockGameRules();
            live.bindRules(rules);save.bindRules(rules);
            command(live,rules,"gamerule random_tick_speed 17");
            command(live,rules,"gamerule max_snow_accumulation_height 0");
            owner.rescueTick(22);save.checkpoint(start.metadata().time()+1,start.clocks(),30002,null);
            level=Files.readAllBytes(world.resolve(CLOCK_LEVEL));last=Files.readAllBytes(world.resolve(RULES_BANK));
            check(Arrays.equals(prior,Files.readAllBytes(world.resolve(CLOCK_BACKUP))),"single real immediate prior backup differs");
            check(!start.clocks().global().dirty()&&Files.getLastModifiedTime(world.resolve(CLOCK_BANK)).equals(CLOCK_TIME)
                    &&Arrays.equals(originalClock,Files.readAllBytes(world.resolve(CLOCK_BANK)))
                    &&Files.getLastModifiedTime(world.resolve(WEATHER_BANK)).equals(WEATHER_TIME)&&
                    Arrays.equals(originalWeather,Files.readAllBytes(world.resolve(WEATHER_BANK))),"rules changed clean clock/weather");
        }
        var log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log);var read=RescueJournalFrames.read(journal);
        check(read.problem()==null&&read.torn()==0&&read.batches().size()==1&&
                read.header().levelHash().equals(SavedWorldWritePlan.digest(prior)),"single physical header does not bind prior level");
        var records=read.batches().getFirst().records();
        check(records.size()==2&&records.get(0).key().equals(CLOCK_LEVEL)&&records.get(1).key().equals(RULES_BANK)
                &&Arrays.equals(records.get(0).payload(),level)&&Arrays.equals(records.get(1).payload(),last),"single actual pair differs");
        Files.write(world.resolve(RULES_BANK),first);Files.setLastModifiedTime(world.resolve(RULES_BANK),FileTime.fromMillis(98_000));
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
        check(p.files()==(f.older.contains(RULES_BANK)?0:1)&&p.records()==0&&p.older().equals(f.older),"native retained level/rules choice differs");
        check(p.timedFiles().equals(Map.of(CLOCK_LEVEL,SavedWorldWritePlan.digest(f.level),CLOCK_BACKUP,SavedWorldWritePlan.digest(f.backup),
                RULES_BANK,SavedWorldWritePlan.digest(f.first))),"rules-level+backup raw witnesses differ");
        return p;
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        byte[] expected=f.older.contains(RULES_BANK)?f.first:f.last;
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve(CLOCK_LEVEL))),"rules cut rewrote level body");
        check(Arrays.equals(f.backup,Files.readAllBytes(world.resolve(CLOCK_BACKUP)))&&
                (!world.equals(f.world)||Files.getLastModifiedTime(world.resolve(CLOCK_BACKUP)).equals(BACKUP_TIME)),"rules cut rewrote level backup");
        check(Arrays.equals(expected,Files.readAllBytes(world.resolve(RULES_BANK))),"cold exact game rule bank differs");
        var rules=owner.stockGameRules();var loaded=data(expected);
        check(!rules.needsInitialSave()&&rules.snapshot().values().size()==58&&rules.snapshot().pack().equals(loaded),
                "cold actual ordinary game rule state differs");
        check(!owner.stockClockStart().clocks().global().dirty()&&
                (!world.equals(f.world)||Files.getLastModifiedTime(world.resolve(CLOCK_BANK)).equals(CLOCK_TIME)),
                "rule recovery dirtied or rewrote clocks");
        check(!owner.stockWeatherStart().shared().dirty()&&
                (!world.equals(f.world)||Files.getLastModifiedTime(world.resolve(WEATHER_BANK)).equals(WEATHER_TIME)),
                "rule recovery dirtied or rewrote weather");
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
        var witness=Files.readString(archive.resolve("timed-past.bin"));
        check(witness.contains("clock-metadata-sha256=")&&witness.contains("game-rules-sha256="),"shared metadata/rules witness checksum missing");
        for(var row:Map.of(CLOCK_LEVEL,f.level,CLOCK_BACKUP,f.backup).entrySet())
            check(witness.contains("clock="+SavedWorldWritePlan.digest(row.getValue())+" "+row.getKey()+"\n"),"level metadata raw witness row differs");
        check(witness.contains("rule="+SavedWorldWritePlan.digest(f.first)+" "+RULES_BANK+"\n"),"game rule raw witness row differs");
        for(var row:Map.of(CLOCK_LEVEL,f.level,RULES_BANK,f.first).entrySet())
            check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("replaced").resolve(row.getKey()))),"retained level or rules before-image differs");
        check(Files.notExists(archive.resolve("replaced").resolve(CLOCK_BACKUP)),"level backup is not a replacement target");
        return archive;
    }
    private static void direct(Path parent,long rulesTime)throws Exception{
        var f=fixture(parent,rulesTime);preview(f);var copy=parent.resolve("private");
        check(OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",120).files()==(f.older.contains(RULES_BANK)?0:1),"private rule count");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        check(Arrays.equals(f.first,Files.readAllBytes(f.world.resolve(RULES_BANK)))&&Arrays.equals(f.journal,Files.readAllBytes(f.log)),"private rule recovery changed source");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));
            check(attempt!=null,"rules attempt absent");return attempt;
        }
    }
    private static void apply(Fixture f,StockRescueReplay.Preview p,Path attempt,boolean interrupt)throws Exception{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);keep.setAccessible(true);
            var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
            try{
                var report=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                    // The only differing rules file has been physically
                    // published when the retained level is kept for
                    // the final marked re-sync. Interrupt there.
                    if(interrupt&&target.equals(f.world.resolve(CLOCK_LEVEL)))throw new IOException("fixture interrupted after rules publication");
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
        check(Arrays.equals(f.last,Files.readAllBytes(f.world.resolve(RULES_BANK))),"actual rules publication missing before cut");
        if(resurfaced){Files.write(f.world.resolve(RULES_BANK),f.first);Files.setLastModifiedTime(f.world.resolve(RULES_BANK),FileTime.fromMillis(200_000));}
        split(f,attempt);start(f);var archived=archive(f);
        check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resumed rules witness changed");
    }
    private static byte[] packed(CompoundTag data)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data)))));
    }
    private static byte[] changedRules(Fixture f,String kind)throws IOException{
        var fields=new LinkedHashMap<>(data(f.first).children());
        switch(kind){
            case "rules-type" -> fields.put("minecraft:random_tick_speed",new LongTag(5));
            case "rules-boolean-type" -> fields.put("minecraft:spread_vines",new IntTag(1));
            case "rules-boolean-value" -> fields.put("minecraft:spread_vines",new ByteTag((byte)2));
            case "rules-extra" -> fields.put("foreign:unknown",new IntTag(1));
            case "rules-missing-field" -> fields.remove("minecraft:advance_weather");
            case "rules-alias" -> fields.put("spread_vines",fields.remove("minecraft:spread_vines"));
            case "rules-feature" -> fields.put("minecraft:max_minecart_speed",new IntTag(8));
            case "rules-range" -> fields.put("minecraft:max_snow_accumulation_height",new IntTag(9));
            case "rules-authority","journal-authority","rules-during-cut" -> fields.put("minecraft:command_blocks_work",new ByteTag((byte)0));
            case "unknown-current","unknown-after-apply" -> fields.put("minecraft:random_tick_speed",new IntTag(101));
            default -> throw new AssertionError(kind);
        }
        return packed(new CompoundTag(fields));
    }
    private static byte[] changedLevel(byte[] original)throws IOException{
        var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(original),NbtCodec.DEFAULT_LIMITS);
        var fields=new LinkedHashMap<>(((CompoundTag)((CompoundTag)doc.tag()).children().get("Data")).children());
        fields.put("LevelName",new StringTag("Foreign immutable world"));
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(Map.of("Data",new CompoundTag(fields))))));
    }
    private static byte[] featureLevel(byte[] original)throws IOException{
        var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(original),NbtCodec.DEFAULT_LIMITS);
        var fields=new LinkedHashMap<>(((CompoundTag)((CompoundTag)doc.tag()).children().get("Data")).children());
        fields.put("enabled_features",new ListTag(8,List.of(new StringTag("minecraft:vanilla"),new StringTag("minecraft:minecart_improvements"))));
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(Map.of("Data",new CompoundTag(fields))))));
    }
    private static void rewrite(Fixture f,String kind)throws IOException{
        var parsed=RescueJournalFrames.read(f.journal);Files.delete(f.log);
        try(var out=RescueJournalFile.create(f.log,parsed.header())){
            for(var frame:parsed.batches()){
                var rows=new ArrayList<>(frame.records());
                switch(kind){
                    case "journal-level-only" -> rows.removeIf(row->row.key().equals(RULES_BANK));
                    case "journal-rules-only" -> rows.removeIf(row->row.key().equals(CLOCK_LEVEL));
                    case "journal-mixed" -> rows.add(new RescueJournalFrames.Record(1,frame.tick(),"data/minecraft/stopwatches.dat",packed(new CompoundTag(Map.of("stopwatches",new CompoundTag(Map.of()))))));
                    case "journal-level-change" -> {}
                    case "journal-feature-level" -> rows.set(0,new RescueJournalFrames.Record(1,frame.tick(),CLOCK_LEVEL,featureLevel(rows.getFirst().payload())));
                    case "journal-authority" -> {if(frame.sequence()==2)rows.set(1,new RescueJournalFrames.Record(1,frame.tick(),RULES_BANK,changedRules(f,"journal-authority")));}
                    case "journal-unknown" -> {
                        if(frame.sequence()==2)rows.set(1,new RescueJournalFrames.Record(1,frame.tick(),RULES_BANK,changedRules(f,"rules-boolean-value")));
                    }
                    case "journal-cross-family" -> {
                        if(frame.sequence()==2)rows.set(1,new RescueJournalFrames.Record(1,frame.tick(),CLOCK_BANK,f.untouched.get(CLOCK_BANK)));
                    }
                    case "journal-reversed" -> Collections.swap(rows,0,1);
                    case "journal-dimension-path" -> rows.set(1,new RescueJournalFrames.Record(1,frame.tick(),
                            "dimensions/minecraft/overworld/data/minecraft/world_border.dat",f.last));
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
        var level=f.world.resolve(CLOCK_LEVEL);var backup=f.world.resolve(CLOCK_BACKUP);var clock=f.world.resolve(RULES_BANK);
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
            case "rules-type","rules-boolean-type","rules-boolean-value","rules-extra","rules-missing-field","rules-alias","rules-feature","rules-range","rules-authority" -> Files.write(clock,changedRules(f,kind));
            case "rules-missing" -> Files.delete(clock);
            case "rules-empty" -> Files.write(clock,new byte[0]);
            case "journal-level-only","journal-rules-only","journal-mixed","journal-cross-family","journal-reversed","journal-dimension-path","journal-level-change","journal-feature-level","journal-authority","journal-unknown" -> rewrite(f,kind);
            case "all" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-100","-all")));
            case "pin" -> Files.writeString(Files.createDirectories(f.world.resolve("storage")).resolve("pin.txt"),PIN);
            case "backup-during-cut","level-during-cut","rules-during-cut" -> {
                var p=preview(f);attempt=begin(f);
                try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
                    var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
                    reject(()->StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                        check(target.equals(clock),"unexpected differing level/backup publication");
                        if(kind.equals("rules-during-cut"))Files.write(clock,changedRules(f,kind));
                        else Files.write(kind.equals("backup-during-cut")?backup:level,kind.equals("backup-during-cut")?f.priorLevel:f.backup);
                    },selection));
                }
                check(Arrays.equals(kind.equals("rules-during-cut")?changedRules(f,kind):f.first,Files.readAllBytes(clock)),
                        "rules changed after concurrent metadata/authority drift");
                split(f,attempt);
            }
            case "unknown-current","unknown-retained-level","backup-resume","backup-kept","unknown-after-apply","lost-before-image","changed-before-image","witness" -> {
                var p=preview(f);attempt=begin(f);
                if(kind.equals("unknown-current"))Files.write(clock,changedRules(f,kind));
                else if(kind.equals("unknown-retained-level"))Files.write(level,f.backup);
                else if(kind.equals("backup-resume"))Files.write(backup,f.priorLevel);
                else if(kind.equals("backup-kept"))Files.write(Files.createDirectories(attempt.resolve("replaced")).resolve(CLOCK_BACKUP),f.backup);
                else if(kind.equals("witness")){
                    var file=attempt.resolve("timed-past.bin");
                    Files.writeString(file,Files.readString(file).replace(SavedWorldWritePlan.digest(f.backup),SavedWorldWritePlan.digest(f.priorLevel)));
                }else{
                    apply(f,p,attempt,false);var kept=attempt.resolve("replaced").resolve(RULES_BANK);
                    if(kind.equals("lost-before-image"))Files.move(kept,parent.resolve("kept.dat"));
                    else if(kind.equals("changed-before-image"))Files.write(kept,f.last);
                    else Files.write(clock,changedRules(f,kind));
                }
                split(f,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var current=new LinkedHashMap<String,byte[]>();for(var key:List.of(CLOCK_LEVEL,CLOCK_BACKUP,RULES_BANK))if(Files.exists(f.world.resolve(key)))current.put(key,Files.readAllBytes(f.world.resolve(key)));
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,parent.resolve("private"),"world",120));
            check(Files.notExists(parent.resolve("private")),"refusal made private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(var key:List.of(CLOCK_LEVEL,CLOCK_BACKUP,RULES_BANK)){
            var path=f.world.resolve(key);check(current.containsKey(key)==Files.exists(path),"refused metadata presence changed");
            if(current.containsKey(key))check(Arrays.equals(current.get(key),Files.readAllBytes(path)),"refused metadata changed");
        }
        check(Arrays.equals(journal,Files.readAllBytes(log)),"refused journal changed");
        for(var row:f.untouched.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(row.getKey()))),"refused metadata changed unrelated physical files");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported timed rules cut admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
