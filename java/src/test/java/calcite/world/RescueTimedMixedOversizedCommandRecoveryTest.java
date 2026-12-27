package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Real existing command-storage and readable terrain saver prefix,
 * followed by the bounded native newest oversized fixture. */
public final class RescueTimedMixedOversizedCommandRecoveryTest {
    private static final String COMMAND="data/minecraft/command_storage.dat",REGION="dimensions/minecraft/overworld/region",LOG="journal-1.bin";
    private static final ChunkPos A=new ChunkPos(-1,0),B=new ChunkPos(-2,0),C=new ChunkPos(-3,0),D=new ChunkPos(1,0),
            E=new ChunkPos(0,0),F=new ChunkPos(2,0),NEIGHBOR=new ChunkPos(3,0);
    private static final List<ChunkPos> SLOTS=List.of(A,B,C,D,E,F),LARGE=List.of(A,B,C,D);
    private static final Set<String> SUPPRESSED=Set.of(key(A));
    private static final String PIN="calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n";
    private static final FileTime MARK=FileTime.fromMillis(99_000);
    private static final List<String> CONTROLS=List.of("command-missing","command-schema","command-extra","other-namespace","mixed-player","mixed-stopwatches","pin",
            "command-during-file","terrain-during-file","pin-during-file","command-during-region","command-final-cut","command-lost-kept","command-changed-kept",
            "command-unknown-current","command-unknown-retained","terrain-unknown-current","witness");
    private record Slot(byte[] before,byte[] after,byte[] originalRaw,byte[] afterRaw,int timestamp){}
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] prefix,byte[] commandBefore,byte[] commandAfter,
                           byte[] level,Map<ChunkPos,Slot> slots,Map<Integer,byte[]> originalRegions,byte[] neighbor,List<String> older){}
    static String key(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    static CompoundTag value(int marker){return new CompoundTag(Map.of("nested",new CompoundTag(Map.of("marker",new IntTag(marker)))));}
    static CompoundTag sibling(){return new CompoundTag(Map.of("untouched",new StringTag("preserve")));}

    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        var root=Files.createTempDirectory("stock-timed-mixed-oversized");
        try{
            var source=fixture(root.resolve("source"));
            for(long t:List.of(98_000L,99_000L,100_000L))direct(copy(source,root.resolve("direct-"+t),t));
            for(String cut:List.of("after-command","after-first-region","after-journal-move","resurfaced"))resumed(copy(source,root.resolve(cut),98_000),cut);
            for(String kind:CONTROLS)refused(copy(source,root.resolve(kind),kind.equals("command-unknown-retained")?100_000:98_000),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedMixedOversizedCommandRecoveryTest: real command-storage/readable terrain journal prefix, four >32MiB source records, exact earlier/equal/later and four killed processes, "+CONTROLS.size()+" integrity controls");
    }

    private static byte[] packed(CompoundTag data)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data)))));
    }
    private static byte[] large(byte[] source)throws IOException{
        var bytes=new ByteArrayOutputStream();var deflater=new Deflater(Deflater.BEST_SPEED);
        try(var out=new DataOutputStream(new DeflaterOutputStream(bytes,deflater))){
            check(source[source.length-1]==0,"actual owner terrain not a complete compound");
            out.write(source,0,source.length-1);out.writeByte(7);out.writeUTF("fixturePad");out.writeInt(33_600_000);
            var zeros=new byte[8192];for(int left=33_600_000;left>0;left-=Math.min(left,zeros.length))out.write(zeros,0,Math.min(left,zeros.length));
            out.writeByte(0);
        }finally{deflater.end();}
        var compressed=bytes.toByteArray();var record=ByteBuffer.allocate(compressed.length+5).putInt(compressed.length+1).put((byte)AnvilCompression.DEFLATE.id()).put(compressed).array();
        check(record.length<=255L*AnvilRegionFile.SECTOR_BYTES,"oversized source no longer inline");
        return record;
    }
    private static byte[] slot(Path world,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),at.regionX(),at.regionZ())){
            return region.readJournalRecord(at).orElseThrow();
        }
    }
    private static byte[] change(ChunkNbtDocument doc,long last,int marker){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("LastUpdate",new LongTag(last));fields.put("fixture",new IntTag(marker));
        try{return doc.withTag(new CompoundTag(fields)).bytes();}catch(IOException e){throw new UncheckedIOException(e);}
    }
    private static Fixture fixture(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        // Materialize one ordinary stock file before the marked saver;
        // command recovery is never namespace creation or path routing.
        try(var owner=SavedWorldStart.open(world)){
            var commands=owner.stockCommandStorage(world);commands.write("minecraft","entry/path",value(3));commands.write("minecraft","sibling",sibling());
        }
        var slots=new LinkedHashMap<ChunkPos,Slot>();byte[] commandBefore,commandAfter;
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var commands=owner.stockCommandStorage(world);
            owner.rescueTick(10);commands.write("minecraft","entry/path",value(10));
            commandBefore=Files.readAllBytes(world.resolve(COMMAND));
            var settings=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                    world.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
            var disk=owner.openStockChunkStorage("minecraft:overworld",settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
            // Actual source save prefix: all six readable after-images
            // cross the ordinary storage owner and its real journal.
            for(var at:SLOTS){
                var before=disk.load(at).orElseThrow().document();
                long oldTime=at.equals(B)?50:at.equals(D)?20:10;
                byte[] originalRaw=change(before,oldTime,1);
                var fallback=ChunkNbtDocument.read(change(before,20,2));
                owner.rescueTick(20);disk.save(at,before,fallback,new AtomicBoolean(true));
                var compressed=AnvilCompression.DEFLATE.compress(originalRaw);
                var original=ByteBuffer.allocate(compressed.length+5).putInt(compressed.length+1)
                        .put((byte)AnvilCompression.DEFLATE.id()).put(compressed).array();
                slots.put(at,new Slot(original,slot(world,at),originalRaw,fallback.bytes(),at.equals(A)||at.equals(F)?100:at.equals(D)?Integer.MIN_VALUE:99));
            }
            owner.rescueTick(30);commands.write("minecraft","entry/path",new CompoundTag(Map.of()));
            commandAfter=Files.readAllBytes(world.resolve(COMMAND));
        }
        Path log=logs.resolve(LOG);byte[] prefix=Files.readAllBytes(log);
        var parsed=RescueJournalFrames.read(prefix);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==8,"actual mixed saver prefix incomplete: "+parsed.batches());
        var records=new LinkedHashMap<String,byte[]>();
        for(var batch:parsed.batches())for(var row:batch.records())records.put(row.key(),row.payload());
        check(Arrays.equals(prefix,Files.readAllBytes(log))&&Arrays.equals(commandAfter,records.get(COMMAND)),"actual command source receipt differs");
        check(Arrays.equals(commandBefore,parsed.batches().getFirst().records().getFirst().payload()),"first actual command cut missing");
        for(var row:slots.entrySet())check(Arrays.equals(row.getValue().after,records.get(key(row.getKey()))),"actual readable terrain journal differs");
        // The live Java writer intentionally refuses an oversized producer.
        // Model the native later whole but inflated-quota record by appending
        // a valid source-format frame to the exact closed journal prefix.
        var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var at:LARGE)rows.add(new RescueJournalFrames.Record(1,40,key(at),large(slots.get(at).afterRaw)));
        try(var lock=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=lock.lock();
            var out=FileChannel.open(log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var frame=ByteBuffer.wrap(RescueJournalWriter.frame(parsed.batches().getLast().sequence()+1,40,rows));
            while(frame.hasRemaining())check(out.write(frame)>0,"native fixture append made no progress");out.force(true);
        }
        byte[] journal=Files.readAllBytes(log);
        check(Arrays.equals(prefix,Arrays.copyOf(journal,prefix.length))&&RescueJournalFrames.read(journal).batches().size()==9,
                "native newest fixture altered actual prefix");
        var prior=new LinkedHashMap<Integer,byte[]>();
        for(int x:List.of(-1,0)){
            try(var region=AnvilRegionFile.open(world.resolve(REGION),x,0,true)){
                for(var row:slots.entrySet())if(row.getKey().regionX()==x){
                    var s=row.getValue();region.write(row.getKey(),s.originalRaw,AnvilCompression.DEFLATE,s.timestamp);
                    check(Arrays.equals(s.before,region.readJournalRecord(row.getKey()).orElseThrow()),"initial raw physical terrain differs");
                }
            }
            prior.put(x,Files.readAllBytes(world.resolve(REGION).resolve("r."+x+".0.mca")));
        }
        Files.write(world.resolve(COMMAND),commandBefore);Files.setLastModifiedTime(world.resolve(COMMAND),FileTime.fromMillis(98_000));
        Path mark=world.resolve("rescue-past-"+parsed.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,journal,prefix,commandBefore,commandAfter,Files.readAllBytes(world.resolve("level.dat")),slots,prior,
                slot(world,NEIGHBOR),List.of(key(A),key(B),key(F)));
    }
    private static Fixture copy(Fixture f,Path parent,long commandTime)throws IOException{
        var world=parent.resolve("world");var logs=parent.resolve("rescue");copyTree(f.world,world);copyTree(f.logs,logs);
        Files.setLastModifiedTime(world.resolve(COMMAND),FileTime.fromMillis(commandTime));
        var older=new ArrayList<String>();if(commandTime>MARK.toMillis())older.add(COMMAND);older.addAll(List.of(key(A),key(B),key(F)));
        return new Fixture(world,logs,logs.resolve(LOG),world.resolve(f.mark.getFileName()),f.journal,f.prefix,f.commandBefore,f.commandAfter,
                f.level,f.slots,f.originalRegions,f.neighbor,List.copyOf(older));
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
        check(p.files()==(f.older.contains(COMMAND)?0:1)&&p.records()==3&&p.older().equals(f.older)
                &&p.timedOversizedNewer().equals(SUPPRESSED)&&p.oversized().equals(notices()),"mixed source disposition differs: "+p);
        var expected=new LinkedHashMap<String,String>();expected.put(COMMAND,SavedWorldWritePlan.digest(f.commandBefore));
        for(var row:f.slots.entrySet())expected.put(key(row.getKey()),SavedWorldWritePlan.digest(row.getValue().before));
        check(p.timedFiles().equals(expected),"mixed seven exact initial file/slot witnesses absent");
        return p;
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        var retained=f.older.contains(COMMAND);
        check(Arrays.equals(retained?f.commandBefore:f.commandAfter,Files.readAllBytes(world.resolve(COMMAND))),"actual command body differs");
        var commands=owner.stockCommandStorage(world);
        check(commands.read("minecraft","entry/path").equals(retained?value(10):new CompoundTag(Map.of()))
                &&commands.read("minecraft","sibling").equals(sibling()),"actual cold command-storage state differs");
        for(var row:f.slots.entrySet()){
            var at=row.getKey();var s=row.getValue();boolean keep=f.older.contains(key(at));
            try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),at.regionX(),at.regionZ())){
                check(Arrays.equals(keep?s.before:s.after,region.readJournalRecord(at).orElseThrow())&&!region.isExternal(at),"cold terrain bytes differ");
                if(keep)check(region.timestamp(at)==s.timestamp,"retained signed timestamp changed");
            }
        }
        check(Arrays.equals(f.neighbor,slot(world,NEIGHBOR))&&Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat"))),"unrelated level/neighbor changed");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive absent");archive=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"complete original source mixed journal lost");
        check(Arrays.equals(f.commandBefore,Files.readAllBytes(archive.resolve("replaced").resolve(COMMAND))),"command before-image differs");
        for(var row:f.originalRegions.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("replaced").resolve(REGION).resolve("r."+row.getKey()+".0.mca"))),"original physical MCA differs");
        String witness=Files.readString(archive.resolve("timed-past.bin"));
        check(witness.contains("command-storage-sha256=")&&witness.contains("terrain-sha256=")&&witness.contains("oversized-newer-sha256=")
                &&witness.contains("command="+SavedWorldWritePlan.digest(f.commandBefore)+" "+COMMAND+"\n")
                &&witness.contains("newer="+key(A)+"\n"),"mixed exact witnesses absent");
        for(var row:f.slots.entrySet())check(witness.contains("terrain="+SavedWorldWritePlan.digest(row.getValue().before)+" "+key(row.getKey())+"\n"),"raw terrain witness differs");
        return archive;
    }
    private static void direct(Fixture f)throws Exception{
        preview(f);Path copy=f.world.resolveSibling("private");
        var report=OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",150);
        check(report.files()==(f.older.contains(COMMAND)?0:1)&&report.records()==3,"private mixed count differs");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        check(Arrays.equals(f.commandBefore,Files.readAllBytes(f.world.resolve(COMMAND)))&&Arrays.equals(f.journal,Files.readAllBytes(f.log)),"private mixed source changed");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));check(attempt!=null,"missing marked mixed attempt");return attempt;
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
            check(report.older().equals(f.older)&&report.oversized().equals(notices()),"mixed first report differs");
        }
    }
    private static void child(Path world,Path logs,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,logs,"world");byte[] journal=Files.readAllBytes(logs.resolve(LOG));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));
            var report=StockRescueReplay.applyOwnedTimedReport(world,held,"world",Map.of(LOG,journal),150,target->{
                if(cut.equals("after-command")&&target.equals(world.resolve(REGION).resolve("r.-1.0.mca")))Runtime.getRuntime().halt(84);
                if(cut.equals("after-first-region")&&target.equals(world.resolve(REGION).resolve("r.0.0.mca")))Runtime.getRuntime().halt(84);
                keep(world,attempt,target);
            },select(p));
            check(report.applied().files()==1&&report.applied().records()==3,"wrong actual mixed publication");
            split(logs,attempt);Runtime.getRuntime().halt(84);
        }
    }
    private static void split(Path logs,Path active)throws IOException{
        Files.move(logs.resolve(LOG),active.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(active);RescueFilesystem.syncDirectory(logs);
    }
    private static Path active(Fixture f)throws IOException{
        try(var list=Files.list(f.logs)){return list.filter(p->p.getFileName().toString().startsWith("recovering-")).findFirst().orElseThrow();}
    }
    private static void resurfaced(Fixture f)throws IOException{
        Files.write(f.world.resolve(COMMAND),f.commandBefore);Files.setLastModifiedTime(f.world.resolve(COMMAND),FileTime.fromMillis(200_000));
        writeSlot(f,C,f.slots.get(C).before,201);
    }
    private static void writeSlot(Fixture f,ChunkPos at,byte[] record,int time)throws IOException{
        try(var region=AnvilRegionFile.open(f.world.resolve(REGION),at.regionX(),at.regionZ(),true)){
            region.write(at,AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(record,5,record.length)),AnvilCompression.DEFLATE,time);
            check(Arrays.equals(record,region.readJournalRecord(at).orElseThrow()),"fixture restoration raw differs");
        }
    }
    private static void resumed(Fixture f,String cut)throws Exception{
        var executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var proc=new ProcessBuilder(executable,"-Xmx400m","-XX:ActiveProcessorCount=2","-ea","-cp",System.getProperty("java.class.path"),
                RescueTimedMixedOversizedCommandRecoveryTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(proc.waitFor(60,java.util.concurrent.TimeUnit.SECONDS)&&proc.exitValue()==84,"child did not reach real cut "+cut);
        Path active=active(f);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),witness=Files.readAllBytes(active.resolve("timed-past.bin"));
        check(Arrays.equals(f.commandAfter,Files.readAllBytes(f.world.resolve(COMMAND))),"command not published before actual cut");
        if(cut.equals("after-command"))for(var row:f.originalRegions.entrySet())
            check(Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(REGION).resolve("r."+row.getKey()+".0.mca"))),"region changed before files-first cut");
        if(cut.equals("after-first-region"))check(Arrays.equals(f.slots.get(C).after,slot(f.world,C))&&Arrays.equals(f.originalRegions.get(0),Files.readAllBytes(f.world.resolve(REGION).resolve("r.0.0.mca"))),"first region cut differs");
        if(cut.equals("resurfaced"))resurfaced(f);
        start(f);var archive=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archive.resolve("attempt.bin")))&&Arrays.equals(witness,Files.readAllBytes(archive.resolve("timed-past.bin"))),"resumed mixed proof changed");
    }
    private static byte[] unknownCommand()throws IOException{
        return packed(new CompoundTag(Map.of("contents",new CompoundTag(Map.of("entry/path",value(99),"sibling",sibling())))));
    }
    private static byte[] unknownTerrain(Fixture f)throws IOException{
        byte[] body=change(ChunkNbtDocument.read(f.slots.get(A).originalRaw),111,9);byte[] compressed=AnvilCompression.DEFLATE.compress(body);
        return ByteBuffer.allocate(compressed.length+5).putInt(compressed.length+1).put((byte)AnvilCompression.DEFLATE.id()).put(compressed).array();
    }
    private static void pin(Fixture f)throws IOException{
        Files.writeString(Files.createDirectories(f.world.resolve("dimensions/minecraft/overworld/storage")).resolve("pin.txt"),PIN);
    }
    private static void extra(Fixture f,String kind)throws IOException{
        String path;byte[] payload;
        switch(kind){
            case "other-namespace" -> {path="data/fixture/command_storage.dat";payload=f.commandBefore;}
            case "mixed-stopwatches" -> {path="data/minecraft/stopwatches.dat";payload=packed(new CompoundTag(Map.of("stopwatches",new CompoundTag(Map.of()))));}
            case "mixed-player" -> {
                var id=new UUID(7,1);path="players/data/"+id+".dat";
                payload=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                        "UUID",new IntArrayTag(new int[]{0,7,0,1}),"DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))))));
            }
            default -> throw new AssertionError(kind);
        }
        var target=f.world.resolve(path);Files.createDirectories(target.getParent());Files.write(target,payload);
        var parsed=RescueJournalFrames.read(f.journal);
        try(var out=FileChannel.open(f.log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var frame=ByteBuffer.wrap(RescueJournalWriter.frame(parsed.batches().getLast().sequence()+1,50,List.of(new RescueJournalFrames.Record(1,50,path,payload))));
            while(frame.hasRemaining())check(out.write(frame)>0,"extra control append made no progress");out.force(true);
        }
    }
    private static void refused(Fixture f,String kind)throws Exception{
        Path attempt=null,command=f.world.resolve(COMMAND);
        switch(kind){
            case "command-missing" -> Files.delete(command);
            case "command-schema" -> Files.write(command,packed(new CompoundTag(Map.of("contents",new IntTag(1)))));
            case "command-extra" -> Files.write(command,packed(new CompoundTag(Map.of("contents",new CompoundTag(Map.of()),"extra",new IntTag(1)))));
            case "other-namespace","mixed-player","mixed-stopwatches" -> extra(f,kind);
            case "pin" -> pin(f);
            case "command-unknown-current","command-unknown-retained","command-lost-kept","command-changed-kept","terrain-unknown-current","witness" -> {
                var p=preview(f);attempt=begin(f);
                if(kind.startsWith("command-unknown")){Files.write(command,unknownCommand());Files.setLastModifiedTime(command,FileTime.fromMillis(200_000));}
                else if(kind.startsWith("command-")&&kind.endsWith("kept")){
                    apply(f,attempt,p,null);Path prior=attempt.resolve("replaced").resolve(COMMAND);
                    if(kind.equals("command-lost-kept"))Files.move(prior,f.world.resolveSibling("kept.dat"));else Files.write(prior,f.commandAfter);
                }else if(kind.equals("terrain-unknown-current"))writeSlot(f,A,unknownTerrain(f),200);
                else {
                    var path=attempt.resolve("timed-past.bin");Files.writeString(path,Files.readString(path).replace(SavedWorldWritePlan.digest(f.commandBefore),SavedWorldWritePlan.digest(f.commandAfter)));
                }
                split(f.logs,attempt);
            }
            case "command-during-file","terrain-during-file","pin-during-file","command-during-region","command-final-cut" -> {
                var p=preview(f);attempt=begin(f);var active=attempt;int[] visits={0};
                reject(()->apply(f,active,p,target->{
                    if(target.equals(command)){
                        int n=++visits[0];
                        if(kind.equals("command-during-file")&&n==1)Files.write(command,unknownCommand());
                        if(kind.equals("terrain-during-file")&&n==1)writeSlot(f,A,unknownTerrain(f),100);
                        if(kind.equals("pin-during-file")&&n==1)pin(f);
                        if(kind.equals("command-final-cut")&&n==2)Files.write(command,unknownCommand());
                    }else if(kind.equals("command-during-region")&&target.equals(f.world.resolve(REGION).resolve("r.-1.0.mca")))Files.write(command,unknownCommand());
                }));
                byte[] expected=(kind.equals("terrain-during-file")||kind.equals("pin-during-file"))?f.commandBefore:unknownCommand();
                check(Arrays.equals(expected,Files.readAllBytes(command)),"mixed file overwritten after callback drift");
                if(kind.endsWith("during-file"))for(var at:SLOTS)if(!at.equals(A)||!kind.equals("terrain-during-file"))
                    check(Arrays.equals(f.slots.get(at).before,slot(f.world,at)),"terrain changed before rejected file");
                split(f.logs,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var disk=new LinkedHashMap<Path,byte[]>();if(Files.exists(command))disk.put(command,Files.readAllBytes(command));
        try(var walk=Files.walk(f.world.resolve(REGION))){for(var path:walk.filter(Files::isRegularFile).toList())disk.put(path,Files.readAllBytes(path));}
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] preserved=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,f.world.resolveSibling("private"),"world",150));
            check(Files.notExists(f.world.resolveSibling("private")),"refusal made private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        check(Files.exists(command)==disk.containsKey(command),"refusal changed command presence");
        for(var row:disk.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(row.getKey())),"refusal mutated body "+row.getKey());
        check(Arrays.equals(preserved,Files.readAllBytes(log))&&Arrays.equals(f.level,Files.readAllBytes(f.world.resolve("level.dat"))),"refusal lost original journal or level");
    }
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported mixed oversized cut admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
