package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.*;
import java.util.*;

/** CAL-3121 ordinary UUID-only actual source: missing primary considers
 * only its exactly known backup and native strict modification time. */
public final class RescueTimedPlayerBackupRecoveryTest {
    private static final UUID A=new UUID(3121,1),B=new UUID(3121,2),C=new UUID(3121,3),OTHER=new UUID(3121,4);
    private static final List<UUID> IDS=List.of(A,B,C);
    private static final String LOG="journal-1.bin",REGION="dimensions/minecraft/overworld/region/r.0.0.mca";
    private static final FileTime MARK=FileTime.fromMillis(100_000);
    private static final List<String> CONTROLS=List.of("missing-backup","wrong-uuid","unknown-older","unknown-newer","earlier-latest","later-prior",
            "mixed-existing-primary","wrong-level","missing-level","pin","missing-prior","mixed-saved","all-mark","same-tick-prior",
            "unknown-primary","retained-primary","changed-kept","lost-kept","foreign-kept-primary","changed-witness","missing-witness","same-ms-time","first-hook-time","second-hook-other-primary","mark-resume","mark-hook");
    private record Row(byte[] prior,byte[] latest,byte[] backup,FileTime time,Object identity,boolean retained){}
    private record Fixture(Path world,Path rescue,Path log,Path mark,byte[] journal,byte[] level,byte[] oldLevel,Map<UUID,Row> rows,byte[] terrain,byte[] other){}
    private static String key(UUID id){return "players/data/"+id+".dat";}
    private static String old(UUID id){return key(id)+"_old";}
    private static Path primary(Fixture f,UUID id){return f.world.resolve(key(id));}
    private static Path backup(Fixture f,UUID id){return f.world.resolve(old(id));}
    private static CompoundTag player(UUID id,int marker){
        long a=id.getMostSignificantBits(),b=id.getLeastSignificantBits();
        return PlayerSaveFiles.withPose(new CompoundTag(Map.of("UUID",new IntArrayTag(new int[]{(int)(a>>>32),(int)a,(int)(b>>>32),(int)b}),
                "fixture",new IntTag(marker),"SelectedItemSlot",new IntTag(marker%9))),"minecraft:overworld",
                new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(0,0));
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path base=Files.createTempDirectory("native-timed-player-backups");
        try{
            var source=fixture(base.resolve("source"),false);direct(copy(source,base.resolve("direct")));
            direct(fixture(base.resolve("all-later"),true));
            direct(allOlder(copy(source,base.resolve("all-older"))));
            for(String cut:List.of("marked","first","all","moved","resurfaced"))resume(copy(source,base.resolve(cut)),cut);
            for(String kind:CONTROLS)refused(copy(source,base.resolve(kind)),kind);
        }finally{try(var walk=Files.walk(base)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedPlayerBackupRecoveryTest: six actual UUID checkpoint frames, earlier/equal/later missing-primary backups, direct/private/cold, all/none retained, five killed JVMs, "+CONTROLS.size()+" integrity controls");
    }
    private static Fixture fixture(Path root,boolean allLater)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),rescue=Files.createDirectory(root.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));LevelDatFile.saveCurrent(world,LevelDatFile.readCurrent(world),123);
        var store=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
        for(var id:IDS)store.save(id,player(id,1));store.save(OTHER,player(OTHER,88));
        byte[] other=Files.readAllBytes(world.resolve(key(OTHER)));
        var prior=new LinkedHashMap<UUID,byte[]>();var sources=new LinkedHashMap<UUID,PlayerSaveFiles.CheckpointSource>();var rows=new LinkedHashMap<UUID,Row>();
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=c.lock();
            var owner=StockWorldRescue.open(world,rescue,"world",16L<<20,lease)){
            for(int i=0;i<IDS.size();i++){
                var id=IDS.get(i);int j=i;var captured=store.captureCheckpoint(id);
                var prepared=PlayerSaveFiles.prepareCheckpoint(captured.source(),player(id,10+i));
                sources.put(id,store.publishCheckpoint(prepared,()->owner.playerCheckpoint(id,prepared.bytes(),null,null,10+j)));
                prior.put(id,Files.readAllBytes(world.resolve(key(id))));
            }
            for(int i=0;i<IDS.size();i++){
                var id=IDS.get(i);int j=i;var prepared=PlayerSaveFiles.prepareCheckpoint(sources.get(id),player(id,20+i));
                store.publishCheckpoint(prepared,()->owner.playerCheckpoint(id,prepared.bytes(),null,null,20+j));
                Path path=world.resolve(key(id)),old=world.resolve(old(id));
                byte[] latest=Files.readAllBytes(path);
                check(Arrays.equals(prepared.bytes(),latest)&&Arrays.equals(prior.get(id),Files.readAllBytes(old)),"actual durable UUID source pair differs");
                boolean later=allLater||i==2;
                // Native half-replace cut: old name is the only surviving
                // player body. In the later case it is the actual latest
                // checkpoint; otherwise the actual earlier physical backup.
                if(later)Files.move(path,old,StandardCopyOption.REPLACE_EXISTING);
                else Files.delete(path);
                FileTime time=later?FileTime.from(Instant.ofEpochSecond(100,123_456_789+i)):i==0?FileTime.from(Instant.ofEpochSecond(99,789_123_456)):MARK;
                Files.setLastModifiedTime(old,time);
                var attrs=Files.readAttributes(old,BasicFileAttributes.class);
                rows.put(id,new Row(prior.get(id),latest,Files.readAllBytes(old),attrs.lastModifiedTime(),attrs.fileKey(),later));
            }
        }
        Path log=rescue.resolve(LOG);byte[] journal=Files.readAllBytes(log);var parsed=RescueJournalFrames.read(journal);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==6,"actual player journal source differs");
        for(int i=0;i<IDS.size();i++){
            var id=IDS.get(i);var a=parsed.batches().get(i).records().getFirst();var b=parsed.batches().get(i+3).records().getFirst();
            check(a.key().equals(key(id))&&b.key().equals(key(id))&&Arrays.equals(a.payload(),rows.get(id).prior)&&Arrays.equals(b.payload(),rows.get(id).latest),"actual journal pair missing");
        }
        Path mark=world.resolve("rescue-past-"+parsed.header().id()+"-101");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,rescue,log,mark,journal,Files.readAllBytes(world.resolve("level.dat")),Files.readAllBytes(world.resolve("level.dat_old")),rows,
                Files.readAllBytes(world.resolve(REGION)),other);
    }
    private static Fixture copy(Fixture f,Path root)throws IOException{
        Path world=Files.createDirectories(root.resolve("world")),rescue=Files.createDirectory(root.resolve("rescue"));
        try(var walk=Files.walk(f.world)){for(var p:walk.sorted().toList()){
            var out=world.resolve(f.world.relativize(p));if(Files.isDirectory(p))Files.createDirectories(out);else Files.copy(p,out,StandardCopyOption.COPY_ATTRIBUTES);
        }}
        Files.write(rescue.resolve(LOG),f.journal);
        var rows=new LinkedHashMap<UUID,Row>();for(var r:f.rows.entrySet()){
            var old=r.getValue();var attrs=Files.readAttributes(world.resolve(old(r.getKey())),BasicFileAttributes.class);
            rows.put(r.getKey(),new Row(old.prior,old.latest,old.backup,attrs.lastModifiedTime(),attrs.fileKey(),old.retained));
        }
        return new Fixture(world,rescue,rescue.resolve(LOG),world.resolve(f.mark.getFileName()),f.journal,f.level,f.oldLevel,rows,f.terrain,f.other);
    }
    private static Fixture allOlder(Fixture f)throws IOException{
        Path old=backup(f,C);var row=f.rows.get(C);
        Files.write(old,row.prior);Files.setLastModifiedTime(old,MARK);
        var attrs=Files.readAttributes(old,BasicFileAttributes.class);
        var rows=new LinkedHashMap<>(f.rows);rows.put(C,new Row(row.prior,row.latest,row.prior,attrs.lastModifiedTime(),attrs.fileKey(),false));
        return new Fixture(f.world,f.rescue,f.log,f.mark,f.journal,f.level,f.oldLevel,rows,f.terrain,f.other);
    }
    private static List<String> older(Fixture f){return f.rows.entrySet().stream().filter(r->r.getValue().retained).map(r->key(r.getKey())).toList();}
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.rescue,"world");
        check(p.timedBackupPlayers()&&p.files()==IDS.size()-older(f).size()&&p.records()==0&&p.older().equals(older(f)),"native backup mtime selection differs: "+p);
        for(var r:f.rows.entrySet())check(RescueJournalPlan.retainedObservationDigest(r.getValue().time,r.getValue().backup).equals(p.timedFiles().get(key(r.getKey()))),"backup witness differs");
        return p;
    }
    private static void verify(Fixture f,Path world,boolean original)throws IOException{
        var store=PlayerSaveFiles.readOnly(world.resolve("players/data"));
        for(var r:f.rows.entrySet()){
            var id=r.getKey();var v=r.getValue();Path p=world.resolve(key(id)),old=world.resolve(old(id));var attrs=Files.readAttributes(old,BasicFileAttributes.class);
            check(Arrays.equals(v.backup,Files.readAllBytes(old))&&v.time.equals(attrs.lastModifiedTime())&&(!original||Objects.equals(v.identity,attrs.fileKey())),"backup raw/time/identity changed");
            check(v.retained?Files.notExists(p):Arrays.equals(v.latest,Files.readAllBytes(p)),"native missing-primary disposition differs");
            var found=store.load(id).orElseThrow();
            check(found.from()==(v.retained?PlayerSaveFiles.From.PREVIOUS:PlayerSaveFiles.From.CURRENT)&&found.data().equals(player(id,20+IDS.indexOf(id))),"actual cold PlayerSaveFiles owner differs");
        }
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat")))&&Arrays.equals(f.oldLevel,Files.readAllBytes(world.resolve("level.dat_old")))
                &&Arrays.equals(f.terrain,Files.readAllBytes(world.resolve(REGION)))&&Arrays.equals(f.other,Files.readAllBytes(world.resolve(key(OTHER)))),"unrelated source changed");
    }
    private static void start(Fixture f)throws IOException{try(var world=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}verify(f,f.world,true);}
    private static Path archive(Fixture f)throws IOException{
        Path path;try(var files=Files.list(f.rescue)){var found=files.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"attempt archive absent");path=found.getFirst();}
        byte[] marker=Files.readAllBytes(path.resolve("attempt.bin"));String proof=Files.readString(path.resolve("timed-past.bin"));
        check(Arrays.equals(f.journal,Files.readAllBytes(path.resolve(LOG)))&&proof.contains("attempt-sha256="+SavedWorldWritePlan.digest(marker))&&proof.contains("backup-players-sha256="),"original journal/witness archive differs");
        for(var r:f.rows.entrySet()){
            var id=r.getKey();var v=r.getValue();check(proof.contains("backup-player="+RescueJournalPlan.retainedObservationDigest(v.time,v.backup)+" "+key(id)+"\n"),"backup composite proof absent");
            check(Arrays.equals(v.backup,Files.readAllBytes(path.resolve("replaced").resolve(old(id))))&&Files.notExists(path.resolve("replaced").resolve(key(id))),"kept backup/absent primary differs");
        }
        return path;
    }
    private static void direct(Fixture f)throws Exception{
        var p=preview(f);Path dest=f.world.resolveSibling("private");
        check(OfflineWorldRecovery.recover(f.world,f.rescue,dest,"world",150).files()==p.files(),"private file count differs");verify(f,dest,false);
        for(var id:IDS)check(Files.notExists(primary(f,id))&&Arrays.equals(f.rows.get(id).backup,Files.readAllBytes(backup(f,id))),"private copy touched source");
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log)),"private source journal changed");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=c.lock()){
            var active=NativeRecoveryAttempt.mark(f.world,f.rescue,"world",lease,Map.of(LOG,f.journal));check(active!=null,"marked attempt absent");return active;
        }
    }
    private static void keep(Path world,Path active,Path target)throws IOException{
        try{var m=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);m.setAccessible(true);m.invoke(null,world,active.resolve("replaced"),target);}
        catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static StockRescueReplay.TimedSelection selection(StockRescueReplay.Preview p){return new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(p.older()),p.timedFiles(),p.timedOversizedNewer(),p.timedBackupPlayers());}
    private static void apply(Fixture f,Path active,StockRescueReplay.Preview p,StockRescueReplay.BeforeWrite hook)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=c.lock()){
            var result=StockRescueReplay.applyOwnedTimedReport(f.world,lease,"world",Map.of(LOG,f.journal),150,
                    target->{keep(f.world,active,target);if(hook!=null)hook.keep(target);},selection(p));
            check(result.older().equals(p.older()),"native first retained selection differs");
        }
    }
    private static void child(Path world,Path rescue,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,rescue,"world");byte[] journal=Files.readAllBytes(rescue.resolve(LOG));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=c.lock()){
            var active=NativeRecoveryAttempt.mark(world,rescue,"world",lease,Map.of(LOG,journal));if(cut.equals("marked"))Runtime.getRuntime().halt(90);
            var result=StockRescueReplay.applyOwnedTimedReport(world,lease,"world",Map.of(LOG,journal),150,target->{
                if(cut.equals("first")&&target.equals(world.resolve(old(B))))Runtime.getRuntime().halt(90);
                keep(world,active,target);
            },selection(p));
            check(result.applied().files()==2,"child actual restores differ");
            if(cut.equals("moved")||cut.equals("resurfaced"))moveJournal(rescue,active);Runtime.getRuntime().halt(90);
        }
    }
    private static void moveJournal(Path rescue,Path active)throws IOException{Files.move(rescue.resolve(LOG),active.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(active);RescueFilesystem.syncDirectory(rescue);}
    private static Path active(Fixture f)throws IOException{try(var list=Files.list(f.rescue)){return list.filter(p->p.getFileName().toString().startsWith("recovering-")).findFirst().orElseThrow();}}
    private static void resume(Fixture f,String cut)throws Exception{
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var process=new ProcessBuilder(executable,"-ea","-Xmx300m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                RescueTimedPlayerBackupRecoveryTest.class.getName(),f.world.toString(),f.rescue.toString(),cut).inheritIO().start();
        check(process.waitFor(45,java.util.concurrent.TimeUnit.SECONDS)&&process.exitValue()==90,"actual killed UUID backup cut absent: "+cut);
        Path active=active(f);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),proof=Files.readAllBytes(active.resolve("timed-past.bin"));
        if(cut.equals("first"))check(Arrays.equals(f.rows.get(A).latest,Files.readAllBytes(primary(f,A)))&&Files.notExists(primary(f,B)),"first physical publication cut differs");
        else if(!cut.equals("marked"))verify(f,f.world,true);
        if(cut.equals("resurfaced"))Files.delete(primary(f,A));
        start(f);Path archived=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resumed marker/witness changed");
    }
    private static void alterLog(Fixture f,String kind)throws IOException{
        var parsed=RescueJournalFrames.read(f.journal);Files.delete(f.log);
        try(var out=RescueJournalFile.create(f.log,parsed.header())){
            for(var batch:parsed.batches()){
                var row=batch.records().getFirst();if(kind.equals("missing-prior")&&batch.tick()==10)continue;
                if(kind.equals("same-tick-prior")&&batch.tick()==20)out.append(20,List.of(new RescueJournalFrames.Record(1,10,row.key(),row.payload())));
                else out.append(batch.tick(),batch.records());
            }
            if(kind.equals("mixed-saved")){
                var bytes=AnvilCompression.GZIP.compress(calcite.wire.NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                        "DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(Map.of("contents",new CompoundTag(Map.of()))))))));
                out.append(30,List.of(new RescueJournalFrames.Record(1,30,"data/minecraft/command_storage.dat",bytes)));
            }
        }
    }
    private static void refused(Fixture f,String kind)throws Exception{
        Path attempt=null;
        switch(kind){
            case "missing-backup" -> Files.delete(backup(f,A));
            case "wrong-uuid" -> Files.write(backup(f,A),f.rows.get(B).prior);
            case "unknown-older" -> {Files.write(backup(f,A),PlayerSaveFiles.prepare(A,player(A,76)).bytes());Files.setLastModifiedTime(backup(f,A),f.rows.get(A).time);}
            case "unknown-newer" -> {Files.write(backup(f,C),PlayerSaveFiles.prepare(C,player(C,76)).bytes());Files.setLastModifiedTime(backup(f,C),f.rows.get(C).time);}
            case "earlier-latest" -> {Files.write(backup(f,A),f.rows.get(A).latest);Files.setLastModifiedTime(backup(f,A),f.rows.get(A).time);}
            case "later-prior" -> {Files.write(backup(f,C),f.rows.get(C).prior);Files.setLastModifiedTime(backup(f,C),f.rows.get(C).time);}
            case "mixed-existing-primary" -> Files.write(primary(f,A),f.rows.get(A).prior,StandardOpenOption.CREATE_NEW);
            case "wrong-level" -> LevelDatFile.saveCurrent(f.world,LevelDatFile.readCurrent(f.world).withTime(987),200);
            case "missing-level" -> Files.delete(f.world.resolve("level.dat"));
            case "pin" -> Files.writeString(Files.createDirectories(f.world.resolve("storage")).resolve("pin.txt"),"calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n");
            case "missing-prior","mixed-saved","same-tick-prior" -> alterLog(f,kind);
            case "all-mark" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-101","-all")));
            case "unknown-primary","retained-primary","changed-kept","lost-kept","foreign-kept-primary","changed-witness","missing-witness","same-ms-time","mark-resume" -> {
                var p=preview(f);attempt=begin(f);var kept=attempt.resolve("replaced");var witness=attempt.resolve("timed-past.bin");
                switch(kind){
                    case "unknown-primary" -> Files.write(primary(f,A),f.rows.get(A).prior,StandardOpenOption.CREATE_NEW);
                    case "retained-primary" -> Files.write(primary(f,C),f.rows.get(C).latest,StandardOpenOption.CREATE_NEW);
                    case "changed-kept","lost-kept","foreign-kept-primary" -> {
                        apply(f,attempt,p,null);Path old=kept.resolve(old(A));
                        if(kind.equals("changed-kept"))Files.write(old,f.rows.get(A).latest);
                        else if(kind.equals("lost-kept"))Files.delete(old);
                        else Files.write(kept.resolve(key(A)),f.rows.get(A).prior,StandardOpenOption.CREATE_NEW);
                    }
                    case "changed-witness" -> Files.writeString(witness,Files.readString(witness).replace(p.timedFiles().get(key(A)),"0".repeat(64)));
                    case "missing-witness" -> Files.delete(witness);
                    case "mark-resume" -> Files.setLastModifiedTime(f.mark,FileTime.fromMillis(MARK.toMillis()+1));
                    case "same-ms-time" -> Files.setLastModifiedTime(backup(f,C),FileTime.from(f.rows.get(C).time.toInstant().plusNanos(1)));
                }
                moveJournal(f.rescue,attempt);
            }
            case "first-hook-time","second-hook-other-primary","mark-hook" -> {
                var p=preview(f);attempt=begin(f);var active=attempt;
                reject(()->apply(f,active,p,target->{
                    if(kind.equals("mark-hook")&&target.equals(backup(f,A)))Files.setLastModifiedTime(f.mark,FileTime.fromMillis(MARK.toMillis()+1));
                    if(kind.equals("first-hook-time")&&target.equals(backup(f,A)))Files.setLastModifiedTime(backup(f,C),FileTime.from(f.rows.get(C).time.toInstant().plusNanos(1)));
                    if(kind.equals("second-hook-other-primary")&&target.equals(backup(f,B)))Files.write(primary(f,A),f.rows.get(A).prior);
                }));
                check(Files.notExists(primary(f,B))&&(kind.equals("second-hook-other-primary")||Files.notExists(primary(f,A))),"before-image refusal published another primary");
                moveJournal(f.rescue,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        Path source=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(source);
        var disk=new LinkedHashMap<Path,byte[]>();try(var walk=Files.walk(f.world.resolve("players/data"))){for(var p:walk.filter(Files::isRegularFile).toList())disk.put(p,Files.readAllBytes(p));}
        if(attempt==null){reject(()->OfflineWorldRecovery.preview(f.world,f.rescue,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.rescue,f.world.resolveSibling("private"),"world",150));
            check(Files.notExists(f.world.resolveSibling("private")),"refusal made private world");}
        reject(()->{try(var world=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}});
        for(var r:disk.entrySet())check(Arrays.equals(r.getValue(),Files.readAllBytes(r.getKey())),"refusal changed physical UUID input");
        for(var id:IDS)check(disk.containsKey(primary(f,id))==Files.exists(primary(f,id))&&disk.containsKey(backup(f,id))==Files.exists(backup(f,id)),"refusal created or removed UUID name");
        check(Arrays.equals(journal,Files.readAllBytes(source))&&Arrays.equals(f.terrain,Files.readAllBytes(f.world.resolve(REGION))),"refusal changed journal/terrain");
    }
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported native UUID backup cut admitted");}
    private static void check(boolean b,String text){if(!b)throw new AssertionError(text);}
}
