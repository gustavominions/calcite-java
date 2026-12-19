package calcite.runtime;

import calcite.game.PlayerEffects;
import calcite.game.PlayerInventory;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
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
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;

import static calcite.wire.MinecraftProtocol.State.CONFIGURATION;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

/** Learns nothing from the client: verifies only tab/seen input, the stored book and a fresh reconnect. */
public final class PreparedSavedRecipeBookTcpTest {
    private static final TcpFrameCodec FRAMES=TcpFrameCodec.uncompressed();
    private static final LoginPackets.Profile PROFILE=new LoginPackets.Profile(new UUID(501,870),"LocalRecipes",List.of());
    private static final int WAIT=8000;

    public static void main(String[] args)throws Exception {
        String registryPath=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        String recipes=System.getenv("CALCITE_TEST_STOCK_RECIPE_EXPORTS");
        if(registryPath==null||recipes==null){
            StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT and CALCITE_TEST_STOCK_RECIPE_EXPORTS");
            return;
        }
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(registryPath));
        var exports=Path.of(recipes);
        var update=PinnedStockRecipeUpdate.compose(PinnedStockRecipeProperties.load(exports.resolve("properties.tsv"),registry),
                PinnedStockStonecutter.load(exports.resolve("stonecutter.tsv")));
        var catalog=PinnedStockRecipeBook.load(exports.resolve("catalog.tsv"));
        var witness=fixture();
        var root=Files.createTempDirectory("calcite-book-loopback");
        try {
            SavedWorldStartTest.setUp(root);
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var nativeStart=(CompoundTag)NbtCodec.readNetwork(witness.get("learned-saved"));
            var prior=new LinkedHashMap<>(nativeStart.children());
            prior.put("XpTotal",new IntTag(31));
            saves.save(PROFILE.id(),PlayerSaveFiles.withPose(new CompoundTag(prior),"minecraft:overworld",
                    new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(90,0)));
            var before=Files.readAllBytes(root.resolve("players/data/"+PROFILE.id()+".dat"));
            exchange(root,registry,update,catalog,witness,"learned",true);
            var saved=saves.load(PROFILE.id()).orElseThrow().data();
            expect(new IntTag(31),saved.children().get("XpTotal"));
            same(witness.get("seen-saved"),NbtCodec.writeNetwork(new CompoundTag(
                    Map.of("recipeBook",saved.children().get("recipeBook")))));
            same(before,Files.readAllBytes(root.resolve("players/data/"+PROFILE.id()+".dat_old")));
            exchange(root,registry,update,catalog,witness,"seen",false);
        }finally {
            try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
        System.out.println("Prepared recipe settings and seen: actual encrypted TCP save/reconnect matches original NBT and Play bodies");
    }

