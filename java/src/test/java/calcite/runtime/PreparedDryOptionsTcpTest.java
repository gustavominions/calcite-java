package calcite.runtime;

import calcite.game.PlayerEffects;
import calcite.game.PlayerHeldInput;
import calcite.game.PlayerInventory;
import calcite.game.PlayerPose;
import calcite.game.Vec3;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.world.PreparedOverworldEnvironment.Levels;
import calcite.world.SavedWorldStartTest;
import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;

import static calcite.wire.MinecraftProtocol.State.CONFIGURATION;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

/** Encrypted and compressed ordinary stock-like settings, loaded, walking and liveness transcript. */
public final class PreparedDryOptionsTcpTest {
    private static final LoginPackets.Profile PROFILE=new LoginPackets.Profile(
            UUID.fromString("01234567-89ab-cdef-fedc-ba9876543210"),"DryOptions",List.of());
    private static final Vec3 MOVED=new Vec3(8.375,64,8.625);
    private static final int THRESHOLD=128, WAIT=22000;

    public static void main(String[] args)throws Exception {
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(asset));
        var root=Files.createTempDirectory("calcite-dry-options");
        try {
            SavedWorldStartTest.setUp(root);
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(PROFILE.id(),PlayerSaveFiles.withPose(null,"minecraft:overworld",
                    new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(90,0)));
            var stats=Files.createDirectories(root.resolve("players/stats")).resolve(PROFILE.id()+".json");
            String original="{\"DataVersion\":2709,\"stats\":{\"minecraft:custom\":{\"play_one_minute\":19}}}";
            Files.writeString(stats,original);
            String other="{\"DataVersion\":5141,\"stats\":{\"minecraft:custom\":{\"minecraft:jump\":41}}}";
            Files.writeString(stats.resolveSibling("other_player.json"),other);
            exercise(root,registry,saves,false);
            exercise(root,registry,saves,true);
            expect(original,Files.readString(stats));
            expect(other,Files.readString(stats.resolveSibling("other_player.json")));
        }finally {
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("Prepared dry options: authenticated encrypted/compressed settings and crouch, keepalive, verified clean rejoin");
    }

