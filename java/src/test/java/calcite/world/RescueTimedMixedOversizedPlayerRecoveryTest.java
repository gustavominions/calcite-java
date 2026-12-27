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
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.util.*;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Real exclusive ordinary UUID-primary checkpoint owner, without any
 * login or live-session admission, and newest oversized terrain cut. */
public final class RescueTimedMixedOversizedPlayerRecoveryTest {
    private static final String REGION="dimensions/minecraft/overworld/region",LOG="journal-1.bin";
    private static final UUID EARLY=new UUID(3247,11),TIE=new UUID(3247,12),LATE=new UUID(3247,13),OTHER=new UUID(3247,14);
    private static final List<UUID> PLAYERS=List.of(EARLY,TIE,LATE);
    private static final ChunkPos A=new ChunkPos(-1,0),B=new ChunkPos(-2,0),C=new ChunkPos(-3,0),D=new ChunkPos(1,0),E=new ChunkPos(0,0),NEIGHBOR=new ChunkPos(3,0);
    private static final List<ChunkPos> SLOTS=List.of(A,B,C,D,E),LARGE=List.of(A,B,C,D);
    private static final List<String> OLDER=List.of(key(LATE),key(A),key(B));
    private static final Set<String> SUPPRESSED=Set.of(key(A));
    private static final String PIN="calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n";
    private static final FileTime MARK=FileTime.fromMillis(99_000),BACKUP_TIME=FileTime.fromMillis(97_000);
    private static final List<String> CONTROLS=List.of("player-missing","player-uuid","player-malformed","mixed-command","mixed-stats","mixed-progress","pin",
            "pending-player-drift","published-player-drift","retained-player-drift","terrain-during-file","header-during-file","pin-during-file",
            "player-during-region","player-final-cut","player-lost-kept","player-changed-kept","player-unknown-current","player-unknown-retained",
            "terrain-unknown-current","witness");
    private record Terrain(byte[] before,byte[] after,byte[] initialRaw,byte[] fallbackRaw,int timestamp){}
    private record PlayerCut(byte[] before,byte[] after,byte[] backup,CompoundTag beforeData,CompoundTag afterData,FileTime time){}
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] prefix,byte[] level,
                           Map<UUID,PlayerCut> players,Map<ChunkPos,Terrain> terrain,Map<Integer,byte[]> beforeRegions,byte[] neighbor,byte[] other){}
    private static String key(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    private static String key(UUID id){return "players/data/"+id+".dat";}
    private static String backup(UUID id){return key(id)+"_old";}
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path root=Files.createTempDirectory("stock-timed-mixed-player-large");
        try{
            var source=fixture(root.resolve("source"));
            direct(copy(source,root.resolve("direct")));
            for(String cut:List.of("after-first-player","after-all-players","after-first-region","moved","resurfaced"))
                resumed(copy(source,root.resolve(cut)),cut);
            for(String kind:CONTROLS)refused(copy(source,root.resolve(kind)),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedMixedOversizedPlayerRecoveryTest: three existing exact UUID checkpoint owners, 11 real saver frames + four oversized records, 8 raw witnesses, private/cold + five killed processes, "+CONTROLS.size()+" integrity controls");
    }
    private static CompoundTag player(UUID id,int marker){
        long a=id.getMostSignificantBits(),b=id.getLeastSignificantBits();
        return PlayerSaveFiles.withPose(new CompoundTag(Map.of("UUID",new IntArrayTag(new int[]{
                (int)(a>>>32),(int)a,(int)(b>>>32),(int)b}),"fixture",new IntTag(marker),"SelectedItemSlot",new IntTag(marker%9))),
                "minecraft:overworld",new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(0,0));
    }
    private static byte[] frame(byte[] compressed){
        return ByteBuffer.allocate(compressed.length+5).putInt(compressed.length+1).put((byte)AnvilCompression.DEFLATE.id()).put(compressed).array();
    }
    private static byte[] oversized(byte[] full)throws IOException{
        var bytes=new ByteArrayOutputStream();var deflater=new Deflater(Deflater.BEST_SPEED);
        try(var out=new DataOutputStream(new DeflaterOutputStream(bytes,deflater))){
            check(full[full.length-1]==0,"actual readable NBT incomplete");
            out.write(full,0,full.length-1);out.writeByte(7);out.writeUTF("fixturePad");out.writeInt(33_600_000);
            var zeros=new byte[8192];for(int left=33_600_000;left>0;left-=Math.min(left,zeros.length))out.write(zeros,0,Math.min(left,zeros.length));
            out.writeByte(0);
        }finally{deflater.end();}
        byte[] record=frame(bytes.toByteArray());check(record.length<=255L*AnvilRegionFile.SECTOR_BYTES,"oversized source external");return record;
    }
    private static byte[] change(ChunkNbtDocument before,long last,int marker)throws IOException{
        var fields=new LinkedHashMap<>(before.tag().children());fields.put("LastUpdate",new LongTag(last));fields.put("fixture",new IntTag(marker));
        return before.withTag(new CompoundTag(fields)).bytes();
    }
    private static byte[] slot(Path world,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),at.regionX(),at.regionZ())){
            return region.readJournalRecord(at).orElseThrow();
        }
    }
    private static Fixture fixture(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        var playerFiles=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
        // Existing synthetic ordinary UUID primaries plus real previous
        // backups; no authentication, session reservation or rejoin is
        // created. The fixture owns the exclusive offline world lease.
        for(var id:PLAYERS){playerFiles.save(id,player(id,2));playerFiles.save(id,player(id,3));}
        playerFiles.save(OTHER,player(OTHER,88));byte[] other=Files.readAllBytes(world.resolve(key(OTHER)));
        var sources=new LinkedHashMap<UUID,PlayerSaveFiles.CheckpointSource>();var first=new LinkedHashMap<UUID,byte[]>();
        var players=new LinkedHashMap<UUID,PlayerCut>();var terrain=new LinkedHashMap<ChunkPos,Terrain>();
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock();
            var rescue=StockWorldRescue.open(world,logs,"world",16L<<20,held)){
            for(int i=0;i<PLAYERS.size();i++){
                var id=PLAYERS.get(i);int index=i;var capture=playerFiles.captureCheckpoint(id);
                check(capture.current().orElseThrow().equals(player(id,3)),"existing stock primary not captured");
                var ready=PlayerSaveFiles.prepareCheckpoint(capture.source(),player(id,10+i));
                var next=playerFiles.publishCheckpoint(ready,()->rescue.playerCheckpoint(id,ready.bytes(),null,null,10+index));
                byte[] primary=Files.readAllBytes(world.resolve(key(id)));
                check(Arrays.equals(primary,ready.bytes()),"first real physical checkpoint differs");
                sources.put(id,next);first.put(id,primary);
            }
            // Real production source journal and Anvil storage components
            // under the same exclusive lease. Readable exact replacement
            // passes the actual terrain preflight/journal/physical writer.
            for(var at:SLOTS)try(var region=AnvilRegionFile.open(world.resolve(REGION),at.regionX(),at.regionZ(),true)){
                var source=ChunkNbtDocument.read(region.read(at).orElseThrow());
                byte[] initial=change(source,at.equals(B)?50:at.equals(D)?20:10,1),fallback=change(source,20,2);
                var before=frame(AnvilCompression.DEFLATE.compress(initial));var deflate=AnvilCompression.DEFLATE.compress(fallback);
                var doc=ChunkNbtDocument.read(fallback);region.checkReplacePreflight(at);region.checkEncodedReplacePreflight(at,deflate.length,AnvilCompression.DEFLATE);
                rescue.tick(20);rescue.terrain(REGION,at,doc.tag(),fallback);
                region.write(at,fallback,AnvilCompression.DEFLATE,20);
                byte[] after=region.readJournalRecord(at).orElseThrow();
                check(Arrays.equals(after,frame(deflate)),"actual readable source receipt not on disk");
                terrain.put(at,new Terrain(before,after,initial,fallback,at.equals(A)?100:at.equals(D)?Integer.MIN_VALUE:99));
            }
            for(int i=0;i<PLAYERS.size();i++){
                var id=PLAYERS.get(i);int index=i;CompoundTag nextData=player(id,20+i);
                var ready=PlayerSaveFiles.prepareCheckpoint(sources.get(id),nextData);
                playerFiles.publishCheckpoint(ready,()->rescue.playerCheckpoint(id,ready.bytes(),null,null,30+index));
                byte[] primary=Files.readAllBytes(world.resolve(key(id))),old=Files.readAllBytes(world.resolve(backup(id)));
                check(Arrays.equals(primary,ready.bytes())&&Arrays.equals(old,first.get(id)),"actual next primary/previous publication differs");
                players.put(id,new PlayerCut(first.get(id),primary,old,player(id,10+i),nextData,FileTime.fromMillis(98_000+i*1000)));
            }
        }
        Path log=logs.resolve(LOG);byte[] prefix=Files.readAllBytes(log);
        var parsed=RescueJournalFrames.read(prefix);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==11,"actual shared ordinary saver prefix differs: "+parsed.batches());
        for(int i=0;i<3;i++){
            var id=PLAYERS.get(i);var a=parsed.batches().get(i).records();var b=parsed.batches().get(8+i).records();
            check(a.size()==1&&b.size()==1&&a.getFirst().key().equals(key(id))&&b.getFirst().key().equals(key(id))
                    &&Arrays.equals(a.getFirst().payload(),players.get(id).before)&&Arrays.equals(b.getFirst().payload(),players.get(id).after),
                    "actual player-only grouped saver receipt differs");
        }
        for(int i=0;i<SLOTS.size();i++){
            var at=SLOTS.get(i);var row=parsed.batches().get(3+i).records().getFirst();
            check(row.key().equals(key(at))&&Arrays.equals(row.payload(),terrain.get(at).after),"real readable terrain frame differs");
        }
        // The Java live producer remains bounded. Append only the source-
        // shaped native newest oversized fixture to the closed actual prefix.
        var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var at:LARGE)rows.add(new RescueJournalFrames.Record(1,40,key(at),oversized(terrain.get(at).fallbackRaw)));
        try(var lock=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock();
            var out=FileChannel.open(log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var frame=ByteBuffer.wrap(RescueJournalWriter.frame(parsed.batches().getLast().sequence()+1,40,rows));
            while(frame.hasRemaining())check(out.write(frame)>0,"native fixture frame append made no progress");out.force(true);
        }
        byte[] journal=Files.readAllBytes(log);
        check(Arrays.equals(prefix,Arrays.copyOf(journal,prefix.length))&&RescueJournalFrames.read(journal).batches().size()==12,"changed actual shared saver prefix");
        for(var row:players.entrySet()){
            Files.write(world.resolve(key(row.getKey())),row.getValue().before);Files.setLastModifiedTime(world.resolve(key(row.getKey())),row.getValue().time);
            Files.setLastModifiedTime(world.resolve(backup(row.getKey())),BACKUP_TIME);
        }
        var originalRegions=new LinkedHashMap<Integer,byte[]>();
        for(int x:List.of(-1,0)){
            try(var region=AnvilRegionFile.open(world.resolve(REGION),x,0,true)){
                for(var row:terrain.entrySet())if(row.getKey().regionX()==x){
                    var s=row.getValue();region.write(row.getKey(),s.initialRaw,AnvilCompression.DEFLATE,s.timestamp);
                    check(Arrays.equals(s.before,region.readJournalRecord(row.getKey()).orElseThrow()),"initial physical terrain differs");
                }
            }
            originalRegions.put(x,Files.readAllBytes(world.resolve(REGION).resolve("r."+x+".0.mca")));
        }
        Path mark=world.resolve("rescue-past-"+parsed.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,journal,prefix,Files.readAllBytes(world.resolve("level.dat")),players,terrain,originalRegions,slot(world,NEIGHBOR),other);
    }
    private static Fixture copy(Fixture f,Path parent)throws IOException{
        Path world=parent.resolve("world"),logs=parent.resolve("rescue");copyTree(f.world,world);copyTree(f.logs,logs);
        return new Fixture(world,logs,logs.resolve(LOG),world.resolve(f.mark.getFileName()),f.journal,f.prefix,f.level,f.players,f.terrain,f.beforeRegions,f.neighbor,f.other);
    }
    private static void copyTree(Path from,Path to)throws IOException{
        try(var walk=Files.walk(from)){for(var p:walk.sorted().toList()){
            var at=to.resolve(from.relativize(p));if(Files.isDirectory(p))Files.createDirectories(at);else Files.copy(p,at,StandardCopyOption.COPY_ATTRIBUTES);
        }}
    }
    private static List<StockRescueReplay.LargeTerrain> notices(){
        return java.util.stream.Stream.of(new StockRescueReplay.LargeTerrain(key(B),false),new StockRescueReplay.LargeTerrain(key(C),true),
                new StockRescueReplay.LargeTerrain(key(D),true)).sorted(Comparator.comparing(StockRescueReplay.LargeTerrain::key)).toList();
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==2&&p.records()==3&&p.older().equals(OLDER)&&p.oversized().equals(notices())&&p.timedOversizedNewer().equals(SUPPRESSED),"native mixed player disposition differs: "+p);
        var expected=new LinkedHashMap<String,String>();
        for(var row:f.players.entrySet())expected.put(key(row.getKey()),SavedWorldWritePlan.digest(row.getValue().before));
        for(var row:f.terrain.entrySet())expected.put(key(row.getKey()),SavedWorldWritePlan.digest(row.getValue().before));
        check(p.timedFiles().equals(expected),"eight exact raw witnesses absent");
        return p;
    }
    private static void verify(Fixture f,Path world)throws IOException{
        var reader=PlayerSaveFiles.readOnly(world.resolve("players/data"));
        for(var row:f.players.entrySet()){
            var id=row.getKey();var cut=row.getValue();boolean retained=id.equals(LATE);
            check(Arrays.equals(retained?cut.before:cut.after,Files.readAllBytes(world.resolve(key(id)))),"physical player primary differs");
            var read=reader.load(id).orElseThrow();
            check(read.from()==PlayerSaveFiles.From.CURRENT&&read.data().equals(retained?cut.beforeData:cut.afterData),"actual cold ordinary player storage differs");
            check(Arrays.equals(cut.backup,Files.readAllBytes(world.resolve(backup(id))))&&
                    (!world.equals(f.world)||Files.getLastModifiedTime(world.resolve(backup(id))).equals(BACKUP_TIME)),"player backup changed");
        }
        for(var row:f.terrain.entrySet()){
            var at=row.getKey();var s=row.getValue();boolean keep=OLDER.contains(key(at));
            try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),at.regionX(),at.regionZ())){
                check(Arrays.equals(keep?s.before:s.after,region.readJournalRecord(at).orElseThrow())&&!region.isExternal(at),"physical terrain changed");
                if(keep)check(region.timestamp(at)==s.timestamp,"retained timestamp changed");
            }
        }
        check(Arrays.equals(f.neighbor,slot(world,NEIGHBOR))&&Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat")))
                &&Arrays.equals(f.other,Files.readAllBytes(world.resolve(key(OTHER)))),"unrelated level/neighbor/player changed");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archived;try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive absent");archived=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archived.resolve(LOG))),"complete original oversized journal lost");
        for(var row:f.players.entrySet()){
            check(Arrays.equals(row.getValue().before,Files.readAllBytes(archived.resolve("replaced").resolve(key(row.getKey())))),"original player primary before-image differs");
            check(Files.notExists(archived.resolve("replaced").resolve(backup(row.getKey()))),"backup became replacement target");
        }
        for(var row:f.beforeRegions.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(archived.resolve("replaced").resolve(REGION).resolve("r."+row.getKey()+".0.mca"))),"original physical MCA differs");
        String proof=Files.readString(archived.resolve("timed-past.bin"));
        check(proof.contains("players-sha256=")&&proof.contains("terrain-sha256=")&&proof.contains("oversized-newer-sha256=")
                &&proof.contains("newer="+key(A)+"\n"),"exact mixed player witness sections absent");
        for(var row:f.players.entrySet())check(proof.contains("player="+SavedWorldWritePlan.digest(row.getValue().before)+" "+key(row.getKey())+"\n"),"player SHA differs");
        for(var row:f.terrain.entrySet())check(proof.contains("terrain="+SavedWorldWritePlan.digest(row.getValue().before)+" "+key(row.getKey())+"\n"),"terrain SHA differs");
        return archived;
    }
    private static void direct(Fixture f)throws Exception{
        preview(f);Path copy=f.world.resolveSibling("private");
        var report=OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",150);
        check(report.files()==2&&report.records()==3,"private mixed count differs");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy);}
        for(var row:f.players.entrySet())check(Arrays.equals(row.getValue().before,Files.readAllBytes(f.world.resolve(key(row.getKey())))),"private source player changed");
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log)),"private source journal changed");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));check(attempt!=null,"marked attempt absent");return attempt;
        }
    }
    private static StockRescueReplay.TimedSelection select(StockRescueReplay.Preview p){
        return new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(p.older()),p.timedFiles(),p.timedOversizedNewer());
    }
    private static void keep(Path world,Path attempt,Path target)throws IOException{
        try{
            var method=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);method.setAccessible(true);
            method.invoke(null,world,attempt.resolve("replaced"),target);
        }catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void apply(Fixture f,Path attempt,StockRescueReplay.Preview p,StockRescueReplay.BeforeWrite hook)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var report=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{keep(f.world,attempt,target);if(hook!=null)hook.keep(target);},select(p));
            check(report.older().equals(OLDER)&&report.oversized().equals(notices()),"first mixed result differs");
        }
    }
    private static void child(Path world,Path logs,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,logs,"world");byte[] journal=Files.readAllBytes(logs.resolve(LOG));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));
            var report=StockRescueReplay.applyOwnedTimedReport(world,held,"world",Map.of(LOG,journal),150,target->{
                if(cut.equals("after-first-player")&&target.equals(world.resolve(key(TIE))))Runtime.getRuntime().halt(85);
                if(cut.equals("after-all-players")&&target.equals(world.resolve(REGION).resolve("r.-1.0.mca")))Runtime.getRuntime().halt(85);
                if(cut.equals("after-first-region")&&target.equals(world.resolve(REGION).resolve("r.0.0.mca")))Runtime.getRuntime().halt(85);
                keep(world,attempt,target);
            },select(p));
            check(report.applied().files()==2&&report.applied().records()==3,"source mixed first actual publication differs");
            split(logs,attempt);Runtime.getRuntime().halt(85);
        }
    }
    private static void split(Path logs,Path active)throws IOException{
        Files.move(logs.resolve(LOG),active.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(active);RescueFilesystem.syncDirectory(logs);
    }
    private static Path active(Fixture f)throws IOException{
        try(var list=Files.list(f.logs)){return list.filter(p->p.getFileName().toString().startsWith("recovering-")).findFirst().orElseThrow();}
    }
    private static void writeSlot(Fixture f,ChunkPos at,byte[] record,int time)throws IOException{
        try(var region=AnvilRegionFile.open(f.world.resolve(REGION),at.regionX(),at.regionZ(),true)){
            region.write(at,AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(record,5,record.length)),AnvilCompression.DEFLATE,time);
            check(Arrays.equals(record,region.readJournalRecord(at).orElseThrow()),"test raw body not exact");
        }
    }
    private static void resumed(Fixture f,String cut)throws Exception{
        var executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var proc=new ProcessBuilder(executable,"-Xmx400m","-XX:ActiveProcessorCount=2","-ea","-cp",System.getProperty("java.class.path"),
                RescueTimedMixedOversizedPlayerRecoveryTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(proc.waitFor(60,java.util.concurrent.TimeUnit.SECONDS)&&proc.exitValue()==85,"child cut absent "+cut);
        Path active=active(f);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),proof=Files.readAllBytes(active.resolve("timed-past.bin"));
        check(Arrays.equals(f.players.get(EARLY).after,Files.readAllBytes(f.world.resolve(key(EARLY)))),"first physical player not published");
        check(Arrays.equals(cut.equals("after-first-player")?f.players.get(TIE).before:f.players.get(TIE).after,Files.readAllBytes(f.world.resolve(key(TIE)))),"second physical player cut differs");
        if(cut.equals("after-first-player")||cut.equals("after-all-players"))for(var row:f.beforeRegions.entrySet())
            check(Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(REGION).resolve("r."+row.getKey()+".0.mca"))),"region changed before file cut");
        if(cut.equals("after-first-region"))check(Arrays.equals(f.terrain.get(C).after,slot(f.world,C))
                &&Arrays.equals(f.beforeRegions.get(0),Files.readAllBytes(f.world.resolve(REGION).resolve("r.0.0.mca"))),"first actual region cut differs");
        if(cut.equals("resurfaced")){
            Files.write(f.world.resolve(key(EARLY)),f.players.get(EARLY).before);Files.setLastModifiedTime(f.world.resolve(key(EARLY)),FileTime.fromMillis(200_000));
            writeSlot(f,C,f.terrain.get(C).before,200);
        }
        start(f);var archived=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resumed marker/witness changed");
    }
    private static byte[] unknown(UUID id)throws IOException{return PlayerSaveFiles.prepare(id,player(id,99)).bytes();}
    private static byte[] unknownTerrain(Fixture f)throws IOException{
        return frame(AnvilCompression.DEFLATE.compress(change(ChunkNbtDocument.read(f.terrain.get(A).initialRaw),111,9)));
    }
    private static void pin(Fixture f)throws IOException{
        Files.writeString(Files.createDirectories(f.world.resolve("dimensions/minecraft/overworld/storage")).resolve("pin.txt"),PIN);
    }
    private static void extra(Fixture f,String kind)throws IOException{
        String key;byte[] payload;
        if(kind.equals("mixed-command")){
            key="data/minecraft/command_storage.dat";
            payload=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(Map.of("contents",new CompoundTag(Map.of()))))))));
        }else{
            key="players/"+(kind.equals("mixed-stats")?"stats/":"advancements/")+EARLY+".json";
            payload=("{\"DataVersion\":"+MinecraftProtocol.DATA_VERSION+"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        Path path=f.world.resolve(key);Files.createDirectories(path.getParent());Files.write(path,payload);
        var parsed=RescueJournalFrames.read(f.journal);
        try(var out=FileChannel.open(f.log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var frame=ByteBuffer.wrap(RescueJournalWriter.frame(parsed.batches().getLast().sequence()+1,50,List.of(new RescueJournalFrames.Record(1,50,key,payload))));
            while(frame.hasRemaining())check(out.write(frame)>0,"control append made no progress");out.force(true);
        }
    }
    private static void refused(Fixture f,String kind)throws Exception{
        Path attempt=null;var early=f.world.resolve(key(EARLY));var tie=f.world.resolve(key(TIE));var late=f.world.resolve(key(LATE));
        switch(kind){
            case "player-missing" -> Files.delete(early);
            case "player-uuid" -> Files.write(early,unknown(OTHER));
            case "player-malformed" -> Files.write(early,new byte[]{1,2,3});
            case "mixed-command","mixed-stats","mixed-progress" -> extra(f,kind);
            case "pin" -> pin(f);
            case "player-unknown-current","player-unknown-retained","player-lost-kept","player-changed-kept","terrain-unknown-current","witness" -> {
                var p=preview(f);attempt=begin(f);
                switch(kind){
                    case "player-unknown-current" -> {Files.write(early,unknown(EARLY));Files.setLastModifiedTime(early,FileTime.fromMillis(200_000));}
                    case "player-unknown-retained" -> Files.write(late,unknown(LATE));
                    case "player-lost-kept","player-changed-kept" -> {
                        apply(f,attempt,p,null);Path prior=attempt.resolve("replaced").resolve(key(EARLY));
                        if(kind.equals("player-lost-kept"))Files.move(prior,f.world.resolveSibling("kept.dat"));else Files.write(prior,f.players.get(EARLY).after);
                    }
                    case "terrain-unknown-current" -> writeSlot(f,A,unknownTerrain(f),200);
                    case "witness" -> {Path path=attempt.resolve("timed-past.bin");Files.writeString(path,Files.readString(path).replace(SavedWorldWritePlan.digest(f.players.get(EARLY).before),SavedWorldWritePlan.digest(f.players.get(EARLY).after)));}
                    default -> throw new AssertionError(kind);
                }
                split(f.logs,attempt);
            }
            case "pending-player-drift","published-player-drift","retained-player-drift","terrain-during-file","header-during-file","pin-during-file","player-during-region","player-final-cut" -> {
                var p=preview(f);attempt=begin(f);var active=attempt;int[] visits={0};
                reject(()->apply(f,active,p,target->{
                    if(target.equals(early)){
                        int n=++visits[0];
                        if(n==1)switch(kind){
                            case "pending-player-drift" -> Files.write(tie,unknown(TIE));
                            case "retained-player-drift" -> Files.write(late,unknown(LATE));
                            case "terrain-during-file" -> writeSlot(f,A,unknownTerrain(f),100);
                            case "header-during-file" -> writeSlot(f,A,f.terrain.get(A).before,99);
                            case "pin-during-file" -> pin(f);
                        }
                        if(n==2&&kind.equals("player-final-cut"))Files.write(early,unknown(EARLY));
                    }
                    if(target.equals(tie)&&kind.equals("published-player-drift"))Files.write(early,unknown(EARLY));
                    if(target.equals(f.world.resolve(REGION).resolve("r.-1.0.mca"))&&kind.equals("player-during-region"))Files.write(early,unknown(EARLY));
                }));
                if(List.of("pending-player-drift","retained-player-drift","terrain-during-file","header-during-file","pin-during-file").contains(kind))
                    check(Arrays.equals(f.players.get(EARLY).before,Files.readAllBytes(early)),"first player changed despite cross-file drift");
                if(kind.equals("published-player-drift"))check(Arrays.equals(f.players.get(TIE).before,Files.readAllBytes(tie)),"second player changed despite published drift");
                split(f.logs,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var disk=new LinkedHashMap<Path,byte[]>();for(var id:PLAYERS)for(String key:List.of(key(id),backup(id)))if(Files.exists(f.world.resolve(key)))disk.put(f.world.resolve(key),Files.readAllBytes(f.world.resolve(key)));
        try(var walk=Files.walk(f.world.resolve(REGION))){for(var path:walk.filter(Files::isRegularFile).toList())disk.put(path,Files.readAllBytes(path));}
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,f.world.resolveSibling("private"),"world",150));
            check(Files.notExists(f.world.resolveSibling("private")),"refusal created private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(var id:PLAYERS)check(Files.exists(f.world.resolve(key(id)))==disk.containsKey(f.world.resolve(key(id))),"refusal changed player presence");
        for(var row:disk.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(row.getKey())),"refusal changed physical body");
        check(Arrays.equals(journal,Files.readAllBytes(log))&&Arrays.equals(f.level,Files.readAllBytes(f.world.resolve("level.dat")))&&Arrays.equals(f.other,Files.readAllBytes(f.world.resolve(key(OTHER)))),"refusal changed journal/level/other player");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported mixed oversized player cut admitted");}
    private static void check(boolean valid,String reason){if(!valid)throw new AssertionError(reason);}
}
