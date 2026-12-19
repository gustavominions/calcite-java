package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

public final class ResidentPlayerCheckpointTest {
    private static final UUID PLAYER=new UUID(8,18);

    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("calcite-resident-checkpoint");
        try(var storage=Executors.newSingleThreadExecutor()){
            var files=new PlayerSaveFiles(root,Clock.systemUTC());
            var linked=new ResidentPlayerCheckpoint(files.captureCheckpoint(PLAYER).source());
            var file=root.resolve(PLAYER+".dat");
            var old=root.resolve(PLAYER+".dat_old");
            var rejected=linked.offer(state(1)).orElseThrow();
            check(linked.abandonUnstarted(rejected),"unclaimed work can be withdrawn");
            check(storage.submit(()->rejects(()->rejected.write(files),"already claimed")).get(),"withdrawn task cannot publish");
            check(Files.notExists(file),"withdrawal is write-free");
            var first=linked.offer(state(2)).orElseThrow();
            check(linked.offer(state(300)).isEmpty(),"at most one write per resident owner");
            check(linked.poll().isEmpty(),"owner never waits for a pending capture");
            check(rejects(()->first.write(files),"requires a storage lane"),"live owner cannot publish through worker path");
            storage.submit(()->first.write(files)).get();
            check(!linked.abandonUnstarted(first),"completed write cannot be discarded");
            check(linked.poll().orElseThrow().status()==ResidentPlayerCheckpoint.Status.SAVED,"first checkpoint committed");
            byte[] firstBytes=Files.readAllBytes(file);

            var second=linked.offer(state(3)).orElseThrow();
            linked.seal();
            check(rejects(()->linked.offer(state(4)),"no longer accepts"),"sealed actor rejects new captures");
            check(rejects(linked::handoffBaseline,"not ready"),"handoff cannot overtake a write");
            storage.submit(()->second.write(files)).get();
            check(rejects(linked::handoffBaseline,"not ready"),"owner must consume the exact handoff");
            check(linked.poll().orElseThrow().status()==ResidentPlayerCheckpoint.Status.SAVED,"second checkpoint committed");
            check(Arrays.equals(firstBytes,Files.readAllBytes(old)),"second checkpoint rotates the first exact image");
            var next=new ResidentPlayerCheckpoint(linked.handoffBaseline());
            check(rejects(linked::handoffBaseline,"not ready"),"baseline can only be handed off once");

            var drifted=next.offer(state(4)).orElseThrow();
            byte[] altered=Files.readAllBytes(old);
            altered[4]^=1;
            Files.write(old,altered);
            storage.submit(()->drifted.write(files)).get();
            check(next.poll().orElseThrow().status()==ResidentPlayerCheckpoint.Status.REFUSED,"external drift refused before publication");
            check(rejects(()->next.offer(state(5)),"fenced"),"refusal fences this owner");
            next.seal();
            check(rejects(next::handoffBaseline,"requires inspection"),"fenced image cannot be handed off");
            check(files.load(PLAYER).orElseThrow().data().equals(state(3)),"refusal preserved original primary");
            System.out.println("resident checkpoint: single-flight worker, sealed handoff and sticky drift fence");
        }finally{
            try(var paths=Files.walk(root)){
                for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
    }

    private static CompoundTag state(int value){
        return new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION),"CheckpointValue",new IntTag(value)));
    }

    @FunctionalInterface private interface Attempt {void run()throws IOException;}
    private static boolean rejects(Attempt attempt,String message)throws IOException{
        try{attempt.run();return false;}
        catch(IOException|IllegalStateException refusal){
            if(refusal.getMessage().contains(message))return true;
            throw refusal;
        }
    }

    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
