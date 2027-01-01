package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.*;
import java.util.*;

/** Actual grouped clock/rule level owner plus existing saved-data and
 * UUID primary callbacks under one ordinary saver, CAL-3121/D2667. */
public final class RescueTimedCompleteFileCohortTest {
    private static final String LEVEL="level.dat",BACKUP="level.dat_old",RULES="data/minecraft/game_rules.dat",
            CLOCK="data/minecraft/world_clocks.dat",COMMAND="data/minecraft/command_storage.dat",
            SCHEDULE="data/minecraft/scheduled_events.dat",RNG="data/minecraft/random_sequences.dat",WATCH="data/minecraft/stopwatches.dat",LOG="journal-1.bin";
    private static final UUID A=new UUID(2953,11),B=new UUID(2953,12);
    private static final List<UUID> PLAYERS=List.of(A,B);
    private static final List<String> KEYS=List.of(LEVEL,RULES,CLOCK,COMMAND,SCHEDULE,RNG,WATCH,key(A),key(B));
    private static final FileTime MARK=FileTime.fromMillis(100_000),EARLY=FileTime.from(Instant.ofEpochSecond(99,999_012_345)),LATER=FileTime.from(Instant.ofEpochSecond(100,123_456_789));
    private static final Set<String> MIXED=Set.of(LEVEL,CLOCK,RNG,key(B));
    private record Image(byte[] bytes,FileTime time,Object inode){}
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] base,
                           Map<String,byte[]> prior,Map<String,byte[]> next,Map<String,Image> originals,
                           Image backup,Map<String,Image> untouched,Set<String> retained){}
    private static String key(UUID id){return "players/data/"+id+".dat";}
    private static CompoundTag number(int n){return new CompoundTag(Map.of("turn",new IntTag(n)));}
    private static CompoundTag player(UUID id,int marker){
        long a=id.getMostSignificantBits(),b=id.getLeastSignificantBits();
        return PlayerSaveFiles.withPose(new CompoundTag(Map.of("UUID",new IntArrayTag(new int[]{(int)(a>>>32),(int)a,(int)(b>>>32),(int)b}),
                "fixture",new IntTag(marker),"SelectedItemSlot",new IntTag(marker%9))),"minecraft:overworld",
                new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(0,0));
    }
    private static StockWorldRescue journal(SavedWorldStart owner)throws Exception{
        var field=SavedWorldStart.class.getDeclaredField("rescue");field.setAccessible(true);
        return (StockWorldRescue)field.get(owner);
    }
    private static Image image(Path path)throws IOException{
        var attr=Files.readAttributes(path,BasicFileAttributes.class);
        return new Image(Files.readAllBytes(path),attr.lastModifiedTime(),attr.fileKey());
    }
    private static boolean same(Image a,Image b,boolean inode){
        return Arrays.equals(a.bytes,b.bytes)&&a.time.equals(b.time)&&(!inode||Objects.equals(a.inode,b.inode));
    }
    private static Fixture source(Path root)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        var files=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
        for(UUID id:PLAYERS)files.save(id,player(id,1));
        byte[] base=Files.readAllBytes(world.resolve(LEVEL));
        var prior=new LinkedHashMap<String,byte[]>();var next=new LinkedHashMap<String,byte[]>();
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var rescue=journal(owner);var saver=owner.prepareStockClockSave();var clocks=saver.start();
            var rules=owner.stockGameRules();saver.bindRules(rules);
            var command=owner.stockCommandStorage(world);var schedule=owner.prepareStockFunctionSchedule();
            var rng=owner.prepareStockRandomSequences();var watch=owner.prepareStockStopwatches();
            var playerSources=new LinkedHashMap<UUID,PlayerSaveFiles.CheckpointSource>();
            var banks=clocks.clocks();
            for(int round=0;round<2;round++){
                int at=10+round*10;var captured=round==0?prior:next;
                check(rules.set("random_tick_speed",round==0?7:17),"actual game rule change refused");
                banks=banks.tick(true,true);
                owner.rescueTick(at);saver.checkpoint(clocks.metadata().time()+round+1,banks,30_001+round,null);
                for(String key:KEYS.subList(0,3))captured.put(key,Files.readAllBytes(world.resolve(key)));
                owner.rescueTick(at+1);command.write("minecraft","fixture",number(round+1));captured.put(COMMAND,Files.readAllBytes(world.resolve(COMMAND)));
                schedule.events().schedule("fixture:turn"+round,150+round,new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"fixture:turn"+round));
                owner.rescueTick(at+2);schedule.checkpoint();captured.put(SCHEDULE,Files.readAllBytes(world.resolve(SCHEDULE)));
                rng.values().draw("minecraft:fixture",1000);owner.rescueTick(at+3);rng.checkpoint();captured.put(RNG,Files.readAllBytes(world.resolve(RNG)));
                watch.handedMillis(1000+round*250);
                check(watch.create("minecraft:lap"+round),"actual stopwatch create refused");
                owner.rescueTick(at+4);watch.checkpoint();captured.put(WATCH,Files.readAllBytes(world.resolve(WATCH)));
                for(int i=0;i<PLAYERS.size();i++){
                    UUID id=PLAYERS.get(i);int savedTick=at+5+i;
                    var prepared=PlayerSaveFiles.prepareCheckpoint(round==0?files.captureCheckpoint(id).source():playerSources.get(id),player(id,(round+1)*10+i));
                    playerSources.put(id,files.publishCheckpoint(prepared,()->rescue.playerCheckpoint(id,prepared.bytes(),null,null,savedTick)));
                    captured.put(key(id),Files.readAllBytes(world.resolve(key(id))));
                }
            }
        }
        Path log=logs.resolve(LOG);byte[] raw=Files.readAllBytes(log);
        var parsed=RescueJournalFrames.read(raw);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==14&&parsed.header().levelHash().equals(SavedWorldWritePlan.digest(base)),
                "actual clock/rule + saved data + UUID frames differ");
        for(int round=0;round<2;round++){
            var expect=round==0?prior:next;var seen=new ArrayList<String>();
            for(int i=0;i<7;i++){
                var records=parsed.batches().get(round*7+i).records();
                check(records.size()==(i==0?3:1),"actual level/rule/clock batch was not grouped");
                for(var row:records){seen.add(row.key());check(Arrays.equals(expect.get(row.key()),row.payload()),"actual physical body not journaled");}
            }
            check(seen.equals(KEYS),"actual file source order differs: "+seen);
        }
        for(String key:KEYS)check(!Arrays.equals(prior.get(key),next.get(key)),"ambiguous actual prior/latest body: "+key);
        var backup=world.resolve(BACKUP);check(Arrays.equals(Files.readAllBytes(backup),prior.get(LEVEL)),"actual previous level isn't exact first metadata body");
        Files.setLastModifiedTime(backup,EARLY);
        var mark=world.resolve("rescue-past-"+parsed.header().id()+"-101");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,raw,base,prior,next,Map.of(),image(backup),untouched(world),Set.of());
    }
    private static Map<String,Image> untouched(Path world)throws IOException{
        var result=new LinkedHashMap<String,Image>();
        for(String key:List.of("data/minecraft/world_gen_settings.dat","data/minecraft/weather.dat","dimensions/minecraft/overworld/region/r.0.0.mca",key(A)+"_old",key(B)+"_old"))
            if(Files.exists(world.resolve(key)))result.put(key,image(world.resolve(key)));
        return result;
    }
    private static Fixture clone(Fixture f,Path root,Set<String> retained)throws IOException{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue"));
        try(var walk=Files.walk(f.world)){for(var item:walk.sorted().toList()){
            Path target=world.resolve(f.world.relativize(item));if(Files.isDirectory(item))Files.createDirectories(target);else Files.copy(item,target,StandardCopyOption.COPY_ATTRIBUTES);
        }}
        Path log=logs.resolve(LOG);Files.write(log,f.journal);
        var originals=new LinkedHashMap<String,Image>();
        for(String key:KEYS){
            Path at=world.resolve(key);Files.write(at,(retained.contains(key)?f.next:f.prior).get(key));
            Files.setLastModifiedTime(at,retained.contains(key)?LATER:KEYS.indexOf(key)%2==0?EARLY:MARK);
            originals.put(key,image(at));
        }
        return new Fixture(world,logs,log,world.resolve(f.mark.getFileName()),f.journal,f.base,f.prior,f.next,originals,
                image(world.resolve(BACKUP)),untouched(world),Set.copyOf(retained));
    }
    private static String proof(Image source){
        var at=source.time.toInstant();return "primary:"+at.getEpochSecond()+":"+at.getNano()+":"+SavedWorldWritePlan.digest(source.bytes);
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(!p.timedBackupPlayers()&&p.files()==KEYS.size()-f.retained.size()&&p.records()==0&&p.older().equals(KEYS.stream().filter(f.retained::contains).toList()),"complete file cohort native selection differs: "+p);
        check(p.timedFiles().size()==KEYS.size()+1&&RescueJournalPlan.retainedObservationDigest(f.backup.time,f.backup.bytes).equals(p.timedFiles().get(BACKUP)),"complete prior level backup witness absent");
        for(String key:KEYS)check(proof(f.originals.get(key)).equals(p.timedFiles().get(key)),"complete physical primary proof differs: "+key);
        return p;
    }
    private static CompoundTag data(byte[] bytes)throws IOException{
        return (CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(bytes),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner,boolean freshPublication)throws IOException{
        boolean inPlace=world.equals(f.world);
        for(String key:KEYS){
            var current=image(world.resolve(key));var initial=f.originals.get(key);
            check(Arrays.equals(f.next.get(key),current.bytes),"complete cohort current raw differs: "+key);
            if(f.retained.contains(key))check(initial.time.equals(current.time),"retained exact source instant changed: "+key);
            if(freshPublication&&initial.inode!=null)check(!Objects.equals(initial.inode,current.inode),"complete file was not freshly forced/published: "+key);
        }
        check(same(f.backup,image(world.resolve(BACKUP)),inPlace),"complete prior level backup changed");
        for(var entry:f.untouched.entrySet()){
            var observed=image(world.resolve(entry.getKey()));
            check(Arrays.equals(entry.getValue().bytes,observed.bytes)&&(!inPlace||same(entry.getValue(),observed,true)),"unrelated data/backup/terrain changed");
        }
        check(Files.exists(world.resolve("data/minecraft/weather.dat"))==f.untouched.containsKey("data/minecraft/weather.dat"),"unowned weather bank was created/deleted");
        check(owner.metadata().time()==12347&&owner.stockClockStart().clocks().global().pack().equals(data(f.next.get(CLOCK))),"cold level/clock reader differs");
        check(owner.stockGameRules().snapshot().pack().equals(data(f.next.get(RULES))),"cold rule reader differs");
        check(owner.stockCommandStorage(world).read("minecraft","fixture").equals(number(2)),"cold command data differs");
        check(owner.prepareStockFunctionSchedule().events().packed().equals(data(f.next.get(SCHEDULE))),"cold scheduled events differ");
        check(owner.prepareStockRandomSequences().values().packed().equals(data(f.next.get(RNG))),"cold RNG bank differs");
        var watches=owner.prepareStockStopwatches();watches.handedMillis(70_000);
        check(watches.elapsedMillis("minecraft:lap0").orElseThrow()==250&&watches.elapsedMillis("minecraft:lap1").orElseThrow()==0,"cold stopwatch bank differs");
        var players=PlayerSaveFiles.readOnly(world.resolve("players/data"));
        for(int i=0;i<PLAYERS.size();i++){var read=players.load(PLAYERS.get(i)).orElseThrow();check(read.from()==PlayerSaveFiles.From.CURRENT&&read.data().equals(player(PLAYERS.get(i),20+i)),"cold existing UUID differs");}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;try(var list=Files.list(f.logs)){archive=list.filter(p->p.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();}
        var witness=Files.readString(archive.resolve("timed-past.bin"));
        check(witness.contains("complete-files-sha256=")&&Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"complete original journal/selection archive missing");
        for(String key:KEYS){
            check(witness.contains("complete-file="+proof(f.originals.get(key))+" "+key+"\n")&&Arrays.equals(f.originals.get(key).bytes,Files.readAllBytes(archive.resolve("replaced").resolve(key))),"complete original before-image differs "+key);
        }
        check(Files.notExists(archive.resolve("replaced").resolve(BACKUP)),"read-only previous level became a replacement target");
        return archive;
    }
    private static void start(Fixture f,boolean fresh)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner,fresh);}
    }
    private static void direct(Fixture f)throws Exception{
        var p=preview(f);Path copy=f.world.resolveSibling("private");
        check(OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",150).files()==p.files(),"private complete file cohort count differs");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner,false);}
        for(String key:KEYS)check(same(f.originals.get(key),image(f.world.resolve(key)),true),"private copy changed source");
        start(f,true);archive(f);
    }
    private static StockRescueReplay.TimedSelection selection(StockRescueReplay.Preview p){
        return new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(p.older()),p.timedFiles(),p.timedOversizedNewer(),p.timedBackupPlayers());
    }
    private static void keep(Path world,Path attempt,Path target)throws IOException{
        try{var method=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);method.setAccessible(true);method.invoke(null,world,attempt.resolve("replaced"),target);}
        catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static Path active(Path logs)throws IOException{try(var list=Files.list(logs)){return list.filter(p->p.getFileName().toString().startsWith("recovering-")).findFirst().orElseThrow();}}
    private static void child(Path world,Path logs,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,logs,"world");byte[] raw=Files.readAllBytes(logs.resolve(LOG));
        try(var ch=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=ch.lock()){
            var attempt=NativeRecoveryAttempt.mark(world,logs,"world",lease,Map.of(LOG,raw));
            if(cut.equals("marked"))Runtime.getRuntime().halt(92);
            StockRescueReplay.applyOwnedTimedReport(world,lease,"world",Map.of(LOG,raw),150,target->{
                String key=world.relativize(target).toString().replace('\\','/');
                if(cut.equals("banks")&&key.equals(COMMAND)||cut.equals("first-uuid")&&key.equals(key(B)))Runtime.getRuntime().halt(92);
                keep(world,attempt,target);
            },selection(p));
            if(cut.equals("moved")){
                Files.move(logs.resolve(LOG),attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
                RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(logs);
            }
            Runtime.getRuntime().halt(92);
        }
    }
    private static Path halt(Fixture f,String cut)throws Exception{
        var child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-ea","-Xmx350m","-XX:ActiveProcessorCount=2",
                "-cp",System.getProperty("java.class.path"),RescueTimedCompleteFileCohortTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(child.waitFor(45,java.util.concurrent.TimeUnit.SECONDS)&&child.exitValue()==92,"actual complete cohort JVM cut missing: "+cut);
        return active(f.logs);
    }
    private static void resume(Fixture f,String cut)throws Exception{
        Path active=halt(f,cut);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),proof=Files.readAllBytes(active.resolve("timed-past.bin"));
        if(cut.equals("banks")||cut.equals("first-uuid")){
            check(Arrays.equals(f.next.get(RULES),Files.readAllBytes(f.world.resolve(RULES)))&&Arrays.equals(f.next.get(CLOCK),Files.readAllBytes(f.world.resolve(CLOCK))),"real level/rules/clock ordered cut missing");
            if(cut.equals("banks"))check(Arrays.equals(f.prior.get(COMMAND),Files.readAllBytes(f.world.resolve(COMMAND))),"command published before bank cut");
            else check(Arrays.equals(f.next.get(key(A)),Files.readAllBytes(f.world.resolve(key(A)))),"first UUID not published");
        }
        start(f,false);Path archived=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"complete resumed selection changed");
    }
    private static boolean physicalRefusal(Fixture f,String key)throws Exception{
        Path denied=f.world.resolve(key);Set<PosixFilePermission> mode;
        try{mode=Files.getPosixFilePermissions(denied);}catch(UnsupportedOperationException unavailable){return false;}
        try{
            Files.setPosixFilePermissions(denied,PosixFilePermissions.fromString("r--------"));
            if(Files.isWritable(denied))return false;
            reject(()->start(f,false));
            check(same(f.originals.get(key),image(denied),true)&&same(f.backup,image(f.world.resolve(BACKUP)),true),"protected primary or previous level changed");
            check(Files.isRegularFile(active(f.logs).resolve("timed-past.bin"))&&Arrays.equals(f.journal,Files.readAllBytes(f.log)),"physical refusal retired complete journal");
            check(Arrays.equals(f.next.get(RULES),Files.readAllBytes(f.world.resolve(RULES))),"previous accepted rule bank lost");
        }finally{Files.setPosixFilePermissions(denied,mode);}
        start(f,false);archive(f);check(mode.equals(Files.getPosixFilePermissions(denied)),"reissue changed access mode");return true;
    }
    private static final List<String> CONTROLS=List.of("missing-primary","unknown-primary","prior-is-later","latest-is-early","level-not-later","backup-drift","missing-before-image","foreign-before-image","wrong-published","same-tick","metadata-tick","split-metadata","other-key");
    private static void rewrite(Fixture f,String control)throws IOException{
        var parsed=RescueJournalFrames.read(f.journal);
        Files.delete(f.log);
        try(var out=RescueJournalFile.create(f.log,parsed.header())){
            for(var batch:parsed.batches()){
                var records=new ArrayList<>(batch.records());
                if(control.equals("same-tick")&&batch.tick()==22){
                    var row=records.getFirst();records.set(0,new RescueJournalFrames.Record(1,12,row.key(),row.payload()));
                }
                if(control.equals("metadata-tick")&&batch.tick()==20){
                    var row=records.getLast();records.set(records.size()-1,new RescueJournalFrames.Record(1,19,row.key(),row.payload()));
                }
                if(control.equals("split-metadata")&&batch.tick()==20){
                    out.append(20,records.subList(0,2));out.append(20,records.subList(2,3));continue;
                }
                out.append(batch.tick(),records);
            }
            if(control.equals("other-key"))out.append(40,List.of(new RescueJournalFrames.Record(1,40,"data/other/command_storage.dat",f.next.get(COMMAND))));
        }
    }
    private static void refused(Fixture f,String kind)throws Exception{
        Path active=null;
        switch(kind){
            case "missing-primary" -> Files.delete(f.world.resolve(WATCH));
            case "unknown-primary" -> Files.write(f.world.resolve(COMMAND),f.next.get(RNG));
            case "prior-is-later" -> Files.setLastModifiedTime(f.world.resolve(WATCH),LATER);
            case "latest-is-early" -> Files.setLastModifiedTime(f.world.resolve(RNG),EARLY);
            case "level-not-later" -> Files.setLastModifiedTime(f.world.resolve(LEVEL),MARK);
            case "backup-drift" -> {active=halt(f,"marked");Files.setLastModifiedTime(f.world.resolve(BACKUP),FileTime.from(EARLY.toInstant().plusNanos(1)));}
            case "missing-before-image","foreign-before-image","wrong-published" -> {
                active=halt(f,"moved");Path kept=active.resolve("replaced").resolve(COMMAND);
                if(kind.equals("missing-before-image"))Files.delete(kept);
                else if(kind.equals("foreign-before-image"))Files.write(kept,f.next.get(COMMAND));
                else Files.write(f.world.resolve(COMMAND),f.next.get(RNG));
            }
            case "same-tick","metadata-tick","split-metadata","other-key" -> rewrite(f,kind);
            default -> throw new AssertionError(kind);
        }
        var observed=new LinkedHashMap<String,Image>();for(String key:KEYS)if(Files.exists(f.world.resolve(key)))observed.put(key,image(f.world.resolve(key)));
        var backup=image(f.world.resolve(BACKUP));Path journal=Files.exists(f.log)?f.log:active.resolve(LOG);byte[] raw=Files.readAllBytes(journal);
        if(active==null)reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        check(Arrays.equals(raw,Files.readAllBytes(journal))&&same(backup,image(f.world.resolve(BACKUP)),true),"refused complete source changed journal/backup");
        for(String key:KEYS)check(observed.containsKey(key)==Files.exists(f.world.resolve(key))&&(!observed.containsKey(key)||same(observed.get(key),image(f.world.resolve(key)),true)),"refused complete source changed file "+key);
    }
    private static void replaceSameInode(Path at)throws IOException{
        Path stage=Files.createTempFile(at.getParent(),"fixture-foreign-",".tmp");
        try{
            Files.copy(at,stage,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.COPY_ATTRIBUTES);
            Files.move(stage,at,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(stage);}
    }
    private static void activeDrift(Fixture f,String kind)throws Exception{
        var p=preview(f);Path swapped=f.world.resolve("players/data-held"),players=f.world.resolve("players/data");
        var savedBackup=image(f.world.resolve(BACKUP));
        try(var ch=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=ch.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",lease,Map.of(LOG,f.journal));
            reject(()->StockRescueReplay.applyOwnedTimedReport(f.world,lease,"world",Map.of(LOG,f.journal),150,target->{
                keep(f.world,attempt,target);
                if(kind.equals("backup-inode")&&target.equals(f.world.resolve(LEVEL)))replaceSameInode(f.world.resolve(BACKUP));
                if(kind.equals("published-inode")&&target.equals(f.world.resolve(CLOCK)))replaceSameInode(f.world.resolve(RULES));
                if(kind.equals("parent-inode")&&target.equals(f.world.resolve(LEVEL))){
                    Files.move(players,swapped);Files.createDirectory(players);
                    try(var list=Files.list(swapped)){for(Path source:list.toList())Files.copy(source,players.resolve(source.getFileName()),StandardCopyOption.COPY_ATTRIBUTES);}
                }
            },selection(p)));
            check(same(f.originals.get(COMMAND),image(f.world.resolve(COMMAND)),true)&&Arrays.equals(f.journal,Files.readAllBytes(f.log)),"changed physical owner published a later member/retired source");
            if(kind.equals("backup-inode")){
                var now=image(f.world.resolve(BACKUP));check(same(savedBackup,now,false)&&!Objects.equals(savedBackup.inode,now.inode),"fixture backup inode did not change");
            }
            if(kind.equals("published-inode"))check(Arrays.equals(f.next.get(RULES),Files.readAllBytes(f.world.resolve(RULES))),"fixture previously accepted rule image absent");
        }finally{
            if(Files.exists(swapped)){try(var list=Files.list(players)){for(Path path:list.toList())Files.delete(path);}Files.delete(players);Files.move(swapped,players);}
        }
    }
    private static void export(Path root)throws Exception{
        Files.createDirectories(root);var f=source(root.resolve("source"));
        Files.write(root.resolve("base-level.dat"),f.base);
        for(int i=0;i<KEYS.size();i++){Files.write(root.resolve("prior-"+i+".dat"),f.prior.get(KEYS.get(i)));Files.write(root.resolve("latest-"+i+".dat"),f.next.get(KEYS.get(i)));}
    }
    private static Fixture nativeSource(Path root)throws Exception{
        Path source=root.resolve("source"),world=source.resolve("world"),logs=source.resolve("rescue"),log=logs.resolve(LOG);
        var old=RescueJournalFrames.read(Files.readAllBytes(log));byte[] nativeRaw=Files.readAllBytes(root.resolve("native-journal.bin"));
        var nativeParsed=RescueJournalFrames.read(nativeRaw);
        check(nativeParsed.problem()==null&&nativeParsed.torn()==0&&nativeParsed.batches().size()==14&&nativeParsed.header().levelHash().equals(old.header().levelHash()),"actual native cohort journal invalid");
        for(int round=0;round<2;round++){
            var seen=new ArrayList<String>();
            for(int i=0;i<7;i++){
                var batch=nativeParsed.batches().get(round*7+i);
                check(batch.tick()==10+round*10+i&&batch.records().size()==(i==0?3:1),"native complete source batch/tick differs");
                for(var row:batch.records()){check(row.tick()==batch.tick(),"native complete source record tick differs");seen.add(row.key());}
            }
            check(seen.equals(KEYS),"independent native complete file order differs");
        }
        var prior=new LinkedHashMap<String,byte[]>();var next=new LinkedHashMap<String,byte[]>();
        for(int i=0;i<KEYS.size();i++){
            String key=KEYS.get(i);byte[] a=Files.readAllBytes(root.resolve("prior-"+i+".dat")),b=Files.readAllBytes(root.resolve("latest-"+i+".dat"));
            var bodies=nativeParsed.batches().stream().flatMap(batch->batch.records().stream()).filter(row->row.key().equals(key)).map(RescueJournalFrames.Record::payload).toList();
            check(bodies.size()==2&&Arrays.equals(a,bodies.getFirst())&&Arrays.equals(b,bodies.getLast()),"native source raw differs "+key);
            prior.put(key,a);next.put(key,b);
        }
        Path mark=world.resolve("rescue-past-"+old.header().id()+"-101"),nativeMark=world.resolve("rescue-past-"+nativeParsed.header().id()+"-101");
        Files.move(mark,nativeMark);Files.write(log,nativeRaw);
        return new Fixture(world,logs,log,nativeMark,nativeRaw,Files.readAllBytes(root.resolve("base-level.dat")),prior,next,Map.of(),image(world.resolve(BACKUP)),untouched(world),Set.of());
    }
    private static void suite(Path root,Fixture source,boolean nativeSource)throws Exception{
        direct(clone(source,root.resolve("mixed"),MIXED));
        direct(clone(source,root.resolve("pending"),Set.of(LEVEL)));
        direct(clone(source,root.resolve("retained"),Set.copyOf(KEYS)));
        for(String cut:List.of("marked","banks","first-uuid","moved"))resume(clone(source,root.resolve(cut),MIXED),cut);
        int faults=0;for(String key:List.of(COMMAND,RNG))if(physicalRefusal(clone(source,root.resolve("fault-"+KEYS.indexOf(key)),MIXED),key))faults++;
        if(!nativeSource){
            for(String kind:CONTROLS)refused(clone(source,root.resolve("refused-"+kind),MIXED),kind);
            for(String kind:List.of("backup-inode","parent-inode","published-inode"))activeDrift(clone(source,root.resolve("drift-"+kind),MIXED),kind);
        }
        System.out.println("complete file cohort: "+KEYS.size()+" exact primaries, three private+cold shapes, four actual JVM halts, "+faults+" real protected-primary refusals; "+(nativeSource?"native 14 frames SHA "+SavedWorldWritePlan.digest(source.journal):CONTROLS.size()+" integrity controls and three same-content inode drift refusals"));
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        if(args.length==2&&args[0].equals("--export")){export(Path.of(args[1]));return;}
        if(args.length==2&&args[0].equals("--native")){
            Path root=Path.of(args[1]).toAbsolutePath(),cases=Files.createTempDirectory(root,"java-native-");
            try{suite(cases,nativeSource(root),true);}
            finally{try(var walk=Files.walk(cases)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
            return;
        }
        Path root=Files.createTempDirectory("native-complete-file-cohort");
        try{suite(root,source(root.resolve("source")),false);}
        finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action action)throws Exception{try{action.run();}catch(IOException okay){return;}throw new AssertionError("unsupported complete file source admitted");}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
}
