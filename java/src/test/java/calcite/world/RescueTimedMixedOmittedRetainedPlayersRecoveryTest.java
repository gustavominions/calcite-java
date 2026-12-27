package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Actual offline UUID checkpoint chain; latest already-later primaries
 * are observed only alongside the native mixed omitted terrain history. */
public final class RescueTimedMixedOmittedRetainedPlayersRecoveryTest {
    private static final String REGION="dimensions/minecraft/overworld/region",LOG="journal-1.bin";
    private static final UUID P=new UUID(3247,21),Q=new UUID(3247,22),R=new UUID(3247,23),OTHER=new UUID(3247,24);
    private static final List<UUID> PLAYERS=List.of(P,Q,R);
    private static final ChunkPos A=new ChunkPos(-1,0),B=new ChunkPos(-2,0),C=new ChunkPos(-3,0),D=new ChunkPos(1,0),
            E=new ChunkPos(0,0),H=new ChunkPos(42,0),NEIGHBOR=new ChunkPos(2,0);
    private static final List<ChunkPos> SLOTS=List.of(A,B,C,D,E,H),READONLY=List.of(A,H),READABLE=List.of(B,C,D,E),
            LARGE=List.of(A,B,C,D,H);
    private static final List<String> OLDER=List.of(key(P),key(Q),key(R),key(B));
    private static final Set<String> SUPPRESSED=Set.of(key(A));
    private static final FileTime MARK=FileTime.fromMillis(99_000),BACKUP_TIME=FileTime.fromMillis(95_000),STAMP=FileTime.fromMillis(91_000);
    private static final List<String> CONTROLS=List.of("player-earlier","player-equal","player-old-later","player-wrong-uuid","player-missing","player-unknown-later",
            "mixed-command","mixed-stats","mixed-progress","retained-time-drift","retained-same-ms-drift","retained-raw-drift",
            "kept-primary-drift","unexpected-backup-copy","player-witness","first-hook-other-primary","first-hook-primary-time","second-hook-primary-time",
            "final-primary-time","other-region-header-hook");
    private record PlayerCut(byte[] first,byte[] latest,byte[] backup,CompoundTag data,FileTime time,Object key,Object backupKey){}
    private record Slot(byte[] before,byte[] initialRaw,int timestamp,byte[] after,byte[] afterRaw){}
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] prefix,byte[] level,Map<UUID,PlayerCut> players,
                           Map<ChunkPos,Slot> slots,Map<Integer,byte[]> regions,Object readOnlyRegionKey,byte[] neighbor,byte[] other){}
    private static String key(UUID id){return "players/data/"+id+".dat";}
    private static String backup(UUID id){return key(id)+"_old";}
    private static String key(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path root=Files.createTempDirectory("stock-mixed-readonly-player");
        try{
            var source=fixture(root.resolve("source"));direct(copy(source,root.resolve("direct")));
            for(String cut:List.of("first-region","before-first-player-copy","after-first-player-copy","moved","resurfaced","lost-player-copy"))
                resumed(copy(source,root.resolve(cut)),cut);
            for(String kind:CONTROLS)refused(copy(source,root.resolve(kind)),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedMixedOmittedRetainedPlayersRecoveryTest: 3 actual retained UUID primaries, ten real journal frames + five oversized records, 9 exact witnesses, no player writes/backup changes, six killed JVMs, "+CONTROLS.size()+" controls");
    }
    private static CompoundTag player(UUID id,int marker){
        long a=id.getMostSignificantBits(),b=id.getLeastSignificantBits();
        return PlayerSaveFiles.withPose(new CompoundTag(Map.of("UUID",new IntArrayTag(new int[]{
                (int)(a>>>32),(int)a,(int)(b>>>32),(int)b}),"fixture",new IntTag(marker),"SelectedItemSlot",new IntTag(marker%9))),
                "minecraft:overworld",new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(0,0));
    }
    private static byte[] chunk(ChunkNbtDocument base,ChunkPos at,long last,int fixture)throws IOException{
        var fields=new LinkedHashMap<>(base.tag().children());fields.put("xPos",new IntTag(at.x()));fields.put("zPos",new IntTag(at.z()));
        fields.put("LastUpdate",new LongTag(last));fields.put("fixture",new IntTag(fixture));return base.withTag(new CompoundTag(fields)).bytes();
    }
    private static byte[] frame(byte[] compressed){
        return ByteBuffer.allocate(compressed.length+5).putInt(compressed.length+1).put((byte)AnvilCompression.DEFLATE.id()).put(compressed).array();
    }
    private static byte[] oversized(byte[] body)throws IOException{
        var bytes=new ByteArrayOutputStream();var deflater=new Deflater(Deflater.BEST_SPEED);
        try(var out=new DataOutputStream(new DeflaterOutputStream(bytes,deflater))){
            check(body[body.length-1]==0,"actual stock base NBT incomplete");out.write(body,0,body.length-1);
            out.writeByte(7);out.writeUTF("fixturePad");out.writeInt(33_600_000);
            var block=new byte[8192];for(int left=33_600_000;left>0;left-=Math.min(left,block.length))out.write(block,0,Math.min(left,block.length));out.writeByte(0);
        }finally{deflater.end();}
        byte[] raw=frame(bytes.toByteArray());check(raw.length<=255L*AnvilRegionFile.SECTOR_BYTES,"oversized fixture external");return raw;
    }
    private static byte[] slot(Path world,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),at.regionX(),at.regionZ())){return region.readJournalRecord(at).orElseThrow();}
    }
    private static Fixture fixture(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        var playerFiles=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
        for(var id:PLAYERS){playerFiles.save(id,player(id,2));playerFiles.save(id,player(id,3));}
        playerFiles.save(OTHER,player(OTHER,88));byte[] other=Files.readAllBytes(world.resolve(key(OTHER)));
        Path folder=world.resolve(REGION);ChunkNbtDocument base;byte[] neighbor=slot(world,NEIGHBOR);
        try(var region=AnvilRegionFile.openReadOnly(folder,0,0)){base=ChunkNbtDocument.read(region.read(new ChunkPos(0,0)).orElseThrow());}
        var slots=new LinkedHashMap<ChunkPos,Slot>();Map<ChunkPos,Integer> times=Map.of(A,100,B,99,C,99,D,Integer.MIN_VALUE,E,99,H,99);
        for(var at:SLOTS)try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            long last=at.equals(H)?500:at.equals(B)?50:at.equals(D)?20:5;
            byte[] initial=chunk(base,at,last,1),fallback=READABLE.contains(at)?chunk(base,at,20,2):null;
            region.write(at,initial,AnvilCompression.DEFLATE,times.get(at));
            slots.put(at,new Slot(region.readJournalRecord(at).orElseThrow(),initial,times.get(at),null,fallback));
        }
        var first=new LinkedHashMap<UUID,byte[]>();var sources=new LinkedHashMap<UUID,PlayerSaveFiles.CheckpointSource>();
        var players=new LinkedHashMap<UUID,PlayerCut>();
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock();
            var rescue=StockWorldRescue.open(world,logs,"world",16L<<20,held)){
            for(int i=0;i<PLAYERS.size();i++){
                var id=PLAYERS.get(i);int index=i;var capture=playerFiles.captureCheckpoint(id);
                check(capture.current().orElseThrow().equals(player(id,3)),"existing UUID primary not captured");
                var ready=PlayerSaveFiles.prepareCheckpoint(capture.source(),player(id,10+i));
                var next=playerFiles.publishCheckpoint(ready,()->rescue.playerCheckpoint(id,ready.bytes(),null,null,10+index));
                byte[] bytes=Files.readAllBytes(world.resolve(key(id)));
                check(Arrays.equals(bytes,ready.bytes()),"first actual primary differs");
                first.put(id,bytes);sources.put(id,next);
            }
            for(var at:READABLE)try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
                var s=slots.get(at);var doc=ChunkNbtDocument.read(s.afterRaw);var compressed=AnvilCompression.DEFLATE.compress(s.afterRaw);
                region.checkReplacePreflight(at);region.checkEncodedReplacePreflight(at,compressed.length,AnvilCompression.DEFLATE);
                rescue.tick(20);rescue.terrain(REGION,at,doc.tag(),s.afterRaw);
                region.write(at,s.afterRaw,AnvilCompression.DEFLATE,20);var actual=region.readJournalRecord(at).orElseThrow();
                check(Arrays.equals(actual,frame(compressed)),"actual readable MCA receipt differs");
                slots.put(at,new Slot(s.before,s.initialRaw,s.timestamp,actual,s.afterRaw));
            }
            for(int i=0;i<PLAYERS.size();i++){
                var id=PLAYERS.get(i);int index=i;var data=player(id,20+i);var ready=PlayerSaveFiles.prepareCheckpoint(sources.get(id),data);
                playerFiles.publishCheckpoint(ready,()->rescue.playerCheckpoint(id,ready.bytes(),null,null,30+index));
                var path=world.resolve(key(id));var previous=world.resolve(backup(id));
                byte[] primary=Files.readAllBytes(path),backup=Files.readAllBytes(previous);
                check(Arrays.equals(primary,ready.bytes())&&Arrays.equals(backup,first.get(id)),"actual latest UUID primary/backup source mismatch");
                Files.setLastModifiedTime(path,FileTime.from(Instant.ofEpochSecond(100+i,456_789_123+i)));
                Files.setLastModifiedTime(previous,BACKUP_TIME);
                var attrs=Files.readAttributes(path,BasicFileAttributes.class);
                players.put(id,new PlayerCut(first.get(id),primary,backup,data,attrs.lastModifiedTime(),attrs.fileKey(),Files.readAttributes(previous,BasicFileAttributes.class).fileKey()));
            }
        }
        Path log=logs.resolve(LOG);byte[] prefix=Files.readAllBytes(log);var parsed=RescueJournalFrames.read(prefix);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==10,"real ordinary saver prefix differs");
        for(int i=0;i<PLAYERS.size();i++){
            var id=PLAYERS.get(i);var a=parsed.batches().get(i).records();var b=parsed.batches().get(7+i).records();
            check(a.size()==1&&b.size()==1&&a.getFirst().key().equals(key(id))&&b.getFirst().key().equals(key(id))
                    &&Arrays.equals(a.getFirst().payload(),players.get(id).first)&&Arrays.equals(b.getFirst().payload(),players.get(id).latest),"actual UUID-only source frames differ");
        }
        for(int i=0;i<READABLE.size();i++){
            var at=READABLE.get(i);var row=parsed.batches().get(i+3).records().getFirst();
            check(row.key().equals(key(at))&&Arrays.equals(row.payload(),slots.get(at).after),"actual readable source row differs");
        }
        var rows=new ArrayList<RescueJournalFrames.Record>();for(var at:LARGE)rows.add(new RescueJournalFrames.Record(1,40,key(at),oversized(chunk(base,at,40,3))));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock();
            var out=FileChannel.open(log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var frame=ByteBuffer.wrap(RescueJournalWriter.frame(parsed.batches().getLast().sequence()+1,40,rows));
            while(frame.hasRemaining())check(out.write(frame)>0,"native-size fixture append made no progress");out.force(true);
        }
        byte[] journal=Files.readAllBytes(log);
        check(Arrays.equals(prefix,Arrays.copyOf(journal,prefix.length))&&RescueJournalFrames.read(journal).batches().size()==11,"actual real source prefix altered");
        var regions=new LinkedHashMap<Integer,byte[]>();
        for(int x:List.of(-1,0,1)){
            if(x!=1)try(var region=AnvilRegionFile.open(folder,x,0,true)){
                for(var at:READABLE)if(at.regionX()==x){
                    var s=slots.get(at);region.write(at,s.initialRaw,AnvilCompression.DEFLATE,s.timestamp);
                    check(Arrays.equals(s.before,region.readJournalRecord(at).orElseThrow()),"actual original raw terrain differs");
                }
            }
            var path=folder.resolve("r."+x+".0.mca");Files.setLastModifiedTime(path,STAMP);regions.put(x,Files.readAllBytes(path));
        }
        Path mark=world.resolve("rescue-past-"+parsed.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,journal,prefix,Files.readAllBytes(world.resolve("level.dat")),players,slots,regions,Files.readAttributes(folder.resolve("r.1.0.mca"),BasicFileAttributes.class).fileKey(),neighbor,other);
    }
    private static Fixture copy(Fixture f,Path parent)throws IOException{
        Path world=parent.resolve("world"),logs=parent.resolve("rescue");copyTree(f.world,world);copyTree(f.logs,logs);
        var players=new LinkedHashMap<UUID,PlayerCut>();
        for(var row:f.players.entrySet()){
            var id=row.getKey();var p=row.getValue();Path path=world.resolve(key(id)),backup=world.resolve(backup(id));
            Files.setLastModifiedTime(path,p.time);Files.setLastModifiedTime(backup,BACKUP_TIME);
            var attrs=Files.readAttributes(path,BasicFileAttributes.class);
            players.put(id,new PlayerCut(p.first,p.latest,p.backup,p.data,attrs.lastModifiedTime(),attrs.fileKey(),Files.readAttributes(backup,BasicFileAttributes.class).fileKey()));
        }
        return new Fixture(world,logs,logs.resolve(LOG),world.resolve(f.mark.getFileName()),f.journal,f.prefix,f.level,players,f.slots,f.regions,
                Files.readAttributes(world.resolve(REGION).resolve("r.1.0.mca"),BasicFileAttributes.class).fileKey(),f.neighbor,f.other);
    }
    private static void copyTree(Path from,Path to)throws IOException{
        try(var walk=Files.walk(from)){for(var p:walk.sorted().toList()){
            var at=to.resolve(from.relativize(p));if(Files.isDirectory(p))Files.createDirectories(at);else Files.copy(p,at,StandardCopyOption.COPY_ATTRIBUTES);
        }}
    }
    private static String playerDigest(PlayerCut p){
        var t=p.time.toInstant();return SavedWorldWritePlan.digest(ByteBuffer.allocate(12+p.latest.length)
                .putLong(t.getEpochSecond()).putInt(t.getNano()).put(p.latest).array());
    }
    private static String terrainDigest(ChunkPos at,Slot s){
        return READONLY.contains(at)?SavedWorldWritePlan.digest(ByteBuffer.allocate(4+s.before.length).putInt(s.timestamp).put(s.before).array()):SavedWorldWritePlan.digest(s.before);
    }
    private static List<StockRescueReplay.LargeTerrain> notices(){
        return LARGE.stream().filter(at->!SUPPRESSED.contains(key(at))).map(at->new StockRescueReplay.LargeTerrain(key(at),at.equals(C)||at.equals(D)))
                .sorted(Comparator.comparing(StockRescueReplay.LargeTerrain::key)).toList();
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==0&&p.records()==3&&p.older().equals(OLDER)&&p.timedOversizedNewer().equals(SUPPRESSED)&&p.oversized().equals(notices()),"retained UUID mixed native selection differs: "+p);
        var expected=new LinkedHashMap<String,String>();for(var row:f.players.entrySet())expected.put(key(row.getKey()),playerDigest(row.getValue()));
        for(var row:f.slots.entrySet())expected.put(key(row.getKey()),terrainDigest(row.getKey(),row.getValue()));
        check(p.timedFiles().equals(expected),"nine exact raw/instant/header witnesses differ");
        return p;
    }
    private static void verify(Fixture f,Path world)throws IOException{
        var reader=PlayerSaveFiles.readOnly(world.resolve("players/data"));
        for(var row:f.players.entrySet()){
            var id=row.getKey();var cut=row.getValue();var path=world.resolve(key(id));var previous=world.resolve(backup(id));
            var attrs=Files.readAttributes(path,BasicFileAttributes.class);check(Arrays.equals(cut.latest,Files.readAllBytes(path))&&attrs.lastModifiedTime().equals(cut.time),"retained player body/time changed");
            var loaded=reader.load(id).orElseThrow();check(loaded.from()==PlayerSaveFiles.From.CURRENT&&loaded.data().equals(cut.data),"cold ordinary retained player decode differs");
            check(Arrays.equals(cut.backup,Files.readAllBytes(previous)),"backup raw changed");
            if(world.equals(f.world)){
                var old=Files.readAttributes(previous,BasicFileAttributes.class);
                check(Objects.equals(cut.key,attrs.fileKey())&&Objects.equals(cut.backupKey,old.fileKey())&&old.lastModifiedTime().equals(BACKUP_TIME),"retained primary/backup file reissued");
            }
        }
        for(var row:f.slots.entrySet()){
            var at=row.getKey();var s=row.getValue();boolean keep=READONLY.contains(at)||OLDER.contains(key(at));
            try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),at.regionX(),at.regionZ())){
                check(Arrays.equals(keep?s.before:s.after,region.readJournalRecord(at).orElseThrow())&&!region.isExternal(at),"mixed terrain raw differs");
                if(keep)check(region.timestamp(at)==s.timestamp,"retained/read-only terrain header changed");
            }
        }
        var readOnly=world.resolve(REGION).resolve("r.1.0.mca");check(Arrays.equals(f.regions.get(1),Files.readAllBytes(readOnly)),"standalone observed-only region changed");
        if(world.equals(f.world)){
            var attrs=Files.readAttributes(readOnly,BasicFileAttributes.class);
            check(attrs.lastModifiedTime().equals(STAMP)&&Objects.equals(attrs.fileKey(),f.readOnlyRegionKey),"standalone observed-only MCA reissued");
        }
        check(Arrays.equals(f.neighbor,slot(world,NEIGHBOR))&&Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat")))
                &&Arrays.equals(f.other,Files.readAllBytes(world.resolve(key(OTHER)))),"unrelated neighbor/level/player changed");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archived;try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive absent");archived=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archived.resolve(LOG))),"complete original journal lost");
        var proof=Files.readString(archived.resolve("timed-past.bin"));
        check(proof.contains("readonly-players-sha256=")&&proof.contains("terrain-sha256=")&&proof.contains("readonly-terrain-sha256=")&&proof.contains("oversized-newer-sha256="),"split retained UUID witness absent");
        for(var row:f.players.entrySet()){
            check(Arrays.equals(row.getValue().latest,Files.readAllBytes(archived.resolve("replaced").resolve(key(row.getKey()))))
                    &&proof.contains("readonly-player="+playerDigest(row.getValue())+" "+key(row.getKey())+"\n"),"retained observed player proof differs");
            check(Files.notExists(archived.resolve("replaced").resolve(backup(row.getKey()))),"backup unexpectedly archived as target");
        }
        for(var row:f.regions.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(archived.resolve("replaced").resolve(REGION).resolve("r."+row.getKey()+".0.mca"))),"original observed/kept MCA differs");
        return archived;
    }
    private static void direct(Fixture f)throws Exception{
        preview(f);var copy=f.world.resolveSibling("private");var report=OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",150);
        check(report.files()==0&&report.records()==3,"private retained primary was published");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy);}
        for(var row:f.players.entrySet()){
            var attrs=Files.readAttributes(f.world.resolve(key(row.getKey())),BasicFileAttributes.class);
            check(attrs.lastModifiedTime().equals(row.getValue().time)&&Objects.equals(attrs.fileKey(),row.getValue().key)&&Arrays.equals(row.getValue().latest,Files.readAllBytes(f.world.resolve(key(row.getKey())))),"private source primary changed");
        }
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var active=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));check(active!=null,"attempt absent");return active;
        }
    }
    private static StockRescueReplay.TimedSelection select(StockRescueReplay.Preview p){
        return new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(p.older()),p.timedFiles(),p.timedOversizedNewer());
    }
    private static void keep(Path world,Path active,Path target)throws IOException{
        try{
            var method=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);method.setAccessible(true);method.invoke(null,world,active.resolve("replaced"),target);
        }catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void apply(Fixture f,Path attempt,StockRescueReplay.Preview p,StockRescueReplay.BeforeWrite hook)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var report=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{keep(f.world,attempt,target);if(hook!=null)hook.keep(target);},select(p));
            check(report.older().equals(OLDER)&&report.oversized().equals(notices())&&report.applied().files()==0,"retained UUID first report differs");
        }
    }
    private static void child(Path world,Path logs,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,logs,"world");byte[] journal=Files.readAllBytes(logs.resolve(LOG));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var active=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));
            var report=StockRescueReplay.applyOwnedTimedReport(world,held,"world",Map.of(LOG,journal),150,target->{
                if(cut.equals("first-region")&&target.equals(world.resolve(REGION).resolve("r.0.0.mca")))Runtime.getRuntime().halt(89);
                if(cut.equals("before-first-player-copy")&&target.equals(world.resolve(key(P))))Runtime.getRuntime().halt(89);
                if(cut.equals("after-first-player-copy")&&target.equals(world.resolve(key(Q))))Runtime.getRuntime().halt(89);
                keep(world,active,target);
            },select(p));
            check(report.applied().files()==0&&report.applied().records()==3,"actual retained mixed publication differs");
            split(logs,active);Runtime.getRuntime().halt(89);
        }
    }
    private static void split(Path logs,Path active)throws IOException{
        Files.move(logs.resolve(LOG),active.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(active);RescueFilesystem.syncDirectory(logs);
    }
    private static Path active(Fixture f)throws IOException{
        try(var list=Files.list(f.logs)){return list.filter(p->p.getFileName().toString().startsWith("recovering-")).findFirst().orElseThrow();}
    }
    private static void rewrite(Fixture f,ChunkPos at,byte[] raw,int timestamp)throws IOException{
        try(var region=AnvilRegionFile.open(f.world.resolve(REGION),at.regionX(),at.regionZ(),true)){
            region.write(at,AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(raw,5,raw.length)),AnvilCompression.DEFLATE,timestamp);
            check(Arrays.equals(raw,region.readJournalRecord(at).orElseThrow()),"fixture restoration raw mismatch");
        }
    }
    private static void resumed(Fixture f,String cut)throws Exception{
        var executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var proc=new ProcessBuilder(executable,"-Xmx400m","-XX:ActiveProcessorCount=2","-ea","-cp",System.getProperty("java.class.path"),
                RescueTimedMixedOmittedRetainedPlayersRecoveryTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(proc.waitFor(60,java.util.concurrent.TimeUnit.SECONDS)&&proc.exitValue()==89,"actual child cut absent "+cut);
        Path active=active(f);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),proof=Files.readAllBytes(active.resolve("timed-past.bin"));
        for(var row:f.players.entrySet())check(Arrays.equals(row.getValue().latest,Files.readAllBytes(f.world.resolve(key(row.getKey()))))
                &&Files.getLastModifiedTime(f.world.resolve(key(row.getKey()))).equals(row.getValue().time),"retained primary changed at real cut");
        check(Arrays.equals(f.slots.get(C).after,slot(f.world,C))&&Arrays.equals(f.slots.get(A).before,slot(f.world,A)),"first shared MCA cut differs");
        if(cut.equals("first-region"))check(Arrays.equals(f.regions.get(0),Files.readAllBytes(f.world.resolve(REGION).resolve("r.0.0.mca"))),"second region too early");
        if(cut.equals("resurfaced"))rewrite(f,C,f.slots.get(C).before,200);
        if(cut.equals("lost-player-copy"))Files.delete(active.resolve("replaced").resolve(key(P)));
        start(f);var archived=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"retained mixed witness rewritten");
    }
    private static byte[] unknown(UUID id)throws IOException{return PlayerSaveFiles.prepare(id,player(id,99)).bytes();}
    private static void extra(Fixture f,String kind)throws IOException{
        String key;byte[] data;
        if(kind.equals("mixed-command")){
            key="data/minecraft/command_storage.dat";data=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(Map.of("contents",new CompoundTag(Map.of()))))))));
        }else{key="players/"+(kind.equals("mixed-stats")?"stats/":"advancements/")+P+".json";data=("{\"DataVersion\":"+MinecraftProtocol.DATA_VERSION+"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);}
        var target=f.world.resolve(key);Files.createDirectories(target.getParent());Files.write(target,data);Files.setLastModifiedTime(target,FileTime.fromMillis(200_000));
        var parsed=RescueJournalFrames.read(f.journal);
        try(var out=FileChannel.open(f.log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var frame=ByteBuffer.wrap(RescueJournalWriter.frame(parsed.batches().getLast().sequence()+1,50,List.of(new RescueJournalFrames.Record(1,50,key,data))));
            while(frame.hasRemaining())check(out.write(frame)>0,"extra control append made no progress");out.force(true);
        }
    }
    private static void refused(Fixture f,String kind)throws Exception{
        Path attempt=null,primary=f.world.resolve(key(P)),other=f.world.resolve(key(Q)),folder=f.world.resolve(REGION);var p=f.players.get(P);
        switch(kind){
            case "player-earlier" -> Files.setLastModifiedTime(primary,FileTime.fromMillis(98_000));
            case "player-equal" -> Files.setLastModifiedTime(primary,MARK);
            case "player-old-later" -> {Files.write(primary,p.first);Files.setLastModifiedTime(primary,p.time);}
            case "player-wrong-uuid" -> {Files.write(primary,unknown(OTHER));Files.setLastModifiedTime(primary,p.time);}
            case "player-missing" -> Files.delete(primary);
            case "player-unknown-later" -> {Files.write(primary,unknown(P));Files.setLastModifiedTime(primary,p.time);}
            case "mixed-command","mixed-stats","mixed-progress" -> extra(f,kind);
            case "retained-time-drift","retained-same-ms-drift","retained-raw-drift","kept-primary-drift","unexpected-backup-copy","player-witness" -> {
                var view=preview(f);attempt=begin(f);
                switch(kind){
                    case "retained-time-drift" -> Files.setLastModifiedTime(primary,FileTime.fromMillis(200_000));
                    case "retained-same-ms-drift" -> Files.setLastModifiedTime(primary,FileTime.from(p.time.toInstant().plusNanos(100)));
                    case "retained-raw-drift" -> {Files.write(primary,unknown(P));Files.setLastModifiedTime(primary,p.time);}
                    case "kept-primary-drift" -> {apply(f,attempt,view,null);Files.write(attempt.resolve("replaced").resolve(key(P)),p.first);}
                    case "unexpected-backup-copy" -> {apply(f,attempt,view,null);Files.write(attempt.resolve("replaced").resolve(backup(P)),p.backup);}
                    case "player-witness" -> {Path path=attempt.resolve("timed-past.bin");Files.writeString(path,Files.readString(path).replace(playerDigest(p),SavedWorldWritePlan.digest(p.latest)));}
                }
                split(f.logs,attempt);
            }
            case "first-hook-other-primary","first-hook-primary-time","second-hook-primary-time","final-primary-time","other-region-header-hook" -> {
                var view=preview(f);attempt=begin(f);var active=attempt;
                reject(()->apply(f,active,view,target->{
                    if(target.equals(folder.resolve("r.-1.0.mca")))switch(kind){
                        case "first-hook-other-primary" -> {Files.write(other,unknown(Q));Files.setLastModifiedTime(other,f.players.get(Q).time);}
                        case "first-hook-primary-time" -> Files.setLastModifiedTime(primary,FileTime.fromMillis(200_000));
                        case "other-region-header-hook" -> rewrite(f,H,f.slots.get(H).before,98);
                    }
                    if(target.equals(folder.resolve("r.0.0.mca"))&&kind.equals("second-hook-primary-time"))Files.setLastModifiedTime(primary,FileTime.fromMillis(200_000));
                    if(target.equals(primary)&&kind.equals("final-primary-time"))Files.setLastModifiedTime(primary,FileTime.from(p.time.toInstant().plusNanos(100)));
                }));
                if(kind.startsWith("first-hook")||kind.equals("other-region-header-hook"))check(Arrays.equals(f.slots.get(C).before,slot(f.world,C)),"first region published despite retained/omitted drift");
                if(kind.equals("second-hook-primary-time"))check(Arrays.equals(f.slots.get(D).before,slot(f.world,D)),"second region published despite retained time drift");
                split(f.logs,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var disk=new LinkedHashMap<Path,byte[]>();var times=new LinkedHashMap<Path,FileTime>();
        for(var id:PLAYERS)for(String key:List.of(key(id),backup(id))){
            Path path=f.world.resolve(key);if(Files.exists(path)){disk.put(path,Files.readAllBytes(path));times.put(path,Files.getLastModifiedTime(path));}
        }
        try(var walk=Files.walk(folder)){for(var path:walk.filter(Files::isRegularFile).toList())disk.put(path,Files.readAllBytes(path));}
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,f.world.resolveSibling("private"),"world",150));
            check(Files.notExists(f.world.resolveSibling("private")),"refusal created private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(var id:PLAYERS)check(Files.exists(f.world.resolve(key(id)))==disk.containsKey(f.world.resolve(key(id))),"refusal changed primary presence");
        for(var row:disk.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(row.getKey())),"refusal changed physical input");
        for(var row:times.entrySet())check(Files.getLastModifiedTime(row.getKey()).equals(row.getValue()),"refusal retimestamped primary/backup");
        check(Arrays.equals(journal,Files.readAllBytes(log))&&Arrays.equals(f.level,Files.readAllBytes(f.world.resolve("level.dat")))&&Arrays.equals(f.other,Files.readAllBytes(f.world.resolve(key(OTHER)))),"refusal changed journal/other primary/level");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported retained UUID mixed omitted cut admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