    private static void exchange(Path root,PinnedVanillaRegistrySnapshot registry,PinnedStockRecipeUpdate update,
            PinnedStockRecipeBook catalog,Map<String,byte[]> fixture,String state,boolean change)throws Exception {
        try(var workers=Executors.newVirtualThreadPerTaskExecutor();
                var launcher=PreparedLoopbackLauncher.bind(PreparedLoopbackLauncher.Family.IPV4,0,WAIT,WAIT);
                var socket=new Socket()) {
            var rate=new TickRate();
            var policy=new PreparedLoopbackService.Policy("recipes-test",new UUID(0,4),TcpFrameCodec.DISABLED,true,rate,
                    ()->17,()->701,300,Duration.ofSeconds(8));
            var empty=PlayLevelInfoPackets.Stack.empty();
            var defaultRecipes=PreparedJoinPresentationTest.recipes();
            var run=workers.submit(()->PreparedLoopbackService.runWithSavedRecipes(launcher,root,registry,(name,digest,peer)->{
                    expect(PROFILE.name(),name); expect(true,peer.isLoopbackAddress()); return Optional.of(PROFILE);
                },policy,(ack,placed)->new PreparedJoinPresentation.OwnerView(new WireServer.Status(1,0,"Recipes fixture"),
                        0,2,0,rate.snapshot(),defaultRecipes,PlayerEffectPresentation.capture(PlayerEffects.read(placed.savedData()),
                        List.of(),false,false),new Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,1,
                        Collections.nCopies(PlayerInventory.MENU_SLOTS,empty),empty)),owner->true,update,catalog));
            socket.connect(launcher.boundAddress(),WAIT);
            socket.setSoTimeout(WAIT);
            InputStream in=socket.getInputStream();
            OutputStream out=socket.getOutputStream();
            send(out,new MinecraftProtocol.Handshake(779,"localhost",launcher.boundAddress().getPort(),
                    MinecraftProtocol.Intent.LOGIN).encode());
            send(out,LoginPackets.writeHello(new LoginPackets.Hello(PROFILE.name(),new UUID(0,8))));
            var challenge=LoginPackets.readServerKey(read(in));
            var key=SessionCrypto.generateKey();
            var keys=SessionCrypto.derive(779,challenge.salt(),true,false,key,PROFILE.name(),challenge.publicKey(),challenge.serverId());
            send(out,LoginPackets.writeClientKey(new LoginPackets.ClientKey(key.getPublic().getEncoded(),keys.integrityDigest())));
            expect(LoginPackets.ENCRYPTION,LoginPackets.readApplyOptions(read(in)));
            send(out,LoginPackets.writeOptionsApplied());
            in=new CipherInputStream(in,keys.cipher(true,false));
            out=new CipherOutputStream(out,keys.cipher(false,true));
            expect(PROFILE,LoginPackets.readFinished(read(in)).profile());
            send(out,LoginPackets.writeLoginAcknowledged());
            ConfigurationPackets.readCustomPayload(CLIENTBOUND,read(in));
            ConfigurationPackets.readEnabledFeatures(read(in));
            send(out,ConfigurationPackets.writeKnownPacks(SERVERBOUND,ConfigurationPackets.readKnownPacks(CLIENTBOUND,read(in))));
            int finish=PacketRegistry.id(CONFIGURATION,CLIENTBOUND,"finish_configuration");
            boolean ready=false;
            for(int i=0;i<128&&!ready;i++)ready=new PacketReader(read(in)).varInt()==finish;
            expect(true,ready);
            send(out,ConfigurationPackets.acceptedFinish());
            var join=new ArrayList<byte[]>();
            for(int i=0;i<22;i++)join.add(read(in));
            same(update.body(),join.get(4));
            same(fixture.get(state+"-settings"),join.get(7));
            same(fixture.get(state+"-add"),join.get(8));
            var pos=PlayJoinBootstrap.readPosition(join.get(9));
            send(out,PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(pos.teleportId(),pos.x(),pos.y(),
                    pos.z(),pos.yaw(),pos.pitch())));
            send(out,PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            if(change) {
                send(out,PlayRecipeBookPackets.writeSeen(new PlayRecipeBookPackets.Seen(Integer.MAX_VALUE)));
                send(out,PlayRecipeBookPackets.writeChange(new PlayRecipeBookPackets.ChangeSettings(
                        PlayRecipeBookPackets.Tab.SMOKER,new PlayRecipePackets.BookTab(false,true))));
                send(out,PlayRecipeBookPackets.writeSeen(new PlayRecipeBookPackets.Seen(1473)));
                send(out,PlayRecipeBookPackets.writeSeen(new PlayRecipeBookPackets.Seen(1473)));
            }
            socket.shutdownOutput();
            for(byte[] body;(body=FRAMES.read(in))!=null;){
                String name=PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(body).varInt());
                if(name.startsWith("recipe_book_"))throw new AssertionError("recipe settings or seen unexpectedly sent "+name);
            }
            expect(true,run.get(8,TimeUnit.SECONDS).poseSaved());
        }
    }

    private static Map<String,byte[]> fixture()throws IOException {
        var rows=new HashMap<String,byte[]>();
        try(var in=Objects.requireNonNull(PreparedSavedRecipeBookTcpTest.class.getResourceAsStream(
                "/calcite/wire/saved-learned-recipe-book-779.tsv"))) {
            for(var row:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().skip(1).toList()){
                var fields=row.split("\t");
                rows.put(fields[0],HexFormat.of().parseHex(fields[1]));
            }
        }
        return rows;
    }

    private static byte[] read(InputStream in)throws IOException {
        var bytes=FRAMES.read(in); if(bytes==null)throw new EOFException("missing recipe fixture packet");
        return bytes;
    }
    private static void send(OutputStream out,byte[] bytes)throws IOException {FRAMES.write(out,bytes);out.flush();}
    private static void same(byte[] expected,byte[] actual) {
        if(!Arrays.equals(expected,actual))throw new AssertionError("expected "+HexFormat.of().formatHex(expected)
                +", got "+HexFormat.of().formatHex(actual));
    }
    private static void expect(Object expected,Object actual) {
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
}
