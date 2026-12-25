package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntArrayTag;
import calcite.wire.NbtCodec.IntTag;
import java.io.IOException;
import java.nio.file.*;
import java.nio.channels.FileChannel;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.util.*;

/** Native timed metadata comparison is strictly later than the mark's own mtime. */
public final class RescueTimedPlayerRecoveryTest {
    private static final UUID EARLY=new UUID(3247,1),TIE=new UUID(3247,2),LATE=new UUID(3247,3),OTHER=new UUID(3247,4);
    private static final List<UUID> PLAYERS=List.of(EARLY,TIE,LATE);
    private static final String ID="0011",LOG="journal-7.bin";
    private static final FileTime MARK_TIME=FileTime.fromMillis(99_000);
    private record Fixture(Path root,Path journal,Path log,Path mark,byte[] logBytes,byte[] level,
                           Map<UUID,byte[]> current,Map<UUID,byte[]> old,Map<UUID,byte[]> pending,
                           Map<UUID,FileTime> times,byte[] neighbor,List<String> older) {}
    private static String key(UUID id){return "players/data/"+id+".dat";}
    private static Path primary(Fixture f,UUID id){return f.root.resolve(key(id));}
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("timed-player-recovery");
        try{
            direct(scratch.resolve("direct"));
            resume(scratch.resolve("resume"),false);
            resume(scratch.resolve("resume-empty-older"),true);
            for(String kind:List.of("unknown-current","unknown-retained","changed-witness","changed-marker","no-sidecar","old-attempt","lost-before-image","changed-before-image"))
                resumeRefused(scratch.resolve(kind),kind);
            for(String kind:List.of("wrong-uuid","missing","empty","bad","all","mixed-level","mixed-terrain","mixed-other","ambiguous"))
                refused(scratch.resolve(kind),kind);
        }finally{try(var walk=Files.walk(scratch)){for(var at:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(at);}}
        System.out.println("RescueTimedPlayerRecoveryTest: earlier/equal/later mtime, valid UUID primary, exact copy/start/archive, two resumed decisions, 17 refused inputs/cuts");
    }
    private static Fixture fixture(Path parent,boolean empty,boolean markPresent)throws Exception{
        Path root=Files.createDirectories(parent.resolve("world")), journal=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(root);Files.createFile(root.resolve("session.lock"));
        var folder=root.resolve("players/data");var store=new PlayerSaveFiles(folder,Clock.systemUTC());
        Path mark=root.resolve("rescue-past-"+ID+"-100");
        if(markPresent)makeMark(mark);
        var current=new LinkedHashMap<UUID,byte[]>();var old=new LinkedHashMap<UUID,byte[]>();var pending=new LinkedHashMap<UUID,byte[]>();
        var times=new LinkedHashMap<UUID,FileTime>();
        for(int i=0;i<PLAYERS.size();i++){
            var id=PLAYERS.get(i);
            store.save(id,player(id,9));store.save(id,player(id,10+i));
            Path path=root.resolve(key(id));
            FileTime time=FileTime.fromMillis(empty?98_000:98_000+i*1_000);
            Files.setLastModifiedTime(path,time);
            times.put(id,Files.getLastModifiedTime(path));
            current.put(id,Files.readAllBytes(path));old.put(id,Files.readAllBytes(path.resolveSibling(path.getFileName()+"_old")));
            pending.put(id,PlayerSaveFiles.prepare(id,player(id,20+i)).bytes());
        }
        store.save(OTHER,player(OTHER,88));byte[] neighbor=Files.readAllBytes(root.resolve(key(OTHER)));
        byte[] level=Files.readAllBytes(root.resolve("level.dat"));
        Path log=journal.resolve(LOG);write(log,level,PLAYERS.stream()
                .map(id->new RescueJournalFrames.Record(1,30,key(id),pending.get(id))).toList());
        return new Fixture(root,journal,log,mark,Files.readAllBytes(log),level,current,old,pending,times,neighbor,empty?List.of():List.of(key(LATE)));
    }
    private static CompoundTag player(UUID id,int marker){
        long a=id.getMostSignificantBits(),b=id.getLeastSignificantBits();
        return PlayerSaveFiles.withPose(new CompoundTag(Map.of("UUID",new IntArrayTag(new int[]{
                (int)(a>>>32),(int)a,(int)(b>>>32),(int)b}),"fixture",new IntTag(marker),
                "SelectedItemSlot",new IntTag(marker%9))),"minecraft:overworld",new SavedPlayerPosition.Position(8.5,64,8.5),
                new SavedPlayerPosition.Rotation(0,0));
    }
    private static void write(Path path,byte[] level,List<RescueJournalFrames.Record> rows)throws IOException{
        Files.deleteIfExists(path);
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,ID,SavedWorldWritePlan.digest(level),0);
        try(var file=RescueJournalFile.create(path,header)){file.append(30,rows);}
    }
    private static void makeMark(Path path)throws IOException{Files.createFile(path);Files.setLastModifiedTime(path,MARK_TIME);}
    private static void direct(Path parent)throws Exception{
        var f=fixture(parent,false,true);
        var preview=OfflineWorldRecovery.preview(f.root,f.journal,"world");
        check(preview.files()==2&&preview.records()==0&&preview.older().equals(f.older),"native strict file time selection differs");
        check(preview.timedFiles().get(key(LATE)).equals(SavedWorldWritePlan.digest(f.current.get(LATE))),"initial bytes not witnessed");
        Path copy=parent.resolve("copy");
        check(OfflineWorldRecovery.recover(f.root,f.journal,copy,"world",120).files()==2,"copy count differs");
        verify(f,copy);
        for(var id:PLAYERS)check(Arrays.equals(f.current.get(id),Files.readAllBytes(primary(f,id)))&&
                f.times.get(id).equals(Files.getLastModifiedTime(primary(f,id))),"private copy changed original primary/mTime");
        check(Arrays.equals(f.logBytes,Files.readAllBytes(f.log)),"copy changed log");
        start(f);verify(f,f.root);archive(f);
        check(Files.getLastModifiedTime(primary(f,LATE)).toMillis()>f.times.get(LATE).toMillis(),"retained file not reissued");
        check(Files.getLastModifiedTime(f.mark).equals(MARK_TIME),"timed mark changed");
    }
    private static Path begin(Fixture f)throws IOException{
        try(var lock=FileChannel.open(f.root.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.root,f.journal,"world",held,Map.of(LOG,f.logBytes));
            check(attempt!=null,"missing timed attempt");return attempt;
        }
    }
    private static void resume(Path parent,boolean empty)throws Exception{
        var f=fixture(parent,empty,true);var preview=OfflineWorldRecovery.preview(f.root,f.journal,"world");var attempt=begin(f);
        Path marker=attempt.resolve("attempt.bin"),witness=attempt.resolve("timed-past.bin");
        byte[] intent=Files.readAllBytes(marker),proof=Files.readAllBytes(witness);
        String text=Files.readString(marker),w=Files.readString(witness);
        for(var id:PLAYERS){
            check(text.contains("older="+key(id)+"\n")==f.older.contains(key(id)),"wrong persisted older row");
            check(w.contains("player="+SavedWorldWritePlan.digest(f.current.get(id))+" "+key(id)+"\n"),"missing exact initial player digest");
        }
        applyFixture(f,preview,attempt);
        // Simulate an interrupted durable rewrite: the earlier original body
        // is visible again despite the later file timestamp. Persisted
        // selection must apply the journal and not use the observed mtime.
        Files.write(primary(f,EARLY),f.current.get(EARLY));
        Files.setLastModifiedTime(primary(f,EARLY),FileTime.fromMillis(200_000));
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.journal);
        start(f);verify(f,f.root);
        var archived=archive(f);
        check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin"))),"attempt marker rewritten");
        check(Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"timed player witness rewritten");
    }
    private static void applyFixture(Fixture f,StockRescueReplay.Preview preview,Path attempt)throws Exception{
        try(var lock=FileChannel.open(f.root.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock()){
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);
            keep.setAccessible(true);
            var selection=new StockRescueReplay.TimedSelection(preview.timedWitness(),Set.copyOf(f.older),preview.timedFiles());
            var applied=StockRescueReplay.applyOwnedTimedReport(f.root,held,"world",Map.of(LOG,f.logBytes),150,target->{
                try{keep.invoke(null,f.root,attempt.resolve("replaced"),target);}
                catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
                catch(ReflectiveOperationException e){throw new AssertionError(e);}
            },selection);
            check(applied.older().equals(f.older),"first native-style selection changed");
            verify(f,f.root);
        }
    }

    private static void resumeRefused(Path parent,String kind)throws Exception{
        var f=fixture(parent,false,!kind.equals("old-attempt"));
        var preview=(!kind.equals("old-attempt"))?OfflineWorldRecovery.preview(f.root,f.journal,"world"):null;
        var attempt=begin(f);
        Path witness=attempt.resolve("timed-past.bin");
        switch(kind){
            case "unknown-current" -> {Files.write(primary(f,EARLY),PlayerSaveFiles.prepare(EARLY,player(EARLY,99)).bytes());
                Files.setLastModifiedTime(primary(f,EARLY),FileTime.fromMillis(200_000));}
            case "unknown-retained" -> {Files.write(primary(f,LATE),PlayerSaveFiles.prepare(LATE,player(LATE,98)).bytes());
                Files.setLastModifiedTime(primary(f,LATE),FileTime.fromMillis(200_000));}
            case "changed-witness" -> Files.writeString(witness,Files.readString(witness).replace(
                    SavedWorldWritePlan.digest(f.current.get(EARLY)),SavedWorldWritePlan.digest(f.pending.get(EARLY))));
            case "changed-marker" -> Files.setLastModifiedTime(f.mark,FileTime.fromMillis(105_000));
            case "no-sidecar" -> Files.move(witness,parent.resolve("kept-sidecar"),StandardCopyOption.ATOMIC_MOVE);
            case "old-attempt" -> makeMark(f.mark);
            case "lost-before-image","changed-before-image" -> {
                applyFixture(f,preview,attempt);
                Path kept=attempt.resolve("replaced").resolve(key(EARLY));
                if(kind.equals("lost-before-image"))Files.move(kept,parent.resolve("saved-evidence.dat"),StandardCopyOption.ATOMIC_MOVE);
                else Files.write(kept,f.pending.get(EARLY));
            }
            default -> throw new AssertionError(kind);
        }
        var current=snapshot(f);byte[] marker=Files.readAllBytes(attempt.resolve("attempt.bin"));
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.journal);
        reject(()->start(f));
        preserved(f,current);check(Arrays.equals(marker,Files.readAllBytes(attempt.resolve("attempt.bin"))),"refused marker changed");
        check(Arrays.equals(f.logBytes,Files.readAllBytes(attempt.resolve(LOG))),"refused attempt changed journal");
        if(!kind.endsWith("before-image"))check(Files.notExists(attempt.resolve("replaced")),"refused attempt wrote data");
    }
    private static void refused(Path parent,String kind)throws Exception{
        var f=fixture(parent,false,true);
        var rows=RescueJournalFrames.read(f.logBytes).batches().getFirst().records();
        switch(kind){
            case "wrong-uuid" -> Files.write(primary(f,LATE),PlayerSaveFiles.prepare(OTHER,player(OTHER,77)).bytes());
            case "missing" -> Files.delete(primary(f,LATE)); // Previous file still exists, but is not authority.
            case "empty" -> Files.write(primary(f,LATE),new byte[0]);
            case "bad" -> Files.write(primary(f,LATE),new byte[]{1,2,3});
            case "all" -> Files.move(f.mark,f.root.resolve("rescue-past-"+ID+"-all"),StandardCopyOption.ATOMIC_MOVE);
            case "mixed-level","mixed-terrain","mixed-other" -> {
                var extra=new ArrayList<>(rows);
                String key=switch(kind){case "mixed-level"->"level.dat";case "mixed-terrain"->"dimensions/minecraft/overworld/region/c.0.0.chunk";default->"players/stats/"+LATE+".json";};
                byte[] payload;
                if(kind.equals("mixed-level"))payload=f.level;
                else if(kind.equals("mixed-terrain")){
                    try(var region=AnvilRegionFile.openReadOnly(f.root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                        payload=region.readJournalRecord(new ChunkPos(0,0)).orElseThrow();
                    }
                }else payload=("{\"stats\":{},\"DataVersion\":"+MinecraftProtocol.DATA_VERSION+"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                // Actual valid ordinary mixed records remain outside this slice.
                extra.add(new RescueJournalFrames.Record(1,31,key,payload));write(f.log,f.level,extra);
            }
            case "ambiguous" -> Files.createFile(f.root.resolve("rescue-past-"+ID+"-101"));
            default -> throw new AssertionError(kind);
        }
        var prior=snapshot(f);byte[] log=Files.readAllBytes(f.log);
        reject(()->OfflineWorldRecovery.preview(f.root,f.journal,"world"));
        reject(()->OfflineWorldRecovery.recover(f.root,f.journal,parent.resolve("copy"),"world",120));
        check(Files.notExists(parent.resolve("copy")),"refusal created private copy "+kind);
        reject(()->start(f));preserved(f,prior);check(Arrays.equals(log,Files.readAllBytes(f.log)),"refused log changed");
        try(var files=Files.list(f.journal)){check(files.noneMatch(x->x.getFileName().toString().startsWith("recovering-")),"refusal began attempt");}
    }
    private static Map<UUID,byte[]> snapshot(Fixture f)throws IOException{
        var out=new LinkedHashMap<UUID,byte[]>();for(var id:PLAYERS)if(Files.exists(primary(f,id)))out.put(id,Files.readAllBytes(primary(f,id)));return out;
    }
    private static void preserved(Fixture f,Map<UUID,byte[]> observed)throws IOException{
        for(var id:PLAYERS){
            check(observed.containsKey(id)==Files.exists(primary(f,id)),"primary presence changed");
            if(observed.containsKey(id))check(Arrays.equals(observed.get(id),Files.readAllBytes(primary(f,id))),"primary changed "+id);
        }
    }
    private static void verify(Fixture f,Path root)throws IOException{
        var store=PlayerSaveFiles.readOnly(root.resolve("players/data"));
        for(var id:PLAYERS){
            Path path=root.resolve(key(id));boolean keep=f.older.contains(key(id));
            check(Arrays.equals((keep?f.current:f.pending).get(id),Files.readAllBytes(path)),"wrong player "+id);
            check(Arrays.equals(f.old.get(id),Files.readAllBytes(path.resolveSibling(path.getFileName()+"_old"))),"previous backup changed");
            check(store.load(id).orElseThrow().from()==PlayerSaveFiles.From.CURRENT,"wrong player load origin");
        }
        check(Arrays.equals(f.neighbor,Files.readAllBytes(root.resolve(key(OTHER))))&&Arrays.equals(f.level,Files.readAllBytes(root.resolve("level.dat"))),"unrelated metadata changed");
    }
    private static Path archive(Fixture f)throws IOException{
        Path path;try(var list=Files.list(f.journal)){
            var archived=list.filter(x->x.getFileName().toString().startsWith("applied-")).toList();
            check(archived.size()==1,"archive missing");path=archived.getFirst();
        }
        check(Arrays.equals(f.logBytes,Files.readAllBytes(path.resolve(LOG))),"journal archive changed");
        for(var id:PLAYERS)check(Arrays.equals(f.current.get(id),Files.readAllBytes(path.resolve("replaced").resolve(key(id)))),"first before-image differs "+id);
        return path;
    }
    private static void start(Fixture f)throws IOException{try(var owner=SavedWorldStart.openWithRescueJournal(f.root,f.journal,"world",16L<<20)){}}
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported timed player state admitted");}
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
}
