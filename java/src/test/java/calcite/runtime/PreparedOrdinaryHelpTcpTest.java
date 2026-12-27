package calcite.runtime;

import calcite.game.PlayerEffects;
import calcite.game.PlayerInventory;
import calcite.test.StandaloneSkip;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlayerEffectPresentation;
import calcite.wire.PreparedLoopbackLauncher;
import calcite.wire.SessionCrypto;
import calcite.wire.TcpFrameCodec;
import calcite.wire.WireServer;
import calcite.world.PreparedOverworldEnvironment.Levels;
import calcite.world.SavedWorldStartTest;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

/** Uses the actual prepared encrypted loopback listener and an injected local identity authority. */
public final class PreparedOrdinaryHelpTcpTest {
    private static final TcpFrameCodec FRAMES=TcpFrameCodec.uncompressed();
    private static final int TIMEOUT_MILLIS=8000;

    public static void main(String[] args)throws Exception {
        String export=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(export==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(export));
        var root=Files.createTempDirectory("calcite-loopback-help");
        try {
            SavedWorldStartTest.setUp(root);
            var profile=new LoginPackets.Profile(new UUID(501,851),"LocalHelp",List.of());
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            saves.save(profile.id(),PlayerSaveFiles.withPose(null,"minecraft:overworld",
                    new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(90,0)));
            exercise(root,registry,profile);
        }finally {
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);}
        }
        System.out.println("Prepared encrypted loopback delivers exact projected native help feedback, random/trigger and omitted signed-root refusals, then drains");
    }

    private static void exercise(Path root,PinnedVanillaRegistrySnapshot registry,LoginPackets.Profile profile)throws Exception {
        try(var workers=Executors.newVirtualThreadPerTaskExecutor();
                var launcher=PreparedLoopbackLauncher.bind(PreparedLoopbackLauncher.Family.IPV4,0,TIMEOUT_MILLIS,TIMEOUT_MILLIS);
                var client=new Socket()){
            var rate=new TickRate();
            var policy=new PreparedLoopbackService.Policy("help-test",new UUID(0,1),TcpFrameCodec.DISABLED,true,
                    rate,()->17,()->700,300,Duration.ofSeconds(8));
            var empty=PlayLevelInfoPackets.Stack.empty();
            var recipes=PreparedJoinPresentationTest.recipes();
            var result=workers.submit(()->PreparedLoopbackService.run(launcher,root,registry,(name,digest,peer)->{
                    expect(profile.name(),name);expect(true,peer.isLoopbackAddress());return Optional.of(profile);
                },policy,(ack,placed)->new PreparedJoinPresentation.OwnerView(new WireServer.Status(1,0,"Help fixture"),
                        0,2,0,rate.snapshot(),recipes,PlayerEffectPresentation.capture(PlayerEffects.read(placed.savedData()),
                        List.of(),false,false),new Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,1,
                        Collections.nCopies(PlayerInventory.MENU_SLOTS,empty),empty)),owner->true));
            client.connect(launcher.boundAddress(),TIMEOUT_MILLIS);
            client.setSoTimeout(TIMEOUT_MILLIS);
            var in=client.getInputStream();
            var out=client.getOutputStream();
            send(out,new MinecraftProtocol.Handshake(779,"localhost",launcher.boundAddress().getPort(),
                    MinecraftProtocol.Intent.LOGIN).encode());
            send(out,LoginPackets.writeHello(new LoginPackets.Hello(profile.name(),new UUID(0,2))));
            var challenge=LoginPackets.readServerKey(read(in));
            expect(true,challenge.shouldAuthenticate());
            var key=SessionCrypto.generateKey();
            var keys=SessionCrypto.derive(779,challenge.salt(),true,false,key,profile.name(),challenge.publicKey(),challenge.serverId());
            send(out,LoginPackets.writeClientKey(new LoginPackets.ClientKey(key.getPublic().getEncoded(),keys.integrityDigest())));
            expect(LoginPackets.ENCRYPTION,LoginPackets.readApplyOptions(read(in)));
            send(out,LoginPackets.writeOptionsApplied());
            in=new CipherInputStream(in,keys.cipher(true,false));
            out=new CipherOutputStream(out,keys.cipher(false,true));
            expect(profile,LoginPackets.readFinished(read(in)).profile());
            send(out,LoginPackets.writeLoginAcknowledged());
            ConfigurationPackets.readCustomPayload(CLIENTBOUND,read(in));
            ConfigurationPackets.readEnabledFeatures(read(in));
            var packs=ConfigurationPackets.readKnownPacks(CLIENTBOUND,read(in));
            send(out,ConfigurationPackets.writeKnownPacks(SERVERBOUND,packs));
            boolean ready=false;
            for(int i=0;i<128&&!ready;i++)
                ready=name(MinecraftProtocol.State.CONFIGURATION,read(in)).equals("finish_configuration");
            expect(true,ready);
            send(out,ConfigurationPackets.acceptedFinish());
            PlayJoinBootstrap.PlayerPosition pos=null;
            for(int i=0;i<22;i++){
                var body=read(in);
                if(name(MinecraftProtocol.State.PLAY,body).equals("player_position"))pos=PlayJoinBootstrap.readPosition(body);
            }
            Objects.requireNonNull(pos,"missing prepared placement");
            send(out,PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(pos.teleportId(),pos.x(),pos.y(),
                    pos.z(),pos.yaw(),pos.pitch())));
            send(out,PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            var expected=new ArrayList<>(PreparedOrdinaryHelpTest.projectedFeedback());
            var replies=new ArrayList<String>();
            // Bound the first burst by the existing prepared input queue.
            // Its last (unknown help) reply proves all earlier requests
            // were processed before the additional negative/trigger cases.
            for (String command : List.of("help","help random","help list uuids","help bogus"))
                send(out,PreparedOrdinaryHelpTest.command(command));
            readReplies(in,replies,expected.size());
            expect(expected,replies);
            // The pinned native bare trigger usage is exactly what its
            // targeted help returns; the two nonprojected signed roots
            // must instead return the same original translated failure.
            String trigger=expected.stream().filter(hex->{
                try{return calcite.wire.PlayChatPresentation.decodeSystem(HexFormat.of().parseHex(hex)).content()
                            .equals(new calcite.wire.NbtCodec.StringTag("/trigger <objective> [add|set]"));}
                catch(IOException bad){throw new java.io.UncheckedIOException(bad);}
            }).findFirst().orElseThrow();
            String failed=expected.getLast();expected.add(trigger);expected.add(failed);expected.add(failed);
            for(String command:List.of("help trigger","help msg","help me"))send(out,PreparedOrdinaryHelpTest.command(command));
            readReplies(in,replies,expected.size());
            // EOF drains any remaining replies. A leaf or omitted root
            // incorrectly emitting extra feedback is still visible.
            client.shutdownOutput();
            for(byte[] body;(body=FRAMES.read(in))!=null;)
                if(name(MinecraftProtocol.State.PLAY,body).equals("system_chat"))replies.add(HexFormat.of().formatHex(body));
            expect(expected,replies);
            result.get(8,TimeUnit.SECONDS);
        }
    }

    private static void readReplies(InputStream in,List<String> replies,int count)throws IOException{
        while(replies.size()<count){
            var body=read(in);
            if(name(MinecraftProtocol.State.PLAY,body).equals("system_chat"))replies.add(HexFormat.of().formatHex(body));
        }
    }

    private static byte[] read(InputStream in)throws IOException {
        var body=FRAMES.read(in);
        if(body==null)throw new EOFException("missing fixture packet");
        return body;
    }
    private static String name(MinecraftProtocol.State state,byte[] packet)throws IOException {
        return PacketRegistry.name(state,CLIENTBOUND,new PacketReader(packet).varInt());
    }
    private static void send(OutputStream out,byte[] packet)throws IOException {FRAMES.write(out,packet);out.flush();}
    private static void expect(Object expected,Object actual) {
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
}
