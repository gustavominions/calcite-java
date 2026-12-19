package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntArrayTag;
import calcite.wire.NbtCodec.IntTag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class PlayerCheckpointFilesTest {
    private static final UUID OWNER=new UUID(7,11);

    public static void main(String[] args)throws Exception{
        Path scratch=Files.createTempDirectory("calcite-player-checkpoint");
        try{
            Path settings=scratch.resolve("players/data");
            var baseline=PlayerSaveFiles.readOnly(settings).captureCheckpoint(OWNER);
            check(baseline.current().isEmpty() && Files.notExists(settings),"capture never creates a player folder");
            var files=new PlayerSaveFiles(settings,Clock.systemUTC());
            var writes=new AtomicInteger();
            Path primary=settings.resolve(OWNER+".dat"), backup=settings.resolve(OWNER+".dat_old");
            var first=files.publishCheckpoint(PlayerSaveFiles.prepareCheckpoint(baseline.source(),state(1)),writes::incrementAndGet);
            byte[] bytes1=Files.readAllBytes(primary);
            check(writes.get()==1 && Files.notExists(backup),"first checkpoint creates only the primary");
            check(files.captureCheckpoint(OWNER).current().orElseThrow().equals(state(1)),"capture decodes the exact checked primary");
            var stale=PlayerSaveFiles.prepareCheckpoint(first,state(21));
            var second=files.publishCheckpoint(PlayerSaveFiles.prepareCheckpoint(first,state(2)),writes::incrementAndGet);
            check(Arrays.equals(bytes1,Files.readAllBytes(backup)),"rotation retains exact prior compressed bytes");
            rejects(()->files.publishCheckpoint(stale,writes::incrementAndGet),"changed before checkpoint");
            check(writes.get()==2 && files.load(OWNER).orElseThrow().data().equals(state(2)),"stale checkpoint refused before publication");

            var next=PlayerSaveFiles.prepareCheckpoint(second,state(3));
            var different=new PlayerSaveFiles(scratch.resolve("different"),Clock.systemUTC());
            rejects(()->different.publishCheckpoint(next,writes::incrementAndGet),"another player data folder");
            rejects(()->PlayerSaveFiles.prepareCheckpoint(second,new CompoundTag(Map.of(
                    "DataVersion",new IntTag(PlayerSaveFiles.VERSION),"UUID",new IntArrayTag(new int[4])))),"UUID");
            byte[] bytes2=Files.readAllBytes(primary);
            changeGzipTimestamp(primary);
            check(files.load(OWNER).orElseThrow().data().equals(state(2)),"different compressed bytes decode to the same state");
            rejects(()->files.publishCheckpoint(next,writes::incrementAndGet),"changed before checkpoint");
            Files.write(primary,bytes2);
            changeGzipTimestamp(backup);
            rejects(()->files.publishCheckpoint(next,writes::incrementAndGet),"changed before checkpoint");
            check(writes.get()==2 && Arrays.equals(bytes2,Files.readAllBytes(primary)),"backup drift fences the primary too");

            Files.delete(primary);
            rejects(()->files.captureCheckpoint(OWNER),"recovered player");
            check(Files.notExists(primary) && Files.exists(backup),"fallback was not run");
            try(var contents=Files.list(settings)){
                check(contents.noneMatch(f->f.getFileName().toString().endsWith(".pending")),"no staged leftovers");
            }
            System.out.println("immutable player checkpoint writer: exact images, UUID, rotation and recover-only refusal");
        }finally{
            try(var contents=Files.walk(scratch)){
                for(var path:contents.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
    }

    private static CompoundTag state(int value){
        return new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION),
                "UUID",new IntArrayTag(new int[]{0,7,0,11}),"CheckpointValue",new IntTag(value)));
    }

    private static void changeGzipTimestamp(Path file)throws IOException{
        var bytes=Files.readAllBytes(file);
        bytes[4]^=1;
        Files.write(file,bytes);
    }

    @FunctionalInterface private interface Attempt { void run()throws IOException; }

    private static void rejects(Attempt attempt,String reason)throws IOException{
        try{attempt.run();}
        catch(IOException failure){if(failure.getMessage().contains(reason))return;throw failure;}
        throw new AssertionError("expected refusal: "+reason);
    }

    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
