package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PreparedLocalCohort;
import calcite.runtime.PreparedWorldPlay;
import calcite.runtime.SavedPlayerPosition;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlayPreChunkJoin;
import calcite.wire.PlayWorldPackets;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PreparedLocalCohortTest {
    private static final String WORLD="minecraft:overworld";
    private static final UUID A=new UUID(421,710), B=new UUID(421,711);

    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("calcite-local-cohort");
        try{
            shutdown(Files.createDirectory(root.resolve("shutdown")));
            retire(Files.createDirectory(root.resolve("retire")),false);
            retire(Files.createDirectory(root.resolve("peer-failure")),true);
            overlap(Files.createDirectory(root.resolve("overlap")));
            System.out.println("Prepared local cohort: native acceptance/join order split, one-owner stop, independent clean departure and writer drain under one world lock");
        }finally{
            try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}
        }
    }

    private static void shutdown(Path root)throws Exception {
        seed(root,true);
        var stopped=Collections.synchronizedList(new ArrayList<Integer>());
        var a=new Peer(0,true,false,stopped);
        var b=new Peer(1,false,true,stopped);
        byte[] aBefore=Files.readAllBytes(player(root,A)),bBefore=Files.readAllBytes(player(root,B));
        var seenBoth=new CountDownLatch(1);
        try(var caller=Executors.newSingleThreadExecutor()){
            var drive=caller.submit(()->PreparedLocalCohort.run(root,peers(a,b),130,(tick,state)->{
                equal(List.of(A,B),state.stream().map(PreparedLocalCohort.Player::id).toList());
                if(state.getLast().pose().isPresent())a.allowAck.countDown();
                if(loaded(state.getFirst())&&loaded(state.getLast())){seenBoth.countDown();return false;}
                return true;
            }));
            try {
                equal(true,seenBoth.await(5,TimeUnit.SECONDS));
                equal(true,b.writerEntered.await(5,TimeUnit.SECONDS));
                equal(true,a.stopped.await(5,TimeUnit.SECONDS));
                equal(true,b.stopped.await(5,TimeUnit.SECONDS));
                equal(List.of(1,0),List.copyOf(stopped)); // reverse actual joins, not fixed acceptance order
                equal(true,Arrays.equals(aBefore,Files.readAllBytes(player(root,A))));
                equal(true,Arrays.equals(bBefore,Files.readAllBytes(player(root,B))));
                try(var other=SavedWorldStart.open(root)){throw new AssertionError("lease released with a blocked writer");}
                catch(IOException held){equal(true,held.getMessage().contains("session.lock is already held"));}
            }finally{b.releaseWriter.countDown();a.allowAck.countDown();}
            equal(List.of(new PreparedLocalCohort.Exit(A,true,Optional.empty()),new PreparedLocalCohort.Exit(B,true,Optional.empty())),
                    drive.get(10,TimeUnit.SECONDS).exits());
        }
        equal(true,Files.exists(backup(root,A)));
        equal(true,Files.exists(backup(root,B)));
        equal(1,b.entity);
        equal(2,a.entity);
    }

    private static void retire(Path root,boolean failed)throws Exception {
        seed(root,true);
        var stopped=Collections.synchronizedList(new ArrayList<Integer>());
        var a=new Peer(0,false,false,stopped);var b=new Peer(1,false,false,stopped);
        var closeA=new AtomicBoolean();var finish=new AtomicBoolean();
        var late=new CountDownLatch(1);
        try(var caller=Executors.newSingleThreadExecutor()){
            var drive=caller.submit(()->PreparedLocalCohort.run(root,peers(a,b),150,(tick,state)->{
                if(loaded(state.getFirst())&&loaded(state.getLast())&&closeA.compareAndSet(false,true)){
                    if(failed)a.failInput();else a.endInput();
                }
                if(state.getFirst().retired()&&state.getLast().pose().isPresent())late.countDown();
                return !finish.get();
            }));
            try {
                equal(true,late.await(5,TimeUnit.SECONDS));
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
                if(!failed)while(!Files.exists(backup(root,A))&&System.nanoTime()<until)Thread.sleep(5);
                equal(!failed,Files.exists(backup(root,A)));
                equal(false,Files.exists(backup(root,B)));
                equal(1L,b.stopped.getCount());
            }finally{finish.set(true);}
            equal(List.of(new PreparedLocalCohort.Exit(A,!failed,failed?Optional.of("fixture peer input failed"):Optional.empty()),
                    new PreparedLocalCohort.Exit(B,true,Optional.empty())),drive.get(8,TimeUnit.SECONDS).exits());
            equal(!failed,Files.exists(backup(root,A)));
        }
        equal(true,Files.exists(backup(root,B)));
    }

    private static void overlap(Path root)throws Exception {
        seed(root,false);
        var a=new Peer(0,false,false,Collections.synchronizedList(new ArrayList<>()));
        var b=new Peer(1,false,false,Collections.synchronizedList(new ArrayList<>()));
        try{
            PreparedLocalCohort.run(root,peers(a,b),30,(t,s)->{throw new AssertionError("overlapping cohort ticked");});
            throw new AssertionError("overlapping world ownership was accepted");
        }catch(IOException error){equal("prepared local player cohorts overlap",error.getMessage());}
        equal(false,a.acknowledged);
        equal(false,b.acknowledged);
        equal(false,Files.exists(backup(root,A)));
        equal(false,Files.exists(backup(root,B)));
    }

    private static boolean loaded(PreparedLocalCohort.Player player){
        return player.pose().filter(pose->pose.loaded()&&!pose.awaitingTeleport()).isPresent();
    }

    private static List<PreparedLocalCohort.Peer> peers(Peer a,Peer b){return List.of(spec(A,"CohortA",a),spec(B,"CohortB",b));}

    private static PreparedLocalCohort.Peer spec(UUID id,String name,Peer peer){
        var admitted=new Result(new LoginPackets.Profile(id,name,List.of()),ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
        return new PreparedLocalCohort.Peer(admitted,()->17L,world->(result,save,join,pos)->{
            var entry=PreparedWorldLifecycleTest.presentation(world,result,save,join,pos,null,false);
            var tail=entry.tail();
            return new PreparedWorldPlay.Presentation(entry.bootstrap(),new PlayPreChunkJoin(tail.others(),tail.self(),
                    tail.border(),tail.time(),tail.spawn(),tail.weather(),tail.ticking(),tail.steps(),
                    new PlayWorldPackets.ChunkCenter(join.chunk().x(),join.chunk().z()),
                    tail.activeEffects(),tail.postEffects(),tail.inventory()));
        },peer);
    }

    private static Path player(Path root,UUID id){return root.resolve("players/data/"+id+".dat");}
    private static Path backup(Path root,UUID id){return root.resolve("players/data/"+id+".dat_old");}

    private static void seed(Path root,boolean far)throws Exception{
        PreparedWorldEditTest.seed(root,A);
        int center=far?12:0;
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        files.save(B,PlayerSaveFiles.withPose(new CompoundTag(java.util.Map.of("FixtureExtra",new StringTag("second"))),
                WORLD,new SavedPlayerPosition.Position((center<<4)+8.5,64,8.5),new SavedPlayerPosition.Rotation(90,0)));
        if(!far)return;
        var dir=root.resolve("dimensions/minecraft/overworld/region");
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        floor.set(8,15,8,1);
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
        try(var region=AnvilRegionFile.open(dir,0,0,false)){
            for(int x=center-3;x<=center+3;x++)for(int z=0;z<=3;z++)put(region,new ChunkPos(x,z),section);
        }
        try(var region=AnvilRegionFile.open(dir,0,-1,false)){
            for(int x=center-3;x<=center+3;x++)for(int z=-3;z<0;z++)put(region,new ChunkPos(x,z),section);
        }
    }

    private static void put(AnvilRegionFile region,ChunkPos p,ChunkSectionNbt section)throws IOException{
        var document=ChunkNbtDocument.createFull(p,-4).withSection(section);
        var fields=new LinkedHashMap<>(document.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        document.withTag(new CompoundTag(fields)).writeTo(region,AnvilCompression.DEFLATE,81);
    }

    private static final class Peer implements PreparedWorldPlay.LocalPeer {
        private static final byte[] EOF=new byte[0],FAIL=new byte[0];
        final int slot;
        final boolean blockWriter;
        final List<Integer> stopOrder;
        final CountDownLatch allowAck,writerEntered=new CountDownLatch(1),
                releaseWriter=new CountDownLatch(1),stopped=new CountDownLatch(1);
        final ArrayBlockingQueue<byte[]> input=new ArrayBlockingQueue<>(8);
        final AtomicBoolean ended=new AtomicBoolean();
        volatile boolean acknowledged;
        volatile int entity;

        Peer(int slot,boolean holdAck,boolean blockWriter,List<Integer> stopOrder){
            this.slot=slot;this.blockWriter=blockWriter;this.stopOrder=stopOrder;
            allowAck=new CountDownLatch(holdAck?1:0);
        }
        public void acknowledgePreparedSpawn()throws IOException{waitFor(allowAck);acknowledged=true;}
        public void joined(PlayJoinBootstrap.Bootstrap bootstrap,List<byte[]> beforeChunks){
            entity=bootstrap.prefix().login().entityId();
            var warp=bootstrap.position();
            input.add(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(warp.teleportId(),warp.x(),warp.y(),warp.z(),warp.yaw(),warp.pitch())));
            input.add(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
        }
        public byte[] receive()throws IOException{
            try{
                var packet=input.take();
                if(packet==FAIL)throw new IOException("fixture peer input failed");
                return packet==EOF?null:packet;
            }
            catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new IOException(stopped);}
        }
        public void send(byte[] body)throws IOException{
            if(!PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,
                    new PacketReader(body).varInt()).equals("chunk_batch_start"))return;
            writerEntered.countDown();
            if(blockWriter)waitFor(releaseWriter);
        }
        void failInput(){input.add(FAIL);}
        void endInput(){if(ended.compareAndSet(false,true))input.add(EOF);}
        public void stopReading(){
            if(stopped.getCount()!=0){stopOrder.add(slot);stopped.countDown();}
            endInput();
        }
        private static void waitFor(CountDownLatch latch)throws IOException{
            try{if(!latch.await(5,TimeUnit.SECONDS))throw new IOException("cohort fixture gate expired");}
            catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new IOException(stopped);}
        }
    }
    private static void equal(Object expected,Object got){
        if(!Objects.equals(expected,got))throw new AssertionError("expected "+expected+" got "+got);
    }
}
