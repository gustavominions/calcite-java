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

/** Actual ordinary readable terrain saver prefix plus native
 * newest inflated-quota records, some with no readable fallback.
 * No-fallback slots stay raw/header exact even in a rewritten MCA. */
public final class RescueTimedMixedOmittedTerrainRecoveryTest {
    private static final String REGION="dimensions/minecraft/overworld/region",LOG="journal-1.bin";
    private static final ChunkPos A=new ChunkPos(10,10),B=new ChunkPos(11,10),C=new ChunkPos(12,10),D=new ChunkPos(13,10),
            E=new ChunkPos(42,10),F=new ChunkPos(43,10),G=new ChunkPos(44,10),J=new ChunkPos(45,10),H=new ChunkPos(74,10),NEIGHBOR=new ChunkPos(1,0);
    private static final List<ChunkPos> SLOTS=List.of(A,B,C,D,E,F,G,J,H),READONLY=List.of(A,B,E,H),READABLE=List.of(C,D,F,G,J),
            LARGE=List.of(A,B,C,E,F,G,J,H);
    private static final List<String> OLDER=List.of(key(F),key(J));
    private static final Set<String> SUPPRESSED=Set.of(key(B),key(E),key(J));
    private static final FileTime MARK=FileTime.fromMillis(99_000),STAMP=FileTime.fromMillis(91_000);
    private static final String PIN="calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n";
    private static final List<String> CONTROLS=List.of("omitted-missing","omitted-external","omitted-orphan","omitted-current-version","mixed-file","all-mark","pin",
            "omitted-current","omitted-same-class-header","omitted-cross-header","omitted-kept","fallback-kept","lost-shared-kept","witness","forged-newer","dim-pin-resume",
            "same-region-raw-hook","same-region-header-hook","other-region-raw-hook","published-region-raw-hook","readonly-final-hook");
    private record Slot(byte[] before,byte[] beforeRaw,int timestamp,byte[] after,byte[] afterRaw){}
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] prefix,byte[] level,Map<ChunkPos,Slot> slots,
                           Map<Integer,byte[]> originalRegions,Object readOnlyFileKey,byte[] neighbor){}
    private static String key(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path root=Files.createTempDirectory("stock-timed-mixed-omitted");
        try{
            var source=fixture(root.resolve("source"));direct(copy(source,root.resolve("direct")));
            for(String cut:List.of("first-region","before-readonly-copy","moved","resurfaced","lost-readonly-copy"))resumed(copy(source,root.resolve(cut)),cut);
            for(String kind:CONTROLS)refused(copy(source,root.resolve(kind)),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedMixedOmittedTerrainRecoveryTest: five real readable terrain frames + eight genuine oversized records, four no-fallback read-only slots (shared/separate MCA), five killed processes, "+CONTROLS.size()+" controls");
    }
    private static byte[] chunk(CompoundTag base,ChunkPos at,long last,int marker)throws IOException{
        var fields=new LinkedHashMap<>(base.children());fields.put("xPos",new IntTag(at.x()));fields.put("zPos",new IntTag(at.z()));
        fields.put("LastUpdate",new LongTag(last));fields.put("fixture",new IntTag(marker));return NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
    }
    private static byte[] frame(byte[] deflate){
        return ByteBuffer.allocate(deflate.length+5).putInt(deflate.length+1).put((byte)AnvilCompression.DEFLATE.id()).put(deflate).array();
    }
    private static byte[] large(byte[] body)throws IOException{
        var bytes=new ByteArrayOutputStream();var deflater=new Deflater(Deflater.BEST_SPEED);
        try(var out=new DataOutputStream(new DeflaterOutputStream(bytes,deflater))){
            check(body[body.length-1]==0,"physical base NBT invalid");out.write(body,0,body.length-1);
            out.writeByte(7);out.writeUTF("fixturePad");out.writeInt(33_600_000);
            var block=new byte[8192];for(int left=33_600_000;left>0;left-=Math.min(left,block.length))out.write(block,0,Math.min(left,block.length));
            out.writeByte(0);
        }finally{deflater.end();}
        byte[] raw=frame(bytes.toByteArray());check(raw.length<=255L*AnvilRegionFile.SECTOR_BYTES,"oversized source external");return raw;
    }
    private static Fixture fixture(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        Path folder=world.resolve(REGION);CompoundTag base;byte[] neighbor;
        try(var region=AnvilRegionFile.openReadOnly(folder,0,0)){
            base=(CompoundTag)NbtCodec.readNamed(region.read(new ChunkPos(0,0)).orElseThrow(),NbtCodec.DEFAULT_LIMITS).tag();
            neighbor=region.readJournalRecord(NEIGHBOR).orElseThrow();
        }
        var slots=new LinkedHashMap<ChunkPos,Slot>();
        Map<ChunkPos,Integer> times=Map.of(A,99,B,100,C,99,D,99,E,101,F,99,G,Integer.MIN_VALUE,J,100,H,Integer.MIN_VALUE);
        for(int x=0;x<3;x++)try(var region=AnvilRegionFile.open(folder,x,0,true)){
            for(var at:SLOTS)if(at.regionX()==x){
                long last=at.equals(A)||at.equals(H)?500:at.equals(F)?60:at.equals(G)?20:5;
                byte[] before=chunk(base,at,last,1),fallback=READABLE.contains(at)?chunk(base,at,20,2):null;
                region.write(at,before,AnvilCompression.DEFLATE,times.get(at));
                slots.put(at,new Slot(region.readJournalRecord(at).orElseThrow(),before,times.get(at),null,fallback));
            }
        }
        // The exact ordinary source journal and readable physical
        // replacements, through the production StockWorldRescue terrain
        // writer + actual Anvil preflight, under the exclusive lease.
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock();
            var rescue=StockWorldRescue.open(world,logs,"world",16L<<20,held)){
            for(var at:READABLE)try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
                var old=slots.get(at);byte[] body=old.afterRaw,compressed=AnvilCompression.DEFLATE.compress(body);
                region.checkReplacePreflight(at);region.checkEncodedReplacePreflight(at,compressed.length,AnvilCompression.DEFLATE);
                var doc=ChunkNbtDocument.read(body);rescue.tick(20);rescue.terrain(REGION,at,doc.tag(),body);
                region.write(at,body,AnvilCompression.DEFLATE,20);
                var after=region.readJournalRecord(at).orElseThrow();check(Arrays.equals(after,frame(compressed)),"actual physical readable receipt differs");
                slots.put(at,new Slot(old.before,old.beforeRaw,old.timestamp,after,body));
            }
        }
        Path log=logs.resolve(LOG);byte[] prefix=Files.readAllBytes(log);var parsed=RescueJournalFrames.read(prefix);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==READABLE.size(),"actual source readable prefix differs");
        for(int i=0;i<READABLE.size();i++){
            var at=READABLE.get(i);var rows=parsed.batches().get(i).records();
            check(rows.size()==1&&rows.getFirst().key().equals(key(at))&&Arrays.equals(rows.getFirst().payload(),slots.get(at).after),"actual readable raw source mismatch");
        }
        // Append the native-format quota fixture without expanding the
        // live producer. Four omitted-only and four fallback-bearing
        // oversized records share this one complete source saver.
        var largeRows=new ArrayList<RescueJournalFrames.Record>();
        for(var at:LARGE)largeRows.add(new RescueJournalFrames.Record(1,30,key(at),large(chunk(base,at,30,3))));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock();
            var out=FileChannel.open(log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var frame=ByteBuffer.wrap(RescueJournalWriter.frame(parsed.batches().getLast().sequence()+1,30,largeRows));
            while(frame.hasRemaining())check(out.write(frame)>0,"native fixture append made no progress");out.force(true);
        }
        byte[] journal=Files.readAllBytes(log);
        check(Arrays.equals(prefix,Arrays.copyOf(journal,prefix.length))&&RescueJournalFrames.read(journal).batches().size()==6,"actual source prefix altered");
        var regions=new LinkedHashMap<Integer,byte[]>();
        for(int x=0;x<3;x++){
            if(x<2)try(var region=AnvilRegionFile.open(folder,x,0,true)){
                for(var at:READABLE)if(at.regionX()==x){
                    var old=slots.get(at);region.write(at,old.beforeRaw,AnvilCompression.DEFLATE,old.timestamp);
                    check(Arrays.equals(old.before,region.readJournalRecord(at).orElseThrow()),"original physical before-image differs");
                }
            }
            var path=folder.resolve("r."+x+".0.mca");Files.setLastModifiedTime(path,STAMP);regions.put(x,Files.readAllBytes(path));
        }
        Path mark=world.resolve("rescue-past-"+parsed.header().id()+"-100");Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));Object readOnlyKey=Files.readAttributes(folder.resolve("r.2.0.mca"),BasicFileAttributes.class).fileKey();
        return new Fixture(world,logs,log,mark,journal,prefix,level,slots,regions,readOnlyKey,neighbor);
    }
    private static Fixture copy(Fixture f,Path parent)throws IOException{
        Path world=parent.resolve("world"),logs=parent.resolve("rescue");copyTree(f.world,world);copyTree(f.logs,logs);
        Object fileKey=Files.readAttributes(world.resolve(REGION).resolve("r.2.0.mca"),BasicFileAttributes.class).fileKey();
        return new Fixture(world,logs,logs.resolve(LOG),world.resolve(f.mark.getFileName()),f.journal,f.prefix,f.level,f.slots,f.originalRegions,fileKey,f.neighbor);
    }
    private static void copyTree(Path from,Path to)throws IOException{
        try(var walk=Files.walk(from)){for(var p:walk.sorted().toList()){
            var at=to.resolve(from.relativize(p));if(Files.isDirectory(p))Files.createDirectories(at);else Files.copy(p,at,StandardCopyOption.COPY_ATTRIBUTES);
        }}
    }
    private static String observed(Slot row){
        return SavedWorldWritePlan.digest(ByteBuffer.allocate(4+row.before.length).putInt(row.timestamp).put(row.before).array());
    }
    private static String digest(ChunkPos at,Slot row){return READONLY.contains(at)?observed(row):SavedWorldWritePlan.digest(row.before);}
    private static List<StockRescueReplay.LargeTerrain> notices(){
        return LARGE.stream().filter(at->!SUPPRESSED.contains(key(at))).map(at->new StockRescueReplay.LargeTerrain(key(at),at.equals(C)||at.equals(G)))
                .sorted(Comparator.comparing(StockRescueReplay.LargeTerrain::key)).toList();
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==0&&p.records()==3&&p.newRegions()==0&&p.older().equals(OLDER)&&p.oversized().equals(notices())
                &&p.timedOversizedNewer().equals(SUPPRESSED),"native mixed disposition differs: "+p);
        var expected=new LinkedHashMap<String,String>();
        for(var at:SLOTS)expected.put(key(at),digest(at,f.slots.get(at)));
        check(p.timedFiles().equals(expected),"nine split raw/header witnesses differ");
        return p;
    }
    private static void verify(Fixture f,Path world)throws IOException{
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat"))),"mixed omitted changed level");
        for(int x=0;x<3;x++)try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),x,0)){
            for(var at:SLOTS)if(at.regionX()==x){
                var row=f.slots.get(at);boolean keep=READONLY.contains(at)||OLDER.contains(key(at));
                check(Arrays.equals(keep?row.before:row.after,region.readJournalRecord(at).orElseThrow())&&!region.isExternal(at),"mixed raw slot differs "+at);
                if(keep)check(region.timestamp(at)==row.timestamp,"read-only/retained raw header changed "+at);
            }
            if(x==0)check(Arrays.equals(f.neighbor,region.readJournalRecord(NEIGHBOR).orElseThrow()),"ordinary neighbor changed");
        }
        Path readOnly=world.resolve(REGION).resolve("r.2.0.mca");check(Arrays.equals(f.originalRegions.get(2),Files.readAllBytes(readOnly)),"read-only-only MCA rewritten");
        if(world.equals(f.world)){
            var attrs=Files.readAttributes(readOnly,BasicFileAttributes.class);
            check(attrs.lastModifiedTime().equals(STAMP)&&Objects.equals(attrs.fileKey(),f.readOnlyFileKey),"read-only-only MCA reissued/replaced");
        }
    }
    private static byte[] slot(Fixture f,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(f.world.resolve(REGION),at.regionX(),at.regionZ())){return file.readJournalRecord(at).orElseThrow();}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archived;try(var list=Files.list(f.logs)){var found=list.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(found.size()==1,"archive absent");archived=found.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archived.resolve(LOG))),"complete original mixed oversized journal lost");
        for(var row:f.originalRegions.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(archived.resolve("replaced").resolve(REGION).resolve("r."+row.getKey()+".0.mca"))),"exact observed/replaced MCA before-image differs");
        var proof=Files.readString(archived.resolve("timed-past.bin"));
        check(proof.contains("terrain-sha256=")&&proof.contains("readonly-terrain-sha256=")&&proof.contains("oversized-newer-sha256="),"split witness sections absent");
        for(var row:f.slots.entrySet()){
            var at=row.getKey();String kind=READONLY.contains(at)?"readonly":"terrain";
            check(proof.contains(kind+"="+digest(at,row.getValue())+" "+key(at)+"\n")&&proof.contains("newer="+key(at)+"\n")==SUPPRESSED.contains(key(at)),"split source witness row differs");
        }
        return archived;
    }
    private static void start(Fixture f)throws IOException{
        var output=new ByteArrayOutputStream();var old=System.err;
        try(var capture=new PrintStream(output,true)){
            System.setErr(capture);try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}
        }finally{System.setErr(old);}
        String text=output.toString(java.nio.charset.StandardCharsets.UTF_8);
        for(var at:LARGE)check(text.contains("Rescue terrain exceeds inflated size limit: "+key(at))==!SUPPRESSED.contains(key(at)),"mixed native omission notice differs");
        for(var notice:notices())check(text.contains(notice.notice())&&text.indexOf(notice.notice())==text.lastIndexOf(notice.notice()),"missing/repeated mixed notice");
        verify(f,f.world);
    }
    private static void direct(Fixture f)throws Exception{
        preview(f);Path copy=f.world.resolveSibling("private");var applied=OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",150);
        check(applied.files()==0&&applied.records()==3,"private mixed count differs");verify(f,copy);
        for(var row:f.originalRegions.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(REGION).resolve("r."+row.getKey()+".0.mca"))),"private source mutated");
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log)),"private original source journal changed");start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));check(attempt!=null,"mixed marked attempt absent");return attempt;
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
            var result=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{keep(f.world,attempt,target);if(hook!=null)hook.keep(target);},select(p));
            check(result.older().equals(OLDER)&&result.oversized().equals(notices()),"first mixed report differs");
        }
    }
    private static void child(Path world,Path logs,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,logs,"world");byte[] journal=Files.readAllBytes(logs.resolve(LOG));
        try(var c=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            Path active=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));
            var result=StockRescueReplay.applyOwnedTimedReport(world,held,"world",Map.of(LOG,journal),150,target->{
                if(cut.equals("first-region")&&target.equals(world.resolve(REGION).resolve("r.1.0.mca")))Runtime.getRuntime().halt(87);
                if(cut.equals("before-readonly-copy")&&target.equals(world.resolve(REGION).resolve("r.2.0.mca")))Runtime.getRuntime().halt(87);
                keep(world,active,target);
            },select(p));
            check(result.applied().records()==3&&result.applied().files()==0,"actual mixed first publication differs");
            split(logs,active);Runtime.getRuntime().halt(87);
        }
    }
    private static void split(Path logs,Path active)throws IOException{
        Files.move(logs.resolve(LOG),active.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(active);RescueFilesystem.syncDirectory(logs);
    }
    private static Path active(Fixture f)throws IOException{
        try(var list=Files.list(f.logs)){return list.filter(p->p.getFileName().toString().startsWith("recovering-")).findFirst().orElseThrow();}
    }
    private static void rewrite(Path world,ChunkPos at,byte[] raw,int time)throws IOException{
        try(var file=AnvilRegionFile.open(world.resolve(REGION),at.regionX(),at.regionZ(),true)){
            file.write(at,AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(raw,5,raw.length)),AnvilCompression.DEFLATE,time);
            check(Arrays.equals(raw,file.readJournalRecord(at).orElseThrow()),"test source raw mismatch");
        }
    }
    private static void resumed(Fixture f,String cut)throws Exception{
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var proc=new ProcessBuilder(executable,"-Xmx400m","-XX:ActiveProcessorCount=2","-ea","-cp",System.getProperty("java.class.path"),
                RescueTimedMixedOmittedTerrainRecoveryTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(proc.waitFor(60,java.util.concurrent.TimeUnit.SECONDS)&&proc.exitValue()==87,"actual mixed child cut absent "+cut);
        Path active=active(f);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin")),proof=Files.readAllBytes(active.resolve("timed-past.bin"));
        check(Arrays.equals(f.slots.get(C).after,slot(f,C))&&Arrays.equals(f.slots.get(A).before,slot(f,A)),"first MCA omitted/changed raw mismatch");
        if(cut.equals("first-region"))check(Arrays.equals(f.originalRegions.get(1),Files.readAllBytes(f.world.resolve(REGION).resolve("r.1.0.mca"))),"second MCA published too early");
        else verify(f,f.world);
        if(cut.equals("resurfaced"))rewrite(f.world,C,f.slots.get(C).before,200);
        if(cut.equals("lost-readonly-copy"))Files.delete(active.resolve("replaced").resolve(REGION).resolve("r.2.0.mca"));
        start(f);var archived=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resume rewrote initial mixed witnesses");
    }
    private static byte[] unknown(Fixture f,ChunkPos at)throws IOException{
        var row=f.slots.get(at);var root=(CompoundTag)NbtCodec.readNamed(row.beforeRaw,NbtCodec.DEFAULT_LIMITS).tag();
        return frame(AnvilCompression.DEFLATE.compress(chunk(root,at,111,9)));
    }
    private static void pin(Fixture f)throws IOException{
        Files.writeString(Files.createDirectories(f.world.resolve("dimensions/minecraft/overworld/storage")).resolve("pin.txt"),PIN);
    }
    private static void mixedFile(Fixture f)throws IOException{
        byte[] data=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(Map.of("contents",new CompoundTag(Map.of()))))))));
        String key="data/minecraft/command_storage.dat";Files.write(f.world.resolve(key),data);
        Files.setLastModifiedTime(f.world.resolve(key),MARK);
        var parsed=RescueJournalFrames.read(f.journal);
        try(var out=FileChannel.open(f.log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var frame=ByteBuffer.wrap(RescueJournalWriter.frame(parsed.batches().getLast().sequence()+1,40,List.of(new RescueJournalFrames.Record(1,40,key,data))));
            while(frame.hasRemaining())check(out.write(frame)>0,"mixed-file control made no progress");out.force(true);
        }
    }
    private static void refused(Fixture f,String kind)throws Exception{
        var folder=f.world.resolve(REGION);Path attempt=null;
        switch(kind){
            case "omitted-missing" -> {try(var region=AnvilRegionFile.open(folder,2,0,true)){region.clear(H,99);}}
            case "omitted-external","omitted-current-version" -> {
                var doc=NbtCodec.readNamed(f.slots.get(H).beforeRaw,NbtCodec.DEFAULT_LIMITS);
                var fields=new LinkedHashMap<>(((CompoundTag)doc.tag()).children());AnvilCompression codec=AnvilCompression.DEFLATE;
                if(kind.equals("omitted-external")){fields.put("pad",new ByteArrayTag(new byte[1_100_000]));codec=AnvilCompression.STORED;}
                else fields.put("DataVersion",new IntTag(1));
                try(var region=AnvilRegionFile.open(folder,2,0,true)){
                    region.write(H,NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(fields))),codec,99);
                }
            }
            case "omitted-orphan" -> Files.write(folder.resolve(H.externalFilename()),new byte[]{1});
            case "mixed-file" -> mixedFile(f);
            case "all-mark" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-100","-all")));
            case "pin" -> pin(f);
            case "omitted-current","omitted-same-class-header","omitted-cross-header","omitted-kept","fallback-kept","lost-shared-kept","witness","forged-newer","dim-pin-resume" -> {
                var p=preview(f);attempt=begin(f);
                switch(kind){
                    case "omitted-current" -> rewrite(f.world,A,unknown(f,A),99);
                    case "omitted-same-class-header" -> rewrite(f.world,H,f.slots.get(H).before,-1);
                    case "omitted-cross-header" -> rewrite(f.world,A,f.slots.get(A).before,100);
                    case "omitted-kept","fallback-kept","lost-shared-kept" -> {
                        apply(f,attempt,p,null);var replaced=attempt.resolve("replaced");
                        if(kind.equals("lost-shared-kept"))Files.move(replaced.resolve(REGION).resolve("r.0.0.mca"),f.world.resolveSibling("kept.mca"));
                        else if(kind.equals("omitted-kept"))rewrite(replaced,A,f.slots.get(A).before,98);
                        else rewrite(replaced,C,unknown(f,C),99);
                    }
                    case "witness" -> {var path=attempt.resolve("timed-past.bin");Files.writeString(path,Files.readString(path).replace(observed(f.slots.get(A)),SavedWorldWritePlan.digest(f.slots.get(A).before)));}
                    case "forged-newer" -> {
                        var path=attempt.resolve("timed-past.bin");String old=Files.readString(path);int start=old.indexOf("oversized-newer-sha256=");
                        var newer=new TreeSet<>(SUPPRESSED);newer.add(key(A));var rows=new StringBuilder();for(var key:newer)rows.append("newer=").append(key).append('\n');
                        Files.writeString(path,old.substring(0,start)+"oversized-newer-sha256="+SavedWorldWritePlan.digest(rows.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))+"\n"+rows);
                    }
                    case "dim-pin-resume" -> pin(f);
                }
                split(f.logs,attempt);
            }
            case "same-region-raw-hook","same-region-header-hook","other-region-raw-hook","published-region-raw-hook","readonly-final-hook" -> {
                var p=preview(f);attempt=begin(f);var active=attempt;int[] visits={0};
                reject(()->apply(f,active,p,target->{
                    if(target.equals(folder.resolve("r.0.0.mca"))&&++visits[0]==1)switch(kind){
                        case "same-region-raw-hook" -> rewrite(f.world,A,unknown(f,A),99);
                        case "same-region-header-hook" -> rewrite(f.world,A,f.slots.get(A).before,98);
                        case "other-region-raw-hook" -> rewrite(f.world,H,unknown(f,H),f.slots.get(H).timestamp);
                    }
                    if(target.equals(folder.resolve("r.1.0.mca"))&&kind.equals("published-region-raw-hook"))rewrite(f.world,A,unknown(f,A),99);
                    if(target.equals(folder.resolve("r.2.0.mca"))&&kind.equals("readonly-final-hook"))rewrite(f.world,H,f.slots.get(H).before,-1);
                }));
                if(kind.startsWith("same-region")||kind.equals("other-region-raw-hook"))check(Arrays.equals(f.slots.get(C).before,slot(f,C)),"first readable replacement despite omitted drift");
                if(kind.equals("published-region-raw-hook"))check(Arrays.equals(f.slots.get(G).before,slot(f,G)),"second readable replacement despite earlier omitted drift");
                split(f.logs,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var files=new LinkedHashMap<Path,byte[]>();try(var walk=Files.walk(folder)){for(var path:walk.filter(Files::isRegularFile).toList())files.put(path,Files.readAllBytes(path));}
        Path journal=attempt==null?f.log:attempt.resolve(LOG);byte[] source=Files.readAllBytes(journal);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,f.world.resolveSibling("private"),"world",150));
            check(Files.notExists(f.world.resolveSibling("private")),"refusal created private copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(var row:files.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(row.getKey())),"refusal changed physical terrain body");
        check(Arrays.equals(source,Files.readAllBytes(journal))&&Arrays.equals(f.level,Files.readAllBytes(f.world.resolve("level.dat"))),"refusal lost journal/level");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported mixed omitted terrain cut admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
