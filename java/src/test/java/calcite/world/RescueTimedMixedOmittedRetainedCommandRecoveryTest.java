package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** One actual already-later command-storage file may join the exact
 * mixed omitted terrain cut, observed/archived but never reissued. */
public final class RescueTimedMixedOmittedRetainedCommandRecoveryTest {
    private static final String REGION="dimensions/minecraft/overworld/region",COMMAND="data/minecraft/command_storage.dat",LOG="journal-1.bin";
    private static final ChunkPos A=new ChunkPos(-1,0),C=new ChunkPos(-2,0),D=new ChunkPos(-3,0),B=new ChunkPos(1,0),
            E=new ChunkPos(0,0),F=new ChunkPos(2,0),G=new ChunkPos(3,0),H=new ChunkPos(42,0),NEIGHBOR=new ChunkPos(0,1);
    private static final List<ChunkPos> SLOTS=List.of(A,C,D,B,E,F,G,H),READONLY=List.of(A,B,H),READABLE=List.of(C,D,E,F,G),
            LARGE=List.of(A,C,B,E,F,H);
    private static final List<String> OLDER=List.of(COMMAND,key(E),key(G));
    private static final Set<String> SUPPRESSED=Set.of(key(B));
    private static final FileTime MARK=FileTime.fromMillis(99_000),COMMAND_TIME=FileTime.from(Instant.ofEpochSecond(100,123_456_789)),STAMP=FileTime.fromMillis(91_000);
    private static final List<String> CONTROLS=List.of("command-earlier","command-equal","command-old-later","command-unknown-later","command-missing","command-extra",
            "other-namespace","mixed-player","retained-time-drift","same-ms-time-drift","retained-raw-drift","kept-command-drift","command-witness",
            "command-time-first-hook","command-raw-first-hook","command-time-second-hook","command-final-hook","omitted-header-hook");
    private record Slot(byte[] before,byte[] initialRaw,int timestamp,byte[] after,byte[] afterRaw){}
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] prefix,byte[] level,byte[] firstCommand,byte[] latestCommand,
                           FileTime commandTime,Object commandKey,Map<ChunkPos,Slot> slots,Map<Integer,byte[]> regions,Object readOnlyRegionKey,byte[] neighbor){}
    private static String key(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    private static CompoundTag value(int marker){return new CompoundTag(Map.of("nested",new CompoundTag(Map.of("marker",new IntTag(marker)))));}
    private static CompoundTag sibling(){return new CompoundTag(Map.of("unchanged",new StringTag("stock")));}
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        var root=Files.createTempDirectory("stock-timed-readonly-command-mix");
        try{
            var source=fixture(root.resolve("source"));direct(copy(source,root.resolve("direct")));
            for(String cut:List.of("first-region","before-command-copy","moved","resurfaced","lost-command-copy"))resumed(copy(source,root.resolve(cut)),cut);
            for(String kind:CONTROLS)refused(copy(source,root.resolve(kind)),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedMixedOmittedRetainedCommandRecoveryTest: actual already-later command raw+instant, seven real saver frames + six oversized fixture records, nine exact witnesses, zero command writes + three terrain replacements, five killed processes, "+CONTROLS.size()+" controls");
    }
    private static byte[] chunk(ChunkNbtDocument base,ChunkPos at,long last,int marker)throws IOException{
        var fields=new LinkedHashMap<>(base.tag().children());fields.put("xPos",new IntTag(at.x()));fields.put("zPos",new IntTag(at.z()));
        fields.put("LastUpdate",new LongTag(last));fields.put("fixture",new IntTag(marker));return base.withTag(new CompoundTag(fields)).bytes();
    }
    private static byte[] frame(byte[] compressed){return ByteBuffer.allocate(compressed.length+5).putInt(compressed.length+1).put((byte)AnvilCompression.DEFLATE.id()).put(compressed).array();}
    private static byte[] large(byte[] body)throws IOException{
        var bytes=new ByteArrayOutputStream();var deflater=new Deflater(Deflater.BEST_SPEED);
        try(var output=new DataOutputStream(new DeflaterOutputStream(bytes,deflater))){
            check(body[body.length-1]==0,"complete stock NBT missing");output.write(body,0,body.length-1);
            output.writeByte(7);output.writeUTF("fixturePad");output.writeInt(33_600_000);
            var block=new byte[8192];for(int left=33_600_000;left>0;left-=Math.min(left,block.length))output.write(block,0,Math.min(left,block.length));output.writeByte(0);
        }finally{deflater.end();}
        byte[] result=frame(bytes.toByteArray());check(result.length<=255L*AnvilRegionFile.SECTOR_BYTES,"oversized fixture external");return result;
    }
    private static byte[] slot(Path world,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),at.regionX(),at.regionZ())){return region.readJournalRecord(at).orElseThrow();}
    }
    private static Fixture fixture(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Path folder=world.resolve(REGION);
        try(var owner=SavedWorldStart.open(world)){
            var commands=owner.stockCommandStorage(world);commands.write("minecraft","entry/path",value(3));commands.write("minecraft","sibling",sibling());
        }
        ChunkNbtDocument base;byte[] neighbor=slot(world,NEIGHBOR);
        try(var region=AnvilRegionFile.openReadOnly(folder,0,0)){base=ChunkNbtDocument.read(region.read(new ChunkPos(0,0)).orElseThrow());}
        var slots=new LinkedHashMap<ChunkPos,Slot>();
        Map<ChunkPos,Integer> times=Map.of(A,99,B,100,C,99,D,99,E,99,F,Integer.MIN_VALUE,G,100,H,Integer.MIN_VALUE);
        for(var at:SLOTS)try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            long last=at.equals(A)||at.equals(H)?500:at.equals(E)?60:at.equals(F)?20:5;
            byte[] before=chunk(base,at,last,1),after=READABLE.contains(at)?chunk(base,at,20,2):null;
            region.write(at,before,AnvilCompression.DEFLATE,times.get(at));slots.put(at,new Slot(region.readJournalRecord(at).orElseThrow(),before,times.get(at),null,after));
        }
        byte[] first,latest;
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var commands=owner.stockCommandStorage(world);owner.rescueTick(10);commands.write("minecraft","entry/path",value(10));first=Files.readAllBytes(world.resolve(COMMAND));
            var settings=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                    world.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
            var disk=owner.openStockChunkStorage("minecraft:overworld",settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
            for(var at:READABLE){
                var before=disk.load(at).orElseThrow().document();var expected=slots.get(at);
                var after=ChunkNbtDocument.read(expected.afterRaw);
                owner.rescueTick(20);disk.save(at,before,after,new AtomicBoolean(true));
                slots.put(at,new Slot(expected.before,expected.initialRaw,expected.timestamp,slot(world,at),after.bytes()));
            }
            owner.rescueTick(30);commands.write("minecraft","entry/path",value(20));latest=Files.readAllBytes(world.resolve(COMMAND));
            check(commands.read("minecraft","entry/path").equals(value(20))&&commands.read("minecraft","sibling").equals(sibling()),"actual current later file source differs");
        }
        Path log=logs.resolve(LOG);byte[] prefix=Files.readAllBytes(log);var parsed=RescueJournalFrames.read(prefix);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==7,"actual ordinary saver prefix differs: "+parsed.batches());
        check(Arrays.equals(parsed.batches().getFirst().records().getFirst().payload(),first)&&Arrays.equals(parsed.batches().getLast().records().getFirst().payload(),latest),"actual two command writes not exact");
        for(int i=0;i<READABLE.size();i++){
            var at=READABLE.get(i);var row=parsed.batches().get(i+1).records().getFirst();
            check(row.key().equals(key(at))&&Arrays.equals(row.payload(),slots.get(at).after),"physical readable owner frame differs");
        }
        // Native fixture append, not a live oversized producer. The exact
        // current command file comes from the actual latest saved record.
        var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var at:LARGE)rows.add(new RescueJournalFrames.Record(1,40,key(at),large(chunk(base,at,40,3))));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock();
            var out=FileChannel.open(log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var f=ByteBuffer.wrap(RescueJournalWriter.frame(parsed.batches().getLast().sequence()+1,40,rows));
            while(f.hasRemaining())check(out.write(f)>0,"native fixture append made no progress");out.force(true);
        }
        byte[] journal=Files.readAllBytes(log);
        check(Arrays.equals(prefix,Arrays.copyOf(journal,prefix.length))&&RescueJournalFrames.read(journal).batches().size()==8,"changed actual source prefix");
        var regions=new LinkedHashMap<Integer,byte[]>();
        for(int x:List.of(-1,0,1)){
            if(x!=1)try(var region=AnvilRegionFile.open(folder,x,0,true)){
                for(var at:READABLE)if(at.regionX()==x){
                    var s=slots.get(at);region.write(at,s.initialRaw,AnvilCompression.DEFLATE,s.timestamp);
                    check(Arrays.equals(s.before,region.readJournalRecord(at).orElseThrow()),"actual initial raw body differs");
                }
            }
            var path=folder.resolve("r."+x+".0.mca");Files.setLastModifiedTime(path,STAMP);regions.put(x,Files.readAllBytes(path));
        }
        Path command=world.resolve(COMMAND);Files.setLastModifiedTime(command,COMMAND_TIME);
        var attrs=Files.readAttributes(command,BasicFileAttributes.class);check(attrs.lastModifiedTime().toMillis()>MARK.toMillis(),"command not later than native mark");
        Path mark=world.resolve("rescue-past-"+parsed.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,journal,prefix,Files.readAllBytes(world.resolve("level.dat")),first,latest,attrs.lastModifiedTime(),attrs.fileKey(),
                slots,regions,Files.readAttributes(folder.resolve("r.1.0.mca"),BasicFileAttributes.class).fileKey(),neighbor);
    }
    private static Fixture copy(Fixture f,Path parent)throws IOException{
        Path world=parent.resolve("world"),logs=parent.resolve("rescue");copyTree(f.world,world);copyTree(f.logs,logs);
        // Test setup must reproduce the precise original native time;
        // Files.copy(COPY_ATTRIBUTES) may round sub-microsecond timestamps.
        Files.setLastModifiedTime(world.resolve(COMMAND),f.commandTime);
        var attrs=Files.readAttributes(world.resolve(COMMAND),BasicFileAttributes.class);
        return new Fixture(world,logs,logs.resolve(LOG),world.resolve(f.mark.getFileName()),f.journal,f.prefix,f.level,f.firstCommand,f.latestCommand,
                attrs.lastModifiedTime(),attrs.fileKey(),f.slots,f.regions,Files.readAttributes(world.resolve(REGION).resolve("r.1.0.mca"),BasicFileAttributes.class).fileKey(),f.neighbor);
    }
    private static void copyTree(Path from,Path to)throws IOException{
        try(var walk=Files.walk(from)){for(var p:walk.sorted().toList()){
            var at=to.resolve(from.relativize(p));if(Files.isDirectory(p))Files.createDirectories(at);else Files.copy(p,at,StandardCopyOption.COPY_ATTRIBUTES);
        }}
    }
    private static String commandDigest(Fixture f){
        var t=f.commandTime.toInstant();return SavedWorldWritePlan.digest(ByteBuffer.allocate(12+f.latestCommand.length)
                .putLong(t.getEpochSecond()).putInt(t.getNano()).put(f.latestCommand).array());
    }
    private static String digest(ChunkPos at,Slot s){
        return READONLY.contains(at)?SavedWorldWritePlan.digest(ByteBuffer.allocate(4+s.before.length).putInt(s.timestamp).put(s.before).array()):SavedWorldWritePlan.digest(s.before);
    }
    private static List<StockRescueReplay.LargeTerrain> notices(){
        return LARGE.stream().filter(at->!SUPPRESSED.contains(key(at))).map(at->new StockRescueReplay.LargeTerrain(key(at),at.equals(C)||at.equals(F)))
                .sorted(Comparator.comparing(StockRescueReplay.LargeTerrain::key)).toList();
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==0&&p.records()==3&&p.older().equals(OLDER)&&p.oversized().equals(notices())&&p.timedOversizedNewer().equals(SUPPRESSED),"native retained mixed selection differs: "+p);
        var expected=new LinkedHashMap<String,String>();expected.put(COMMAND,commandDigest(f));
        for(var row:f.slots.entrySet())expected.put(key(row.getKey()),digest(row.getKey(),row.getValue()));
        check(p.timedFiles().equals(expected),"nine exact body/header/instant witnesses differ");
        return p;
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        var attrs=Files.readAttributes(world.resolve(COMMAND),BasicFileAttributes.class);
        check(attrs.lastModifiedTime().equals(f.commandTime)&&Arrays.equals(f.latestCommand,Files.readAllBytes(world.resolve(COMMAND))),"retained command body/time changed");
        if(world.equals(f.world))check(Objects.equals(f.commandKey,attrs.fileKey()),"retained command was reissued/replaced");
        var storage=owner.stockCommandStorage(world);
        check(storage.read("minecraft","entry/path").equals(value(20))&&storage.read("minecraft","sibling").equals(sibling()),"cold retained command owner differs");
        for(var row:f.slots.entrySet()){
            var at=row.getKey();var s=row.getValue();boolean keep=READONLY.contains(at)||OLDER.contains(key(at));
            try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),at.regionX(),at.regionZ())){
                check(Arrays.equals(keep?s.before:s.after,region.readJournalRecord(at).orElseThrow())&&!region.isExternal(at),"mixed terrain raw changed");
                if(keep)check(region.timestamp(at)==s.timestamp,"read-only terrain/retained timestamp changed");
            }
        }
        var readOnly=world.resolve(REGION).resolve("r.1.0.mca");
        check(Arrays.equals(f.regions.get(1),Files.readAllBytes(readOnly)),"standalone observed region changed");
        if(world.equals(f.world)){
            var regionAttrs=Files.readAttributes(readOnly,BasicFileAttributes.class);
            check(regionAttrs.lastModifiedTime().equals(STAMP)&&Objects.equals(regionAttrs.fileKey(),f.readOnlyRegionKey),"observed-only MCA was reissued");
        }
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat")))&&Arrays.equals(f.neighbor,slot(world,NEIGHBOR)),"level/neighbor changed");
    }
    private static Path archive(Fixture f)throws IOException{
        Path archived;try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive absent");archived=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archived.resolve(LOG)))&&Arrays.equals(f.latestCommand,Files.readAllBytes(archived.resolve("replaced").resolve(COMMAND))),"observed command or original journal changed");
        for(var row:f.regions.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(archived.resolve("replaced").resolve(REGION).resolve("r."+row.getKey()+".0.mca"))),"observed/kept physical MCA differs");
        var proof=Files.readString(archived.resolve("timed-past.bin"));
        check(proof.contains("readonly-command-storage-sha256=")&&proof.contains("readonly-command="+commandDigest(f)+" "+COMMAND+"\n")
                &&proof.contains("terrain-sha256=")&&proof.contains("readonly-terrain-sha256=")&&proof.contains("oversized-newer-sha256="),"split retained command witness absent");
        return archived;
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner);}
    }
    private static void direct(Fixture f)throws Exception{
        preview(f);Path copy=f.world.resolveSibling("private");
        var report=OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",150);check(report.files()==0&&report.records()==3,"private retained command was published");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        var current=Files.readAttributes(f.world.resolve(COMMAND),BasicFileAttributes.class);
        check(current.lastModifiedTime().equals(f.commandTime)&&Objects.equals(current.fileKey(),f.commandKey)&&Arrays.equals(f.latestCommand,Files.readAllBytes(f.world.resolve(COMMAND))),"private copy changed retained source");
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
            var method=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);method.setAccessible(true);
            method.invoke(null,world,active.resolve("replaced"),target);
        }catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void apply(Fixture f,Path attempt,StockRescueReplay.Preview p,StockRescueReplay.BeforeWrite hook)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var report=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{keep(f.world,attempt,target);if(hook!=null)hook.keep(target);},select(p));
            check(report.older().equals(OLDER)&&report.oversized().equals(notices())&&report.applied().files()==0,"mixed retained first report differs");
        }
    }
    private static void child(Path world,Path logs,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,logs,"world");byte[] journal=Files.readAllBytes(logs.resolve(LOG));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var active=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));
            var report=StockRescueReplay.applyOwnedTimedReport(world,held,"world",Map.of(LOG,journal),150,target->{
                if(cut.equals("first-region")&&target.equals(world.resolve(REGION).resolve("r.0.0.mca")))Runtime.getRuntime().halt(88);
                if(cut.equals("before-command-copy")&&target.equals(world.resolve(COMMAND)))Runtime.getRuntime().halt(88);
                keep(world,active,target);
            },select(p));
            check(report.applied().files()==0&&report.applied().records()==3,"actual retained mixed publication differs");
            split(logs,active);Runtime.getRuntime().halt(88);
        }
    }
    private static void split(Path logs,Path active)throws IOException{
        Files.move(logs.resolve(LOG),active.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(active);RescueFilesystem.syncDirectory(logs);
    }
    private static Path active(Fixture f)throws IOException{
        try(var list=Files.list(f.logs)){return list.filter(p->p.getFileName().toString().startsWith("recovering-")).findFirst().orElseThrow();}
    }
    private static void rewrite(Fixture f,ChunkPos at,byte[] raw,int time)throws IOException{
        try(var region=AnvilRegionFile.open(f.world.resolve(REGION),at.regionX(),at.regionZ(),true)){
            region.write(at,AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(raw,5,raw.length)),AnvilCompression.DEFLATE,time);
            check(Arrays.equals(raw,region.readJournalRecord(at).orElseThrow()),"test original body mismatch");
        }
    }
    private static void resumed(Fixture f,String cut)throws Exception{
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var proc=new ProcessBuilder(executable,"-Xmx400m","-XX:ActiveProcessorCount=2","-ea","-cp",System.getProperty("java.class.path"),
                RescueTimedMixedOmittedRetainedCommandRecoveryTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(proc.waitFor(60,java.util.concurrent.TimeUnit.SECONDS)&&proc.exitValue()==88,"actual child cut absent "+cut);
        Path active=active(f);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),proof=Files.readAllBytes(active.resolve("timed-past.bin"));
        check(Arrays.equals(f.slots.get(C).after,slot(f.world,C))&&Arrays.equals(f.slots.get(A).before,slot(f.world,A)),"first shared region cut differs");
        if(cut.equals("first-region"))check(Arrays.equals(f.regions.get(0),Files.readAllBytes(f.world.resolve(REGION).resolve("r.0.0.mca"))),"second region changed before cut");
        if(cut.equals("resurfaced"))rewrite(f,C,f.slots.get(C).before,200);
        if(cut.equals("lost-command-copy"))Files.delete(active.resolve("replaced").resolve(COMMAND));
        check(Files.getLastModifiedTime(f.world.resolve(COMMAND)).equals(f.commandTime)&&Arrays.equals(f.latestCommand,Files.readAllBytes(f.world.resolve(COMMAND))),"retained command changed at actual cut");
        start(f);Path archived=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"mixed retained proof rewritten");
    }
    private static byte[] packed(CompoundTag data)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data)))));
    }
    private static byte[] unknownCommand()throws IOException{
        return packed(new CompoundTag(Map.of("contents",new CompoundTag(Map.of("entry/path",value(999),"sibling",sibling())))));
    }
    private static void extra(Fixture f,String kind)throws IOException{
        String key;byte[] payload;
        if(kind.equals("other-namespace")){key="data/fixture/command_storage.dat";payload=f.latestCommand;}
        else{
            var id=new UUID(17,1);key="players/data/"+id+".dat";
            payload=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "UUID",new IntArrayTag(new int[]{0,17,0,1}),"DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))))));
        }
        Path target=f.world.resolve(key);Files.createDirectories(target.getParent());Files.write(target,payload);
        var parsed=RescueJournalFrames.read(f.journal);
        try(var out=FileChannel.open(f.log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var frame=ByteBuffer.wrap(RescueJournalWriter.frame(parsed.batches().getLast().sequence()+1,50,List.of(new RescueJournalFrames.Record(1,50,key,payload))));
            while(frame.hasRemaining())check(out.write(frame)>0,"control append made no progress");out.force(true);
        }
    }
    private static void refused(Fixture f,String kind)throws Exception{
        Path attempt=null,command=f.world.resolve(COMMAND),folder=f.world.resolve(REGION);
        switch(kind){
            case "command-earlier" -> Files.setLastModifiedTime(command,FileTime.fromMillis(98_000));
            case "command-equal" -> Files.setLastModifiedTime(command,MARK);
            case "command-old-later" -> {Files.write(command,f.firstCommand);Files.setLastModifiedTime(command,f.commandTime);}
            case "command-unknown-later" -> {Files.write(command,unknownCommand());Files.setLastModifiedTime(command,f.commandTime);}
            case "command-missing" -> Files.delete(command);
            case "command-extra" -> {Files.write(command,packed(new CompoundTag(Map.of("contents",new CompoundTag(Map.of()),"extra",new IntTag(1)))));Files.setLastModifiedTime(command,f.commandTime);}
            case "other-namespace","mixed-player" -> extra(f,kind);
            case "retained-time-drift","same-ms-time-drift","retained-raw-drift","kept-command-drift","command-witness" -> {
                var p=preview(f);attempt=begin(f);
                switch(kind){
                    case "retained-time-drift" -> Files.setLastModifiedTime(command,FileTime.fromMillis(200_000));
                    case "same-ms-time-drift" -> Files.setLastModifiedTime(command,FileTime.from(f.commandTime.toInstant().plusNanos(100)));
                    case "retained-raw-drift" -> {Files.write(command,unknownCommand());Files.setLastModifiedTime(command,f.commandTime);}
                    case "kept-command-drift" -> {apply(f,attempt,p,null);Files.write(attempt.resolve("replaced").resolve(COMMAND),f.firstCommand);}
                    case "command-witness" -> {var path=attempt.resolve("timed-past.bin");Files.writeString(path,Files.readString(path).replace(commandDigest(f),SavedWorldWritePlan.digest(f.latestCommand)));}
                }
                split(f.logs,attempt);
            }
            case "command-time-first-hook","command-raw-first-hook","command-time-second-hook","command-final-hook","omitted-header-hook" -> {
                var p=preview(f);attempt=begin(f);var active=attempt;
                reject(()->apply(f,active,p,target->{
                    if(target.equals(folder.resolve("r.-1.0.mca")))switch(kind){
                        case "command-time-first-hook" -> Files.setLastModifiedTime(command,FileTime.fromMillis(200_000));
                        case "command-raw-first-hook" -> {Files.write(command,unknownCommand());Files.setLastModifiedTime(command,f.commandTime);}
                        case "omitted-header-hook" -> rewrite(f,A,f.slots.get(A).before,98);
                    }
                    if(target.equals(folder.resolve("r.0.0.mca"))&&kind.equals("command-time-second-hook"))Files.setLastModifiedTime(command,FileTime.fromMillis(200_000));
                    if(target.equals(command)&&kind.equals("command-final-hook"))Files.setLastModifiedTime(command,FileTime.from(f.commandTime.toInstant().plusNanos(100)));
                }));
                if(kind.endsWith("first-hook")||kind.equals("omitted-header-hook"))check(Arrays.equals(f.slots.get(C).before,slot(f.world,C)),"terrain published despite retained command/omitted drift");
                if(kind.equals("command-time-second-hook"))check(Arrays.equals(f.slots.get(F).before,slot(f.world,F)),"second region published despite retained command drift");
                split(f.logs,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var files=new LinkedHashMap<Path,byte[]>();FileTime currentTime=Files.exists(command)?Files.getLastModifiedTime(command):null;
        if(Files.exists(command))files.put(command,Files.readAllBytes(command));
        try(var walk=Files.walk(folder)){for(var path:walk.filter(Files::isRegularFile).toList())files.put(path,Files.readAllBytes(path));}
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,f.world.resolveSibling("private"),"world",150));
            check(Files.notExists(f.world.resolveSibling("private")),"invalid cut made private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        check(Files.exists(command)==files.containsKey(command),"refusal changed command presence");
        if(currentTime!=null)check(Files.getLastModifiedTime(command).equals(currentTime),"refusal retimestamped command");
        for(var row:files.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(row.getKey())),"refusal changed physical body");
        check(Arrays.equals(journal,Files.readAllBytes(log))&&Arrays.equals(f.level,Files.readAllBytes(f.world.resolve("level.dat"))),"refusal lost source journal/level");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported mixed retained command cut admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
