package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.game.PlayerEffects;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlayWorldPackets;
import calcite.wire.PlayerEffectPresentation;
import calcite.wire.PreparedLoopbackLauncher;
import calcite.wire.PreparedVerifiedSpawnTest;
import calcite.wire.TcpFrameCodec;
import calcite.wire.WireServer;
import calcite.world.PreparedOverworldEnvironment.Levels;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.io.Closeable;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class PreparedLoopbackServiceTest {
    private static final Vec3 ORIGINAL=new Vec3(8.5,64,8.5),MOVED=new Vec3(8.375,64,8.625);
    private static final UUID ID=new UUID(501,832);
    private static final LoginPackets.Profile PROFILE=new LoginPackets.Profile(ID,"LocalFixture",List.of());
    private static final Result BEFORE=new Result(PROFILE,ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    private static final Result AFTER=new Result(PROFILE,new ConfigurationPackets.ClientInformation("pt_br",(byte)2,
            ConfigurationPackets.ChatVisibility.FULL,true,64,ConfigurationPackets.MainHand.RIGHT,false,false,
            ConfigurationPackets.ParticleStatus.ALL),Optional.of("fixture"),true);
    private static final TcpFrameCodec FRAMES=TcpFrameCodec.uncompressed();
    private static final int WAIT=6;

    public static void main(String[] args)throws Exception {
        String export=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(export==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(export));
        var root=Files.createTempDirectory("calcite-loopback-service");
        try {
            SavedWorldStartTest.setUp(root);
            var playerDir=root.resolve("players/data");
            var saves=new PlayerSaveFiles(playerDir,Clock.systemUTC());
            saves.save(ID,PlayerSaveFiles.withPose(null,"minecraft:overworld",
                    new SavedPlayerPosition.Position(ORIGINAL.x(),ORIGINAL.y(),ORIGINAL.z()),new SavedPlayerPosition.Rotation(90,0)));
            var player=playerDir.resolve(ID+".dat");
            byte[] original=Files.readAllBytes(player);
            preLoginEof(root,registry);
            expect(true,Arrays.equals(original,Files.readAllBytes(player)));
            exercise(root,registry,player,original,true);
            expect(true,Arrays.equals(original,Files.readAllBytes(player)));
            expect(false,Files.exists(playerDir.resolve(ID+".dat_old")));
            exercise(root,registry,player,original,false);
            try(var reopened=SavedWorldStart.open(root)) {
                var parsed=SavedPlayerPosition.read(saves.load(ID).orElseThrow().data());
                expect(Optional.of(new SavedPlayerPosition.Position(MOVED.x(),MOVED.y(),MOVED.z())),parsed.position());
                expect(Optional.of(new SavedPlayerPosition.Rotation(31,-9)),parsed.rotation());
                expect(true,Arrays.equals(original,Files.readAllBytes(playerDir.resolve(ID+".dat_old"))));
            }
            refusesSavedEffects(Files.createDirectory(root.resolve("effects")),registry);
        }finally{
            try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
        System.out.println("Prepared service: one verified fixture owner, clean writer drain/reopen and no write on failure");
    }

    private static void preLoginEof(Path root,PinnedVanillaRegistrySnapshot registry)throws Exception {
        try(var workers=Executors.newVirtualThreadPerTaskExecutor();
                var launcher=PreparedLoopbackLauncher.bind(PreparedLoopbackLauncher.Family.IPV4,0,3000,3000);
                var client=new Socket()) {
            var ids=new AtomicInteger();
            var run=workers.submit(()->PreparedLoopbackService.run(launcher,root,registry,
                    (name,digest,peer)->{throw new AssertionError("fixture reached verifier");},policy(ids),
                    (ack,placed)->{throw new AssertionError("fixture reached presentation");},owner->true));
            client.connect(launcher.boundAddress(),3000);
            client.setSoTimeout(3000);
            FRAMES.write(client.getOutputStream(),new MinecraftProtocol.Handshake(MinecraftProtocol.PROTOCOL_VERSION,
                    "localhost",launcher.boundAddress().getPort(),MinecraftProtocol.Intent.LOGIN).encode());
            client.shutdownOutput();
            fails(run,"connection closed during login/configuration");
            expect(-1,client.getInputStream().read());
            expect(0,ids.get());
        }
    }

    private static void exercise(Path root,PinnedVanillaRegistrySnapshot registry,Path player,byte[] historical,boolean writerFails)throws Exception {
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);var clientIn=new PipedInputStream(1<<18);
                var serverOut=new PipedOutputStream(clientIn);var serverIn=new PipedInputStream(4096);
                var clientOut=new PipedOutputStream(serverIn);var fixture=Executors.newVirtualThreadPerTaskExecutor()) {
            var ids=new AtomicInteger();
            var policy=policy(ids);
            var released=new CountDownLatch(1);
            var writerWaiting=new CountDownLatch(1);
            var stoppedInput=new CountDownLatch(1);
            var recipes=PreparedJoinPresentationTest.recipes();
            var advertised=new WireServer.Status(1,0,"Local fixture");
            var wireOutput=new FilterOutputStream(serverOut) {
                private int sent;
                @Override public void flush()throws IOException {
                    super.flush();
                    if(++sent==25) {
                        writerWaiting.countDown();
                        await(released);
                        if(writerFails)throw new IOException("fixture writer failed");
                    }
                }
            };
            var peer=fixture.submit(()->drive(world,registry,policy,(ack,placed)->{
                expect(true,ack==AFTER);
                var data=placed.savedData();
                var effects=PlayerEffectPresentation.capture(PlayerEffects.read(data),
                        PlayerEffectPresentation.readSavedPostIds(data.children().get("post_effects")),false,false);
                var stock=StockPlayerSlots.restore(data);
                var slots=new ArrayList<PlayLevelInfoPackets.Stack>(PlayerInventory.MENU_SLOTS);
                for(int i=0;i<PlayerInventory.MENU_SLOTS;i++) {
                    var item=stock.menuSlot(i);
                    slots.add(item==null?PlayLevelInfoPackets.Stack.empty():new PlayLevelInfoPackets.Stack(item.count(),item.item()));
                }
                return new PreparedJoinPresentation.OwnerView(advertised,0,2,0,policy.rate().snapshot(),recipes,effects,
                        new Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,1,slots,PlayLevelInfoPackets.Stack.empty()));
            },owner->!owner.snapshot().orElseThrow().position().equals(MOVED),setup->{
                try(serverIn;serverOut) {
                    PreparedVerifiedSpawnTest.runPostVerifierFixture(setup,BEFORE,AFTER,serverIn,wireOutput,()->{
                        clientOut.close();stoppedInput.countDown();
                    },true);
                }
            },()->{serverIn.close();serverOut.close();}));
            try {
                var join=new ArrayList<byte[]>();
                for(int i=0;i<22;i++)join.add(Objects.requireNonNull(FRAMES.read(clientIn)));
                expect(1,ids.get());
                var warp=PlayJoinBootstrap.readPosition(join.get(9));
                FRAMES.write(clientOut,PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(warp.teleportId(),
                        warp.x(),warp.y(),warp.z(),warp.yaw(),warp.pitch())));
                FRAMES.write(clientOut,PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                clientOut.flush();
                PlayWorldPackets.readBatchStart(FRAMES.read(clientIn));
                Objects.requireNonNull(FRAMES.read(clientIn));
                expect(1,PlayWorldPackets.readBatchFinish(FRAMES.read(clientIn)));
                await(writerWaiting);
                FRAMES.write(clientOut,PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(
                        MOVED.x(),MOVED.y(),MOVED.z(),31,-9,1)));
                FRAMES.write(clientOut,PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                clientOut.flush();
                await(stoppedInput);
                expect(false,peer.isDone());
                expect(true,Arrays.equals(historical,Files.readAllBytes(player)));
                try(var other=SavedWorldStart.open(root)){throw new AssertionError("world lease released during writer drain");}
                catch(IOException busy){expect("world session.lock is already held",busy.getMessage());}
            }finally{released.countDown();}
            if(writerFails){fails(peer,"fixture writer failed");return;}
            var result=peer.get(WAIT,TimeUnit.SECONDS);
            expect(true,result.poseSaved());
        }
    }

    private static PreparedLoopbackService.Policy policy(AtomicInteger ids) {
        return new PreparedLoopbackService.Policy("fixture",new UUID(0,1),TcpFrameCodec.DISABLED,false,new TickRate(),()->17,
                ids::incrementAndGet,120,Duration.ofSeconds(WAIT));
    }

    private static void refusesSavedEffects(Path root,PinnedVanillaRegistrySnapshot registry)throws Exception {
        SavedWorldStartTest.setUp(root);
        var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var regen=new CompoundTag(Map.of("id",new StringTag("minecraft:regeneration"),"duration",new IntTag(50)));
        var data=new CompoundTag(Map.of("active_effects",new ListTag(10,List.of(regen))));
        players.save(ID,PlayerSaveFiles.withPose(data,"minecraft:overworld",
                new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(90,0)));
        var path=root.resolve("players/data/"+ID+".dat");
        byte[] original=Files.readAllBytes(path);
        var policy=policy(new AtomicInteger());
        var recipes=PreparedJoinPresentationTest.recipes();
        var empty=PlayLevelInfoPackets.Stack.empty();
        var effects=PlayerEffectPresentation.capture(PlayerEffects.read(new CompoundTag(Map.of())),List.of(),false,false);
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root)) {
            try {
                drive(world,registry,policy,(ack,placed)->new PreparedJoinPresentation.OwnerView(
                                new WireServer.Status(1,0,"Local fixture"),0,2,0,policy.rate().snapshot(),recipes,effects,
                                new Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,1,
                                Collections.nCopies(PlayerInventory.MENU_SLOTS,empty),empty)),owner->true,
                        setup->PreparedVerifiedSpawnTest.runPostVerifierFixture(setup,BEFORE,AFTER,InputStream.nullInputStream(),
                                new OutputStream(){@Override public void write(int value){throw new AssertionError("unsupported join sent Play");}},
                                ()->{},true),()->{});
                throw new AssertionError("saved active effect accepted without an owner");
            }catch(IOException refusal){expect("pose-only loopback has no active effect owner",refusal.getMessage());}
        }
        expect(true,Arrays.equals(original,Files.readAllBytes(path)));
    }

    private static PreparedLoopbackService.Completion drive(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,
            PreparedLoopbackService.Policy policy,PreparedJoinPresentation.OwnerSource source,PreparedLoopbackService.AfterTick step,
            PreparedLoopbackService.VerifyAndPlay scripted,Closeable abort)throws Exception {
        var method=PreparedLoopbackService.class.getDeclaredMethod("drive",SavedWorldStart.class,
                PinnedVanillaRegistrySnapshot.class,PreparedLoopbackService.Policy.class,PreparedJoinPresentation.OwnerSource.class,
                PreparedLoopbackService.AfterTick.class,PreparedLoopbackService.VerifyAndPlay.class,Closeable.class);
        expect(true,Modifier.isPrivate(method.getModifiers()));
        method.setAccessible(true);
        try{return (PreparedLoopbackService.Completion)method.invoke(null,world,registry,policy,source,step,scripted,abort);}
        catch(InvocationTargetException wrapped){
            if(wrapped.getCause() instanceof Exception failure)throw failure;
            throw new AssertionError(wrapped.getCause());
        }
    }

    private static void await(CountDownLatch gate)throws IOException {
        try { if(!gate.await(WAIT,TimeUnit.SECONDS))throw new IOException("fixture wait timed out"); }
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("fixture interrupted",interrupted);}
    }

    private static void fails(Future<?> future,String reason)throws Exception {
        try{future.get(WAIT,TimeUnit.SECONDS);throw new AssertionError("fixture failure was lost");}
        catch(ExecutionException failed){
            if(!(failed.getCause() instanceof IOException io)||!Objects.equals(reason,io.getMessage()))throw failed;
        }
    }

    private static void expect(Object expected,Object actual) {
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
}
