package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PacketWriter;
import calcite.wire.PlayBlockActionPackets;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

public final class SavedLightingWorldTest {
    private static final ChunkPos CENTER = new ChunkPos(-32, 0), EAST = new ChunkPos(-31, 0);
    private static final BlockPos EDIT = new BlockPos(-497, -58, 7), BELOW = new BlockPos(-497,-59,7),
            EAST_OF_EDIT = new BlockPos(-496,-58,7), ORPHAN_ENTITY = new BlockPos(-511, -63, 1);
    private static final List<BlockPos> SAMPLES = List.of(EDIT, BELOW, EAST_OF_EDIT, new BlockPos(-498,-58,7),
            new BlockPos(-497,-57,7), new BlockPos(-490,-61,7), new BlockPos(-504,-63,7));
    private static final int GLASS = 661, GLOWSTONE = 9099, STONE = 1, AIR = 0, CHEST = 5544;
    private static final int[] EDITS = {GLOWSTONE, STONE, AIR, GLASS, AIR};
    private static final List<ChunkPos> COLUMNS = IntStream.rangeClosed(-33,-31).boxed()
            .flatMap(x -> IntStream.rangeClosed(-1,1).mapToObj(z -> new ChunkPos(x,z))).toList();

    public static void main(String[] args) throws Exception {
        Path regions = Files.createTempDirectory("calcite-saved-lighting-owner");
        try {
            byte[] bytes = exercise(regions);
            if (args.length == 2 && args[0].equals("--emit")) Files.write(Path.of(args[1]), bytes);
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            require(bytes.length == 435400 && hash.equals("90c466ccc5bbfa79522d7ae2cefccd1ef80bc97b75354e1e01a08c6d41837bea"),
                    "saved lighting original fixture SHA-256: "+hash+" for "+bytes.length+" bytes");
            System.out.println("SavedLightingWorldTest: cross-region 3×3 Anvil cohort, five edits, exact "+bytes.length+" native bytes");
        } finally {
            try (var walk = Files.walk(regions)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static byte[] exercise(Path path) throws Exception {
        var registry = VanillaWorldRegistries.v26_4_1();
        require(BlockStateSyntax.parse(registry, "glass", false).state() == GLASS
                && BlockStateSyntax.parse(registry, "glowstone", false).state() == GLOWSTONE
                && BlockStateSyntax.parse(registry, "chest", false).state() == CHEST, "pinned block IDs");
        var feed = SavedChunkFeed.vanilla(path, new SavedChunkFeed.Dimension(-64, 1, true), (p, b) -> Optional.empty());
        require(SavedLightingWorld.open(feed,CENTER).isEmpty(), "missing cohort");
        var alteredBiomeMapping = new ChunkSectionNbt.Registry() {
            public int size() { return registry.biomes().size(); }
            public Tag encode(int n) { return registry.biomes().encode(n); }
            public int decode(Tag tag) { return registry.biomes().decode(tag); }
        };
        var custom = new SavedChunkFeed(path,new SavedChunkFeed.Dimension(-64,1,true),ChunkProperties.vanilla26_4_1(),
                registry.blockStates(),alteredBiomeMapping,(p,b) -> Optional.empty());
        try { SavedLightingWorld.open(custom,CENTER); throw new AssertionError("accepted a custom registry"); }
        catch (IllegalArgumentException expected) { require(expected.getMessage().contains("registries"), "registry diagnostic"); }
        var first = COLUMNS.getFirst();
        writeChunk(path, registry, first, false);
        try {
            SavedLightingWorld.open(feed,CENTER);
            throw new AssertionError("unlit save accepted");
        } catch (IOException expected) { require(expected.getMessage().contains("relighting"), "unlit diagnostic"); }
        for (int i = 0; i < COLUMNS.size() - 1; i++) writeChunk(path, registry, COLUMNS.get(i), true);
        require(SavedLightingWorld.open(feed,CENTER).isEmpty(), "last absent neighbor");
        writeChunk(path, registry, COLUMNS.getLast(), true);
        var saved = files(path);
        require(saved.size() == 4, "fixture crosses both axes' Anvil-region boundaries");

        var world = SavedLightingWorld.open(feed,CENTER).orElseThrow();
        var initial = world.snapshot(CENTER).orElseThrow();
        byte[] baselineChunk = initial.encode(), diskPacket = feed.read(CENTER).orElseThrow().encode();
        require(world.lightValue(true, EDIT) == 15 && world.lightValue(false, EDIT) == 0, "restored saved layers");
        require(world.snapshot(new ChunkPos(-30,0)).isEmpty(), "only fixed cohort is visible");
        require(world.replaceBlock(EDIT, AIR).isEmpty(), "no-op does not produce packets");
        try { world.replaceBlock(EAST_OF_EDIT, STONE); throw new AssertionError("edited neighbor"); }
        catch (IllegalArgumentException expected) { require(expected.getMessage().contains("center"), "outside diagnostic"); }
        try { world.replaceBlock(EDIT, CHEST); throw new AssertionError("created a block entity"); }
        catch (IllegalArgumentException expected) { require(expected.getMessage().contains("block entity"), "new tile diagnostic"); }
        try { world.replaceBlock(ORPHAN_ENTITY, STONE); throw new AssertionError("orphan saved NBT was overwritten"); }
        catch (IllegalArgumentException expected) { require(expected.getMessage().contains("block entity"), "saved tile diagnostic"); }
        var otherThread = new AtomicReference<Throwable>();
        var remote = Thread.startVirtualThread(() -> {
            try { world.snapshot(CENTER); }
            catch (Throwable failure) { otherThread.set(failure); }
        });
        remote.join();
        require(otherThread.get() instanceof IllegalStateException, "owner thread only");

        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(world.initialization().duringLoad());
        out.writeInt(world.initialization().afterEnable());
        observe(world, out);
        int previous = AIR;
        for (int state : EDITS) {
            var result = world.replaceBlock(EDIT,state).orElseThrow();
            require(result.previousState() == previous && result.block().stateId() == state, "authoritative edit state");
            require(PlayBlockActionPackets.readResponse(PlayBlockActionPackets.writeResponse(result.block())).equals(result.block()),
                    "block update packet");
            previous = state;
            out.writeInt(result.previousState());
            out.writeInt(result.drainedEntries());
            if (state == GLOWSTONE) {
                require(world.lightValue(false,EDIT) == 15 && world.lightValue(false,EAST_OF_EDIT) == 14,
                        "block light crosses the chunk boundary");
                require(world.lightValue(true,BELOW) == 14, "opaque emitter interrupts direct sky");
                require(result.light().stream().anyMatch(p -> p.position().equals(EAST)), "neighbor update is emitted");
            }
            var seen = new ArrayList<ChunkPos>();
            for (var update : result.light()) {
                var decoded = ChunkPacket.LightUpdate.decode(update.encode());
                require(decoded.position().equals(update.position())
                        && Arrays.equals(lightBytes(decoded.light()),lightBytes(world.snapshot(update.position()).orElseThrow().light())),
                        "incremental wire light body agrees with fresh full chunk snapshot");
                seen.add(decoded.position());
            }
            require(seen.equals(seen.stream().distinct().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList()),
                    "one deterministic update per changed loaded column");
            observe(world, out);
        }
        require(world.lightValue(true,BELOW) == 15 && world.lightValue(false,EAST_OF_EDIT) == 0, "removal restores sky and removes emission");
        require(Arrays.equals(initial.encode(), baselineChunk), "previous chunk snapshot is immutable");
        require(Arrays.equals(feed.read(CENTER).orElseThrow().encode(),diskPacket), "in-memory edits are not written to Anvil");
        require(world.snapshot(CENTER).orElseThrow().blockEntities().isEmpty(), "no saved block entity exposed");
        for (var file : files(path).entrySet())
            require(Arrays.equals(file.getValue(),saved.get(file.getKey())), "original region bytes unchanged");
        return bytes.toByteArray();
    }

    private static void observe(SavedLightingWorld world, DataOutputStream out) throws IOException {
        for (var p : SAMPLES) {
            out.writeByte(world.lightValue(false,p)); out.writeByte(world.lightValue(true,p));
        }
        for (var c : COLUMNS) {
            byte[] light = lightBytes(world.snapshot(c).orElseThrow().light());
            out.writeInt(light.length); out.write(light);
        }
    }

    private static byte[] lightBytes(ChunkPacket.Light light) {
        var w = new PacketWriter();
        light.write(w);
        return w.toByteArray();
    }

    private static void writeChunk(Path dir, VanillaWorldRegistries registry, ChunkPos c, boolean lit) throws Exception {
        var blocks = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registry.blockStates().size(), 0);
        blocks.set(0,0,0,GLASS);
        ChunkNbtDocument doc = ChunkNbtDocument.createFull(c,-4);
        for (int y = -5; y <= -3; y++) {
            var section = ChunkSectionNbt.create(y).withLight(true,new NibbleLayer(15));
            if (y == -4) section = section.withPalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates(),blocks);
            doc = doc.withSection(section);
        }
        var tags = new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)(lit?1:0)));
        if (c.equals(CENTER)) {
            var entity = new CompoundTag(Map.<String, Tag>of("id",new StringTag("minecraft:chest"), "x",new IntTag(ORPHAN_ENTITY.x()),
                    "y",new IntTag(ORPHAN_ENTITY.y()), "z",new IntTag(ORPHAN_ENTITY.z()), "Items",new StringTag("not public")));
            tags.put("block_entities",new ListTag(10,List.of(entity)));
        }
        doc = ChunkNbtDocument.read(NbtCodec.writeNamed(new NbtCodec.Named("",new CompoundTag(tags))));
        try (var file = AnvilRegionFile.open(dir,c.regionX(),c.regionZ(),false)) {
            doc.writeTo(file,AnvilCompression.DEFLATE,123);
        }
    }

    private static Map<Path, byte[]> files(Path directory) throws IOException {
        var result = new LinkedHashMap<Path,byte[]>();
        try (var files = Files.list(directory)) {
            for (var f : files.sorted().toList()) result.put(f,Files.readAllBytes(f));
        }
        return result;
    }

    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
