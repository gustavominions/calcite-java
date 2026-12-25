package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Native timed written-past threshold for one complete ordinary inline saver. */
public final class RescueTimedPastRecoveryTest {
    private static final String ID="0011",LOG="journal-7.bin",REGION="dimensions/minecraft/overworld/region";
    private static final ChunkPos EARLY=new ChunkPos(10,10),TIE=new ChunkPos(11,10),LATE=new ChunkPos(12,10),
            SIGNED=new ChunkPos(13,10),OTHER=new ChunkPos(1,0);
    private static final List<ChunkPos> SLOTS=List.of(EARLY,TIE,LATE,SIGNED);
    private static final List<String> RETAINED=List.of(key(TIE),key(LATE));
    private static final FileTime MADE=FileTime.fromMillis(99_000);
    private record Fixture(Path world,Path rescue,Path folder,Path region,Path mark,Path log,byte[] originalLog,
                           byte[] originalRegion,byte[] level,Map<ChunkPos,byte[]> saved,Map<ChunkPos,byte[]> stale,
                           Map<ChunkPos,byte[]> oldRaw,byte[] neighbor,List<String> older) {}
    private static String key(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("rescue-timed-past");
        try{
            direct(temp.resolve("direct"));
            resumed(temp.resolve("resume"),false);
            resumed(temp.resolve("no-older"),true);
            for(String kind:List.of("changed-time","changed-name","changed-sidecar","missing-sidecar","changed-older","old-attempt"))
                rejectResume(temp.resolve(kind),kind);
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedPastRecoveryTest: signed earlier/equal/later threshold, actual private copy and cold replay, persisted resume incl empty older, six changed/old attempt refusals");
    }
    private static Fixture fixture(Path parent,boolean noneRetained,boolean markPresent)throws Exception{
        var world=Files.createDirectories(parent.resolve("world")); var rescue=Files.createDirectory(parent.resolve("journal"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        var folder=world.resolve(REGION);var regionPath=folder.resolve(EARLY.regionFilename());
        Map<ChunkPos,byte[]> saved=new LinkedHashMap<>(),stale=new LinkedHashMap<>(),raw=new LinkedHashMap<>();
        byte[] neighbor;
        try(var region=AnvilRegionFile.open(folder,0,0,true)){
            var base=(CompoundTag)NbtCodec.readNamed(region.read(new ChunkPos(0,0)).orElseThrow(),NbtCodec.DEFAULT_LIMITS).tag();
            for(int i=0;i<SLOTS.size();i++){
                var at=SLOTS.get(i);
                // Deliberately invert LastUpdate for early and later rows: the physical
                // Anvil header time, not game time or region mtime, decides the native mark.
                byte[] current=terrain(base,at,i==0?500:5);
                int timestamp=noneRetained?90:switch(i){case 0->99;case 1->100;case 2->101;default->Integer.MIN_VALUE;};
                region.write(at,current,AnvilCompression.DEFLATE,timestamp);
                saved.put(at,region.readJournalRecord(at).orElseThrow());raw.put(at,current);
                stale.put(at,record(terrain(base,at,30+i)));
            }
            neighbor=region.readJournalRecord(OTHER).orElseThrow();
        }
        // Disk file's own modified time is unrelated to the marks on individual slots.
        Files.setLastModifiedTime(regionPath,FileTime.fromMillis(900_000));
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,ID,SavedWorldWritePlan.digest(level),0);
        var journal=rescue.resolve(LOG);
        try(var file=RescueJournalFile.create(journal,header)){
            var rows=new ArrayList<RescueJournalFrames.Record>();
            for(var at:SLOTS)rows.add(new RescueJournalFrames.Record(1,30,key(at),stale.get(at)));
            file.append(30,rows);
        }
        var mark=world.resolve("rescue-past-"+ID+"-100");
        if(markPresent)makeMark(mark);
        return new Fixture(world,rescue,folder,regionPath,mark,journal,Files.readAllBytes(journal),
                Files.readAllBytes(regionPath),level,saved,stale,raw,neighbor,noneRetained?List.of():RETAINED);
    }
    private static void makeMark(Path mark)throws IOException{Files.createFile(mark);Files.setLastModifiedTime(mark,MADE);}
    private static byte[] terrain(CompoundTag base,ChunkPos at,long time)throws IOException{
        var fields=new LinkedHashMap<>(base.children());
        fields.put("xPos",new IntTag(at.x()));fields.put("zPos",new IntTag(at.z()));fields.put("LastUpdate",new LongTag(time));
        return NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
    }
    private static byte[] record(byte[] raw)throws IOException{
        var packed=AnvilCompression.DEFLATE.compress(raw);
        return ByteBuffer.allocate(packed.length+5).putInt(packed.length+1)
                .put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
    }
    private static void direct(Path parent)throws Exception{
        var f=fixture(parent,false,true);
        var preview=OfflineWorldRecovery.preview(f.world,f.rescue,"world");
        check(preview.records()==2&&preview.older().equals(RETAINED),"native exact threshold differs");
        check(preview.timedWitness().second()==100&&preview.timedWitness().modifiedMillis()==Files.getLastModifiedTime(f.mark).toMillis(),
                "source timed mark timestamp not observed");
        var copy=parent.resolve("copy");
        check(OfflineWorldRecovery.recover(f.world,f.rescue,copy,"world",120).records()==2,"private copy count");
        readExpected(f,copy.resolve(REGION));
        check(Arrays.equals(f.originalRegion,Files.readAllBytes(f.region))&&Arrays.equals(f.originalLog,Files.readAllBytes(f.log)),
                "copy mutated source");
        check(Files.getLastModifiedTime(copy.resolve(f.mark.getFileName())).toMillis()==MADE.toMillis(),"copy lost timed marker time");
        start(f);readExpected(f,f.folder);archive(f);
        check(Files.getLastModifiedTime(f.mark).equals(MADE)&&Files.size(f.mark)==0,"mark changed");
    }
    private static Path begin(Fixture f)throws IOException{
        try(var lock=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.rescue,"world",held,Map.of(LOG,f.originalLog));
            check(attempt!=null,"timed attempt not persisted");
            return attempt;
        }
    }
    private static void resumed(Path parent,boolean empty)throws Exception{
        var f=fixture(parent,empty,true);
        try(var lock=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock()){
            try{StockRescueReplay.durableCheckpoint(f.world,held,"world",Map.of(LOG,f.originalLog));throw new AssertionError("timed mark accepted live checkpoint");}
            catch(IOException expected){check(expected.getMessage().contains("written-past"),"wrong live refusal");}
        }
        var attempt=begin(f);
        var marker=Files.readString(attempt.resolve("attempt.bin"));
        for(var at:SLOTS)check(marker.contains("older="+key(at)+"\n")==f.older.contains(key(at)),"persisted selection differs");
        var witness=attempt.resolve("timed-past.bin");
        byte[] markerBytes=Files.readAllBytes(attempt.resolve("attempt.bin")),witnessBytes=Files.readAllBytes(witness);
        check(Files.readString(witness).contains("attempt-sha256="+SavedWorldWritePlan.digest(markerBytes)),"timed selection not bound");
        // Apply using the actual persisted decision and stock replay before-image
        // owner before modelling the subsequent cut. Do not pretend that this
        // private fixture induces a real power-loss or kernel writeback failure.
        try(var lock=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock()){
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);
            keep.setAccessible(true);
            var selection=new StockRescueReplay.TimedSelection(RescuePastMarks.requireTimed(f.world,f.mark.getFileName().toString()),
                    Set.copyOf(f.older));
            var applied=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.originalLog),150,target->{
                try{keep.invoke(null,f.world,attempt.resolve("replaced"),target);}
                catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
                catch(ReflectiveOperationException e){throw new AssertionError(e);}
            },selection);
            check(applied.older().equals(f.older),"first write did not honor persisted selection");
            readExpected(f,f.folder);
        }
        // Now model a prior write's late physical slot timestamp with its old
        // body still visible. Recomputing cutoff would incorrectly retain it.
        // The first decision must restore the journal, even with zero older keys.
        try(var region=AnvilRegionFile.open(f.folder,0,0,true)){
            region.write(EARLY,f.oldRaw.get(EARLY),AnvilCompression.DEFLATE,200);
            check(Arrays.equals(f.saved.get(EARLY),region.readJournalRecord(EARLY).orElseThrow()),"bad stale fixture");
        }
        // A cut after a journal was moved into the attempt, before its archive.
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.rescue);
        start(f);readExpected(f,f.folder);
        var archive=archive(f);
        check(Arrays.equals(markerBytes,Files.readAllBytes(archive.resolve("attempt.bin"))),"resume rewrote older decision");
        check(Arrays.equals(witnessBytes,Files.readAllBytes(archive.resolve("timed-past.bin"))),"resume rewrote timed witness");
    }
    private static void rejectResume(Path parent,String kind)throws Exception{
        var f=fixture(parent,false,!kind.equals("old-attempt"));var attempt=begin(f);
        var metadata=attempt.resolve("attempt.bin");var witness=attempt.resolve("timed-past.bin");
        switch(kind){
            case "changed-time" -> Files.setLastModifiedTime(f.mark,FileTime.fromMillis(104_000));
            case "changed-name" -> Files.move(f.mark,f.world.resolve("rescue-past-"+ID+"-101"),StandardCopyOption.ATOMIC_MOVE);
            case "changed-sidecar" -> Files.writeString(witness,"\n",StandardOpenOption.APPEND);
            case "missing-sidecar" -> Files.move(witness,parent.resolve("kept-sidecar"),StandardCopyOption.ATOMIC_MOVE);
            case "changed-older" -> Files.writeString(metadata,Files.readString(metadata).replace("older="+key(TIE)+"\n",""));
            case "old-attempt" -> makeMark(f.mark);
            default -> throw new AssertionError(kind);
        }
        byte[] before=Files.readAllBytes(f.region),meta=Files.readAllBytes(metadata);
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.rescue);
        try{start(f);throw new AssertionError("accepted changed timed selection "+kind);}
        catch(IOException expected){check(expected.getMessage().contains("written-past"),"unexpected refusal "+expected);}
        check(Arrays.equals(before,Files.readAllBytes(f.region))&&Arrays.equals(meta,Files.readAllBytes(metadata))
                &&Arrays.equals(f.originalLog,Files.readAllBytes(attempt.resolve(LOG))),"refused resume changed bytes");
        check(Files.notExists(attempt.resolve("replaced")),"refused resume modified world");
    }
    private static void readExpected(Fixture f,Path folder)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,0,0)){
            for(var at:SLOTS){
                boolean keep=f.older.contains(key(at));
                check(Arrays.equals((keep?f.saved:f.stale).get(at),region.readJournalRecord(at).orElseThrow()),"wrong slot "+at);
                if(keep)check(region.timestamp(at)==(at.equals(TIE)?100:101),"retained timestamp changed");
            }
            check(Arrays.equals(f.neighbor,region.readJournalRecord(OTHER).orElseThrow()),"neighbor changed");
        }
    }
    private static Path archive(Fixture f)throws IOException{
        Path path;
        try(var files=Files.list(f.rescue)){var archives=files.filter(at->at.getFileName().toString().startsWith("applied-")).toList();
            check(archives.size()==1,"archive missing");path=archives.getFirst();}
        check(Arrays.equals(f.originalLog,Files.readAllBytes(path.resolve(LOG))),"original journal not archived");
        check(Arrays.equals(f.originalRegion,Files.readAllBytes(path.resolve("replaced").resolve(REGION).resolve(EARLY.regionFilename()))),
                "original physical region before-image differs");
        return path;
    }
    private static void start(Fixture f)throws IOException{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