    private static void exercise(Path root,PinnedVanillaRegistrySnapshot registry,PlayerSaveFiles saves,boolean reconnect)
            throws Exception {
        var crouched=new CountDownLatch(1);
        var moved=new CountDownLatch(1);
        try(var workers=Executors.newVirtualThreadPerTaskExecutor();
                var launcher=PreparedLoopbackLauncher.bind(PreparedLoopbackLauncher.Family.IPV4,0,WAIT,WAIT);
                var socket=new Socket()) {
            var rate=new TickRate();
            var policy=new PreparedLoopbackService.Policy("dry-options-test",new UUID(0,10),THRESHOLD,true,
                    rate,()->17,()->301,520,Duration.ofSeconds(8));
            var empty=PlayLevelInfoPackets.Stack.empty();
            var recipes=PreparedJoinPresentationTest.recipes();
            var run=workers.submit(()->PreparedLoopbackService.runWithDryWalkingAndOptions(launcher,root,registry,
                    (name,digest,peer)->{expect(PROFILE.name(),name);expect(true,peer.isLoopbackAddress());return Optional.of(PROFILE);},
                    policy,(ack,placed)->new PreparedJoinPresentation.OwnerView(new WireServer.Status(1,0,"Prepared dry options"),
                            0,2,0,rate.snapshot(),recipes,PlayerEffectPresentation.capture(PlayerEffects.read(placed.savedData()),
                            List.of(),false,false),new Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,1,
                            Collections.nCopies(PlayerInventory.MENU_SLOTS,empty),empty)),owner->{
                        var snap=owner.snapshot().orElseThrow();
                        if(snap.loaded()&&snap.profile().body().pose()==PlayerPose.CROUCHING)crouched.countDown();
                        if(snap.loaded()&&snap.profile().body().pose()==PlayerPose.STANDING&&snap.position().equals(MOVED))
                            moved.countDown();
                        return true;
                    }));
            socket.connect(launcher.boundAddress(),WAIT);
            socket.setSoTimeout(WAIT);
            var peer=new Peer(socket);
            peer.join(launcher.boundAddress().getPort(),reconnect);
            var pos=peer.position;
            expect(reconnect?MOVED:new Vec3(8.5,64,8.5),new Vec3(pos.x(),pos.y(),pos.z()));
            expect(!reconnect,peer.hat);
            peer.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(pos.teleportId(),pos.x(),pos.y(),
                    pos.z(),pos.yaw(),pos.pitch())));
            peer.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            peer.until("chunk_batch_finished");
            var request=PlayRespawnPackets.writeClientCommand(PlayRespawnPackets.ClientCommand.REQUEST_STATS);
            peer.send(request);
            var playTime=StatisticRegistry.VANILLA_26_4_1.find("minecraft:custom","minecraft:play_time").orElseThrow();
            expect(List.of(new PlayStatsPackets.Stat(PlayStatsPackets.Kind.CUSTOM,playTime.value(),19)),
                    PlayStatsPackets.readAward(peer.until("award_stats")).stats());
            peer.send(request);
            expect(List.of(),PlayStatsPackets.readAward(peer.until("award_stats")).stats());
            if(reconnect) {
                peer.send(ConnectionPackets.latency(SERVERBOUND,Long.MIN_VALUE));
                expect(Long.MIN_VALUE,ConnectionPackets.readLatency(CLIENTBOUND,peer.until("pong_response")));
            } else {
                var latency=latencyWitness();
                peer.send(latency.get(10));
                same(latency.get(11),peer.until("pong_response"));
                peer.send(ConnectionPackets.latency(SERVERBOUND,Long.MAX_VALUE));
                expect(Long.MAX_VALUE,ConnectionPackets.readLatency(CLIENTBOUND,peer.until("pong_response")));
            }
            if(!reconnect) {
                peer.send(nativeBody("r near"));
                peer.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Input(PlayerHeldInput.SHIFT)));
                if(!crouched.await(3,TimeUnit.SECONDS))throw new AssertionError("dry input did not crouch this owner");
                same(nativeBody("h near"),peer.until("player_info_update"));
                same(nativeBody("m near"),peer.until("set_entity_data"));
                peer.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(MOVED.x(),MOVED.y(),MOVED.z(),31,-9,1)));
                peer.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                peer.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Input(0)));
                if(!moved.await(3,TimeUnit.SECONDS))throw new AssertionError("dry movement did not commit on the same owner");
                long challenge=ConnectionKeepAlive.challenge(PLAY,CLIENTBOUND,peer.until("keep_alive"));
                peer.send(ConnectionKeepAlive.packet(PLAY,SERVERBOUND,challenge));
                // A fresh options request after the echo confirms the same owner kept accepting packets.
                var initial=ConfigurationPackets.readClientInformation(nativeBody("c initial"));
                peer.send(PlayClientInformationPacket.write(initial));
                expect(true,PlayPlayerListPacket.readUpdate(peer.until("player_info_update")).entries().getFirst().hat());
            }
            socket.shutdownOutput();
            for(byte[] packet;(packet=peer.frames.read(peer.in))!=null;)peer.observe(packet,false);
            expect(true,run.get(8,TimeUnit.SECONDS).poseSaved());
            expect(Optional.of(new SavedPlayerPosition.Position(MOVED.x(),MOVED.y(),MOVED.z())),
                    SavedPlayerPosition.read(saves.load(PROFILE.id()).orElseThrow().data()).position());
        }
    }

    private static final class Peer {
        TcpFrameCodec frames=TcpFrameCodec.uncompressed();
        InputStream in;
        OutputStream out;
        PlayJoinBootstrap.PlayerPosition position;
        boolean hat;

        Peer(Socket socket)throws IOException { in=socket.getInputStream();out=socket.getOutputStream(); }

        void join(int port,boolean reconnect)throws Exception {
            send(new MinecraftProtocol.Handshake(779,"localhost",port,MinecraftProtocol.Intent.LOGIN).encode());
            send(LoginPackets.writeHello(new LoginPackets.Hello(PROFILE.name(),new UUID(0,11))));
            var challenge=LoginPackets.readServerKey(read());
            var key=SessionCrypto.generateKey();
            var keys=SessionCrypto.derive(779,challenge.salt(),true,false,key,PROFILE.name(),challenge.publicKey(),challenge.serverId());
            send(LoginPackets.writeClientKey(new LoginPackets.ClientKey(key.getPublic().getEncoded(),keys.integrityDigest())));
            expect(LoginPackets.ENCRYPTION,LoginPackets.readApplyOptions(read()));
            send(LoginPackets.writeOptionsApplied());
            in=new CipherInputStream(in,keys.cipher(true,false));
            out=new CipherOutputStream(out,keys.cipher(false,true));
            expect(THRESHOLD,LoginPackets.readCompression(read()));
            expect(PROFILE,LoginPackets.readFinished(read()).profile());
            send(LoginPackets.writeLoginAcknowledged());
            frames=new TcpFrameCodec(THRESHOLD);
            ConfigurationPackets.readCustomPayload(CLIENTBOUND,read());
            ConfigurationPackets.readEnabledFeatures(read());
            var packs=ConfigurationPackets.readKnownPacks(CLIENTBOUND,read());
            if(!reconnect)send(nativeBody("c initial"));
            send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,packs));
            int finish=PacketRegistry.id(CONFIGURATION,CLIENTBOUND,"finish_configuration");
            boolean ready=false;
            for(int i=0;i<128&&!ready;i++)ready=new PacketReader(read()).varInt()==finish;
            expect(true,ready);
            send(ConfigurationPackets.acceptedFinish());
            for(int i=0;i<22;i++){
                var body=read();
                switch(name(body)){
                    case "player_position" -> position=PlayJoinBootstrap.readPosition(body);
                    case "player_info_update" -> {
                        var update=PlayPlayerListPacket.readUpdate(body);
                        if(!update.entries().isEmpty()){
                            expect(PROFILE.id(),update.entries().getFirst().id());
                            hat=update.entries().getFirst().hat();
                        }
                    }
                    default -> {}
                }
            }
            Objects.requireNonNull(position,"missing prepared placement");
        }

        byte[] until(String expected)throws IOException {
            for(int i=0;i<2048;i++){
                var p=read();
                if(observe(p,true).equals(expected))return p;
            }
            throw new AssertionError("missing "+expected);
        }

        String observe(byte[] body,boolean respond)throws IOException {
            String name=name(body);
            if(name.equals("disconnect"))throw new AssertionError("prepared route disconnected during stock-like play");
            if(name.equals("chunk_batch_finished")){
                if(PlayWorldPackets.readBatchFinish(body)<1)throw new AssertionError("empty prepared chunk batch");
                if(respond)send(PlayWorldPackets.writeBatchAcknowledged(30));
            }
            return name;
        }

        byte[] read()throws IOException {
            var body=frames.read(in);
            if(body==null)throw new EOFException("missing expected packet");
            return body;
        }
        void send(byte[] body)throws IOException {frames.write(out,body);out.flush();}
    }

    private static String name(byte[] body)throws ProtocolException {
        return PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(body).varInt());
    }
    private static byte[] nativeBody(String name)throws IOException {
        try(var in=Objects.requireNonNull(PreparedDryOptionsTcpTest.class.getResourceAsStream("/calcite/wire/client-information-779.txt"))){
            String row=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines()
                    .filter(line->line.startsWith(name+" ")).findFirst().orElseThrow();
            return HexFormat.of().parseHex(row.substring(name.length()+1));
        }
    }
    private static List<byte[]> latencyWitness()throws IOException {
        try(var in=Objects.requireNonNull(PreparedDryOptionsTcpTest.class.getResourceAsStream("/wire/connection-packets-779.hex"))){
            return new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().map(HexFormat.of()::parseHex).toList();
        }
    }
    private static void expect(Object expected,Object actual) {
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
    private static void same(byte[] expected,byte[] actual) {
        if(!Arrays.equals(expected,actual))throw new AssertionError("expected "+HexFormat.of().formatHex(expected)+
                ", got "+HexFormat.of().formatHex(actual));
    }
}
