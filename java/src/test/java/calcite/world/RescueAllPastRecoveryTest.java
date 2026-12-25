package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Native mark_all_past, limited to complete ordinary existing inline terrain. */
public final class RescueAllPastRecoveryTest {
    private static final String ID="0011", LOG="journal-7.bin", REGION="dimensions/minecraft/overworld/region";
    private static final ChunkPos A=new ChunkPos(10,10), B=new ChunkPos(11,10), OTHER=new ChunkPos(1,0);
    private static final FileTime OLD=FileTime.fromMillis(99_000);
    private record Fixture(Path world,Path rescue,Path folder,Path region,Path mark,Path journal,
                           byte[] regionBytes,byte[] log,byte[] level,byte[] a,byte[] b,byte[] neighbor) {}
    private static String key(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("rescue-all-past");
        try{
            success(temp.resolve("new"));
            resumed(temp.resolve("resume"),false);
            resumed(temp.resolve("changed-selection"),true);
            for(String kind:List.of("timed", "mixed", "empty", "missing", "foreign-level", "nonempty-mark",
                    "malformed-target", "external-target", "oversized", "torn"))
                refusal(temp.resolve(kind),kind);
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueAllPastRecoveryTest: exact all-past preserved terrain/copy/archive, persisted resumed skip, ten unsupported refusals and changed-selection refusal");
    }
    private static Fixture fixture(Path parent)throws Exception{
        var world=Files.createDirectories(parent.resolve("world"));
        var rescue=Files.createDirectory(parent.resolve("journal"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        var folder=world.resolve(REGION);var regionPath=folder.resolve(A.regionFilename());
        byte[] a,b,neighbor,oldA,oldB;
        try(var region=AnvilRegionFile.open(folder,0,0,true)){
            var base=(CompoundTag)NbtCodec.readNamed(region.read(new ChunkPos(0,0)).orElseThrow(),NbtCodec.DEFAULT_LIMITS).tag();
            byte[] currentA=terrain(base,A,50),currentB=terrain(base,B,5);
            region.write(A,currentA,AnvilCompression.DEFLATE,101);
            // -all doesn't infer recency from the slot's mtime or LastUpdate.
            region.write(B,currentB,AnvilCompression.DEFLATE,1);
            a=region.readJournalRecord(A).orElseThrow();b=region.readJournalRecord(B).orElseThrow();
            neighbor=region.readJournalRecord(OTHER).orElseThrow();
            oldA=record(terrain(base,A,20));oldB=record(terrain(base,B,30));
        }
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        Path journal=rescue.resolve(LOG);
        writeJournal(journal,SavedWorldWritePlan.digest(level),List.of(
                new RescueJournalFrames.Record(1,20,key(A),oldA),new RescueJournalFrames.Record(1,30,key(B),oldB)));
        Path mark=Files.createFile(world.resolve("rescue-past-"+ID+"-all"));Files.setLastModifiedTime(mark,OLD);
        return new Fixture(world,rescue,folder,regionPath,mark,journal,Files.readAllBytes(regionPath),
                Files.readAllBytes(journal),level,a,b,neighbor);
    }
    private static byte[] terrain(CompoundTag base,ChunkPos at,long time)throws IOException{
        var fields=new LinkedHashMap<>(base.children());
        fields.put("xPos",new IntTag(at.x()));fields.put("zPos",new IntTag(at.z()));
        fields.put("LastUpdate",new LongTag(time));fields.put("fixture:mark",new LongTag(time));
        return NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
    }
    private static byte[] record(byte[] raw)throws IOException{
        var packed=AnvilCompression.DEFLATE.compress(raw);
        return ByteBuffer.allocate(packed.length+5).putInt(packed.length+1)
                .put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
    }
    private static void writeJournal(Path target,String hash,List<RescueJournalFrames.Record> rows)throws IOException{
        Files.deleteIfExists(target);
        var h=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,ID,hash,0);
        try(var j=RescueJournalFile.create(target,h)){j.append(30,rows);}
    }
    private static void success(Path parent)throws Exception{
        var f=fixture(parent);
        var preview=OfflineWorldRecovery.preview(f.world,f.rescue,"world");
        check(preview.files()==0&&preview.records()==0&&preview.newRegions()==0,"all-past preview proposes a stale write");
        check(preview.older().equals(List.of(key(A),key(B))),"preview missed persisted all-past selection");
        Path copy=parent.resolve("private-copy");
        var report=OfflineWorldRecovery.recover(f.world,f.rescue,copy,"world",120);
        check(report.files()==0&&report.records()==0,"all-past copy applied stale data");
        check(Arrays.equals(f.regionBytes,Files.readAllBytes(copy.resolve(REGION).resolve(A.regionFilename()))),"copy lost current region");
        unchanged(f);
        Files.setLastModifiedTime(f.region,OLD);
        start(f);
        unchanged(f);
        check(!Files.getLastModifiedTime(f.region).equals(OLD),"current inline region not reissued");
        archive(f);
        start(f);
        unchanged(f);
    }
    private static void resumed(Path parent,boolean tamper)throws Exception{
        var f=fixture(parent);Path attempt;
        var journals=Map.of(LOG,f.log);
        try(var lock=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock()){
            attempt=NativeRecoveryAttempt.mark(f.world,f.rescue,"world",held,journals);
            check(attempt!=null,"fully-past reissue lacks attempt");
            var marker=attempt.resolve("attempt.bin");
            String text=Files.readString(marker);
            check(text.contains("older="+key(A)+"\n")&&text.contains("older="+key(B)+"\n"),"missing native older selection");
            if(tamper){
                Files.writeString(marker,text.replace("older="+key(B)+"\n",""));
            }else{
                // Use the actual stock apply/rewrite and durable before-image helper,
                // then simulate the cut during journal retirement.
                var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);
                keep.setAccessible(true);
                StockRescueReplay.applyOwnedReport(f.world,held,"world",journals,120,target->{
                    try{keep.invoke(null,f.world,attempt.resolve("replaced"),target);}
                    catch(InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
                    catch(ReflectiveOperationException e){throw new AssertionError(e);}
                });
            }
            Files.move(f.journal,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
            RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.rescue);
        }
        byte[] intent=Files.readAllBytes(attempt.resolve("attempt.bin"));
        if(tamper){
            reject(()->start(f));
            check(Arrays.equals(intent,Files.readAllBytes(attempt.resolve("attempt.bin"))),"changed attempt marker");
            check(Arrays.equals(f.log,Files.readAllBytes(attempt.resolve(LOG))),"changed/moved refused log");
            unchanged(f);
        }else{
            start(f);unchanged(f);var archived=archive(f);
            check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin"))),"resume rewrote persisted older selection");
        }
    }
    private static void refusal(Path parent,String kind)throws Exception{
        var f=fixture(parent);
        var journalRead=RescueJournalFrames.read(f.log);
        var rows=journalRead.batches().getFirst().records();
        switch(kind){
            case "timed" -> Files.createFile(f.world.resolve("rescue-past-"+ID+"-100"));
            case "mixed" -> Files.write(f.rescue.resolve("journal-8.bin"),f.log);
            case "empty" -> writeJournal(f.journal,SavedWorldWritePlan.digest(f.level),
                    List.of(new RescueJournalFrames.Record(1,30,key(A),new byte[0])));
            case "missing" -> writeJournal(f.journal,SavedWorldWritePlan.digest(f.level),
                    List.of(new RescueJournalFrames.Record(1,30,key(new ChunkPos(12,10)),
                            record(simple(new ChunkPos(12,10),30,0)))));
            case "foreign-level" -> writeJournal(f.journal,"0".repeat(64),rows);
            case "nonempty-mark" -> Files.writeString(f.mark,"not an empty native mark");
            case "malformed-target" -> {
                try(var file=AnvilRegionFile.open(f.folder,0,0,true)){
                    file.write(A,new byte[]{1,2,3},AnvilCompression.DEFLATE,102);
                }
            }
            case "external-target" -> {
                byte[] random=new byte[1_100_000];new Random(3247).nextBytes(random);
                try(var file=AnvilRegionFile.open(f.folder,0,0,true)){
                    file.write(A,simple(A,50,random),AnvilCompression.DEFLATE,102);
                    check(file.isExternal(A),"fixture external target missing");
                }
            }
            case "oversized" -> writeJournal(f.journal,SavedWorldWritePlan.digest(f.level),
                    List.of(new RescueJournalFrames.Record(1,30,key(A),largeRecord(A))));
            case "torn" -> Files.write(f.journal,new byte[]{1},StandardOpenOption.APPEND);
            default -> throw new AssertionError(kind);
        }
        byte[] oldRegion=Files.readAllBytes(f.region),log=Files.readAllBytes(f.journal);
        byte[] mark=Files.readAllBytes(f.mark);var markTime=Files.getLastModifiedTime(f.mark);
        reject(()->OfflineWorldRecovery.preview(f.world,f.rescue,"world"));
        reject(()->OfflineWorldRecovery.recover(f.world,f.rescue,parent.resolve("copy"),"world",120));
        check(Files.notExists(parent.resolve("copy")),"invalid mark made a copy in "+kind);
        reject(()->start(f));
        check(Arrays.equals(oldRegion,Files.readAllBytes(f.region))&&Arrays.equals(log,Files.readAllBytes(f.journal))
                &&Arrays.equals(mark,Files.readAllBytes(f.mark))&&markTime.equals(Files.getLastModifiedTime(f.mark)),"refusal changed bytes in "+kind);
        try(var files=Files.list(f.rescue)){check(files.noneMatch(path->path.getFileName().toString().startsWith("recovering-")),"refusal began attempt in "+kind);}
    }
    private static byte[] largeRecord(ChunkPos at)throws IOException{
        // Native wrote such a record before the read-side 32MiB stream limit.
        // Construct it with the real deflater, not Java's bounded writer helper.
        var packed=new java.io.ByteArrayOutputStream();
        try(var out=new java.io.DataOutputStream(new java.util.zip.DeflaterOutputStream(packed))){
            out.writeByte(10);out.writeUTF("");
            out.writeByte(3);out.writeUTF("DataVersion");out.writeInt(MinecraftProtocol.DATA_VERSION);
            out.writeByte(3);out.writeUTF("xPos");out.writeInt(at.x());
            out.writeByte(3);out.writeUTF("zPos");out.writeInt(at.z());
            out.writeByte(4);out.writeUTF("LastUpdate");out.writeLong(30);
            out.writeByte(7);out.writeUTF("fixture:payload");out.writeInt(33_600_000);
            byte[] block=new byte[8192];
            for(int left=33_600_000;left>0;left-=Math.min(left,block.length))out.write(block,0,Math.min(left,block.length));
            out.writeByte(0);
        }
        byte[] bytes=packed.toByteArray();
        return ByteBuffer.allocate(bytes.length+5).putInt(bytes.length+1)
                .put((byte)AnvilCompression.DEFLATE.id()).put(bytes).array();
    }
    private static byte[] simple(ChunkPos at,long time,int ignored)throws IOException{
        return simple(at,time,new byte[0]);
    }
    private static byte[] simple(ChunkPos at,long time,byte[] payload)throws IOException{
        return NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("xPos",new IntTag(at.x()),"zPos",new IntTag(at.z()),
                "LastUpdate",new LongTag(time),"DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"fixture:payload",new ByteArrayTag(payload)))));
    }
    private static Path archive(Fixture f)throws IOException{
        Path archived;
        try(var list=Files.list(f.rescue)){
            var paths=list.filter(path->path.getFileName().toString().startsWith("applied-")).toList();
            check(paths.size()==1,"archive missing");archived=paths.getFirst();
        }
        check(Arrays.equals(f.log,Files.readAllBytes(archived.resolve(LOG))),"original journal archive differs");
        check(Arrays.equals(f.regionBytes,Files.readAllBytes(archived.resolve("replaced").resolve(REGION).resolve(A.regionFilename()))),
                "current region before-image differs");
        return archived;
    }
    private static void unchanged(Fixture f)throws IOException{
        check(Arrays.equals(f.regionBytes,Files.readAllBytes(f.region)),"all-past changed region bytes");
        check(Arrays.equals(f.level,Files.readAllBytes(f.world.resolve("level.dat"))),"all-past changed level bytes");
        check(Files.size(f.mark)==0&&OLD.equals(Files.getLastModifiedTime(f.mark)),"all mark changed");
        try(var region=AnvilRegionFile.openReadOnly(f.folder,0,0)){
            check(Arrays.equals(f.a,region.readJournalRecord(A).orElseThrow())&&region.timestamp(A)==101,
                    "newer A changed");
            check(Arrays.equals(f.b,region.readJournalRecord(B).orElseThrow())&&region.timestamp(B)==1,
                    "all-mark B changed");
            check(Arrays.equals(f.neighbor,region.readJournalRecord(OTHER).orElseThrow()),"neighbor changed");
        }
    }
    private static void start(Fixture f)throws IOException{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}}
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported all-past case accepted");}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
