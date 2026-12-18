package calcite.wire;

import calcite.runtime.JoinWirePrefix;
import calcite.runtime.PinnedJoinWire;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.SavedPlayerPosition;
import calcite.world.BlockPos;
import calcite.world.ChunkPos;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

public final class PinnedPlayMetadataTest {
    static final UUID VERIFIED=new UUID(0,2), OTHER=new UUID(0,0x77);
    static final String OVERWORLD="minecraft:overworld", DEEP="fixture:deep";
    private static final BlockPos WORLD_SPAWN=new BlockPos(12,65,15);
    private static final List<PinnedJoinWire.NamedDimension> DIMENSIONS=List.of(
            new PinnedJoinWire.NamedDimension(OVERWORLD,"overworld",63,PlayJoinPackets.Difficulty.NORMAL,true,false),
            new PinnedJoinWire.NamedDimension("the_end","the_end",0,PlayJoinPackets.Difficulty.EASY,false,true),
            new PinnedJoinWire.NamedDimension(DEEP,"the_nether",32,PlayJoinPackets.Difficulty.HARD,false,false));
    private static final List<PinnedJoinWire.NamedClock> CLOCKS=List.of(
            new PinnedJoinWire.NamedClock("overworld",6000,.25f,1),
            new PinnedJoinWire.NamedClock("the_end",4096,.5f,0));
    private static final JoinWirePrefix.Settings SETTINGS=new JoinWirePrefix.Settings(false,20,3,5,
            false,false,false,false,true);

