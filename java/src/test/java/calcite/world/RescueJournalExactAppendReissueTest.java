package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Actual ordinary saved command owner and active journal reissue of one
 * exact physical failed frame, not a retry of its fsync alone. */
public final class RescueJournalExactAppendReissueTest {
    private static final String KEY="data/minecraft/command_storage.dat",LOG="journal-1.bin";
    private record Fixture(Path world,Path logs,Path log,byte[] initial,byte[] terrain){}
    private static CompoundTag value(int n){return new CompoundTag(Map.of("value",new IntTag(n)));}
    private static Fixture fixture(Path root)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        try(var owner=SavedWorldStart.open(world)){owner.stockCommandStorage(world).write("minecraft","entry/path",value(1));}
        return new Fixture(world,logs,logs.resolve(LOG),Files.readAllBytes(world.resolve(KEY)),
                Files.readAllBytes(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca")));
    }
    private static RescueJournalFile writer(SavedWorldStart world)throws Exception{
        var journalField=SavedWorldStart.class.getDeclaredField("rescue");journalField.setAccessible(true);
        var rescue=(StockWorldRescue)journalField.get(world);
        var rotationField=StockWorldRescue.class.getDeclaredField("rotation");rotationField.setAccessible(true);
        var rotation=(RescueJournalRotation)rotationField.get(rescue);
        var writerField=RescueJournalRotation.class.getDeclaredField("file");writerField.setAccessible(true);
        return (RescueJournalFile)writerField.get(rotation);
    }
    private static byte[] read(FileChannel channel,long from,int count)throws IOException{
        var bytes=ByteBuffer.allocate(count);
        while(bytes.hasRemaining()){
            int n=channel.read(bytes,from+bytes.position());
            if(n<=0)throw new EOFException("actual physical journal fixture read stalled");
        }
        return bytes.array();
    }
    private static void put(FileChannel channel,long at,byte value)throws IOException{
        var b=ByteBuffer.wrap(new byte[]{value});while(b.hasRemaining()){int n=channel.write(b,at);if(n<=0)throw new IOException("fixture write stalled");at+=n;}
    }
    private static void append(SavedWorldStart owner,SavedWorldStart.StockCommandStorage commands,int marker,long tick)throws IOException{
        owner.rescueTick(tick);commands.write("minecraft","entry/path",value(marker));
    }
    private static byte[] current(Fixture f)throws IOException{return Files.readAllBytes(f.world.resolve(KEY));}
    private static void checkFrames(Fixture f,int count,byte[] prefix,byte[] intended)throws IOException{
        byte[] bytes=Files.readAllBytes(f.log);var parsed=RescueJournalFrames.read(bytes);
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==count,"ordinary actual source frames duplicated/torn");
        check(Arrays.equals(prefix,Arrays.copyOf(bytes,prefix.length)),"previous committed exact journal prefix changed");
        check(Arrays.equals(intended,Arrays.copyOfRange(bytes,prefix.length,prefix.length+intended.length)),"reissue exact full frame differs");
        for(int i=0;i<count;i++){
            var batch=parsed.batches().get(i);check(batch.sequence()==i+1&&batch.records().size()==1&&batch.records().getFirst().key().equals(KEY),"sequence advanced prematurely/duplicated");
        }
        check(Arrays.equals(parsed.batches().getLast().records().getFirst().payload(),current(f)),"actual saved owner target differs from durable journal");
    }
    private static void cold(Fixture f,int marker)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(owner.stockCommandStorage(f.world).read("minecraft","entry/path").equals(value(marker)),"cold actual command storage differs");
        }
        check(Arrays.equals(f.terrain,Files.readAllBytes(f.world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"))),"unrelated terrain changed");
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("real-journal-exact-reissue");
        try{
            for(String mode:List.of("partial","full"))success(fixture(root.resolve(mode)),root.resolve(mode+".jfr"),mode);
            for(String mode:List.of("permanent","second-refusal","prefix-changed","suffix-changed","prefix-truncated","closed","path-replaced"))
                failed(fixture(root.resolve(mode)),mode);
            System.out.println("RescueJournalExactAppendReissueTest: actual ordinary saved owner exact partial/full same-descriptor frame reissue, real following force, sequence once, later actual save, cold proof; seven refusal modes");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void success(Fixture f,Path jfr,String mode)throws Exception{
        byte[] first,second;var exact=new AtomicReference<byte[]>();var descriptor=new AtomicReference<FileChannel>();
        var phases=new ArrayList<String>();var finished=new AtomicBoolean();
        try(var world=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var commands=world.stockCommandStorage(f.world);append(world,commands,2,10);first=Files.readAllBytes(f.log);second=current(f);
            var writer=writer(world);writer.observeRecoverableAppend((phase,attempt,held,offset,frame)->{
                if(finished.get())return;
                phases.add(phase+":"+attempt);
                check(offset==first.length&&Arrays.equals(second,current(f))&&Arrays.equals(first,read(held,0,first.length)),"journal reissue didn't keep exact prior prefix/target");
                if(exact.get()==null){exact.set(frame);descriptor.set(held);}
                check(Arrays.equals(exact.get(),frame)&&descriptor.get()==held,"different frame/descriptor was retried");
                int written=phase==RescueJournalFile.AppendPhase.PREFIX?Math.min(37,frame.length):frame.length;
                check(Arrays.equals(Arrays.copyOf(frame,written),read(held,offset,written))&&held.position()==offset+written,"actual frame offset/body differs");
                if(attempt==1&&(mode.equals("partial")&&phase==RescueJournalFile.AppendPhase.PREFIX||mode.equals("full")&&phase==RescueJournalFile.AppendPhase.BEFORE_FORCE))
                    throw new IOException("Resource temporarily unavailable");
                if(attempt==2&&phase==RescueJournalFile.AppendPhase.BEFORE_FORCE)finished.set(true);
            });
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();
                recording.enable("jdk.FileWrite").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                append(world,commands,3,20);
                recording.stop();recording.dump(jfr);
            }
            var expected=mode.equals("partial")?List.of("PREFIX:1","PREFIX:2","BEFORE_FORCE:2"):
                    List.of("PREFIX:1","BEFORE_FORCE:1","PREFIX:2","BEFORE_FORCE:2");
            check(phases.equals(expected)&&finished.get(),"actual bounded retry phase order differs "+phases);
            checkFrames(f,2,first,exact.get());
            append(world,commands,4,30);checkFrames(f,3,first,exact.get());
        }
        int forces=0;long written=0;
        for(var event:RecordingFile.readAllEvents(jfr)){
            if(!event.getEventType().getName().equals("jdk.FileForce")&&!event.getEventType().getName().equals("jdk.FileWrite"))continue;
            if(!f.log.equals(Path.of(event.getString("path")).toAbsolutePath().normalize()))continue;
            if(event.getEventType().getName().equals("jdk.FileForce")){check(event.getBoolean("metaData"),"journal reissue data-only force");forces++;}
            else written+=event.getLong("bytesWritten");
        }
        long expected=exact.get().length+(mode.equals("partial")?37:exact.get().length);
        check(forces==1&&written==expected,"actual complete reissue writes/force differ, "+written+" vs "+expected+", forces "+forces);
        cold(f,4);
    }
    private static void failed(Fixture f,String mode)throws Exception{
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        byte[] prior,actual;var attempts=new ArrayList<Integer>();
        try{
            var commands=owner.stockCommandStorage(f.world);append(owner,commands,2,10);prior=Files.readAllBytes(f.log);actual=current(f);
            var writer=writer(owner);
            writer.observeRecoverableAppend((phase,attempt,held,offset,frame)->{
                if(phase!=RescueJournalFile.AppendPhase.PREFIX)return;
                attempts.add(attempt);check(offset==prior.length&&Arrays.equals(actual,current(f)),"failed batch prematurely altered command target");
                if(attempt==1)switch(mode){
                    case "prefix-changed" -> put(held,prior.length-1,(byte)(prior[prior.length-1]^0x7f));
                    case "suffix-changed" -> put(held,offset,(byte)(frame[0]^0x7f));
                    case "prefix-truncated" -> held.truncate(offset-1);
                    case "closed" -> held.close();
                    case "path-replaced" -> {
                        // Actual same-size name replacement, original open
                        // descriptor remains the unlinked/moved file.
                        Path former=f.logs.resolve("former.bin");byte[] visible=Files.readAllBytes(f.log);
                        Files.move(f.log,former,StandardCopyOption.ATOMIC_MOVE);Files.write(f.log,visible,StandardOpenOption.CREATE_NEW);
                    }
                    case "permanent" -> throw new IOException("unexpected permanent journal write error");
                }
                throw new IOException("Resource temporarily unavailable");
            });
            try{append(owner,commands,3,20);throw new AssertionError("unsafe failed reissue accepted");}
            catch(IOException expected){}
            check(attempts.equals(mode.equals("second-refusal")?List.of(1,2):List.of(1)),"unsafe/repeated retry occurred "+mode+" "+attempts);
            byte[] refused=Files.readAllBytes(f.log);
            check(Arrays.equals(actual,current(f)),"failed journal published a target");
            try{append(owner,commands,4,30);throw new AssertionError("failed ordinary journal owner still acknowledged saves");}catch(IOException expected){}
            try{owner.checkpointDrainedRescue();throw new AssertionError("failed source journal retired");}catch(IOException expected){}
            check(Arrays.equals(refused,Files.readAllBytes(f.log)),"later fenced operation changed failed raw input");
        }finally{try{owner.close();throw new AssertionError("failed rescue owner reported healthy close");}catch(IOException expected){}}
        check(Files.exists(f.log)&&Arrays.equals(f.terrain,Files.readAllBytes(f.world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"))),"failed source or unrelated terrain lost");
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
