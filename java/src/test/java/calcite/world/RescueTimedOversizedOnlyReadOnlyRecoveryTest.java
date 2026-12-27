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
import java.util.*;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** CAL-3247: an oversized-only ordinary timed saver observes
 * existing inline slots and archives the omitted source without
 * ever replacing/reissuing/forcing their physical region files. */
public final class RescueTimedOversizedOnlyReadOnlyRecoveryTest {
    private static final String REGION="dimensions/minecraft/overworld/region",ID="223344aa",LOG="journal-1.bin";
    private static final ChunkPos EARLY=new ChunkPos(10,10),TIE=new ChunkPos(11,10),LATE=new ChunkPos(42,10),SIGNED=new ChunkPos(43,10),NEIGHBOR=new ChunkPos(1,0);
    private static final List<ChunkPos> SLOTS=List.of(EARLY,TIE,LATE,SIGNED);
    private static final FileTime MARK=FileTime.fromMillis(99_000),REGION_TIME=FileTime.fromMillis(92_000);
    private static final String PIN="calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n";
    private static final List<String> CONTROLS=List.of("missing-slot","missing-region","external","orphan-sidecar","malformed","wrong-version","pin","dim-pin","custom-path",
            "mixed-readable","mixed-file","all-mark","second-saver","missing-level","damaged-level","unknown-level",
            "current-raw","same-class-timestamp","cross-class-timestamp","kept-raw","kept-timestamp","witness","forged-newer","changed-log","dim-pin-resume",
            "raw-final","timestamp-final","level-final","pin-final");
    private record Seen(byte[] raw,int timestamp){}
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] level,Map<ChunkPos,Seen> slots,
                           Map<Integer,byte[]> regions,Map<Integer,Object> fileKeys,byte[] neighbor,Set<String> newer){}
    private static String key(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        var root=Files.createTempDirectory("timed-oversized-only");
        try{
            var source=fixture(root.resolve("source"));
            direct(copy(source,root.resolve("direct"),null));
            direct(copy(source,root.resolve("all-older"),99));
            direct(copy(source,root.resolve("all-newer"),100));
            for(String cut:List.of("marked","first-kept","all-kept","moved","lost-kept"))resumed(copy(source,root.resolve(cut),null),cut);
            for(String kind:CONTROLS)refused(copy(source,root.resolve(kind),null),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedOversizedOnlyReadOnlyRecoveryTest: four genuine oversized-only records, exact signed header+raw witnesses, zero world writes, mixed/empty/all suppression, five actual cut processes, "+CONTROLS.size()+" integrity controls");
    }
    private static byte[] terrain(CompoundTag base,ChunkPos at,long last,int marker)throws IOException{
        var fields=new LinkedHashMap<>(base.children());fields.put("xPos",new IntTag(at.x()));fields.put("zPos",new IntTag(at.z()));
        fields.put("LastUpdate",new LongTag(last));fields.put("fixture",new IntTag(marker));
        return NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
    }
    private static byte[] raw(byte[] body)throws IOException{
        byte[] packed=AnvilCompression.DEFLATE.compress(body);
        return ByteBuffer.allocate(packed.length+5).putInt(packed.length+1).put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
    }
    private static byte[] large(byte[] body)throws IOException{
        var bytes=new ByteArrayOutputStream();var deflater=new Deflater(Deflater.BEST_SPEED);
        try(var out=new DataOutputStream(new DeflaterOutputStream(bytes,deflater))){
            check(body[body.length-1]==0,"actual base NBT incomplete");out.write(body,0,body.length-1);
            out.writeByte(7);out.writeUTF("fixturePad");out.writeInt(33_600_000);
            var block=new byte[8192];for(int left=33_600_000;left>0;left-=Math.min(left,block.length))out.write(block,0,Math.min(left,block.length));
            out.writeByte(0);
        }finally{deflater.end();}
        byte[] compressed=bytes.toByteArray(),result=ByteBuffer.allocate(compressed.length+5).putInt(compressed.length+1)
                .put((byte)AnvilCompression.DEFLATE.id()).put(compressed).array();
        check(result.length<=255L*AnvilRegionFile.SECTOR_BYTES,"native oversized fixture has external stream");
        return result;
    }
    private static Fixture fixture(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        CompoundTag base;byte[] neighbor;
        try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),0,0)){
            base=(CompoundTag)NbtCodec.readNamed(region.read(new ChunkPos(0,0)).orElseThrow(),NbtCodec.DEFAULT_LIMITS).tag();
            neighbor=region.readJournalRecord(NEIGHBOR).orElseThrow();
        }
        var slots=new LinkedHashMap<ChunkPos,Seen>();var journalRows=new ArrayList<RescueJournalFrames.Record>();
        Map<ChunkPos,Integer> times=Map.of(EARLY,99,TIE,100,LATE,101,SIGNED,Integer.MIN_VALUE);
        for(int i=0;i<2;i++)try(var region=AnvilRegionFile.open(world.resolve(REGION),i,0,true)){
            for(var at:SLOTS)if(at.regionX()==i){
                byte[] current=terrain(base,at,at.equals(EARLY)||at.equals(SIGNED)?999:1,1);
                region.write(at,current,AnvilCompression.DEFLATE,times.get(at));
                slots.put(at,new Seen(region.readJournalRecord(at).orElseThrow(),times.get(at)));
                journalRows.add(new RescueJournalFrames.Record(1,30,key(at),large(terrain(base,at,30,2))));
            }
        }
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        // Exact current identity, with a genuine alternate backup image
        // available to demonstrate that omitted-only cannot fall back to it.
        Files.write(world.resolve("level.dat_old"),level);
        Path log=logs.resolve(LOG);
        try(var out=RescueJournalFile.create(log,new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,ID,SavedWorldWritePlan.digest(level),0))){
            out.append(30,journalRows);
        }
        Path mark=world.resolve("rescue-past-"+ID+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return snapshot(world,logs,log,mark,Files.readAllBytes(log),level,slots,neighbor);
    }
    private static Fixture snapshot(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] level,Map<ChunkPos,Seen> slots,byte[] neighbor)throws IOException{
        var regions=new LinkedHashMap<Integer,byte[]>();var keys=new LinkedHashMap<Integer,Object>();var newer=new HashSet<String>();
        for(int i=0;i<2;i++){
            Path path=world.resolve(REGION).resolve("r."+i+".0.mca");Files.setLastModifiedTime(path,REGION_TIME);
            regions.put(i,Files.readAllBytes(path));keys.put(i,Files.readAttributes(path,BasicFileAttributes.class).fileKey());
        }
        for(var row:slots.entrySet())if(row.getValue().timestamp>=100)newer.add(key(row.getKey()));
        return new Fixture(world,logs,log,mark,journal,level,Map.copyOf(slots),Map.copyOf(regions),Collections.unmodifiableMap(keys),neighbor,Set.copyOf(newer));
    }
    private static Fixture copy(Fixture f,Path parent,Integer now)throws IOException{
        Path world=parent.resolve("world"),logs=parent.resolve("rescue");copyTree(f.world,world);copyTree(f.logs,logs);
        var slots=new LinkedHashMap<ChunkPos,Seen>(f.slots);
        if(now!=null)for(var at:SLOTS){
            rewrite(world,at,f.slots.get(at).raw,now);slots.put(at,new Seen(f.slots.get(at).raw,now));
        }
        return snapshot(world,logs,logs.resolve(LOG),world.resolve(f.mark.getFileName()),f.journal,f.level,slots,f.neighbor);
    }
    private static void copyTree(Path from,Path to)throws IOException{
        try(var walk=Files.walk(from)){for(var p:walk.sorted().toList()){
            var at=to.resolve(from.relativize(p));if(Files.isDirectory(p))Files.createDirectories(at);else Files.copy(p,at,StandardCopyOption.COPY_ATTRIBUTES);
        }}
    }
    private static void rewrite(Path world,ChunkPos at,byte[] raw,int time)throws IOException{
        try(var region=AnvilRegionFile.open(world.resolve(REGION),at.regionX(),at.regionZ(),true)){
            region.write(at,AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(raw,5,raw.length)),AnvilCompression.DEFLATE,time);
            check(Arrays.equals(raw,region.readJournalRecord(at).orElseThrow()),"fixture raw body differs");
        }
    }
    private static String digest(Seen s){
        return SavedWorldWritePlan.digest(ByteBuffer.allocate(4+s.raw.length).putInt(s.timestamp).put(s.raw).array());
    }
    private static List<StockRescueReplay.LargeTerrain> notices(Fixture f){
        return SLOTS.stream().map(RescueTimedOversizedOnlyReadOnlyRecoveryTest::key).filter(key->!f.newer.contains(key)).sorted()
                .map(key->new StockRescueReplay.LargeTerrain(key,false)).toList();
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==0&&p.records()==0&&p.newRegions()==0&&p.older().isEmpty()&&p.oversized().equals(notices(f))
                &&p.timedOversizedNewer().equals(f.newer),"native omitted-only disposition differs: "+p);
        var expected=new LinkedHashMap<String,String>();for(var row:f.slots.entrySet())expected.put(key(row.getKey()),digest(row.getValue()));
        check(p.timedFiles().equals(expected),"actual signed-header+raw witnesses differ");
        return p;
    }
    private static void verify(Fixture f,Path world)throws IOException{
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat")))&&Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat_old"))),"read-only cut changed level or backup");
        for(int i=0;i<2;i++){
            Path path=world.resolve(REGION).resolve("r."+i+".0.mca");
            check(Arrays.equals(f.regions.get(i),Files.readAllBytes(path)),"read-only cut rewrote the entire MCA");
            if(world.equals(f.world)){
                var attrs=Files.readAttributes(path,BasicFileAttributes.class);
                check(attrs.lastModifiedTime().equals(REGION_TIME)&&Objects.equals(attrs.fileKey(),f.fileKeys.get(i)),"read-only cut replaced or retimestamped MCA");
            }
            try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),i,0)){
                for(var row:f.slots.entrySet())if(row.getKey().regionX()==i){
                    var at=row.getKey();var before=row.getValue();
                    check(!region.isExternal(at)&&region.timestamp(at)==before.timestamp&&Arrays.equals(before.raw,region.readJournalRecord(at).orElseThrow()),"read-only slot/header changed");
                }
                if(i==0)check(Arrays.equals(f.neighbor,region.readJournalRecord(NEIGHBOR).orElseThrow()),"unrelated physical neighbor changed");
            }
        }
    }
    private static Path archive(Fixture f)throws IOException{
        Path archived;try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive absent");archived=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archived.resolve(LOG))),"original omitted-only journal lost");
        for(var row:f.regions.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(archived.resolve("replaced").resolve(REGION).resolve("r."+row.getKey()+".0.mca"))),"read-only preserved whole MCA differs");
        var proof=Files.readString(archived.resolve("timed-past.bin"));
        check(proof.contains("readonly-terrain-sha256=")&&proof.contains("oversized-newer-sha256="),"read-only composite/suppression witness missing");
        for(var row:f.slots.entrySet()){
            String key=key(row.getKey());check(proof.contains("readonly="+digest(row.getValue())+" "+key+"\n")
                    &&proof.contains("newer="+key+"\n")==f.newer.contains(key),"read-only exact row differs");
        }
        return archived;
    }
    private static void start(Fixture f)throws IOException{
        var text=new ByteArrayOutputStream();var old=System.err;
        try(var capture=new PrintStream(text,true)){
            System.setErr(capture);try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}
        }finally{System.setErr(old);}
        String notices=text.toString(java.nio.charset.StandardCharsets.UTF_8);
        for(var at:SLOTS){
            String line="Rescue terrain exceeds inflated size limit: "+key(at);
            check(notices.contains(line)==!f.newer.contains(key(at)),"native omitted-only notice differs: "+notices);
        }
        for(var notice:notices(f))check(notices.contains(notice.notice())&&notices.indexOf(notice.notice())==notices.lastIndexOf(notice.notice()),"missing or repeated retained omission");
        verify(f,f.world);
        check(Files.getLastModifiedTime(f.mark).equals(MARK)&&Files.size(f.mark)==0,"native mark changed");
    }
    private static void direct(Fixture f)throws Exception{
        preview(f);Path copy=f.world.resolveSibling("private");
        var report=OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",150);
        check(report.files()==0&&report.records()==0,"read-only private cut wrote a world target");
        verify(f,copy);verify(f,f.world);
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log)),"private source journal changed");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));check(attempt!=null,"read-only marker absent");return attempt;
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
            check(report.applied().files()==0&&report.applied().records()==0&&report.older().isEmpty()&&report.oversized().equals(notices(f)),"read-only first result differs");
        }
    }
    private static void child(Path world,Path logs,String cut)throws Exception{
        byte[] journal=Files.readAllBytes(logs.resolve(LOG));var p=OfflineWorldRecovery.preview(world,logs,"world");
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));if(cut.equals("marked"))Runtime.getRuntime().halt(86);
            int[] count={0};
            var report=StockRescueReplay.applyOwnedTimedReport(world,held,"world",Map.of(LOG,journal),150,target->{
                keep(world,attempt,target);if(cut.equals("first-kept")&&++count[0]==1)Runtime.getRuntime().halt(86);
            },select(p));
            check(report.applied().files()==0&&report.applied().records()==0,"read-only child changed targets");
            if(cut.equals("moved")||cut.equals("lost-kept"))split(logs,attempt);
            Runtime.getRuntime().halt(86);
        }
    }
    private static void split(Path logs,Path active)throws IOException{
        Files.move(logs.resolve(LOG),active.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(active);RescueFilesystem.syncDirectory(logs);
    }
    private static Path active(Fixture f)throws IOException{
        try(var list=Files.list(f.logs)){return list.filter(p->p.getFileName().toString().startsWith("recovering-")).findFirst().orElseThrow();}
    }
    private static void resumed(Fixture f,String cut)throws Exception{
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var proc=new ProcessBuilder(executable,"-Xmx400m","-XX:ActiveProcessorCount=2","-ea","-cp",System.getProperty("java.class.path"),
                RescueTimedOversizedOnlyReadOnlyRecoveryTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(proc.waitFor(60,java.util.concurrent.TimeUnit.SECONDS)&&proc.exitValue()==86,"actual child cut absent "+cut);
        var active=active(f);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),proof=Files.readAllBytes(active.resolve("timed-past.bin"));
        verify(f,f.world);
        if(cut.equals("first-kept")){
            long count;try(var files=Files.walk(active.resolve("replaced"))){count=files.filter(p->p.getFileName().toString().endsWith(".mca")).count();}
            check(count==1,"first kept region cut differs");
        }
        if(cut.equals("lost-kept")){
            // With no current writes an absent archive copy is safely
            // reconstructed only from the exact witnessed current slot.
            Files.delete(active.resolve("replaced").resolve(REGION).resolve("r.0.0.mca"));
        }
        start(f);Path archived=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resumed read-only witness changed");
    }
    private static byte[] unknown(Fixture f,ChunkPos at)throws IOException{
        var base=(CompoundTag)NbtCodec.readNamed(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(f.slots.get(at).raw,5,f.slots.get(at).raw.length)),NbtCodec.DEFAULT_LIMITS).tag();
        return raw(terrain(base,at,111,9));
    }
    private static byte[] unknownLevel(Fixture f)throws IOException{
        var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(f.level),NbtCodec.DEFAULT_LIMITS);
        var fields=new LinkedHashMap<>(((CompoundTag)((CompoundTag)doc.tag()).children().get("Data")).children());fields.put("LevelName",new StringTag("Other world"));
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(Map.of("Data",new CompoundTag(fields))))));
    }
    private static void pin(Fixture f,boolean dimension)throws IOException{
        Path target=dimension?f.world.resolve("dimensions/minecraft/overworld/storage"):f.world.resolve("storage");
        Files.writeString(Files.createDirectories(target).resolve("pin.txt"),PIN);
    }
    private static void alterJournal(Fixture f,String kind)throws IOException{
        var parsed=RescueJournalFrames.read(f.journal);
        if(kind.equals("second-saver")){
            try(var second=RescueJournalFile.create(f.logs.resolve("journal-2.bin"),parsed.header())){second.append(31,parsed.batches().getFirst().records());}return;
        }
        Files.delete(f.log);
        try(var out=RescueJournalFile.create(f.log,parsed.header())){
            var rows=new ArrayList<>(parsed.batches().getFirst().records());
            if(kind.equals("custom-path")){
                var first=rows.getFirst();rows.set(0,new RescueJournalFrames.Record(1,30,"dimensions/fixture/deep/region/c.10.10.chunk",first.payload()));
            }else if(kind.equals("mixed-readable"))rows.add(new RescueJournalFrames.Record(1,31,key(NEIGHBOR),f.neighbor));
            else if(kind.equals("mixed-file"))rows.add(new RescueJournalFrames.Record(1,31,"level.dat",f.level));
            out.append(31,rows);
        }
    }
    private static void refused(Fixture f,String kind)throws Exception{
        Path attempt=null,folder=f.world.resolve(REGION),level=f.world.resolve("level.dat");
        switch(kind){
            case "missing-slot" -> {try(var region=AnvilRegionFile.open(folder,0,0,true)){region.clear(EARLY,99);}}
            case "missing-region" -> Files.delete(folder.resolve("r.0.0.mca"));
            case "external","malformed","wrong-version" -> {
                var raw=f.slots.get(EARLY).raw;
                var doc=NbtCodec.readNamed(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(raw,5,raw.length)),NbtCodec.DEFAULT_LIMITS);
                var fields=new LinkedHashMap<>(((CompoundTag)doc.tag()).children());AnvilCompression codec=AnvilCompression.DEFLATE;
                if(kind.equals("external")){fields.put("pad",new ByteArrayTag(new byte[1_100_000]));codec=AnvilCompression.STORED;}
                else if(kind.equals("malformed"))fields.put("LastUpdate",new IntTag(1));else fields.put("DataVersion",new IntTag(1));
                try(var region=AnvilRegionFile.open(folder,0,0,true)){
                    region.write(EARLY,NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(fields))),codec,99);
                    if(kind.equals("external"))check(region.isExternal(EARLY),"external fixture not external");
                }
            }
            case "orphan-sidecar" -> Files.write(folder.resolve(EARLY.externalFilename()),new byte[]{1});
            case "pin" -> pin(f,false);
            case "dim-pin" -> pin(f,true);
            case "custom-path","mixed-readable","mixed-file","second-saver" -> alterJournal(f,kind);
            case "all-mark" -> Files.move(f.mark,f.world.resolve("rescue-past-"+ID+"-all"));
            case "missing-level" -> Files.delete(level);
            case "damaged-level" -> Files.write(level,new byte[]{31,(byte)139,8,0});
            case "unknown-level" -> Files.write(level,unknownLevel(f));
            case "current-raw","same-class-timestamp","cross-class-timestamp","kept-raw","kept-timestamp","witness","forged-newer","changed-log","dim-pin-resume" -> {
                var p=preview(f);attempt=begin(f);
                switch(kind){
                    case "current-raw" -> rewrite(f.world,EARLY,unknown(f,EARLY),99);
                    case "same-class-timestamp" -> rewrite(f.world,EARLY,f.slots.get(EARLY).raw,98);
                    case "cross-class-timestamp" -> rewrite(f.world,EARLY,f.slots.get(EARLY).raw,100);
                    case "kept-raw","kept-timestamp" -> {
                        apply(f,attempt,p,null);
                        Path kept=attempt.resolve("replaced");rewrite(kept,EARLY,kind.equals("kept-raw")?unknown(f,EARLY):f.slots.get(EARLY).raw,98);
                    }
                    case "witness" -> {var path=attempt.resolve("timed-past.bin");Files.writeString(path,Files.readString(path).replace(digest(f.slots.get(EARLY)),digest(f.slots.get(TIE))));}
                    case "forged-newer" -> {
                        var path=attempt.resolve("timed-past.bin");String prior=Files.readString(path);
                        int start=prior.indexOf("oversized-newer-sha256=");
                        String rows="newer="+key(EARLY)+"\nnewer="+key(TIE)+"\nnewer="+key(LATE)+"\n";
                        Files.writeString(path,prior.substring(0,start)+"oversized-newer-sha256="+SavedWorldWritePlan.digest(rows.getBytes(java.nio.charset.StandardCharsets.UTF_8))+"\n"+rows);
                    }
                    case "changed-log" -> {byte[] bytes=f.journal.clone();bytes[bytes.length-1]^=1;Files.write(f.log,bytes);}
                    case "dim-pin-resume" -> pin(f,true);
                }
                split(f.logs,attempt);
            }
            case "raw-final","timestamp-final","level-final","pin-final" -> {
                var p=preview(f);attempt=begin(f);var active=attempt;
                reject(()->apply(f,active,p,target->{
                    if(target.equals(folder.resolve("r.0.0.mca")))switch(kind){
                        case "raw-final" -> rewrite(f.world,EARLY,unknown(f,EARLY),99);
                        case "timestamp-final" -> rewrite(f.world,EARLY,f.slots.get(EARLY).raw,98);
                        case "level-final" -> Files.write(level,unknownLevel(f));
                        case "pin-final" -> pin(f,true);
                    }
                }));
                split(f.logs,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var disk=new LinkedHashMap<Path,byte[]>();if(Files.exists(level))disk.put(level,Files.readAllBytes(level));
        disk.put(f.world.resolve("level.dat_old"),Files.readAllBytes(f.world.resolve("level.dat_old")));
        try(var walk=Files.walk(folder)){for(var path:walk.filter(Files::isRegularFile).toList())disk.put(path,Files.readAllBytes(path));}
        Path journal=attempt==null?f.log:attempt.resolve(LOG);byte[] saved=Files.readAllBytes(journal);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,f.world.resolveSibling("private"),"world",150));
            check(Files.notExists(f.world.resolveSibling("private")),"invalid read-only cut created private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        check(Files.exists(level)==disk.containsKey(level),"refusal published fallback level");
        for(var row:disk.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(row.getKey())),"refusal mutated physical body");
        check(Arrays.equals(saved,Files.readAllBytes(journal)),"refusal lost original journal");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported omitted-only timed cut admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