    static List<byte[]> nativeBodies() throws Exception {
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                PinnedPlayMetadataTest.class.getResourceAsStream("/wire/pinned-play-metadata-779.hex")),
                StandardCharsets.US_ASCII))) {
            return r.lines().map(HexFormat.of()::parseHex).toList();
        }
    }

    private static NbtCodec.CompoundTag saved() {
        return new NbtCodec.CompoundTag(Map.of(
                "Dimension",new NbtCodec.StringTag(DEEP),
                "Pos",new NbtCodec.ListTag(6,List.of(new NbtCodec.DoubleTag(-12.5),new NbtCodec.DoubleTag(64),new NbtCodec.DoubleTag(-3.5))),
                "Rotation",new NbtCodec.ListTag(5,List.of(new NbtCodec.FloatTag(-45),new NbtCodec.FloatTag(12))),
                "PortalCooldown",new NbtCodec.IntTag(25),
                "playerGameType",new NbtCodec.IntTag(1),"previousPlayerGameType",new NbtCodec.IntTag(2),
                "SelectedItemSlot",new NbtCodec.IntTag(5),
                "LastDeathLocation",new NbtCodec.CompoundTag(Map.of("dimension",new NbtCodec.StringTag(OVERWORLD),
                        "pos",new NbtCodec.IntArrayTag(new int[]{-13,64,17})))));
    }

    private static final class Level implements PlayerPlacement.LevelAccess {
        @Override public List<String> dimensions() { return List.of(OVERWORLD,DEEP); }
        @Override public PlayerPlacement.Spawn worldSpawn() {
            return new PlayerPlacement.Spawn(OVERWORLD,WORLD_SPAWN,new SavedPlayerPosition.Rotation(90,0));
        }
        @Override public boolean worldSpawnPending() { return false; }
        @Override public double distanceToBorder(String dim,int x,int z) { throw new AssertionError("uses saved position"); }
        @Override public void requestSearchChunk(String dim,ChunkPos c) { throw new AssertionError("uses saved position"); }
        @Override public boolean full(String dim,ChunkPos c) { return dim.equals(DEEP)&&c.equals(new ChunkPos(-1,-1)); }
        @Override public void touchSearchChunk(String dim,ChunkPos c) { throw new AssertionError("uses saved position"); }
        @Override public OptionalInt safeColumnY(String dim,int x,int z) { throw new AssertionError("uses saved position"); }
        @Override public int fixupHeight(String dim,BlockPos p) { throw new AssertionError("uses saved position"); }
        @Override public void requestSpawnArea(String dim,ChunkPos center,int radius) {
            check(dim.equals(DEEP)&&center.equals(new ChunkPos(-1,-1))&&radius==3,"saved dimension and chunk area");
        }
        @Override public int loadingLevel(String dim,ChunkPos c) { return full(dim,c)?33:34; }
        @Override public void updateEntities(String dim,ChunkPos center,int radius) { }
        @Override public boolean entitiesLoaded(String dim,ChunkPos c) { return full(dim,c); }
        @Override public void keepSpawnArea(String dim,ChunkPos center,int radius) { }
    }

    static final class Prepared implements LoginConfigurationSession.PreparedSpawn {
        private final PinnedVanillaRegistrySnapshot registries;
        private final PlayerPlacement placement;
        private PlayerPlacement.Join committed;
        Prepared(PinnedVanillaRegistrySnapshot registries,LoginConfigurationSession.Result authenticated) throws IOException {
            this.registries=registries;
            check(authenticated.profile().id().equals(VERIFIED),"verified fixture profile");
            placement=PlayerPlacement.begin(authenticated.profile().id(),
                    new PlayerPlacement.Settings(PlayJoinPackets.GameMode.SURVIVAL,false,10),new Level(),id->{
                        check(id.equals(VERIFIED),"read persistence for authenticated identity");
                        return saved();
                    },()->17);
            check(placement.tick()==PlayerPlacement.State.READY,"spawn is ready on its owning thread before config finish");
        }

        @Override public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.Result result) throws IOException {
            committed=placement.commit(()->217);
            var prefix=PinnedJoinWire.prefix(registries,result,committed,DIMENSIONS,SETTINGS);
            var p=committed.position(); var r=committed.rotation();
            var tab=new PlayRecipePackets.BookTab(false,false);
            var root=new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty());
            return new PlayJoinBootstrap.Bootstrap(prefix,
                    new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                    new PlayJoinBootstrap.EntityEvent(committed.entityId(),(byte)26),new CommandTreePacket.Tree(List.of(root),0),
                    new PlayRecipePackets.BookSettings(tab,tab,tab,tab),
                    new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                    new PlayJoinBootstrap.PlayerPosition(1,p.x(),p.y(),p.z(),0,0,0,r.yaw(),r.pitch(),0),
                    new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag("Pinned join"),Optional.empty()));
        }

        @Override public Optional<PlayPreChunkJoin> preChunkTail(LoginConfigurationSession.Result result) throws IOException {
            var profile=result.profile();
            var other=new PlayPlayerListPacket.Entry(OTHER,"Peer",List.of(),Optional.empty(),
                    PlayJoinPackets.GameMode.SURVIVAL,true,0,Optional.empty(),0,true);
            var self=new PlayPlayerListPacket.Entry(profile.id(),profile.name(),profile.properties(),Optional.empty(),
                    committed.mode(),true,0,Optional.empty(),0,true);
            var center=committed.chunk();
            return Optional.of(new PlayPreChunkJoin(List.of(other),self,
                    new PlayLevelInfoPackets.Border(0,0,59999968,59999968,0,29999984,5,300),
                    PinnedJoinWire.time(registries,1024,CLOCKS),
                    new PlayLevelInfoPackets.Spawn(new PlayJoinPackets.GlobalPos(OVERWORLD,WORLD_SPAWN),90,0),
                    List.of(),new PlayLevelInfoPackets.TickingState(20,false),0,
                    new PlayWorldPackets.ChunkCenter(center.x(),center.z()),List.of(),
                    new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),
                            PlayLevelInfoPackets.Stack.empty())));
        }
        @Override public void close() { if(placement.state()!=PlayerPlacement.State.COMMITTED) placement.cancel(); }
    }

    static List<byte[]> javaBodies(PinnedVanillaRegistrySnapshot snapshot) throws Exception {
        var result=new LoginConfigurationSession.Result(new LoginPackets.Profile(VERIFIED,"Player",
                List.of(new LoginPackets.Property("textures","demo","signature"))),
                ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
        try(var prepared=new Prepared(snapshot,result)) {
            var out=new ArrayList<>(prepared.admit(result).encode());
            out.addAll(prepared.preChunkTail(result).orElseThrow().encode(result.profile()));
            rejects(()->PinnedJoinWire.prefix(snapshot,new LoginConfigurationSession.Result(new LoginPackets.Profile(
                    OTHER,"Mismatch",List.of()),result.clientInformation(),Optional.empty(),true),
                    prepared.committed,DIMENSIONS,SETTINGS));
            rejects(()->PinnedJoinWire.prefix(snapshot,result,prepared.committed,
                    List.of(new PinnedJoinWire.NamedDimension(DEEP,"fixture:missing",32,PlayJoinPackets.Difficulty.HARD,false,false)),
                    SETTINGS));
            rejects(()->PinnedJoinWire.time(snapshot,0,List.of(new PinnedJoinWire.NamedClock("fixture:missing",0,0,1))));
            rejects(()->PinnedJoinWire.time(snapshot,0,List.of(CLOCKS.getFirst(),new PinnedJoinWire.NamedClock(
                    "minecraft:overworld",9000,0,1))));
            return List.copyOf(out);
        }
    }

    public static void main(String[] args) throws Exception {
        var nativeData=nativeBodies();
        check(nativeData.size()==22,"native clean join count");
        var login=PlayJoinPackets.readLogin(nativeData.getFirst());
        check(login.spawn().dimensionType()==3 && login.spawn().dimension().equals(DEEP)
                && login.spawn().flat() && login.dimensions().equals(List.of(OVERWORLD,DEEP)),"type and world instance distinct");
        check(PlayPlayerListPacket.readUpdate(nativeData.get(11)).entries().getFirst().id().equals(OTHER) &&
                PlayPlayerListPacket.readUpdate(nativeData.get(12)).entries().getFirst().id().equals(VERIFIED),
                "peer and self initialization");
        check(PlayLevelInfoPackets.readTime(nativeData.get(14)).clocks().stream().map(PlayLevelInfoPackets.Clock::id)
                .toList().equals(List.of(0,1)),"pinned world clock network IDs");
        String local=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(local!=null) {
            var snapshot=PinnedVanillaRegistrySnapshot.load(Path.of(local));
            var out=javaBodies(snapshot);
            check(out.size()==nativeData.size(),"Java metadata count");
            for(int i=0;i<out.size();i++) check(Arrays.equals(out.get(i),nativeData.get(i)),"Calx/Java packet "+i);
            LoginConfigurationTest.pinnedMetadataLoopback(snapshot,nativeData);
            System.out.println("Pinned play metadata: all 22 exact native bodies after encrypted real-registry configuration");
        } else System.out.println("Pinned Play metadata fixture IDs verified; local snapshot enables official-registry join comparison");
    }

    @FunctionalInterface private interface Attempt { void run() throws Exception; }
    private static void rejects(Attempt a) throws Exception {
        try { a.run(); } catch(ProtocolException expected) { return; }
        throw new AssertionError("unknown registry/world identity admitted");
    }
    private static void check(boolean ok,String why) { if(!ok) throw new AssertionError(why); }
}
