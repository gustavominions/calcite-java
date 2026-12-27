package calcite.world;

import calcite.game.DroppedItem;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import java.util.zip.*;

/** Native unmarked newest oversized entity no-prior branch: exact
 * observation, independent of readable same-saver entity fallbacks. */
public final class RescueOmittedStockEntityRecoveryTest {
    private static final String ENTITIES="dimensions/minecraft/overworld/entities",LOG="journal-1.bin";
    private static final ChunkPos A=new ChunkPos(10,0),B=new ChunkPos(42,0),C=new ChunkPos(43,0),D=new ChunkPos(44,0),OTHER=new ChunkPos(11,0),NEIGHBOR=new ChunkPos(45,0);
    private static final List<ChunkPos> OMITTED=List.of(A,D),READABLE=List.of(B,C),SLOTS=List.of(A,B,C,D);
    private static final List<String> CONTROLS=List.of("missing-current","external-current","orphan-current","wrong-current","duplicate-uuid","unknown-current","raw-resume","header-resume",
            "changed-kept","lost-shared-kept","changed-witness","missing-witness","foreign-archive-sidecar","same-mca-hook","standalone-hook","final-hook","missing-level","pin","mixed-saved","superseded","marked");
    private record Row(byte[] original,byte[] intended,int header,CompoundTag data,boolean observed){}
    private record Fixture(Path world,Path logs,Path folder,Path log,byte[] journal,byte[] prefix,Map<ChunkPos,Row> rows,Map<Integer,byte[]> regions,
                           FileTime observedTime,Object observedKey,FileTime secondTime,Object secondKey,byte[] level,byte[] terrain,byte[] neighbor,byte[] other){}
    private static String key(ChunkPos at){return ENTITIES+"/c."+at.x()+"."+at.z()+".chunk";}
    private static int identity(ChunkPos at){return at.x()+1;}
    private static CompoundTag item(ChunkPos at,int count,int age,int identity,boolean extra){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:item"));f.put("UUID",new IntArrayTag(new int[]{0,1814,0,identity}));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(at.x()*16+8.5),new DoubleTag(64),new DoubleTag(at.z()*16+8.5))));
        f.put("NoGravity",new ByteTag((byte)1));
        new DroppedItem(new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(count))),5,age,0,null,null).saveFields(f);
        if(extra)f.put("Owner",new IntArrayTag(new int[]{0,1,2,3}));return new CompoundTag(f);
    }
    private static byte[] record(ChunkPos at,CompoundTag item)throws IOException{
        var bytes=NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(at,List.of(item))));
        return frame(AnvilCompression.DEFLATE.compress(bytes));
    }
    private static byte[] frame(byte[] body){return ByteBuffer.allocate(body.length+5).putInt(body.length+1).put((byte)2).put(body).array();}
    private static byte[] body(byte[] raw)throws IOException{return AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(raw,5,raw.length));}
    private static byte[] large(ChunkPos at)throws IOException{
        byte[] nbt=body(record(at,item(at,1,20,identity(at),false)));var bytes=new ByteArrayOutputStream();var deflater=new Deflater(Deflater.BEST_SPEED);
        try(var out=new DataOutputStream(new DeflaterOutputStream(bytes,deflater))){
            out.write(nbt,0,nbt.length-1);out.writeByte(7);out.writeUTF("pad");out.writeInt(33_600_000);
            var block=new byte[8192];for(int left=33_600_000;left>0;left-=Math.min(left,block.length))out.write(block,0,Math.min(left,block.length));out.writeByte(0);
        }finally{deflater.end();}
        byte[] raw=frame(bytes.toByteArray());check(raw.length<=255L*AnvilRegionFile.SECTOR_BYTES,"oversized fixture external");return raw;
    }
    private static byte[] raw(Path dir,ChunkPos at)throws IOException{
        try(var r=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return r.readJournalRecord(at).orElseThrow();}
    }
    private static int header(Path dir,ChunkPos at)throws IOException{try(var r=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return r.timestamp(at);}}
    private static void rewrite(Path dir,ChunkPos at,byte[] record,int timestamp)throws IOException{
        try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){
            file.write(at,body(record),AnvilCompression.DEFLATE,timestamp);check(Arrays.equals(record,file.readJournalRecord(at).orElseThrow()),"fixture rewrite raw differs");
        }
    }
    private static Fixture fixture(Path root,boolean only)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue")),folder=world.resolve(ENTITIES);
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        var initial=new ItemEntityAnvil(folder);
        for(var at:List.of(A,B,C,D,OTHER,NEIGHBOR))initial.initializeIfAbsent(at,List.of(item(at,8,90,identity(at),false)),at.equals(A)?Integer.MIN_VALUE:200,()->{});
        byte[] level=Files.readAllBytes(world.resolve("level.dat")),terrain=Files.readAllBytes(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"));
        var rows=new LinkedHashMap<ChunkPos,Row>();for(var at:SLOTS){
            var raw=raw(folder,at);rows.put(at,new Row(raw,raw,header(folder,at),initial.read(at).entities().getFirst(),only||OMITTED.contains(at)));
        }
        Path log=logs.resolve(LOG);byte[] prefix;
        if(!only){
            try(var ch=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=ch.lock();
                var rescue=StockWorldRescue.open(world,logs,"world",16L<<20,held)){
                var store=new ItemEntityAnvil(folder,records->rescue.entities(ENTITIES,records));
                var before=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();var after=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
                for(var at:READABLE){before.put(at,store.read(at));after.put(at,List.of(item(at,3,10,identity(at),false)));}
                rescue.tick(20);var saved=store.write(before,after,20,()->{});
                for(var at:READABLE){
                    var prior=rows.get(at);
                    rows.put(at,new Row(prior.original,raw(folder,at),prior.header,saved.get(at).entities().getFirst(),false));
                }
            }
            prefix=Files.readAllBytes(log);var parsed=RescueJournalFrames.read(prefix);
            check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==1&&parsed.batches().getFirst().records().size()==2,"actual readable entity journal absent");
            for(var r:parsed.batches().getFirst().records()){
                var at=READABLE.stream().filter(p->key(p).equals(r.key())).findFirst().orElseThrow();
                check(Arrays.equals(rows.get(at).intended,r.payload()),"actual readable entity source differs");
            }
            for(var at:READABLE)rewrite(folder,at,rows.get(at).original,rows.get(at).header);
        }else{
            try(var out=RescueJournalFile.create(log,new RescueJournalFrames.Header("world",calcite.wire.MinecraftProtocol.DATA_VERSION,
                    "1814",SavedWorldWritePlan.digest(level),0))){}
            prefix=Files.readAllBytes(log);
        }
        // Valid native oversized fixtures: observed-only A,D with no
        // prior, B newest with actual readable previous, C ordinary.
        var large=new ArrayList<RescueJournalFrames.Record>();
        for(var at:only?SLOTS:List.of(A,B,D))large.add(new RescueJournalFrames.Record(1,30,key(at),large(at)));
        var frames=RescueJournalFrames.read(prefix);long seq=frames.batches().isEmpty()?1:frames.batches().getLast().sequence()+1;
        try(var ch=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=ch.lock();
            var output=FileChannel.open(log,StandardOpenOption.WRITE,StandardOpenOption.APPEND)){
            var bytes=ByteBuffer.wrap(RescueJournalWriter.frame(seq,30,large));
            while(bytes.hasRemaining())check(output.write(bytes)>0,"native oversized source append stalled");output.force(true);
        }
        byte[] journal=Files.readAllBytes(log);check(Arrays.equals(prefix,Arrays.copyOf(journal,prefix.length)),"exact source prefix changed");
        var regions=Map.of(0,Files.readAllBytes(folder.resolve("r.0.0.mca")),1,Files.readAllBytes(folder.resolve("r.1.0.mca")));
        Path observed=folder.resolve("r.0.0.mca");Files.setLastModifiedTime(observed,FileTime.fromMillis(123_456));
        var attrs=Files.readAttributes(observed,BasicFileAttributes.class);
        Path second=folder.resolve("r.1.0.mca");Files.setLastModifiedTime(second,FileTime.fromMillis(234_567));
        var otherAttrs=Files.readAttributes(second,BasicFileAttributes.class);
        return new Fixture(world,logs,folder,log,journal,prefix,rows,regions,attrs.lastModifiedTime(),attrs.fileKey(),otherAttrs.lastModifiedTime(),otherAttrs.fileKey(),level,terrain,raw(folder,NEIGHBOR),raw(folder,OTHER));
    }
    private static Fixture copy(Fixture f,Path root)throws IOException{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue")),folder=world.resolve(ENTITIES);
        try(var walk=Files.walk(f.world)){for(var p:walk.sorted().toList()){
            Path dest=world.resolve(f.world.relativize(p));if(Files.isDirectory(p))Files.createDirectories(dest);else Files.copy(p,dest,StandardCopyOption.COPY_ATTRIBUTES);
        }}
        Files.write(logs.resolve(LOG),f.journal);var attrs=Files.readAttributes(folder.resolve("r.0.0.mca"),BasicFileAttributes.class);
        var otherAttrs=Files.readAttributes(folder.resolve("r.1.0.mca"),BasicFileAttributes.class);
        return new Fixture(world,logs,folder,logs.resolve(LOG),f.journal,f.prefix,f.rows,f.regions,attrs.lastModifiedTime(),attrs.fileKey(),otherAttrs.lastModifiedTime(),otherAttrs.fileKey(),f.level,f.terrain,f.neighbor,f.other);
    }
    private static Map<String,String> witness(Fixture f){
        var out=new LinkedHashMap<String,String>();for(var row:f.rows.entrySet()){
            var v=row.getValue();out.put(key(row.getKey()),v.observed?RescueJournalPlan.omittedEntityDigest(v.header,v.original):SavedWorldWritePlan.digest(v.original));
        }return out;
    }
    private static List<StockRescueReplay.LargeTerrain> notices(Fixture f){
        return f.rows.values().stream().allMatch(Row::observed)?SLOTS.stream().map(at->new StockRescueReplay.LargeTerrain(key(at),false)).toList():
                List.of(new StockRescueReplay.LargeTerrain(key(A),false),new StockRescueReplay.LargeTerrain(key(B),true),new StockRescueReplay.LargeTerrain(key(D),false));
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        int expected=(int)f.rows.values().stream().filter(v->!v.observed).count();
        check(p.files()==0&&p.records()==expected&&p.older().isEmpty()&&p.timedWitness()==null&&p.oversized().equals(notices(f))
                &&p.oversizedEntityOriginals().equals(witness(f)),"native omitted entity source preview differs: "+p);
        return p;
    }
    private static void verify(Fixture f,Path world,boolean inPlace)throws IOException{
        Path folder=world.resolve(ENTITIES);var actual=new ItemEntityAnvil(folder);
        for(var row:f.rows.entrySet()){
            var at=row.getKey();var v=row.getValue();
            check(Arrays.equals(v.intended,raw(folder,at))&&actual.read(at).entities().equals(List.of(v.data)),"actual cold entity body differs");
            if(v.observed)check(header(folder,at)==v.header,"read-only omitted entity signed header changed");
        }
        check(Arrays.equals(f.regions.get(0),Files.readAllBytes(folder.resolve("r.0.0.mca"))),"standalone observed MCA rewritten");
        if(inPlace){var attrs=Files.readAttributes(folder.resolve("r.0.0.mca"),BasicFileAttributes.class);
            check(attrs.lastModifiedTime().equals(f.observedTime)&&Objects.equals(attrs.fileKey(),f.observedKey),"standalone observed MCA time/identity changed");}
        if(f.rows.values().stream().allMatch(Row::observed)){
            Path second=folder.resolve("r.1.0.mca");
            check(Arrays.equals(f.regions.get(1),Files.readAllBytes(second)),"second wholly observed MCA rewritten");
            if(inPlace){var attrs=Files.readAttributes(second,BasicFileAttributes.class);
                check(f.secondTime.equals(attrs.lastModifiedTime())&&Objects.equals(f.secondKey,attrs.fileKey()),"second wholly observed MCA time/identity changed");}
        }
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat")))&&Arrays.equals(f.terrain,Files.readAllBytes(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca")))
                &&Arrays.equals(f.neighbor,raw(folder,NEIGHBOR))&&Arrays.equals(f.other,raw(folder,OTHER)),"unrelated terrain/level/entity changed");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}
        verify(f,f.world,true);
    }
    private static Path archive(Fixture f)throws IOException{
        Path path;try(var names=Files.list(f.logs)){path=names.filter(p->p.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();}
        var proof=Files.readString(path.resolve("oversized-entities.bin"));
        check(proof.contains("readonly-entity-slots-sha256=")&&proof.contains("attempt-sha256="+SavedWorldWritePlan.digest(Files.readAllBytes(path.resolve("attempt.bin"))))
                &&Arrays.equals(f.journal,Files.readAllBytes(path.resolve(LOG))),"original oversized entity journal/observed proof lost");
        for(var row:f.rows.entrySet()){
            var at=row.getKey();var v=row.getValue();
            check(proof.contains((v.observed?"readonly-entity":"entity")+"="+witness(f).get(key(at))+" "+key(at)+"\n"),"split observed/edited proof differs");
        }
        for(var row:f.regions.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(path.resolve("replaced").resolve(ENTITIES).resolve("r."+row.getKey()+".0.mca"))),"raw kept MCA differs");
        return path;
    }
    private static void direct(Fixture f)throws Exception{
        var p=preview(f);var dest=f.world.resolveSibling("private");
        check(OfflineWorldRecovery.recover(f.world,f.logs,dest,"world",150).records()==p.records(),"actual private replacement count differs");verify(f,dest,false);
        for(var at:SLOTS)check(Arrays.equals(f.rows.get(at).original,raw(f.folder,at)),"private copy changed source");
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log)),"private source journal changed");
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var ch=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=ch.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));check(attempt!=null,"source attempt absent");return attempt;
        }
    }
    private static void keep(Path world,Path attempt,Path target)throws IOException{
        try{var m=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);m.setAccessible(true);m.invoke(null,world,attempt.resolve("replaced"),target);}
        catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void apply(Fixture f,Path attempt,StockRescueReplay.BeforeWrite hook)throws IOException{
        try(var ch=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=ch.lock()){
            var r=StockRescueReplay.applyOwnedOversizedEntityReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                keep(f.world,attempt,target);if(hook!=null)hook.keep(target);
            },witness(f));check(r.oversized().equals(notices(f)),"native omitted entity report differs");
        }
    }
    private static void moveJournal(Path logs,Path attempt)throws IOException{Files.move(logs.resolve(LOG),attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(logs);}
    private static Path active(Fixture f)throws IOException{try(var names=Files.list(f.logs)){return names.filter(p->p.getFileName().toString().startsWith("recovering-")).findFirst().orElseThrow();}}
    private static void child(Path world,Path logs,String cut)throws Exception{
        var p=OfflineWorldRecovery.preview(world,logs,"world");byte[] journal=Files.readAllBytes(logs.resolve(LOG));
        try(var ch=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var held=ch.lock()){
            var attempt=NativeRecoveryAttempt.mark(world,logs,"world",held,Map.of(LOG,journal));if(cut.equals("marked"))Runtime.getRuntime().halt(90);
            StockRescueReplay.applyOwnedOversizedEntityReport(world,held,"world",Map.of(LOG,journal),150,target->{
                if(cut.equals("before-observation")&&target.equals(world.resolve(ENTITIES).resolve("r.0.0.mca")))Runtime.getRuntime().halt(90);
                keep(world,attempt,target);
            },p.oversizedEntityOriginals());
            if(cut.equals("moved")||cut.equals("resurfaced")||cut.equals("lost-observation"))moveJournal(logs,attempt);Runtime.getRuntime().halt(90);
        }
    }
    private static void resumed(Fixture f,String cut)throws Exception{
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var child=new ProcessBuilder(executable,"-ea","-Xmx400m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                RescueOmittedStockEntityRecoveryTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(child.waitFor(45,java.util.concurrent.TimeUnit.SECONDS)&&child.exitValue()==90,"actual omitted entity cut absent "+cut);
        var attempt=active(f);byte[] marker=Files.readAllBytes(attempt.resolve("attempt.bin")),proof=Files.readAllBytes(attempt.resolve("oversized-entities.bin"));
        if(!cut.equals("marked"))verify(f,f.world,true);
        if(cut.equals("resurfaced"))rewrite(f.folder,B,f.rows.get(B).original,999);
        if(cut.equals("lost-observation"))Files.delete(attempt.resolve("replaced").resolve(ENTITIES).resolve("r.0.0.mca"));
        start(f);var archived=archive(f);
        check(Arrays.equals(marker,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("oversized-entities.bin"))),"resumed observed proof rewritten");
    }
    private static void alter(Fixture f,String kind)throws IOException{
        var parsed=RescueJournalFrames.read(f.journal);Files.delete(f.log);
        try(var out=RescueJournalFile.create(f.log,parsed.header())){
            for(var b:parsed.batches())out.append(b.tick(),b.records());
            if(kind.equals("superseded"))out.append(40,List.of(new RescueJournalFrames.Record(1,40,key(A),f.rows.get(A).original)));
            else out.append(40,List.of(new RescueJournalFrames.Record(1,40,"level.dat",f.level)));
        }
    }
    private static void pin(Fixture f)throws IOException{Files.writeString(Files.createDirectories(f.folder.getParent().resolve("storage")).resolve("pin.txt"),
            "calcite storage pin\nformat=1\nprovider=fixture\nprovider-format=1\nworld=00000000000000000000000000000001\n");}
    private static void refused(Fixture f,String kind)throws Exception{
        Path attempt=null;
        switch(kind){
            case "missing-current" -> {try(var r=AnvilRegionFile.open(f.folder,0,0,true)){r.clear(A,200);}}
            case "external-current" -> {
                var doc=(CompoundTag)NbtCodec.readNamed(body(f.rows.get(A).original),NbtCodec.DEFAULT_LIMITS).tag();
                var fields=new LinkedHashMap<>(doc.children());fields.put("pad",new ByteArrayTag(new byte[1_100_000]));
                try(var region=AnvilRegionFile.open(f.folder,0,0,true)){
                    region.write(A,NbtCodec.writeNamed(new Named("",new CompoundTag(fields))),AnvilCompression.STORED,200);
                    check(region.isExternal(A),"external control not external");
                }
            }
            case "orphan-current" -> Files.write(f.folder.resolve(A.externalFilename()),new byte[]{1});
            case "wrong-current" -> rewrite(f.folder,A,record(A,item(A,8,90,identity(A),true)),200);
            case "duplicate-uuid" -> rewrite(f.folder,A,record(A,item(A,8,90,identity(B),false)),200);
            case "missing-level" -> Files.delete(f.world.resolve("level.dat"));
            case "pin" -> pin(f);
            case "mixed-saved","superseded" -> alter(f,kind);
            case "marked" -> Files.createFile(f.world.resolve("rescue-past-"+RescueJournalFrames.read(f.journal).header().id()+"-100"));
            case "unknown-current","raw-resume","header-resume","changed-kept","lost-shared-kept","changed-witness","missing-witness","foreign-archive-sidecar" -> {
                preview(f);attempt=begin(f);var kept=attempt.resolve("replaced").resolve(ENTITIES);var proof=attempt.resolve("oversized-entities.bin");
                switch(kind){
                    case "unknown-current" -> rewrite(f.folder,B,record(B,item(B,9,99,identity(B),false)),200);
                    case "raw-resume" -> rewrite(f.folder,A,record(A,item(A,9,99,identity(A),false)),f.rows.get(A).header);
                    case "header-resume" -> rewrite(f.folder,A,f.rows.get(A).original,123);
                    case "changed-kept","lost-shared-kept","foreign-archive-sidecar" -> {
                        apply(f,attempt,null);
                        if(kind.equals("changed-kept"))rewrite(kept,A,f.rows.get(A).original,123);
                        else if(kind.equals("lost-shared-kept"))Files.delete(kept.resolve("r.1.0.mca"));
                        else Files.write(kept.resolve(A.externalFilename()),new byte[]{1});
                    }
                    case "changed-witness" -> Files.writeString(proof,Files.readString(proof).replace(witness(f).get(key(A)),"0".repeat(64)));
                    case "missing-witness" -> Files.delete(proof);
                }
                moveJournal(f.logs,attempt);
            }
            case "same-mca-hook","standalone-hook","final-hook" -> {
                preview(f);attempt=begin(f);var active=attempt;
                reject(()->apply(f,active,target->{
                    if(target.equals(f.folder.resolve("r.1.0.mca"))){
                        if(kind.equals("same-mca-hook"))rewrite(f.folder,D,f.rows.get(D).original,123);
                        if(kind.equals("standalone-hook"))rewrite(f.folder,A,f.rows.get(A).original,123);
                    }
                    if(kind.equals("final-hook")&&target.equals(f.folder.resolve("r.0.0.mca")))rewrite(f.folder,D,record(D,item(D,9,99,identity(D),false)),200);
                }));
                if(!kind.equals("final-hook"))check(Arrays.equals(f.rows.get(B).original,raw(f.folder,B)),"cross observed refusal published readable target");
                moveJournal(f.logs,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        Path source=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(source);
        var disk=new LinkedHashMap<Path,byte[]>();try(var walk=Files.walk(f.folder)){for(var p:walk.filter(Files::isRegularFile).toList())disk.put(p,Files.readAllBytes(p));}
        if(attempt==null){reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,f.world.resolveSibling("private"),"world",150));check(Files.notExists(f.world.resolveSibling("private")),"refused copy created");}
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        for(var r:disk.entrySet())check(Arrays.equals(r.getValue(),Files.readAllBytes(r.getKey())),"refusal changed source");
        check(Arrays.equals(journal,Files.readAllBytes(source))&&Arrays.equals(f.terrain,Files.readAllBytes(f.world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"))),"refusal changed source journal or terrain");
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path root=Files.createTempDirectory("native-omitted-entity-recovery");
        try{
            var f=fixture(root.resolve("source"),false);direct(copy(f,root.resolve("direct")));direct(fixture(root.resolve("only"),true));
            for(String cut:List.of("marked","before-observation","moved","resurfaced","lost-observation"))resumed(copy(f,root.resolve(cut)),cut);
            for(String kind:CONTROLS)refused(copy(f,root.resolve("refused-"+kind)),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueOmittedStockEntityRecoveryTest: two actual readable owner rows, 3 newest oversized incl 2 omitted-only, true read-only standalone/shared, all omitted, five killed JVMs, "+CONTROLS.size()+" integrity controls");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported native omitted entity cut admitted");}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
