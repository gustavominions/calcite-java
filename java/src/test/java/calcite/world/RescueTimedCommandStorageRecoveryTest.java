package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual stock command-storage writes, then one timed ordinary saver cold recovery. */
public final class RescueTimedCommandStorageRecoveryTest {
    private static final List<String> NAMES=List.of("alpha","beta","gamma");
    private static final String REGION="dimensions/minecraft/overworld/region",LOG="journal-1.bin";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0);
    private static final FileTime MARK=FileTime.fromMillis(99_000);
    private static String key(String name){return "data/"+name+"/command_storage.dat";}
    private static String terrainKey(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    private static CompoundTag value(int marker){return new CompoundTag(Map.of("nested",
            new CompoundTag(Map.of("marker",new IntTag(marker))),"sibling",new StringTag("untouched")));}
    private record Terrain(byte[] before,byte[] after,byte[] beforeRaw,byte[] afterRaw,int timestamp){}
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] level,
                           Map<String,byte[]> old,Map<String,byte[]> next,Map<ChunkPos,Terrain> terrain,
                           byte[] originalRegion,List<String> older){}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-timed-command-storage");
        try{
            direct(root.resolve("direct"));
            resume(root.resolve("resume"),false);
            resume(root.resolve("mixed"),true);
            for(String kind:List.of("current-schema","journal-schema","missing","empty","other","all",
                    "changed","retained","changed-after-apply","lost-before-image","changed-before-image","witness"))
                refused(root.resolve(kind),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedCommandStorageRecoveryTest: six real command saves / exact native mtime cut, private copy/cold, complete and interrupted mixed inline terrain resumes, 12 strict input/cut refusals");
    }

    private static Fixture fixture(Path parent,boolean mixed)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        var initial=new LinkedHashMap<String,byte[]>();var pending=new LinkedHashMap<String,byte[]>();
        var terrain=new LinkedHashMap<ChunkPos,Terrain>();
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var commands=owner.stockCommandStorage(world);
            for(int i=0;i<NAMES.size();i++){
                var name=NAMES.get(i);owner.rescueTick(10+i);commands.write(name,"entry/path",value(10+i));
                initial.put(key(name),Files.readAllBytes(world.resolve(key(name))));
            }
            if(mixed){
                var settings=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                        world.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
                var disk=owner.openStockChunkStorage("minecraft:overworld",settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                for(var at:List.of(A,B)){
                    var before=disk.load(at).orElseThrow().document();
                    var next=new LinkedHashMap<>(before.tag().children());next.put("LastUpdate",new LongTag(1838));
                    var after=before.withTag(new CompoundTag(next));var prior=slot(world,at);
                    owner.rescueTick(20);disk.save(at,before,after,new AtomicBoolean(true));
                    terrain.put(at,new Terrain(prior,slot(world,at),before.bytes(),after.bytes(),at.equals(A)?99:100));
                }
            }
            for(int i=0;i<NAMES.size();i++){
                var name=NAMES.get(i);owner.rescueTick(30+i);
                // Removing the last compound leaves the real nonempty
                // command_storage file with empty contents, not a deleted file.
                commands.write(name,"entry/path",i==1?new CompoundTag(Map.of()):value(30+i));
                pending.put(key(name),Files.readAllBytes(world.resolve(key(name))));
            }
        }
        Path log=logs.resolve(LOG);byte[] journal=Files.readAllBytes(log),level=Files.readAllBytes(world.resolve("level.dat"));
        var read=RescueJournalFrames.read(journal);
        check(read.problem()==null&&read.torn()==0&&read.batches().size()==(mixed?8:6),"actual command journal incomplete");
        var latest=new LinkedHashMap<String,byte[]>();
        for(var frame:read.batches())for(var row:frame.records())latest.put(row.key(),row.payload());
        for(var row:pending.entrySet())check(Arrays.equals(row.getValue(),latest.get(row.getKey())),"journal not actual command after-image");
        for(var row:terrain.entrySet())check(Arrays.equals(row.getValue().after(),latest.get(terrainKey(row.getKey()))),"journal not actual terrain after-image");
        // Model the earlier saved file bodies and actual mark boundary while
        // preserving the real journal. No live owner or user world is altered.
        for(int i=0;i<NAMES.size();i++){
            String key=key(NAMES.get(i));Files.write(world.resolve(key),initial.get(key));
            Files.setLastModifiedTime(world.resolve(key),FileTime.fromMillis(98_000+i*1000));
        }
        if(mixed)try(var reg=AnvilRegionFile.open(world.resolve(REGION),0,0,true)){
            for(var row:terrain.entrySet()){
                reg.write(row.getKey(),row.getValue().beforeRaw(),AnvilCompression.DEFLATE,row.getValue().timestamp());
                check(Arrays.equals(row.getValue().before(),reg.readJournalRecord(row.getKey()).orElseThrow()),"fixture original slot differs");
            }
        }
        Path mark=world.resolve("rescue-past-"+read.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        byte[] region=mixed?Files.readAllBytes(world.resolve(REGION).resolve(A.regionFilename())):null;
        return new Fixture(world,logs,log,mark,journal,level,initial,pending,terrain,region,
                mixed?List.of(key("gamma"),terrainKey(B)):List.of(key("gamma")));
    }
    private static byte[] slot(Path world,ChunkPos at)throws IOException{
        try(var reg=AnvilRegionFile.openReadOnly(world.resolve(REGION),at.regionX(),at.regionZ())){
            return reg.readJournalRecord(at).orElseThrow();
        }
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==2&&p.records()==(f.terrain.isEmpty()?0:1)&&p.older().equals(f.older),"command/terrain threshold/order differs");
        check(p.timedFiles().size()==f.old.size()+f.terrain.size(),"command witnesses incomplete");
        for(var row:f.old.entrySet())check(SavedWorldWritePlan.digest(row.getValue()).equals(p.timedFiles().get(row.getKey())),"command witness not exact");
        for(var row:f.terrain.entrySet())check(SavedWorldWritePlan.digest(row.getValue().before()).equals(p.timedFiles().get(terrainKey(row.getKey()))),"terrain witness not exact");
        return p;
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        var commands=owner.stockCommandStorage(world);
        for(int i=0;i<NAMES.size();i++){
            var name=NAMES.get(i);boolean keep=f.older.contains(key(name));
            check(Arrays.equals((keep?f.old:f.next).get(key(name)),Files.readAllBytes(world.resolve(key(name)))),"wrong command file "+name);
            var expected=!keep&&i==1?new CompoundTag(Map.of()):value((keep?10:30)+i);
            check(commands.read(name,"entry/path").equals(expected),"real command owner read differs "+name);
        }
        for(var row:f.terrain.entrySet()){
            var at=row.getKey();boolean keep=f.older.contains(terrainKey(at));
            check(Arrays.equals(keep?row.getValue().before():row.getValue().after(),slot(world,at)),"mixed command terrain differs "+at);
        }
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat"))),"level changed");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;
        try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive missing");archive=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"original journal changed");
        String proof=Files.readString(archive.resolve("timed-past.bin"));
        check(proof.contains("command-storage-sha256="),"command checksum absent");
        for(var row:f.old.entrySet()){
            check(proof.contains("command="+SavedWorldWritePlan.digest(row.getValue())+" "+row.getKey()+"\n"),"command digest row missing");
            check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("replaced").resolve(row.getKey()))),"original command before-image differs");
        }
        if(!f.terrain.isEmpty()){
            check(proof.contains("terrain-sha256="),"mixed terrain checksum absent");
            check(Arrays.equals(f.originalRegion,Files.readAllBytes(archive.resolve("replaced").resolve(REGION).resolve(A.regionFilename()))),"mixed region before-image differs");
        }
        return archive;
    }
    private static void direct(Path parent)throws Exception{
        var f=fixture(parent,false);preview(f);
        var copy=parent.resolve("copy");
        var report=OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",120);
        check(report.files()==2&&report.records()==0,"command copy count differs");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        for(var row:f.old.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(row.getKey()))),"copy changed source command");
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log)),"copy changed source journal");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));
            check(attempt!=null,"missing timed command attempt");return attempt;
        }
    }
    private static void apply(Fixture f,StockRescueReplay.Preview p,Path attempt,boolean interrupt)throws Exception{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);keep.setAccessible(true);
            var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
            try{
                var report=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                    if(interrupt&&target.getFileName().toString().endsWith(".mca"))throw new IOException("fixture interrupted before region");
                    try{keep.invoke(null,f.world,attempt.resolve("replaced"),target);}
                    catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
                    catch(ReflectiveOperationException e){throw new AssertionError(e);}
                },selection);
                check(!interrupt&&report.older().equals(f.older),"incorrect finished command selection");
            }catch(IOException problem){if(!interrupt||!problem.getMessage().contains("fixture interrupted"))throw problem;}
        }
    }
    private static void split(Fixture f,Path attempt)throws IOException{
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.logs);
    }
    private static void resume(Path parent,boolean mixed)throws Exception{
        var f=fixture(parent,mixed);var p=preview(f);var attempt=begin(f);
        byte[] intent=Files.readAllBytes(attempt.resolve("attempt.bin")),proof=Files.readAllBytes(attempt.resolve("timed-past.bin"));
        apply(f,p,attempt,mixed);
        if(mixed){
            check(Arrays.equals(f.originalRegion,Files.readAllBytes(f.world.resolve(REGION).resolve(A.regionFilename()))),"interrupted write reached terrain");
            check(Arrays.equals(f.next.get(key("alpha")),Files.readAllBytes(f.world.resolve(key("alpha")))),"command not committed before interruption");
        }else{
            Path alpha=f.world.resolve(key("alpha"));Files.write(alpha,f.old.get(key("alpha")));Files.setLastModifiedTime(alpha,FileTime.fromMillis(200_000));
        }
        split(f,attempt);start(f);var archived=archive(f);
        check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin")))&&
                Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resume changed command witness");
    }
    private static byte[] invalidSchema()throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",
                new CompoundTag(Map.of("contents",new CompoundTag(Map.of("path",new IntTag(1))))))))));
    }
    private static void rewrite(Fixture f,String kind)throws IOException{
        var read=RescueJournalFrames.read(f.journal);var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var frame:read.batches())rows.addAll(frame.records());
        if(kind.equals("journal-schema"))rows.add(new RescueJournalFrames.Record(1,35,key("alpha"),invalidSchema()));
        else rows.add(new RescueJournalFrames.Record(1,35,"data/fixture/other.dat",f.next.get(key("alpha"))));
        Files.delete(f.log);
        try(var log=RescueJournalFile.create(f.log,read.header())){log.append(35,rows);}
    }
    private static void refused(Path parent,String kind)throws Exception{
        var f=fixture(parent,false);Path attempt=null;
        switch(kind){
            case "current-schema" -> Files.write(f.world.resolve(key("alpha")),invalidSchema());
            case "journal-schema","other" -> rewrite(f,kind);
            case "missing" -> Files.delete(f.world.resolve(key("alpha")));
            case "empty" -> Files.write(f.world.resolve(key("alpha")),new byte[0]);
            case "all" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-100","-all")));
            case "changed","retained","changed-after-apply","lost-before-image","changed-before-image","witness" -> {
                var p=preview(f);attempt=begin(f);
                if(kind.equals("changed")||kind.equals("retained")){
                    String key=key(kind.equals("changed")?"alpha":"gamma");
                    Files.write(f.world.resolve(key),f.next.get(key("beta")));
                }else if(kind.equals("witness")){
                    var witness=attempt.resolve("timed-past.bin");
                    Files.writeString(witness,Files.readString(witness).replace(SavedWorldWritePlan.digest(f.old.get(key("alpha"))),SavedWorldWritePlan.digest(f.next.get(key("alpha")))));
                }else {
                    apply(f,p,attempt,false);
                    Path kept=attempt.resolve("replaced").resolve(key("alpha"));
                    if(kind.equals("lost-before-image"))Files.move(kept,parent.resolve("kept.dat"));
                    else if(kind.equals("changed-after-apply"))Files.write(f.world.resolve(key("alpha")),f.next.get(key("beta")));
                    else Files.write(kept,f.next.get(key("alpha")));
                }
                split(f,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var before=new LinkedHashMap<String,byte[]>();
        for(String key:f.old.keySet())if(Files.exists(f.world.resolve(key)))before.put(key,Files.readAllBytes(f.world.resolve(key)));
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,parent.resolve("copy"),"world",120));
            check(Files.notExists(parent.resolve("copy")),"refusal created copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(String key:f.old.keySet()){
            check(before.containsKey(key)==Files.exists(f.world.resolve(key)),"refused command presence changed");
            if(before.containsKey(key))check(Arrays.equals(before.get(key),Files.readAllBytes(f.world.resolve(key))),"refused command changed");
        }
        check(Arrays.equals(journal,Files.readAllBytes(log)),"refused command log changed");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported timed command state admitted");}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
