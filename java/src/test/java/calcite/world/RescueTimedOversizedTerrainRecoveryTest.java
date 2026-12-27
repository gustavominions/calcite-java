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
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** CAL-3247/CAL-3267: current header and readable fallback are distinct oversized dispositions. */
public final class RescueTimedOversizedTerrainRecoveryTest {
    private static final String ID="cafe1122",LOG="journal-1.bin",REGION="dimensions/minecraft/overworld/region";
    private static final ChunkPos A=new ChunkPos(10,10),B=new ChunkPos(11,10),C=new ChunkPos(12,10),
            D=new ChunkPos(13,10),E=new ChunkPos(42,10),F=new ChunkPos(43,10),G=new ChunkPos(44,10),NEIGHBOR=new ChunkPos(1,0);
    private static final List<ChunkPos> SLOTS=List.of(A,B,C,D,E,F,G),LARGE=List.of(A,B,C,D,E);
    private static final List<String> OLDER=List.of(key(A),key(B),key(C),key(G));
    private static final Set<String> NEWER=Set.of(key(A),key(B));
    private static final List<StockRescueReplay.LargeTerrain> NOTICES=List.of(new StockRescueReplay.LargeTerrain(key(C),false),
            new StockRescueReplay.LargeTerrain(key(D),true),new StockRescueReplay.LargeTerrain(key(E),true));
    private static final String PIN="calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n";
    private static final FileTime MARK=FileTime.fromMillis(99_000);
    private static final List<String> CONTROLS=List.of("missing","external","malformed","mixed-omitted-file","oversized-superseded","mixed-file","all-mark",
            "pin","dim-pin","unknown-current","unknown-retained","changed-kept","lost-kept","witness","changed-newer","forged-newer","retained-header-drift","changed-log","dim-pin-resume",
            "pin-during-cut","raw-during-cut","pin-final-cut","raw-final-cut");
    private record Fixture(Path world,Path logs,Path log,Path mark,Path folder,byte[] journal,byte[] level,
                           Map<ChunkPos,byte[]> before,Map<ChunkPos,byte[]> fallback,Map<ChunkPos,byte[]> latestLarge,
                           Map<Integer,byte[]> priorRegions,byte[] neighbor,Map<ChunkPos,Integer> times){}
    static String key(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    public static void main(String[] args)throws Exception{
        // The child goes through the actual marked owner and is stopped
        // between two real durable region publications or after journal move.
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path root=Files.createTempDirectory("stock-timed-oversized");
        try{
            var source=fixture(root.resolve("source"));
            direct(copy(source,root.resolve("direct")));
            subset(copy(source,root.resolve("empty-newer")),false);
            subset(copy(source,root.resolve("all-newer")),true);
            for(String cut:List.of("marked","partial","post-publish","moved","resurfaced")){
                var f=copy(source,root.resolve(cut));resumed(f,cut);
            }
            for(String kind:CONTROLS)refused(copy(source,root.resolve(kind)),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedOversizedTerrainRecoveryTest: 5 genuine >32MiB source records, 2 suppressed + 1 saved newer + 2 restored, 2 ordinary slots, private/cold + empty/all suppressed subsets + five killed processes, "+CONTROLS.size()+" exact refusal controls");
    }
    private static byte[] terrain(CompoundTag base,ChunkPos at,long tick,int marker)throws IOException{
        var fields=new LinkedHashMap<>(base.children());
        fields.put("xPos",new IntTag(at.x()));fields.put("zPos",new IntTag(at.z()));
        fields.put("LastUpdate",new LongTag(tick));fields.put("fixture",new IntTag(marker));
        return NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
    }
    private static byte[] frame(byte[] packed){
        return ByteBuffer.allocate(packed.length+5).putInt(packed.length+1).put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
    }
    private static byte[] raw(byte[] body)throws IOException{return frame(AnvilCompression.DEFLATE.compress(body));}
    private static byte[] large(byte[] valid)throws IOException{
        var stream=new ByteArrayOutputStream();var deflater=new Deflater(Deflater.BEST_SPEED);
        try(var out=new DataOutputStream(new DeflaterOutputStream(stream,deflater))){
            // Actual stock chunk base and complete compound. Add a valid
            // zero-filled byte array beyond the bounded inflated read.
            check(valid[valid.length-1]==0,"invalid base NBT");
            out.write(valid,0,valid.length-1);out.writeByte(7);out.writeUTF("fixturePad");out.writeInt(33_600_000);
            var zeros=new byte[8192];for(int left=33_600_000;left>0;left-=Math.min(left,zeros.length))out.write(zeros,0,Math.min(left,zeros.length));
            out.writeByte(0);
        }finally{deflater.end();}
        byte[] compressed=frame(stream.toByteArray());
        check(compressed.length<=255L*AnvilRegionFile.SECTOR_BYTES,"newest compressed stream is not inline");
        return compressed;
    }
    private static RescueJournalFrames.Record row(ChunkPos at,long tick,byte[] bytes){return new RescueJournalFrames.Record(1,tick,key(at),bytes);}
    private static Fixture fixture(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        Path folder=world.resolve(REGION);
        var old=new LinkedHashMap<ChunkPos,byte[]>();var fallback=new LinkedHashMap<ChunkPos,byte[]>();
        var latest=new LinkedHashMap<ChunkPos,byte[]>();var prior=new LinkedHashMap<Integer,byte[]>();
        Map<ChunkPos,Integer> times=Map.of(A,100,B,101,C,99,D,99,E,Integer.MIN_VALUE,F,99,G,100);
        CompoundTag base;byte[] neighbor;
        try(var region=AnvilRegionFile.open(folder,0,0,true)){
            base=(CompoundTag)NbtCodec.readNamed(region.read(new ChunkPos(0,0)).orElseThrow(),NbtCodec.DEFAULT_LIMITS).tag();
            neighbor=region.readJournalRecord(NEIGHBOR).orElseThrow();
        }
        for(int x=0;x<2;x++){
            try(var region=AnvilRegionFile.open(folder,x,0,true)){
                for(var at:SLOTS)if(at.regionX()==x){
                    long last=at.equals(A)?5:at.equals(B)?50:at.equals(C)?60:at.equals(E)?20:10;
                    byte[] current=terrain(base,at,last,1);
                    region.write(at,current,AnvilCompression.DEFLATE,times.get(at));
                    old.put(at,region.readJournalRecord(at).orElseThrow());
                    fallback.put(at,raw(terrain(base,at,20,2)));
                    if(LARGE.contains(at))latest.put(at,large(terrain(base,at,30,3)));
                }
            }
            prior.put(x,Files.readAllBytes(folder.resolve("r."+x+".0.mca")));
        }
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        Path log=logs.resolve(LOG);
        try(var out=RescueJournalFile.create(log,new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,ID,SavedWorldWritePlan.digest(level),0))){
            out.append(20,SLOTS.stream().map(at->row(at,20,fallback.get(at))).toList());
            out.append(30,LARGE.stream().map(at->row(at,30,latest.get(at))).toList());
        }
        Path mark=world.resolve("rescue-past-"+ID+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,log,mark,folder,Files.readAllBytes(log),level,old,fallback,latest,prior,neighbor,times);
    }
    private static Fixture copy(Fixture f,Path parent)throws IOException{
        Path world=parent.resolve("world"),logs=parent.resolve("rescue");copyTree(f.world,world);copyTree(f.logs,logs);
        return new Fixture(world,logs,logs.resolve(LOG),world.resolve(f.mark.getFileName()),world.resolve(REGION),f.journal,f.level,
                f.before,f.fallback,f.latestLarge,f.priorRegions,f.neighbor,f.times);
    }
    private static void copyTree(Path source,Path dest)throws IOException{
        try(var walk=Files.walk(source)){for(var p:walk.sorted().toList()){
            Path out=dest.resolve(source.relativize(p));
            if(Files.isDirectory(p))Files.createDirectories(out);else Files.copy(p,out,StandardCopyOption.COPY_ATTRIBUTES);
        }}
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==0&&p.records()==3&&p.older().equals(OLDER)&&p.oversized().equals(NOTICES)&&p.timedOversizedNewer().equals(NEWER),"native source disposition differs: "+p);
        var expected=new LinkedHashMap<String,String>();
        for(var at:SLOTS)expected.put(key(at),SavedWorldWritePlan.digest(f.before.get(at)));
        check(p.timedFiles().equals(expected),"all original raw slot witnesses differ");
        return p;
    }
    private static void verify(Fixture f,Path world)throws IOException{
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat"))),"terrain cut changed level");
        for(int i=0;i<2;i++)try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),i,0)){
            for(var at:SLOTS)if(at.regionX()==i){
                boolean keep=OLDER.contains(key(at));
                check(!region.isExternal(at)&&Arrays.equals(keep?f.before.get(at):f.fallback.get(at),region.readJournalRecord(at).orElseThrow()),"raw slot differs at "+at);
                if(keep)check(region.timestamp(at)==f.times.get(at),"retained signed timestamp changed "+at);
            }
            if(i==0)check(Arrays.equals(f.neighbor,region.readJournalRecord(NEIGHBOR).orElseThrow()),"unrelated neighbor changed");
        }
    }
    private static Path archive(Fixture f)throws IOException{
        Path applied;try(var list=Files.list(f.logs)){
            var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();
            check(found.size()==1,"missing archive");applied=found.getFirst();
        }
        check(Arrays.equals(f.journal,Files.readAllBytes(applied.resolve(LOG))),"exact omitted journal lost");
        var witness=Files.readString(applied.resolve("timed-past.bin"));
        check(witness.contains("terrain-sha256=")&&witness.contains("oversized-newer-sha256="),"missing independent witness");
        for(var at:SLOTS){
            check(witness.contains("terrain="+SavedWorldWritePlan.digest(f.before.get(at))+" "+key(at)+"\n"),"slot witness changed");
            check(witness.contains("newer="+key(at)+"\n")==NEWER.contains(key(at)),"suppression witness changed");
        }
        for(var row:f.priorRegions.entrySet())
            check(Arrays.equals(row.getValue(),Files.readAllBytes(applied.resolve("replaced").resolve(REGION).resolve("r."+row.getKey()+".0.mca"))),"exact prior MCA differs");
        return applied;
    }
    private static void start(Fixture f)throws Exception{
        var out=new ByteArrayOutputStream();var old=System.err;
        try(var stderr=new PrintStream(out,true)){
            System.setErr(stderr);try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}
        }finally{System.setErr(old);}
        String notices=out.toString(java.nio.charset.StandardCharsets.UTF_8);
        for(var at:LARGE){
            String prefix="Rescue terrain exceeds inflated size limit: "+key(at);
            check(notices.contains(prefix)==!NEWER.contains(key(at)),"native oversized suppression/notice differs: "+notices);
        }
        for(var notice:NOTICES)check(notices.contains(notice.notice())&&notices.indexOf(notice.notice())==notices.lastIndexOf(notice.notice()),"missing/repeated disposition");
        verify(f,f.world);
        check(Files.getLastModifiedTime(f.mark).equals(MARK)&&Files.size(f.mark)==0,"native timed mark changed");
    }
    private static void direct(Fixture f)throws Exception{
        preview(f);Path copy=f.world.resolveSibling("private");
        check(OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",150).records()==3,"private replay count");
        verify(f,copy);
        check(Files.getLastModifiedTime(copy.resolve(f.mark.getFileName())).equals(MARK),"private copy mark time changed");
        for(var row:f.priorRegions.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(f.folder.resolve("r."+row.getKey()+".0.mca"))),"private source changed");
        start(f);archive(f);
    }
    private static void subset(Fixture f,boolean all)throws Exception{
        // Native suppression subset may be empty or cover every
        // oversized record. It still has a distinct bound section
        // and does not alter ordinary retained terrain.
        for(var at:LARGE)rewriteSlot(f,at,f.before.get(at),all?100:99);
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        Set<String> expected=all?new HashSet<>(LARGE.stream().map(RescueTimedOversizedTerrainRecoveryTest::key).toList()):Set.of();
        check(p.timedOversizedNewer().equals(expected),"wrong empty/all native omission subset");
        check(p.oversized().size()==(all?0:5),"unexpected empty/all oversized reports");
        Path attempt=begin(f);
        var proof=Files.readString(attempt.resolve("timed-past.bin"));
        check(proof.contains("oversized-newer-sha256="),"empty/all subset not explicitly bound");
        for(var at:LARGE)check(proof.contains("newer="+key(at)+"\n")==all,"empty/all suppression row differs");
        apply(f,attempt,p,null);
        split(f.logs,attempt);
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}
        try(var list=Files.list(f.logs)){
            Path archive=list.filter(path->path.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();
            check(proof.equals(Files.readString(archive.resolve("timed-past.bin")))&&Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"empty/all subset or omitted journal not retained");
        }
        for(int i=0;i<2;i++)try(var region=AnvilRegionFile.openReadOnly(f.folder,i,0)){
            for(var at:SLOTS)if(at.regionX()==i){
                boolean keep=at.equals(G)||LARGE.contains(at)&&(all||at.equals(B)||at.equals(C));
                check(Arrays.equals(keep?f.before.get(at):f.fallback.get(at),region.readJournalRecord(at).orElseThrow()),"empty/all raw slot differs: "+at);
            }
        }
    }

    private static Path begin(Fixture f)throws IOException{
        try(var channel=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=channel.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",lease,Map.of(LOG,f.journal));
            check(attempt!=null,"no changing attempt");return attempt;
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
    private static void child(Path world,Path logs,String cut)throws Exception{
        byte[] journal=Files.readAllBytes(logs.resolve(LOG));var p=OfflineWorldRecovery.preview(world,logs,"world");
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=c.lock()){
            Path attempt=NativeRecoveryAttempt.mark(world,logs,"world",lease,Map.of(LOG,journal));check(attempt!=null,"attempt disappeared");
            if(cut.equals("marked"))Runtime.getRuntime().halt(83);
            var report=StockRescueReplay.applyOwnedTimedReport(world,lease,"world",Map.of(LOG,journal),150,target->{
                if(cut.equals("partial")&&target.equals(world.resolve(REGION).resolve("r.1.0.mca")))Runtime.getRuntime().halt(83);
                keep(world,attempt,target);
            },select(p));
            check(report.applied().records()==3&&report.older().equals(OLDER)&&report.oversized().equals(NOTICES),"first report differs");
            if(cut.equals("moved")||cut.equals("resurfaced"))split(logs,attempt);
            Runtime.getRuntime().halt(83);
        }
    }
    private static void split(Path logs,Path attempt)throws IOException{
        Files.move(logs.resolve(LOG),attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(logs);
    }
    private static Path active(Fixture f)throws IOException{
        try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("recovering-")).toList();check(found.size()==1,"active attempt absent");return found.getFirst();}
    }
    private static void resurfaced(Fixture f)throws IOException{
        // Restore the exact original older body but leave a later slot
        // header, as a cut/rollback may. Do not mistake the restored
        // fallback or old body for the omitted newest record.
        rewriteSlot(f,D,f.before.get(D),222);
    }
    private static void rewriteSlot(Fixture f,ChunkPos at,byte[] record,int time)throws IOException{
        try(var region=AnvilRegionFile.open(f.folder,at.regionX(),at.regionZ(),true)){
            byte[] inflated=AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(record,5,record.length));
            region.write(at,inflated,AnvilCompression.DEFLATE,time);
            check(Arrays.equals(record,region.readJournalRecord(at).orElseThrow()),"fixture raw stream mismatch");
        }
    }
    private static void resumed(Fixture f,String cut)throws Exception{
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var proc=new ProcessBuilder(executable,"-Xmx400m","-XX:ActiveProcessorCount=2","-ea","-cp",System.getProperty("java.class.path"),
                RescueTimedOversizedTerrainRecoveryTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(proc.waitFor(60,java.util.concurrent.TimeUnit.SECONDS),"child timed out");
        check(proc.exitValue()==83,"child cut not reached: "+proc.exitValue());
        var active=active(f);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),witness=Files.readAllBytes(active.resolve("timed-past.bin"));
        if(cut.equals("partial")){
            try(var region=AnvilRegionFile.openReadOnly(f.folder,0,0)){
                check(Arrays.equals(f.fallback.get(D),region.readJournalRecord(D).orElseThrow()),"first real region not published");
            }
            check(Arrays.equals(f.priorRegions.get(1),Files.readAllBytes(f.folder.resolve("r.1.0.mca"))),"second region published before cut");
        }else if(!cut.equals("marked"))verify(f,f.world);
        if(cut.equals("resurfaced"))resurfaced(f);
        start(f);Path archive=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archive.resolve("attempt.bin")))&&Arrays.equals(witness,Files.readAllBytes(archive.resolve("timed-past.bin"))),"resume rewrote exact choice/witness");
    }
    private static void pin(Fixture f,boolean dimension)throws IOException{
        Path folder=dimension?f.folder.getParent().resolve("storage"):f.world.resolve("storage");
        Files.writeString(Files.createDirectories(folder).resolve("pin.txt"),PIN);
    }
    private static void rewriteJournal(Fixture f,String kind)throws IOException{
        var parsed=RescueJournalFrames.read(f.journal);Files.delete(f.log);
        try(var out=RescueJournalFile.create(f.log,parsed.header())){
            for(var batch:parsed.batches()){
                var rows=new ArrayList<>(batch.records());
                if(kind.equals("mixed-omitted-file")&&batch.tick()==20){
                    // Now the separately proven terrain-only mixed cut
                    // may observe no-fallback slots. A mixed saved file not strictly
                    // later than the mark remains outside the read-only slice.
                    rows.removeIf(r->r.key().equals(key(A)));
                    byte[] command=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                            "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(Map.of("contents",new CompoundTag(Map.of()))))))));
                    Files.write(f.world.resolve("data/minecraft/command_storage.dat"),command);
                    Files.setLastModifiedTime(f.world.resolve("data/minecraft/command_storage.dat"),MARK);
                    rows.add(new RescueJournalFrames.Record(1,20,"data/minecraft/command_storage.dat",command));
                }
                if(kind.equals("mixed-file")&&batch.tick()==20)rows.add(new RescueJournalFrames.Record(1,20,"level.dat",f.level));
                if(!rows.isEmpty())out.append(batch.tick(),rows);
            }
            if(kind.equals("oversized-superseded"))out.append(40,List.of(row(A,40,f.fallback.get(A))));
        }
    }
    private static byte[] unknown(Fixture f,ChunkPos at)throws IOException{
        var base=(CompoundTag)NbtCodec.readNamed(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(f.before.get(at),5,f.before.get(at).length)),NbtCodec.DEFAULT_LIMITS).tag();
        return raw(terrain(base,at,99,9));
    }
    private static void apply(Fixture f,Path attempt,StockRescueReplay.Preview p,StockRescueReplay.BeforeWrite action)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=c.lock()){
            StockRescueReplay.applyOwnedTimedReport(f.world,lease,"world",Map.of(LOG,f.journal),150,target->{
                keep(f.world,attempt,target);if(action!=null)action.keep(target);
            },select(p));
        }
    }
    private static void refused(Fixture f,String kind)throws Exception{
        Path attempt=null;
        switch(kind){
            case "missing" -> {try(var region=AnvilRegionFile.open(f.folder,0,0,true)){region.clear(D,99);}}
            case "external" -> {
                // Same canonical body, but STORE raw inflated bytes padded
                // enough to need an external stream. No external cut admitted.
                var base=(CompoundTag)NbtCodec.readNamed(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(f.before.get(D),5,f.before.get(D).length)),NbtCodec.DEFAULT_LIMITS).tag();
                var fields=new LinkedHashMap<>(base.children());fields.put("pad",new ByteArrayTag(new byte[1_100_000]));
                try(var region=AnvilRegionFile.open(f.folder,0,0,true)){
                    region.write(D,NbtCodec.writeNamed(new Named("",new CompoundTag(fields))),AnvilCompression.STORED,99);
                    check(region.isExternal(D),"external control not external");
                }
            }
            case "malformed" -> {
                var base=(CompoundTag)NbtCodec.readNamed(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(f.before.get(D),5,f.before.get(D).length)),NbtCodec.DEFAULT_LIMITS).tag();
                var fields=new LinkedHashMap<>(base.children());fields.put("LastUpdate",new IntTag(10));
                try(var region=AnvilRegionFile.open(f.folder,0,0,true)){region.write(D,NbtCodec.writeNamed(new Named("",new CompoundTag(fields))),AnvilCompression.DEFLATE,99);}
            }
            case "mixed-omitted-file","oversized-superseded","mixed-file" -> rewriteJournal(f,kind);
            case "all-mark" -> Files.move(f.mark,f.mark.resolveSibling("rescue-past-"+ID+"-all"));
            case "pin" -> pin(f,false);
            case "dim-pin" -> pin(f,true);
            case "unknown-current","unknown-retained","changed-kept","lost-kept","witness","changed-newer","forged-newer","retained-header-drift","changed-log","dim-pin-resume" -> {
                var p=preview(f);attempt=begin(f);
                switch(kind){
                    case "unknown-current" -> rewriteSlot(f,D,unknown(f,D),200);
                    case "unknown-retained" -> rewriteSlot(f,A,unknown(f,A),200);
                    case "changed-kept","lost-kept" -> {
                        apply(f,attempt,p,null);Path kept=attempt.resolve("replaced").resolve(REGION).resolve("r.0.0.mca");
                        if(kind.equals("lost-kept"))Files.move(kept,f.world.resolveSibling("kept.mca"));
                        else try(var region=AnvilRegionFile.open(kept.getParent(),0,0,true)){
                            region.write(A,AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(unknown(f,A),5,unknown(f,A).length)),AnvilCompression.DEFLATE,100);
                        }
                    }
                    case "witness" -> {var path=attempt.resolve("timed-past.bin");Files.writeString(path,Files.readString(path).replace(SavedWorldWritePlan.digest(f.before.get(A)),SavedWorldWritePlan.digest(f.fallback.get(A))));}
                    case "changed-newer" -> {var path=attempt.resolve("timed-past.bin");Files.writeString(path,Files.readString(path).replace("newer="+key(A)+"\n",""));}
                    case "forged-newer" -> {
                        var path=attempt.resolve("timed-past.bin");String before=Files.readString(path);
                        int start=before.indexOf("oversized-newer-sha256=");
                        String rows="newer="+key(A)+"\nnewer="+key(B)+"\nnewer="+key(C)+"\n";
                        Files.writeString(path,before.substring(0,start)+"oversized-newer-sha256="+SavedWorldWritePlan.digest(rows.getBytes(java.nio.charset.StandardCharsets.UTF_8))+"\n"+rows);
                    }
                    case "retained-header-drift" -> rewriteSlot(f,A,f.before.get(A),99);
                    case "changed-log" -> {byte[] bytes=f.journal.clone();bytes[bytes.length-1]^=1;Files.write(f.log,bytes);}
                    case "dim-pin-resume" -> pin(f,true);
                    default -> throw new AssertionError();
                }
                split(f.logs,attempt);
            }
            case "pin-during-cut","raw-during-cut","pin-final-cut","raw-final-cut" -> {
                var p=preview(f);attempt=begin(f);Path active=attempt;
                int[] first={0};
                reject(()->apply(f,active,p,target->{
                    if(target.equals(f.folder.resolve("r.0.0.mca"))){
                        int visit=++first[0];
                        if(kind.endsWith("final-cut")?visit==2:visit==1){
                            if(kind.startsWith("pin"))pin(f,true);
                            else rewriteSlot(f,A,unknown(f,A),100);
                        }
                    }
                }));
                split(f.logs,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var disk=new LinkedHashMap<Path,byte[]>();
        try(var walk=Files.walk(f.folder)){for(var path:walk.filter(Files::isRegularFile).toList())disk.put(path,Files.readAllBytes(path));}
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] preserved=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,f.world.resolveSibling("private"),"world",150));
            check(Files.notExists(f.world.resolveSibling("private")),"invalid cut created a private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(var row:disk.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(row.getKey())),"refusal changed disk");
        check(Arrays.equals(preserved,Files.readAllBytes(log))&&Arrays.equals(f.level,Files.readAllBytes(f.world.resolve("level.dat"))),"refusal lost journal or level");
    }
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void reject(Action action)throws Exception{try{action.run();}catch(IOException expected){return;}throw new AssertionError("unsupported marked oversized cut admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
