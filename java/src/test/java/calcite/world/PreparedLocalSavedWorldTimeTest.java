package calcite.world;

import calcite.runtime.PreparedLocalService;
import calcite.runtime.PreparedWorldPlay;
import calcite.runtime.TickRate;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayMovementPackets;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

public final class PreparedLocalSavedWorldTimeTest {
    private static final UUID ID = new UUID(506, 826);
    private static final Result LOCAL = new Result(new LoginPackets.Profile(ID, "SavedClockPlayer", List.of()),
            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);
    private static final long SAVED_AT = 123456789L;
    private static final String CLOCK = "data/minecraft/world_clocks.dat";

    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("calcite-saved-world-time");
        try {
            clean(Files.createDirectory(root.resolve("clean")));
            stale(Files.createDirectory(root.resolve("stale")));
            partial(Files.createDirectory(root.resolve("partial")));
            unchanged(Files.createDirectory(root.resolve("present")),false);
            unchanged(Files.createDirectory(root.resolve("absent")),true);
            System.out.println("Saved local world time: writer-drain gate, original NBT bytes, reopened clocks, stale and partial save fences");
        } finally {
            try (var files = Files.walk(root)) {
                for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    private static void clean(Path root) throws Exception {
        PreparedWorldEditTest.seed(root,ID);
        var level=root.resolve("level.dat");
        var clock=root.resolve(CLOCK);
        byte[] beforeLevel=Files.readAllBytes(level),beforeClock=Files.readAllBytes(clock);
        var peer=new Peer();
        var rate=new TickRate();
        try(var caller=Executors.newSingleThreadExecutor()) {
            var drive=caller.submit(()->PreparedLocalService.runWithSavedWorldTime(root,
                    world->PreparedWorldPlay.prepare(world,LOCAL,()->17L,()->905,
                            (r,s,j,p)->PreparedWorldLifecycleTest.presentation(world,r,s,j,p,null,false)),
                    peer,110,rate,(owner,turn)->{
                        if(turn.serverTick()==2)rate.setFrozen(true);
                        if(turn.serverTick()==4)equal(true,rate.step(1));
                        return turn.serverTick()<6;
                    },Clock.fixed(Instant.ofEpochMilli(SAVED_AT),ZoneOffset.UTC)));
            try {
                equal(true,peer.writerEntered.await(5,TimeUnit.SECONDS));
                equal(true,peer.stopped.await(5,TimeUnit.SECONDS));
                bytes(beforeLevel,Files.readAllBytes(level));
                bytes(beforeClock,Files.readAllBytes(clock));
                try(var other=SavedWorldStart.open(root)){throw new AssertionError("world lock released before writer drain");}
                catch(IOException held){equal(true,held.getMessage().contains("session.lock is already held"));}
            }finally{peer.releaseWriter.countDown();}
            equal(6L,drive.get(10,TimeUnit.SECONDS));
        }
        bytes(beforeLevel,Files.readAllBytes(root.resolve("level.dat_old")));
        try(var reopened=SavedWorldStart.openWithPlayerPoseContinuity(root)) {
            var time=reopened.localClockStart();
            equal(12348L,time.metadata().time());
            equal(new SavedWorldClocks.Clock("minecraft:overworld",6007L,.75F,2.5F,false),time.clocks().clocks().getFirst());
            equal(new SavedWorldClocks.Clock("minecraft:the_end",120L,.75F,1F,true),time.clocks().clocks().getLast());
        }
        var data=(CompoundTag)read(level).children().get("Data");
        var selected=new LinkedHashMap<String,Tag>();
        selected.put("LastPlayed",data.children().get("LastPlayed"));
        selected.put("Time",data.children().get("Time"));
        var got=List.of("level "+hex(NbtCodec.writeNamed(new NbtCodec.Named("",new CompoundTag(selected)))),
                "clocks "+hex(gunzipped(clock)));
        try(var fixture=Objects.requireNonNull(PreparedLocalSavedWorldTimeTest.class.getResourceAsStream(
                "/calcite/runtime/local-world-time-save-26.4.1.txt"))){
            equal(new String(fixture.readAllBytes(),StandardCharsets.US_ASCII).lines().toList(),got);
        }
    }

    private static void stale(Path root)throws Exception {
        PreparedWorldEditTest.seed(root,ID);
        var level=root.resolve("level.dat");
        var clock=root.resolve(CLOCK);
        byte[] beforeLevel=Files.readAllBytes(level);
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root)) {
            var plan=world.prepareLocalClockSave();
            byte[] external=new byte[]{1,2,3};
            Files.write(clock,external);
            try {
                plan.flush(12346,plan.start().clocks().tick(true,true),SAVED_AT,
                        ()->{throw new AssertionError("preflight passed stale clock");},
                        path->{throw new AssertionError("stale clock published "+path);});
                throw new AssertionError("stale clock source was accepted");
            }catch(IOException expected){equal("time save source changed: world_clocks.dat",expected.getMessage());}
            bytes(beforeLevel,Files.readAllBytes(level));
            bytes(external,Files.readAllBytes(clock));
            equal(false,Files.exists(root.resolve("level.dat_old")));
        }
    }

