package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.*;
import java.util.*;

/** Actual clean stock level-only saver + UUID checkpoint callback under
 * the same world lease. Native CAL-3121 missing level/UUID primaries. */
public final class RescueTimedLevelPlayerBackupRecoveryTest {
    private static final String LEVEL="level.dat",LOG="journal-1.bin";
    private static final UUID A=new UUID(3121,11),B=new UUID(3121,12),OTHER=new UUID(3121,13);
    private static final List<UUID> PLAYERS=List.of(A,B);
    private static final FileTime MARK=FileTime.fromMillis(100_000);
    private static final List<String> CONTROLS=List.of("missing-level-backup","unknown-level","unknown-valid-level","later-prior-level","earlier-latest-level","present-level","present-player",
            "immutable-level-journal","clock-mix","same-tick-level","all-mark","current-level-after-mark","retained-player-after-mark","changed-kept-level","lost-kept-level",
            "foreign-primary-copy","changed-witness","missing-witness","same-ms-level-time","level-hook","player-hook-level-time","mark-hook");
    private record Row(byte[] prior,byte[] latest,byte[] old,FileTime time,Object identity,boolean retained){}
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] baseLevel,Map<String,Row> rows,Map<Path,byte[]> unrelated){}
    private static String key(UUID id){return "players/data/"+id+".dat";}
    private static String old(String key){return key+"_old";}
    private static CompoundTag player(UUID id,int marker){
        long a=id.getMostSignificantBits(),b=id.getLeastSignificantBits();
        return PlayerSaveFiles.withPose(new CompoundTag(Map.of("UUID",new IntArrayTag(new int[]{(int)(a>>>32),(int)a,(int)(b>>>32),(int)b}),
                "fixture",new IntTag(marker),"SelectedItemSlot",new IntTag(marker%9))),"minecraft:overworld",
                new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(0,0));
    }
    private static StockWorldRescue actualJournal(SavedWorldStart owner)throws Exception{
        var field=SavedWorldStart.class.getDeclaredField("rescue");field.setAccessible(true);
        var rescue=(StockWorldRescue)field.get(owner);check(rescue!=null,"actual stock metadata saver journal absent");return rescue;
    }
    private static Fixture fixture(Path root,boolean laterLevel,boolean singleLevel)throws Exception{return fixture(root,laterLevel,singleLevel,false);}
    private static Fixture fixture(Path root,boolean laterLevel,boolean singleLevel,boolean allPlayersLater)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        var playerFiles=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
        for(var id:PLAYERS)playerFiles.save(id,player(id,1));playerFiles.save(OTHER,player(OTHER,88));
        byte[] base=Files.readAllBytes(world.resolve(LEVEL)),levelPrior=base,levelLatest;
        var prior=new LinkedHashMap<UUID,byte[]>();var source=new LinkedHashMap<UUID,PlayerSaveFiles.CheckpointSource>();
        var rows=new LinkedHashMap<String,Row>();var unrelated=new LinkedHashMap<Path,byte[]>();
        for(Path at:List.of(Path.of("data/minecraft/world_clocks.dat"),Path.of("data/minecraft/world_gen_settings.dat"),
                Path.of("data/minecraft/game_rules.dat"),Path.of("dimensions/minecraft/overworld/region/r.0.0.mca"),Path.of(key(OTHER))))
            unrelated.put(at,Files.readAllBytes(world.resolve(at)));
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var rescue=actualJournal(owner);var saver=owner.prepareStockClockSave();var start=saver.start();
            check(!start.clocks().global().dirty(),"fixture stock clocks not clean");
            if(!singleLevel){
                owner.rescueTick(5);saver.checkpoint(start.metadata().time()+1,start.clocks(),30_001,null);
                levelPrior=Files.readAllBytes(world.resolve(LEVEL));
                check(Arrays.equals(base,Files.readAllBytes(world.resolve(old(LEVEL)))),"actual prior level backup differs");
            }
            for(int i=0;i<PLAYERS.size();i++){
                var id=PLAYERS.get(i);int seq=i;var captured=playerFiles.captureCheckpoint(id);
                var ready=PlayerSaveFiles.prepareCheckpoint(captured.source(),player(id,10+i));
                source.put(id,playerFiles.publishCheckpoint(ready,()->rescue.playerCheckpoint(id,ready.bytes(),null,null,10+seq)));
                prior.put(id,Files.readAllBytes(world.resolve(key(id))));
            }
            owner.rescueTick(20);saver.checkpoint(start.metadata().time()+2,start.clocks(),30_002,null);
            levelLatest=Files.readAllBytes(world.resolve(LEVEL));
            check(Arrays.equals(levelPrior,Files.readAllBytes(world.resolve(old(LEVEL)))),"actual latest level physical prior differs");
            for(int i=0;i<PLAYERS.size();i++){
                var id=PLAYERS.get(i);int seq=i;var prepared=PlayerSaveFiles.prepareCheckpoint(source.get(id),player(id,20+i));
                playerFiles.publishCheckpoint(prepared,()->rescue.playerCheckpoint(id,prepared.bytes(),null,null,30+seq));
                Path primary=world.resolve(key(id)),backup=world.resolve(old(key(id)));
                byte[] latest=Files.readAllBytes(primary);
                check(Arrays.equals(latest,prepared.bytes())&&Arrays.equals(prior.get(id),Files.readAllBytes(backup)),"actual player checkpoint source differs");
                boolean later=allPlayersLater||i==1;
                if(later)Files.move(primary,backup,StandardCopyOption.REPLACE_EXISTING);else Files.delete(primary);
                Files.setLastModifiedTime(backup,later?FileTime.from(Instant.ofEpochSecond(100,123_456_789)):MARK);
                var attrs=Files.readAttributes(backup,BasicFileAttributes.class);
                rows.put(key(id),new Row(prior.get(id),latest,Files.readAllBytes(backup),attrs.lastModifiedTime(),attrs.fileKey(),later));
            }
        }
        // Native gap between two moves: only existing known current-version
        // backup survives; later branch has exact actual latest body.
        Path primary=world.resolve(LEVEL),backup=world.resolve(old(LEVEL));
        if(laterLevel)Files.move(primary,backup,StandardCopyOption.REPLACE_EXISTING);else Files.delete(primary);
        Files.setLastModifiedTime(backup,laterLevel?FileTime.from(Instant.ofEpochSecond(100,987_654_321)):FileTime.from(Instant.ofEpochSecond(99,765_432_111)));
        var attrs=Files.readAttributes(backup,BasicFileAttributes.class);
        rows.put(LEVEL,new Row(levelPrior,levelLatest,Files.readAllBytes(backup),attrs.lastModifiedTime(),attrs.fileKey(),laterLevel));
        Path log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log);var parsed=RescueJournalFrames.read(journal);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==(singleLevel?5:6)
                &&parsed.header().levelHash().equals(SavedWorldWritePlan.digest(base)),"actual complete level/player-only source differs");
        var ordered=new LinkedHashSet<String>();var histories=new LinkedHashMap<String,List<byte[]>>();
        for(var batch:parsed.batches()){
            check(batch.records().size()==1,"actual clean clock owner wrote unrelated saved file");
            var frame=batch.records().getFirst();ordered.add(frame.key());histories.computeIfAbsent(frame.key(),unused->new ArrayList<>()).add(frame.payload());
        }
        check(ordered.equals(rows.keySet()),"actual source keys differ");
        for(var row:rows.entrySet()){
            var history=histories.get(row.getKey());
            check(Arrays.equals(history.getLast(),row.getValue().latest)&&
                    (history.size()==1?row.getKey().equals(LEVEL)&&singleLevel&&Arrays.equals(row.getValue().prior,base):history.size()==2&&Arrays.equals(history.getFirst(),row.getValue().prior)),
                    "actual physical/journal prior and latest differ");
        }
        var sourceOrdered=new LinkedHashMap<String,Row>();for(String key:ordered)sourceOrdered.put(key,rows.get(key));
        Path mark=world.resolve("rescue-past-"+parsed.header().id()+"-101");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,journal,base,sourceOrdered,unrelated);
    }
    private static Fixture copy(Fixture f,Path root)throws IOException{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue"));
        try(var walk=Files.walk(f.world)){for(var p:walk.sorted().toList()){
            Path out=world.resolve(f.world.relativize(p));if(Files.isDirectory(p))Files.createDirectories(out);else Files.copy(p,out,StandardCopyOption.COPY_ATTRIBUTES);
        }}
        Files.write(logs.resolve(LOG),f.journal);var rows=new LinkedHashMap<String,Row>();for(var r:f.rows.entrySet()){
            var a=Files.readAttributes(world.resolve(old(r.getKey())),BasicFileAttributes.class);var v=r.getValue();
            rows.put(r.getKey(),new Row(v.prior,v.latest,v.old,a.lastModifiedTime(),a.fileKey(),v.retained));
        }
        return new Fixture(world,logs,logs.resolve(LOG),world.resolve(f.mark.getFileName()),f.journal,f.baseLevel,rows,f.unrelated);
    }
    private static Fixture equalLevel(Fixture f)throws IOException{
        Path backup=f.world.resolve(old(LEVEL));var row=f.rows.get(LEVEL);Files.setLastModifiedTime(backup,MARK);
        var attr=Files.readAttributes(backup,BasicFileAttributes.class);
        var rows=new LinkedHashMap<>(f.rows);rows.put(LEVEL,new Row(row.prior,row.latest,row.old,attr.lastModifiedTime(),attr.fileKey(),false));
        return new Fixture(f.world,f.logs,f.log,f.mark,f.journal,f.baseLevel,rows,f.unrelated);
    }
    private static List<String> older(Fixture f){return f.rows.entrySet().stream().filter(r->r.getValue().retained).map(Map.Entry::getKey).toList();}
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.timedBackupPlayers()&&p.files()==f.rows.size()-older(f).size()&&p.records()==0&&p.older().equals(older(f)),"native mixed level backup selection differs: "+p);
        for(var r:f.rows.entrySet())check(RescueJournalPlan.retainedObservationDigest(r.getValue().time,r.getValue().old).equals(p.timedFiles().get(r.getKey())),"mixed physical backup witness differs");
        return p;
    }
    private static void verify(Fixture f,Path world,boolean inPlace,boolean levelLoaderRan)throws IOException{
        for(var r:f.rows.entrySet()){
            String key=r.getKey();var v=r.getValue();Path primary=world.resolve(key),backup=world.resolve(old(key));
            var attrs=Files.readAttributes(backup,BasicFileAttributes.class);
            check(Arrays.equals(v.old,Files.readAllBytes(backup))&&v.time.equals(attrs.lastModifiedTime())&&(!inPlace||Objects.equals(v.identity,attrs.fileKey())),"known backup raw/time/identity changed: "+key);
            if(v.retained&&(!key.equals(LEVEL)||!levelLoaderRan))check(Files.notExists(primary),"retained native missing primary was written: "+key);
            else check(Arrays.equals(v.latest,Files.readAllBytes(primary)),"restored exact body differs: "+key);
        }
        var level=f.rows.get(LEVEL);
        if(!level.retained||levelLoaderRan)check(LevelDatFile.readCurrent(world).time()==12347,"actual current level metadata time differs");
        var players=PlayerSaveFiles.readOnly(world.resolve("players/data"));
        for(int i=0;i<PLAYERS.size();i++){
            var id=PLAYERS.get(i);var got=players.load(id).orElseThrow();
            check(got.from()==(f.rows.get(key(id)).retained?PlayerSaveFiles.From.PREVIOUS:PlayerSaveFiles.From.CURRENT)&&got.data().equals(player(id,20+i)),"actual cold player reader differs");
        }
        for(var r:f.unrelated.entrySet())check(Arrays.equals(r.getValue(),Files.readAllBytes(world.resolve(r.getKey()))),"unrelated clocks/rules/worldgen/player/terrain changed");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}
        verify(f,f.world,true,true);
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;try(var list=Files.list(f.logs)){archive=list.filter(p->p.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();}
        var proof=Files.readString(archive.resolve("timed-past.bin"));
        check(proof.contains("backup-level-players-sha256=")&&Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG)))&&
                proof.contains("attempt-sha256="+SavedWorldWritePlan.digest(Files.readAllBytes(archive.resolve("attempt.bin")))),"mixed source/witness archive lost");
        for(var r:f.rows.entrySet()){
            check(proof.contains("backup-level-player="+RescueJournalPlan.retainedObservationDigest(r.getValue().time,r.getValue().old)+" "+r.getKey()+"\n")
                    &&Arrays.equals(r.getValue().old,Files.readAllBytes(archive.resolve("replaced").resolve(old(r.getKey()))))
                    &&Files.notExists(archive.resolve("replaced").resolve(r.getKey())),"mixed level/player observed backup archive differs");
        }
        return archive;
    }
    private static void direct(Fixture f)throws Exception{
        var p=preview(f);Path dest=f.world.resolveSibling("private");
        check(OfflineWorldRecovery.recover(f.world,f.logs,dest,"world",150).files()==p.files(),"native mixed private count differs");
        verify(f,dest,false,false);
        for(var r:f.rows.entrySet())check(Files.notExists(f.world.resolve(r.getKey()))&&Arrays.equals(r.getValue().old,Files.readAllBytes(f.world.resolve(old(r.getKey())))),"private copy changed source");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var ch=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=ch.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));check(attempt!=null,"mixed source marker absent");return attempt;
        }
    }
    private static void keep(Path world,Path active,Path target)throws IOException{
        try{var m=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);m.setAccessible(true);m.invoke(null,world,active.resolve("replaced"),target);}
        catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static StockRescueReplay.TimedSelection selection(StockRescueReplay.Preview p){
        return new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(p.older()),p.timedFiles(),p.timedOversizedNewer(),p.timedBackupPlayers());
    }
    private static void apply(Fixture f,Path active,StockRescueReplay.Preview p,StockRescueReplay.BeforeWrite hook)throws IOException{
        try(var ch=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=ch.lock()){
            var r=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{keep(f.world,active,target);if(hook!=null)hook.keep(target);},selection(p));
            check(r.older().equals(p.older()),"native mixed retained choice differs");
        }
    }
    private static void moveJournal(Path logs,Path active)throws IOException{Files.move(logs.resolve(LOG),active.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(active);RescueFilesystem.syncDirectory(logs);}
    private static Path active(Fixture f)throws IOException{try(var list=Files.list(f.logs)){return list.filter(p->p.getFileName().toString().startsWith("recovering-")).findFirst().orElseThrow();}}
    private static void child(Path world,Path logs,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,logs,"world");byte[] journal=Files.readAllBytes(logs.resolve(LOG));
        try(var ch=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=ch.lock()){
            var active=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));if(cut.equals("marked"))Runtime.getRuntime().halt(90);
            StockRescueReplay.applyOwnedTimedReport(world,held,"world",Map.of(LOG,journal),150,target->{
                if(cut.equals("first")&&target.equals(world.resolve(old(key(A)))))Runtime.getRuntime().halt(90);
                keep(world,active,target);
            },selection(p));
            if(cut.equals("moved")||cut.equals("resurfaced"))moveJournal(logs,active);Runtime.getRuntime().halt(90);
        }
    }
    private static void resume(Fixture f,String cut)throws Exception{
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var child=new ProcessBuilder(executable,"-ea","-Xmx350m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                RescueTimedLevelPlayerBackupRecoveryTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(child.waitFor(45,java.util.concurrent.TimeUnit.SECONDS)&&child.exitValue()==90,"actual mixed level/UUID cut absent "+cut);
        Path active=active(f);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),proof=Files.readAllBytes(active.resolve("timed-past.bin"));
        if(cut.equals("first"))check(Arrays.equals(f.rows.get(LEVEL).latest,Files.readAllBytes(f.world.resolve(LEVEL)))&&Files.notExists(f.world.resolve(key(A))),"actual level-first publication cut differs");
        else if(!cut.equals("marked"))verify(f,f.world,true,false);
        if(cut.equals("resurfaced"))Files.delete(f.world.resolve(LEVEL));
        start(f);Path archived=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"mixed resumed witness changed");
    }
    private static void alter(Fixture f,String kind)throws IOException{
        var parsed=RescueJournalFrames.read(f.journal);Files.delete(f.log);
        try(var out=RescueJournalFile.create(f.log,parsed.header())){
            for(var batch:parsed.batches()){
                var r=batch.records().getFirst();
                if(r.key().equals(LEVEL)&&batch.tick()==20){
                    if(kind.equals("same-tick-level"))r=new RescueJournalFrames.Record(1,5,LEVEL,r.payload());
                    else if(kind.equals("immutable-level-journal")){
                        var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(r.payload()),NbtCodec.DEFAULT_LIMITS);
                        var fields=new LinkedHashMap<>(((CompoundTag)((CompoundTag)doc.tag()).children().get("Data")).children());
                        fields.put("LevelName",new StringTag("different immutable world"));
                        byte[] changed=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(Map.of("Data",new CompoundTag(fields))))));
                        r=new RescueJournalFrames.Record(1,20,LEVEL,changed);
                    }
                }
                out.append(batch.tick(),List.of(r));
            }
            if(kind.equals("clock-mix"))out.append(40,List.of(new RescueJournalFrames.Record(1,40,"data/minecraft/world_clocks.dat",f.unrelated.get(Path.of("data/minecraft/world_clocks.dat")))));
        }
    }
    private static void refused(Fixture f,String kind)throws Exception{
        Path active=null;var level=f.rows.get(LEVEL);Path backup=f.world.resolve(old(LEVEL));
        switch(kind){
            case "missing-level-backup" -> Files.delete(backup);
            case "unknown-level" -> Files.write(backup,new byte[]{1,2,3});
            case "unknown-valid-level" -> {
                var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(level.prior),NbtCodec.DEFAULT_LIMITS);
                var fields=new LinkedHashMap<>(((CompoundTag)((CompoundTag)doc.tag()).children().get("Data")).children());
                fields.put("Time",new LongTag(98765));
                Files.write(backup,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(Map.of("Data",new CompoundTag(fields)))))));
                Files.setLastModifiedTime(backup,level.time);
            }
            case "later-prior-level" -> Files.setLastModifiedTime(backup,FileTime.fromMillis(100_100));
            case "earlier-latest-level" -> {Files.write(backup,level.latest);Files.setLastModifiedTime(backup,MARK);}
            case "present-level" -> Files.write(f.world.resolve(LEVEL),level.prior);
            case "present-player" -> Files.write(f.world.resolve(key(A)),f.rows.get(key(A)).prior);
            case "immutable-level-journal","clock-mix","same-tick-level" -> alter(f,kind);
            case "all-mark" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-101","-all")));
            case "current-level-after-mark","retained-player-after-mark","changed-kept-level","lost-kept-level","foreign-primary-copy","changed-witness","missing-witness","same-ms-level-time" -> {
                var p=preview(f);active=begin(f);Path kept=active.resolve("replaced"),proof=active.resolve("timed-past.bin");
                switch(kind){
                    case "current-level-after-mark" -> Files.write(f.world.resolve(LEVEL),level.prior);
                    case "retained-player-after-mark" -> Files.write(f.world.resolve(key(B)),f.rows.get(key(B)).latest);
                    case "changed-kept-level","lost-kept-level","foreign-primary-copy" -> {
                        apply(f,active,p,null);
                        if(kind.equals("changed-kept-level"))Files.write(kept.resolve(old(LEVEL)),level.latest);
                        else if(kind.equals("lost-kept-level"))Files.delete(kept.resolve(old(LEVEL)));
                        else Files.write(kept.resolve(LEVEL),level.prior);
                    }
                    case "changed-witness" -> Files.writeString(proof,Files.readString(proof).replace(p.timedFiles().get(LEVEL),"0".repeat(64)));
                    case "missing-witness" -> Files.delete(proof);
                    case "same-ms-level-time" -> Files.setLastModifiedTime(backup,FileTime.from(level.time.toInstant().plusNanos(1)));
                }
                moveJournal(f.logs,active);
            }
            case "level-hook","player-hook-level-time","mark-hook" -> {
                var p=preview(f);active=begin(f);var attempt=active;
                reject(()->apply(f,attempt,p,target->{
                    if(kind.equals("level-hook")&&target.equals(backup))Files.setLastModifiedTime(f.world.resolve(old(key(B))),FileTime.from(f.rows.get(key(B)).time.toInstant().plusNanos(1)));
                    if(kind.equals("player-hook-level-time")&&target.equals(f.world.resolve(old(key(A)))))Files.setLastModifiedTime(backup,FileTime.from(level.time.toInstant().plusNanos(1)));
                    if(kind.equals("mark-hook")&&target.equals(backup))Files.setLastModifiedTime(f.mark,FileTime.fromMillis(MARK.toMillis()+1));
                }));
                check(Files.notExists(f.world.resolve(key(A)))&&(kind.equals("player-hook-level-time")||Files.notExists(f.world.resolve(LEVEL))),"cross level/player refusal published another primary");
                moveJournal(f.logs,active);
            }
            default -> throw new AssertionError(kind);
        }
        Path source=active==null?f.log:active.resolve(LOG);byte[] journal=Files.readAllBytes(source);
        var disk=new LinkedHashMap<Path,byte[]>();for(String key:f.rows.keySet())for(String name:List.of(key,old(key))){Path path=f.world.resolve(name);if(Files.isRegularFile(path))disk.put(path,Files.readAllBytes(path));}
        if(active==null){reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));reject(()->OfflineWorldRecovery.recover(f.world,f.logs,f.world.resolveSibling("private"),"world",150));
            check(Files.notExists(f.world.resolveSibling("private")),"refused mixed private copy created");}
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(var r:disk.entrySet())check(Arrays.equals(r.getValue(),Files.readAllBytes(r.getKey())),"refusal changed physical level/player input");
        for(String key:f.rows.keySet())for(String name:List.of(key,old(key)))check(Files.exists(f.world.resolve(name))==disk.containsKey(f.world.resolve(name)),"refusal created or deleted physical input");
        check(Arrays.equals(journal,Files.readAllBytes(source)),"refusal changed source journal");
    }
    /** One ordinary source can independently retain/replace a present
     * primary or fall back to an absent primary's exact previous name. */
    private record Mixed(Fixture f,Map<String,Row> chosen,Set<String> present){}
    private static final List<String> MIXED=List.of("bpP","Pbp","pBb","Bpb");
    private static final FileTime LATER=FileTime.from(Instant.ofEpochSecond(100,555_000_123));
    private static Mixed mixed(Fixture input,String shape)throws IOException{
        var backups=new LinkedHashMap<String,Row>();var chosen=new LinkedHashMap<String,Row>();var present=new LinkedHashSet<String>();
        int index=0;
        for(var item:input.rows.entrySet()){
            String key=item.getKey();Row row=item.getValue();char state=shape.charAt(index++);
            boolean primary=state=='p'||state=='P',retained=Character.isUpperCase(state);
            // Opposite backup in the primary branch verifies native name
            // precedence even if the unrelated backup's time is later.
            boolean backupLater=primary?!retained:retained;
            byte[] backupRaw=backupLater?row.latest:row.prior;
            Path backup=input.world.resolve(old(key));Files.write(backup,backupRaw);
            Files.setLastModifiedTime(backup,backupLater?LATER:MARK);
            var attr=Files.readAttributes(backup,BasicFileAttributes.class);
            var physical=new Row(row.prior,row.latest,backupRaw,attr.lastModifiedTime(),attr.fileKey(),backupLater);
            backups.put(key,physical);
            if(primary){
                present.add(key);Path current=input.world.resolve(key);
                Files.write(current,retained?row.latest:row.prior);Files.setLastModifiedTime(current,retained?LATER:MARK);
                attr=Files.readAttributes(current,BasicFileAttributes.class);
                chosen.put(key,new Row(row.prior,row.latest,retained?row.latest:row.prior,attr.lastModifiedTime(),attr.fileKey(),retained));
            }else chosen.put(key,physical);
        }
        var f=new Fixture(input.world,input.logs,input.log,input.mark,input.journal,input.baseLevel,backups,input.unrelated);
        return new Mixed(f,chosen,Set.copyOf(present));
    }
    private static String sourceProof(Mixed m,String key){
        var r=m.chosen.get(key);var time=r.time.toInstant();
        return m.present.contains(key)?"primary:"+time.getEpochSecond()+":"+time.getNano()+":"+SavedWorldWritePlan.digest(r.old):
                RescueJournalPlan.retainedObservationDigest(r.time,r.old);
    }
    private static StockRescueReplay.Preview preview(Mixed m)throws IOException{
        var p=OfflineWorldRecovery.preview(m.f.world,m.f.logs,"world");
        var older=m.chosen.entrySet().stream().filter(r->r.getValue().retained).map(Map.Entry::getKey).toList();
        check(p.timedBackupPlayers()&&p.older().equals(older)&&p.files()==m.chosen.size()-older.size()&&p.records()==0,
                "mixed per-key native primary choice differs: "+p);
        for(String key:m.chosen.keySet())check(sourceProof(m,key).equals(p.timedFiles().get(key)),"mixed physical primary/backup mode differs: "+key);
        return p;
    }
    private static void verify(Mixed m,Path world,boolean inPlace,boolean started)throws IOException{
        for(var entry:m.f.rows.entrySet()){
            String key=entry.getKey();var backup=entry.getValue();var chosen=m.chosen.get(key);Path old=world.resolve(old(key)),current=world.resolve(key);
            var attr=Files.readAttributes(old,BasicFileAttributes.class);
            check(Arrays.equals(backup.old,Files.readAllBytes(old))&&
                    (!inPlace&&m.present.contains(key)||backup.time.equals(attr.lastModifiedTime()))
                    &&(!inPlace||Objects.equals(backup.identity,attr.fileKey())),"untouched backup differs: "+key);
            if(chosen.retained&&!m.present.contains(key)&&(!key.equals(LEVEL)||!started))
                check(Files.notExists(current),"native retained absent primary was published: "+key);
            else{
                check(Arrays.equals(chosen.latest,Files.readAllBytes(current)),"mixed final primary differs: "+key);
                if(chosen.retained&&m.present.contains(key)){
                    attr=Files.readAttributes(current,BasicFileAttributes.class);
                    check(chosen.time.equals(attr.lastModifiedTime())&&(!inPlace||chosen.identity==null||!Objects.equals(chosen.identity,attr.fileKey())),"retained primary did not get an exact durable reissue: "+key);
                }
            }
        }
        if(started||Files.exists(world.resolve(LEVEL)))check(LevelDatFile.readCurrent(world).time()==12347,"mixed actual current level differs");
        var players=PlayerSaveFiles.readOnly(world.resolve("players/data"));
        for(int i=0;i<PLAYERS.size();i++){
            var id=PLAYERS.get(i);var got=players.load(id).orElseThrow();
            var expected=m.chosen.get(key(id)).retained&&!m.present.contains(key(id))?PlayerSaveFiles.From.PREVIOUS:PlayerSaveFiles.From.CURRENT;
            check(got.from()==expected&&got.data().equals(player(id,20+i)),"mixed actual cold player reader differs");
        }
        for(var r:m.f.unrelated.entrySet())check(Arrays.equals(r.getValue(),Files.readAllBytes(world.resolve(r.getKey()))),"mixed unrelated physical input changed");
    }
    private static void verifyBefore(Mixed m,Path world)throws IOException{
        for(var item:m.chosen.entrySet()){
            String key=item.getKey();var selected=item.getValue();boolean primary=m.present.contains(key);
            if(!primary)check(Files.notExists(world.resolve(key)),"mixed absent initial primary changed: "+key);
            Path name=world.resolve(primary?key:old(key));
            check(Arrays.equals(selected.old,Files.readAllBytes(name))&&selected.time.equals(Files.getLastModifiedTime(name)),"mixed original selected raw/time changed");
            var backup=m.f.rows.get(key);
            var attrs=Files.readAttributes(world.resolve(old(key)),BasicFileAttributes.class);
            check(Arrays.equals(backup.old,Files.readAllBytes(world.resolve(old(key))))&&backup.time.equals(attrs.lastModifiedTime())&&Objects.equals(backup.identity,attrs.fileKey()),"mixed unrelated backup changed during refusal/private copy");
        }
    }
    private static Path archive(Mixed m)throws IOException{
        Path archive;try(var list=Files.list(m.f.logs)){archive=list.filter(p->p.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();}
        var proof=Files.readString(archive.resolve("timed-past.bin"));var kept=archive.resolve("replaced");
        check(proof.contains("backup-level-players-sha256=")&&Arrays.equals(m.f.journal,Files.readAllBytes(archive.resolve(LOG))),"mixed original journal/sidecar lost");
        for(String key:m.chosen.keySet()){
            boolean primary=m.present.contains(key);
            check(proof.contains("backup-level-player="+sourceProof(m,key)+" "+key+"\n")
                    &&Arrays.equals(m.chosen.get(key).old,Files.readAllBytes(kept.resolve(primary?key:old(key))))
                    &&Files.notExists(kept.resolve(primary?old(key):key)),"mixed exact original before-image differs: "+key);
        }
        return archive;
    }
    private static void start(Mixed m)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(m.f.world,m.f.logs,"world",16L<<20)){}
        verify(m,m.f.world,true,true);
    }
    private static void direct(Mixed m)throws Exception{
        var p=preview(m);Path dest=m.f.world.resolveSibling("private");
        check(OfflineWorldRecovery.recover(m.f.world,m.f.logs,dest,"world",150).files()==p.files(),"mixed physical private copy writes differ");
        verify(m,dest,false,false);verifyBefore(m,m.f.world);
        start(m);archive(m);
    }
    private static void mixedChild(Path world,Path logs,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,logs,"world");byte[] journal=Files.readAllBytes(logs.resolve(LOG));
        try(var ch=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=ch.lock()){
            var active=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));
            if(cut.equals("marked"))Runtime.getRuntime().halt(91);
            StockRescueReplay.applyOwnedTimedReport(world,held,"world",Map.of(LOG,journal),150,target->{
                String name=world.relativize(target).toString().replace('\\','/');
                if(cut.equals("after-level")&&(name.equals(key(A))||name.equals(old(key(A))))||
                        cut.equals("after-a")&&(name.equals(key(B))||name.equals(old(key(B)))))Runtime.getRuntime().halt(91);
                keep(world,active,target);
            },selection(p));
            if(cut.equals("moved"))moveJournal(logs,active);
            Runtime.getRuntime().halt(91);
        }
    }
    private static Path mixedHalt(Mixed m,String cut)throws Exception{
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var child=new ProcessBuilder(executable,"-ea","-Xmx350m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                RescueTimedLevelPlayerBackupRecoveryTest.class.getName(),"--mixed-child",m.f.world.toString(),m.f.logs.toString(),cut).inheritIO().start();
        check(child.waitFor(45,java.util.concurrent.TimeUnit.SECONDS)&&child.exitValue()==91,"actual mixed source JVM cut absent: "+cut);
        return active(m.f);
    }
    private static void resume(Mixed m,String cut)throws Exception{
        var active=mixedHalt(m,cut);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),proof=Files.readAllBytes(active.resolve("timed-past.bin"));
        if(cut.equals("marked"))verifyBefore(m,m.f.world);
        if(cut.equals("after-level")||cut.equals("after-a")){
            var level=m.chosen.get(LEVEL);check(Arrays.equals(level.latest,Files.readAllBytes(m.f.world.resolve(LEVEL))),"mixed level-first cut missing");
            if(cut.equals("after-a"))check(Arrays.equals(m.chosen.get(key(A)).latest,Files.readAllBytes(m.f.world.resolve(key(A)))),"mixed first current replacement cut missing");
        }
        if(cut.equals("all")||cut.equals("moved"))verify(m,m.f.world,true,false);
        start(m);Path archived=archive(m);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"mixed resumed primary choice changed");
    }
    private static final List<String> MIXED_CONTROLS=List.of("foreign-prior","later-prior","earlier-latest","all-present","source-name-changed","present-time-changed","lost-present-before-image","wrong-present-before-image","wrong-published-primary","callback-source-drift");
    private static void mixedRefused(Mixed m,String kind)throws Exception{
        var f=m.f;Path a=f.world.resolve(key(A));Path active=null;
        var row=m.chosen.get(key(A));
        switch(kind){
            case "foreign-prior" -> {Files.write(a,m.chosen.get(key(B)).prior);Files.setLastModifiedTime(a,row.time);}
            case "later-prior" -> Files.setLastModifiedTime(a,LATER);
            case "earlier-latest" -> {Files.write(a,row.latest);Files.setLastModifiedTime(a,MARK);}
            case "all-present" -> {Files.write(f.world.resolve(LEVEL),f.rows.get(LEVEL).prior);Files.setLastModifiedTime(f.world.resolve(LEVEL),MARK);}
            case "source-name-changed","present-time-changed" -> {
                active=begin(f);
                if(kind.equals("source-name-changed")){Files.write(f.world.resolve(old(key(A))),row.old);Files.setLastModifiedTime(f.world.resolve(old(key(A))),row.time);Files.delete(a);}
                else Files.setLastModifiedTime(a,FileTime.from(row.time.toInstant().plusNanos(1)));
            }
            case "lost-present-before-image","wrong-present-before-image","wrong-published-primary" -> {
                active=mixedHalt(m,"moved");Path kept=active.resolve("replaced").resolve(key(A));
                if(kind.equals("lost-present-before-image"))Files.delete(kept);
                else if(kind.equals("wrong-present-before-image"))Files.write(kept,row.latest);
                else Files.write(a,m.chosen.get(key(B)).latest);
            }
            case "callback-source-drift" -> {
                var p=preview(m);active=begin(f);var attempt=active;
                reject(()->apply(f,attempt,p,target->{if(target.equals(f.world.resolve(old(LEVEL))) )Files.setLastModifiedTime(a,FileTime.from(row.time.toInstant().plusNanos(1)));}));
                check(Files.notExists(f.world.resolve(LEVEL)),"changed sibling source published level before refusal");
            }
            default -> throw new AssertionError(kind);
        }
        var images=new LinkedHashMap<Path,byte[]>();var times=new LinkedHashMap<Path,FileTime>();
        for(String key:m.chosen.keySet())for(String name:List.of(key,old(key))){
            Path path=f.world.resolve(name);if(Files.isRegularFile(path)){images.put(path,Files.readAllBytes(path));times.put(path,Files.getLastModifiedTime(path));}
        }
        Path source=active==null||Files.exists(f.log)?f.log:active.resolve(LOG);byte[] raw=Files.readAllBytes(source);
        if(active==null)reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(String key:m.chosen.keySet())for(String name:List.of(key,old(key))){
            Path path=f.world.resolve(name);
            check(Files.exists(path)==images.containsKey(path),"refused mixed source changed name: "+path);
            if(images.containsKey(path))check(Arrays.equals(images.get(path),Files.readAllBytes(path))&&times.get(path).equals(Files.getLastModifiedTime(path)),"refused mixed source changed raw/time: "+path);
        }
        check(Arrays.equals(raw,Files.readAllBytes(source)),"refused mixed source changed complete journal");
    }
    private static boolean physicalWriteRefusal(Mixed m,String which)throws Exception{
        var f=m.f;Path target=f.world.resolve(which);Set<PosixFilePermission> mode;
        try{mode=Files.getPosixFilePermissions(target);}catch(UnsupportedOperationException unsupported){return false;}
        var prior=Files.readAttributes(target,BasicFileAttributes.class);
        try{
            Files.setPosixFilePermissions(target,PosixFilePermissions.fromString("r--------"));
            if(Files.isWritable(target))return false;
            reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
            var current=Files.readAttributes(target,BasicFileAttributes.class);
            check(Arrays.equals(m.chosen.get(which).old,Files.readAllBytes(target))&&prior.lastModifiedTime().equals(current.lastModifiedTime())
                    &&Objects.equals(prior.fileKey(),current.fileKey()),"actual native writable-open refusal replaced a protected target");
            check(Arrays.equals(m.chosen.get(LEVEL).latest,Files.readAllBytes(f.world.resolve(LEVEL))),"earlier level acceptance was not preserved");
            if(which.equals(key(A)))check(Arrays.equals(m.chosen.get(key(B)).latest,Files.readAllBytes(f.world.resolve(key(B)))),"later retained primary raw changed");
            for(String key:m.f.rows.keySet()){
                var backup=m.f.rows.get(key);var attrs=Files.readAttributes(f.world.resolve(old(key)),BasicFileAttributes.class);
                check(Arrays.equals(backup.old,Files.readAllBytes(f.world.resolve(old(key))))&&backup.time.equals(attrs.lastModifiedTime())&&Objects.equals(backup.identity,attrs.fileKey()),"write refusal changed backup");
            }
            var pending=active(f);check(Files.isRegularFile(pending.resolve("timed-past.bin"))&&Arrays.equals(f.journal,Files.readAllBytes(f.log)),"physical write refusal retired a journal");
        }finally{Files.setPosixFilePermissions(target,mode);}
        start(m);archive(m);
        check(mode.equals(Files.getPosixFilePermissions(target)),"successful staged replacement changed original access mode");
        return true;
    }
    private static void mixedSuite(Path root,Fixture f)throws Exception{
        for(String shape:MIXED)direct(mixed(copy(f,root.resolve("mixed-"+shape)),shape));
        for(String cut:List.of("marked","after-level","after-a","all","moved"))resume(mixed(copy(f,root.resolve("mixed-"+cut)),"bpP"),cut);
        for(String cut:List.of("after-level","moved"))resume(mixed(copy(f,root.resolve("mixed-level-"+cut)),"pBb"),cut);
        for(String kind:MIXED_CONTROLS)mixedRefused(mixed(copy(f,root.resolve("mixed-refused-"+kind)),"bpP"),kind);
        int realRefusals=0;
        for(String key:List.of(key(A),key(B)))if(physicalWriteRefusal(mixed(copy(f,root.resolve("mixed-readonly-"+key.replace('/','_'))),"bpP"),key))realRefusals++;
        System.out.println("mixed primary/backup: "+MIXED.size()+" physical native source arrangements, private and cold; seven halted JVMs and "+MIXED_CONTROLS.size()+" refusals, "+realRefusals+" actual protected-primary write refusals/restarts");
    }
    /** Export exact actual Java clock/player saver bodies for the native
     * Journal.add + recover comparator, then replay its independently
     * emitted native journal over the exact same physical bodies. */
    private static void exportNative(Path root)throws Exception{
        Files.createDirectories(root);
        var f=fixture(root.resolve("source"),false,false);
        Files.write(root.resolve("base-level.dat"),f.baseLevel);
        int i=0;for(var row:f.rows.values()){
            Files.write(root.resolve("prior-"+i+".dat"),row.prior);Files.write(root.resolve("latest-"+i+".dat"),row.latest);i++;
        }
    }
    private static void compareNative(Path root)throws Exception{
        Path source=root.resolve("source"),world=source.resolve("world"),logs=source.resolve("rescue"),log=logs.resolve(LOG);
        var original=RescueJournalFrames.read(Files.readAllBytes(log));byte[] nativeRaw=Files.readAllBytes(root.resolve("native-journal.bin"));
        var nativeRead=RescueJournalFrames.read(nativeRaw);
        check(nativeRead.problem()==null&&nativeRead.torn()==0&&nativeRead.batches().size()==6&&nativeRead.header().levelHash().equals(original.header().levelHash()),"actual native source frames/header differ");
        var rows=new LinkedHashMap<String,Row>();int i=0;
        for(String key:List.of(LEVEL,key(A),key(B))){
            byte[] prior=Files.readAllBytes(root.resolve("prior-"+i+".dat")),latest=Files.readAllBytes(root.resolve("latest-"+i+".dat"));
            var bodies=nativeRead.batches().stream().flatMap(batch->batch.records().stream()).filter(r->r.key().equals(key)).map(RescueJournalFrames.Record::payload).toList();
            check(bodies.size()==2&&Arrays.equals(prior,bodies.getFirst())&&Arrays.equals(latest,bodies.getLast()),"native journal raw source differs "+key);
            Path old=world.resolve(old(key));var attrs=Files.readAttributes(old,BasicFileAttributes.class);
            rows.put(key,new Row(prior,latest,Files.readAllBytes(old),attrs.lastModifiedTime(),attrs.fileKey(),false));i++;
        }
        Path mark=world.resolve("rescue-past-"+original.header().id()+"-101"),nativeMark=world.resolve("rescue-past-"+nativeRead.header().id()+"-101");
        Files.move(mark,nativeMark);Files.write(log,nativeRaw);
        var unrelated=new LinkedHashMap<Path,byte[]>();for(Path at:List.of(Path.of("data/minecraft/world_clocks.dat"),Path.of("data/minecraft/world_gen_settings.dat"),Path.of("data/minecraft/game_rules.dat"),Path.of("dimensions/minecraft/overworld/region/r.0.0.mca"),Path.of(key(OTHER))))
            unrelated.put(at,Files.readAllBytes(world.resolve(at)));
        var f=new Fixture(world,logs,log,nativeMark,nativeRaw,Files.readAllBytes(root.resolve("base-level.dat")),rows,unrelated);
        for(String shape:MIXED)direct(mixed(copy(f,root.resolve("native-"+shape)),shape));
        resume(mixed(copy(f,root.resolve("native-resumed")),"bpP"),"after-a");
        int faults=0;for(String key:List.of(key(A),key(B)))if(physicalWriteRefusal(mixed(copy(f,root.resolve("native-refusal-"+key.replace('/','_'))),"bpP"),key))faults++;
        System.out.println("actual independent native journal: four private+cold mixed histories, one halted JVM and "+faults+" physical write refusals; six raw source frames match exact Java saver bodies, SHA-256 "+SavedWorldWritePlan.digest(nativeRaw));
    }
    public static void main(String[] args)throws Exception{
        if(args.length==4&&args[0].equals("--mixed-child")){mixedChild(Path.of(args[1]),Path.of(args[2]),args[3]);return;}
        if(args.length==2&&args[0].equals("--mixed-export")){exportNative(Path.of(args[1]));return;}
        if(args.length==2&&args[0].equals("--mixed-native")){compareNative(Path.of(args[1]));return;}
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path root=Files.createTempDirectory("native-level-player-backup-recovery");
        try{
            var f=fixture(root.resolve("source"),false,false);direct(copy(f,root.resolve("direct-earlier")));direct(equalLevel(copy(f,root.resolve("direct-equal"))));
            direct(fixture(root.resolve("direct-earlier-header-prior"),false,true));
            var later=fixture(root.resolve("later-source"),true,true);direct(copy(later,root.resolve("direct-later-header-prior")));
            direct(fixture(root.resolve("direct-all-retained"),true,true,true));
            for(String cut:List.of("marked","first","all","moved","resurfaced"))resume(copy(f,root.resolve(cut)),cut);
            for(String cut:List.of("marked","moved"))resume(copy(later,root.resolve("later-"+cut)),cut);
            for(String kind:CONTROLS)refused(copy(f,root.resolve("refused-"+kind)),kind);
            mixedSuite(root,f);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedLevelPlayerBackupRecoveryTest: actual level-only StockClockSave + UUID same saver, 6/5 durable frames, earlier/equal/header-prior/newer/all retained level backup, actual loader copy, seven killed JVMs, "+CONTROLS.size()+" integrity controls");
    }
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported mixed timed level/UUID backup admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
