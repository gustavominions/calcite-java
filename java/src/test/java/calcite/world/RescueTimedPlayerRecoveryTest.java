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
            mixedDirect(scratch.resolve("mixed-direct"));
            mixedResume(scratch.resolve("mixed-resume"),false);
            mixedResume(scratch.resolve("mixed-partial"),true);
            for(String kind:List.of("terrain-current","terrain-retained","terrain-lost-before-image","terrain-changed-before-image","terrain-unknown-after-apply","terrain-witness","terrain-pinned"))
                mixedRefused(scratch.resolve(kind),kind);
            for(String kind:List.of("wrong-uuid","missing","empty","bad","all","mixed-level","mixed-terrain-absent","mixed-other","ambiguous"))
                refused(scratch.resolve(kind),kind);
        }finally{try(var walk=Files.walk(scratch)){for(var at:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(at);}}
        System.out.println("RescueTimedPlayerRecoveryTest: earlier/equal/later mtime, valid UUID primary, exact copy/start/archive, two resumed decisions, 17 refused inputs/cuts; mixed player+inline terrain: 7 exact witnesses, direct/cold/two resumed cuts and 7 additional integrity refusals");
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
            case "mixed-level","mixed-terrain-absent","mixed-other" -> {
                var extra=new ArrayList<>(rows);
                String key=switch(kind){case "mixed-level"->"level.dat";case "mixed-terrain-absent"->"dimensions/minecraft/overworld/region/c.0.0.chunk";default->"players/stats/"+LATE+".json";};
                byte[] payload;
                if(kind.equals("mixed-level"))payload=f.level;
                else if(kind.equals("mixed-terrain-absent")){
                    try(var region=AnvilRegionFile.open(f.root.resolve("dimensions/minecraft/overworld/region"),0,0,true)){
                        payload=region.readJournalRecord(new ChunkPos(0,0)).orElseThrow();
                        region.clear(new ChunkPos(0,0),99);
                    }
                }else payload=("{\"stats\":{},\"DataVersion\":"+MinecraftProtocol.DATA_VERSION+"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                // Missing inline terrain and other file families remain outside this slice.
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
    private static final String REGION="dimensions/minecraft/overworld/region";
    private static final ChunkPos TA=new ChunkPos(10,10),TB=new ChunkPos(11,10),TC=new ChunkPos(12,10),TD=new ChunkPos(13,10);
    private static final List<ChunkPos> TERRAIN=List.of(TA,TB,TC,TD);
    private static String terrainKey(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    private record Mixed(Fixture f,Map<ChunkPos,byte[]> original,Map<ChunkPos,byte[]> oldRaw,
                         Map<ChunkPos,byte[]> pending,byte[] neighbor,byte[] wholeRegion){}
    private static byte[] terrain(ChunkPos at,long time)throws IOException{
        var doc=ChunkNbtDocument.createFull(at,-4);
        var tags=new LinkedHashMap<>(doc.tag().children());tags.put("LastUpdate",new calcite.wire.NbtCodec.LongTag(time));
        return doc.withTag(new CompoundTag(tags)).bytes();
    }
    private static byte[] terrainRecord(byte[] raw)throws IOException{
        var packed=AnvilCompression.DEFLATE.compress(raw);
        return java.nio.ByteBuffer.allocate(packed.length+5).putInt(packed.length+1)
                .put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
    }
    private static Mixed mixed(Path parent)throws Exception{
        var f=fixture(parent,false,true);
        Map<ChunkPos,byte[]> original=new LinkedHashMap<>(),raw=new LinkedHashMap<>(),pending=new LinkedHashMap<>();
        byte[] neighbor;
        try(var region=AnvilRegionFile.open(f.root.resolve(REGION),0,0,true)){
            for(int i=0;i<TERRAIN.size();i++){
                var at=TERRAIN.get(i);
                byte[] body=terrain(at,i==0?900:5); // LastUpdate intentionally opposite to slot time.
                region.write(at,body,AnvilCompression.DEFLATE,switch(i){case 0->99;case 1->100;case 2->101;default->Integer.MIN_VALUE;});
                raw.put(at,body);original.put(at,region.readJournalRecord(at).orElseThrow());
                pending.put(at,terrainRecord(terrain(at,20+i)));
            }
            neighbor=region.readJournalRecord(new ChunkPos(0,0)).orElseThrow();
        }
        var players=RescueJournalFrames.read(f.logBytes).batches().getFirst().records();
        var rows=List.of(players.get(0),new RescueJournalFrames.Record(1,30,terrainKey(TA),pending.get(TA)),
                new RescueJournalFrames.Record(1,30,terrainKey(TB),pending.get(TB)),players.get(1),players.get(2),
                new RescueJournalFrames.Record(1,30,terrainKey(TC),pending.get(TC)),
                new RescueJournalFrames.Record(1,30,terrainKey(TD),pending.get(TD)));
        write(f.log,f.level,rows);
        f=new Fixture(f.root,f.journal,f.log,f.mark,Files.readAllBytes(f.log),f.level,f.current,f.old,f.pending,f.times,
                f.neighbor,List.of(terrainKey(TB),key(LATE),terrainKey(TC)));
        return new Mixed(f,original,raw,pending,neighbor,Files.readAllBytes(f.root.resolve(REGION).resolve(TA.regionFilename())));
    }
    private static void verifyMixed(Mixed m,Path root)throws IOException{
        verify(m.f,root);
        try(var region=AnvilRegionFile.openReadOnly(root.resolve(REGION),0,0)){
            for(var at:TERRAIN){
                boolean keep=m.f.older.contains(terrainKey(at));
                check(Arrays.equals((keep?m.original:m.pending).get(at),region.readJournalRecord(at).orElseThrow()),"wrong mixed slot "+at);
                if(keep)check(region.timestamp(at)==(at.equals(TB)?100:101),"mixed retained time changed");
            }
            check(Arrays.equals(m.neighbor,region.readJournalRecord(new ChunkPos(0,0)).orElseThrow()),"mixed untouched neighbor changed");
        }
    }
    private static StockRescueReplay.Preview mixedPreview(Mixed m)throws IOException{
        var f=m.f;var p=OfflineWorldRecovery.preview(f.root,f.journal,"world");
        check(p.files()==2&&p.records()==2&&p.older().equals(f.older),"mixed native second/millisecond threshold/order differs");
        check(p.timedFiles().size()==7,"mixed witness missing");
        for(var at:TERRAIN)check(SavedWorldWritePlan.digest(m.original.get(at)).equals(p.timedFiles().get(terrainKey(at))),"mixed slot not witnessed");
        for(var id:PLAYERS)check(SavedWorldWritePlan.digest(f.current.get(id)).equals(p.timedFiles().get(key(id))),"mixed player not witnessed");
        return p;
    }
    private static void archiveMixed(Mixed m)throws IOException{
        Path path=archive(m.f);
        check(Arrays.equals(m.wholeRegion,Files.readAllBytes(path.resolve("replaced").resolve(REGION).resolve(TA.regionFilename()))),"mixed before-image region changed");
        String witness=Files.readString(path.resolve("timed-past.bin"));
        check(witness.contains("terrain-sha256=")&&witness.contains("players-sha256="),"mixed witness lost section");
    }
    private static void mixedDirect(Path parent)throws Exception{
        var m=mixed(parent);var f=m.f;mixedPreview(m);
        Path copy=parent.resolve("copy");
        var applied=OfflineWorldRecovery.recover(f.root,f.journal,copy,"world",120);
        check(applied.files()==2&&applied.records()==2,"mixed copy count");
        verifyMixed(m,copy);
        check(Arrays.equals(m.wholeRegion,Files.readAllBytes(f.root.resolve(REGION).resolve(TA.regionFilename()))),"copy mutated source region");
        preserved(f,f.current);check(Arrays.equals(f.logBytes,Files.readAllBytes(f.log)),"copy changed journal");
        start(f);verifyMixed(m,f.root);archiveMixed(m);
    }
    private static void mixedResume(Path parent,boolean partial)throws Exception{
        var m=mixed(parent);var f=m.f;var preview=mixedPreview(m);var attempt=begin(f);
        byte[] marker=Files.readAllBytes(attempt.resolve("attempt.bin")),witness=Files.readAllBytes(attempt.resolve("timed-past.bin"));
        if(partial){
            // Real interrupted attempt: both changed player files have
            // been published and kept; the first region keep is refused.
            try(var lock=FileChannel.open(f.root.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock()){
                var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);
                keep.setAccessible(true);
                var selected=new StockRescueReplay.TimedSelection(preview.timedWitness(),Set.copyOf(f.older),preview.timedFiles());
                reject(()->StockRescueReplay.applyOwnedTimedReport(f.root,held,"world",Map.of(LOG,f.logBytes),150,target->{
                    if(target.getFileName().toString().endsWith(".mca"))throw new IOException("fixture interrupted after players");
                    try{keep.invoke(null,f.root,attempt.resolve("replaced"),target);}
                    catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
                    catch(ReflectiveOperationException e){throw new AssertionError(e);}
                },selected));
            }
            verify(f,f.root);
            check(Arrays.equals(m.wholeRegion,Files.readAllBytes(f.root.resolve(REGION).resolve(TA.regionFilename()))),"partial attempt wrote region");
        }else{
            applyFixture(f,preview,attempt);verifyMixed(m,f.root);
            // Both old bodies become visible with later timestamps. The
            // persisted selection, not a new threshold decision, wins.
            Files.write(primary(f,EARLY),f.current.get(EARLY));Files.setLastModifiedTime(primary(f,EARLY),FileTime.fromMillis(200_000));
            try(var region=AnvilRegionFile.open(f.root.resolve(REGION),0,0,true)){
                region.write(TA,m.oldRaw.get(TA),AnvilCompression.DEFLATE,200);
            }
        }
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.journal);
        start(f);verifyMixed(m,f.root);archiveMixed(m);
        Path archived=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&
                Arrays.equals(witness,Files.readAllBytes(archived.resolve("timed-past.bin"))),"mixed resume rewrote witness");
    }
    private static void mixedRefused(Path parent,String kind)throws Exception{
        var m=mixed(parent);var f=m.f;var preview=mixedPreview(m);var attempt=begin(f);
        Path kept=attempt.resolve("replaced").resolve(REGION).resolve(TA.regionFilename());
        switch(kind){
            case "terrain-current","terrain-retained" -> {
                var at=kind.equals("terrain-current")?TA:TB;
                try(var region=AnvilRegionFile.open(f.root.resolve(REGION),0,0,true)){
                    region.write(at,terrain(at,998),AnvilCompression.DEFLATE,200);
                }
            }
            case "terrain-lost-before-image","terrain-changed-before-image","terrain-unknown-after-apply" -> {
                applyFixture(f,preview,attempt);verifyMixed(m,f.root);
                if(kind.equals("terrain-lost-before-image"))Files.move(kept,parent.resolve("saved-region.mca"),StandardCopyOption.ATOMIC_MOVE);
                else try(var region=AnvilRegionFile.open(kind.equals("terrain-changed-before-image")?kept.getParent():f.root.resolve(REGION),0,0,true)){
                    region.write(TA,terrain(TA,998),AnvilCompression.DEFLATE,200);
                }
            }
            case "terrain-pinned" -> {
                var pin=Files.createDirectories(f.root.resolve(REGION).getParent().resolve("storage")).resolve("pin.txt");
                Files.writeString(pin,"calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n");
            }
            case "terrain-witness" -> {
                var proof=attempt.resolve("timed-past.bin");
                Files.writeString(proof,Files.readString(proof).replace(SavedWorldWritePlan.digest(m.original.get(TA)),SavedWorldWritePlan.digest(m.pending.get(TA))));
            }
            default -> throw new AssertionError(kind);
        }
        var players=snapshot(f);byte[] region=Files.readAllBytes(f.root.resolve(REGION).resolve(TA.regionFilename()));
        byte[] intent=Files.readAllBytes(attempt.resolve("attempt.bin")),proof=Files.readAllBytes(attempt.resolve("timed-past.bin"));
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.journal);
        reject(()->start(f));preserved(f,players);
        check(Arrays.equals(region,Files.readAllBytes(f.root.resolve(REGION).resolve(TA.regionFilename()))),"refused mixed attempt mutated region");
        check(Arrays.equals(f.logBytes,Files.readAllBytes(attempt.resolve(LOG))),"refused mixed attempt changed journal");
        check(Arrays.equals(intent,Files.readAllBytes(attempt.resolve("attempt.bin")))&&
                Arrays.equals(proof,Files.readAllBytes(attempt.resolve("timed-past.bin"))),"refused mixed attempt changed witness");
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