    private static void partial(Path root)throws Exception {
        PreparedWorldEditTest.seed(root,ID);
        var clock=root.resolve(CLOCK);
        byte[] beforeClock=Files.readAllBytes(clock);
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root)) {
            var plan=world.prepareLocalClockSave();
            var targets=new ArrayList<String>();
            try {
                plan.flush(12346,plan.start().clocks().tick(true,true),SAVED_AT,()->{},path->{
                    targets.add(path.getFileName().toString());
                    if(path.getFileName().toString().equals("level.dat"))throw new IOException("fixture publication interrupted");
                });
                throw new AssertionError("partial save was reported as clean");
            }catch(SavedWorldStart.SaveWriteUncertain expected){
                equal(SavedWorldStart.SaveWriteUncertain.Part.WORLD_TIME,expected.part());
            }
            equal(List.of("level.dat_old","level.dat"),targets);
            equal(12346L,LevelDatFile.readCurrent(root).time());
            bytes(beforeClock,Files.readAllBytes(clock));
            try(var fresh=world.reservePlayer(LOCAL)){throw new AssertionError("uncertain lease admitted another player");}
            catch(IOException expected){equal(true,expected.getMessage().contains("possibly partial write"));}
        }
    }

    private static void unchanged(Path root,boolean absent)throws Exception {
        PreparedWorldEditTest.seed(root,ID);
        var clock=root.resolve(CLOCK);
        byte[] prior=Files.readAllBytes(clock);
        if(absent)Files.delete(clock);
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root)){
            var plan=world.prepareLocalClockSave();
            equal(absent,plan.start().clocks().dirty());
            var targets=new ArrayList<String>();
            plan.flush(12346,plan.start().clocks().tick(true,false),SAVED_AT,()->{},
                    path->targets.add(path.getFileName().toString()));
            equal(absent?List.of("level.dat_old","level.dat","world_clocks.dat"):List.of("level.dat_old","level.dat"),targets);
        }
        if(!absent)bytes(prior,Files.readAllBytes(clock));
        else try(var reopened=SavedWorldStart.openWithPlayerPoseContinuity(root)) {
            equal(0L,reopened.localClockStart().clocks().clocks().getFirst().totalTicks());
        }
    }

    private static final class Peer implements PreparedWorldPlay.LocalPeer {
        private static final byte[] EOF=new byte[0];
        private final ArrayBlockingQueue<byte[]> input=new ArrayBlockingQueue<>(8);
        final CountDownLatch writerEntered=new CountDownLatch(1),releaseWriter=new CountDownLatch(1),stopped=new CountDownLatch(1);

        public void acknowledgePreparedSpawn(){}
        public void joined(PlayJoinBootstrap.Bootstrap bootstrap,List<byte[]> beforeChunks){
            var warp=bootstrap.position();
            input.add(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(warp.teleportId(),
                    warp.x(),warp.y(),warp.z(),warp.yaw(),warp.pitch())));
            input.add(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
        }
        public byte[] receive()throws IOException{
            try{var body=input.take();return body==EOF?null:body;}
            catch(InterruptedException stop){Thread.currentThread().interrupt();throw new IOException(stop);}
        }
        public void send(byte[] body)throws IOException{
            var name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,
                    new PacketReader(body).varInt());
            if(!name.equals("chunk_batch_start"))return;
            writerEntered.countDown();
            try{if(!releaseWriter.await(8,TimeUnit.SECONDS))throw new IOException("clock fixture writer did not resume");}
            catch(InterruptedException stop){Thread.currentThread().interrupt();throw new IOException(stop);}
        }
        public void stopReading(){
            if(stopped.getCount()==0)return;
            stopped.countDown();
            input.add(EOF);
        }
    }

    private static byte[] gunzipped(Path path)throws IOException{
        try(var input=new GZIPInputStream(Files.newInputStream(path))){return input.readAllBytes();}
    }
    private static CompoundTag read(Path path)throws IOException{
        return (CompoundTag)NbtCodec.readNamed(gunzipped(path),NbtCodec.DEFAULT_LIMITS).tag();
    }
    private static String hex(byte[] bytes){return HexFormat.of().formatHex(bytes);}
    private static void bytes(byte[] before,byte[] after){equal(true,Arrays.equals(before,after));}
    private static void equal(Object expected,Object got){
        if(!Objects.equals(expected,got))throw new AssertionError("expected "+expected+" got "+got);
    }
}
