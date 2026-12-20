package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.StringTag;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

public final class StockPoiUpdatesTest {
    public static void main(String[] args) throws Exception {
        var chunk = new ChunkPos(-31, 64);
        var registry = VanillaWorldRegistries.v26_4_1().blockStates();
        var old = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registry.size(), 0);
        var next = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registry.size(), 0);
        var points = new ArrayList<PoiChunkData.Record>();
        int[] types = {13, 14, 18};
        int[] states = Arrays.stream(types).map(type -> state(type, registry.size())).toArray();
        for (int y = 0; y < 4; y++) for (int z = 0; z < 4; z++) for (int x = 0; x < 8; x++) {
            boolean kept = x == 7 && y == 3 && z == 0;
            if ((3 * x + y + 2 * z) % 3 == 0) {
                int kind = (x + y + z) % 3;
                old.set(x, y, z, states[kind]);
                points.add(new PoiChunkData.Record(-496 + x, y, 1024 + z, StockPoiStates.name(types[kind]),
                        kept ? 0 : StockPoiStates.tickets(types[kind])));
                if (kept) next.set(x, y, z, states[kind]);
            }
            if (x == 0 && (y == 0 && z == 0 || y == 3 && z == 3)) next.set(x, y, z, states[1]);
        }
        var before = ChunkNbtDocument.createFull(chunk, 0).withSection(ChunkSectionNbt.create(0)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES, registry, old));
        var after = before.withSection(ChunkSectionNbt.create(0)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES, registry, next));
        var directory = Files.createTempDirectory("calcite-stock-poi-edit");
        try {
            if (!new GeneratedPoiAnvil(directory).initializeIfAbsent(chunk, 0, 1, points, 1, () -> {}))
                throw new AssertionError("initial POI save missing");
            var plan = StockPoiUpdates.prepare(directory, before, after, 0, 1, before.sections(), null).orElseThrow();
            // Actual pinned Calx faf2c24c PoiChunk.read, PoiSection.remove/add and PoiChunk.write.
            exact(plan.before(), "6b3748d54fa07591894d261864369b8febc6b42b1aca706d31c5ffb653ae9c24");
            exact(plan.after(), "9afd4a6ea210f07547e9e58c9c714d73cc05c6ceba415f68df4fe4a1c9ee6fe9");
            plan.write(3, () -> {});
            try {
                plan.write(4, () -> {});
                throw new AssertionError("stale plan could overwrite the newer slot");
            } catch (IOException expected) {
                if (!expected.getMessage().equals("POI section changed after preparation")) throw expected;
            }
            try (var file = AnvilRegionFile.openReadOnly(directory, -1, 2)) {
                if (file.timestamp(chunk) != 3 || !Arrays.equals(file.read(chunk).orElseThrow(), plan.after()))
                    throw new AssertionError("committed POI slot changed");
            }
            listedSections(directory.resolve("partial"), chunk);
            missingSections(directory.resolve("missing"), chunk);
            System.out.println("Stock POI edits: native section table reload/removal/replacement, exact NBT and stale save refusal");
        } finally {
            try (var paths = Files.walk(directory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void listedSections(Path directory, ChunkPos chunk) throws Exception {
        Files.createDirectory(directory);
        var registry = VanillaWorldRegistries.v26_4_1().blockStates();
        int home = state(13, registry.size()), bell = state(14, registry.size()), stone = state(18, registry.size());
        var first = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registry.size(), 0);
        first.set(1, 3, 7, home);
        first.set(2, 5, 1, bell); // valid sidecar sections aren't rescanned
        var second = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registry.size(), 0);
        second.set(7, 1, 0, home);
        second.set(14, 8, 1, bell);
        second.set(3, 3, 13, stone);
        var wide = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registry.size(), 0);
        for (int i = 0, state = 1; i < 257; state++)
            if (StockPoiStates.type(state) < 0) wide.set(i++, state);
        var before = ChunkNbtDocument.createFull(chunk, 0)
                .withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES, registry, first))
                .withSection(ChunkSectionNbt.create(1).withPalette(RuntimePalette.Kind.BLOCK_STATES, registry, second))
                .withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES, registry, wide));
        second.set(7, 1, 0, 0);
        var after = before.withSection(ChunkSectionNbt.create(1).withPalette(RuntimePalette.Kind.BLOCK_STATES, registry, second));
        var occupied = new PoiChunkData.Record(-495, 3, 1031, StockPoiStates.name(13), 0);
        new GeneratedPoiAnvil(directory).initializeIfAbsent(chunk, 0, 4, Map.of(0,
                new PoiChunkData.Section(true, List.of(occupied))), 2, () -> {});
        try {
            StockPoiUpdates.prepare(directory, before, after, 0, 4, List.of(), null);
            throw new AssertionError("freshly generated column used a disk consistency scan");
        } catch (IOException expected) {
            if (!expected.getMessage().startsWith("saved POI does not match terrain")) throw expected;
        }
        var edit = StockPoiUpdates.prepare(directory, before, after, 0, 4, before.sections(), null).orElseThrow();
        // faf2c24c Pois.load/check/remove/chunk; section 2 wasn't listed, section 3 had a global palette.
        exact(edit.before(), "5f48a075bcb4c344b875db3dac047382bb31d181ab49d0c63646f97124f9e77e");
        exact(edit.after(), "b5f39c80c5949f973a25f9b060b6ece6e194f8c9e271eb44e84b3924cf616c8c");
        try (var file = AnvilRegionFile.openReadOnly(directory, -1, 2)) {
            if (file.timestamp(chunk) != 2 || !Arrays.equals(file.read(chunk).orElseThrow(), edit.before()))
                throw new AssertionError("preparing the disk scan changed the slot");
        }
        checkStorage(directory.resolve("world"), before, after, edit);
        edit.write(6, () -> {});
        try (var file = AnvilRegionFile.open(directory, -1, 2, true)) {
            if (file.timestamp(chunk) != 6 || !Arrays.equals(file.read(chunk).orElseThrow(), edit.after()))
                throw new AssertionError("partial POI repair wasn't saved");
            var invalid = PoiChunkData.writeCurrent(new PoiChunkData.Chunk(0, 4, Map.of(
                    0, new PoiChunkData.Section(false, List.of(occupied)))));
            file.write(chunk, ChunkSidecarNbt.write(invalid), AnvilCompression.DEFLATE, 7);
        }
        try {
            StockPoiUpdates.prepare(directory, before, after, 0, 4, before.sections(), null);
            throw new AssertionError("silently treated an invalid section as absent");
        } catch (IOException expected) {
            if (!expected.getMessage().equals("unverified saved POI section")) throw expected;
        }
    }

    private static void missingSections(Path directory, ChunkPos chunk) throws Exception {
        var registry = VanillaWorldRegistries.v26_4_1().blockStates();
        var blocks = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registry.size(), 0);
        blocks.set(1, 3, 7, state(13, registry.size()));
        blocks.set(2, 5, 1, state(14, registry.size()));
        var section = ChunkSectionNbt.create(0);
        var before = ChunkNbtDocument.createFull(chunk, 0)
                .withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES, registry, blocks));
        blocks.set(1, 3, 7, 0);
        var after = before.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES, registry, blocks));
        var sibling = new ChunkPos(chunk.x() + 1, chunk.z());
        var extra = new StringTag("untouched");
        int version = calcite.wire.MinecraftProtocol.DATA_VERSION;
        var seed = new CompoundTag(Map.of("DataVersion",new IntTag(version),"test:extra",extra));
        var siblingTag = PoiChunkData.writeCurrent(new PoiChunkData.Chunk(0, 1, Map.of()));
        byte[] siblingFrame;
        try (var file = AnvilRegionFile.open(directory, chunk.regionX(), chunk.regionZ(), true)) {
            file.write(chunk, ChunkSidecarNbt.write(seed), AnvilCompression.GZIP, 7);
            file.write(sibling, ChunkSidecarNbt.write(siblingTag), AnvilCompression.STORED, 8);
            siblingFrame = file.readInlineRecord(sibling).orElseThrow();
        }
        Path path = directory.resolve("r." + chunk.regionX() + "." + chunk.regionZ() + ".mca");
        byte[] untouched = Files.readAllBytes(path);
        // Native PoiChunk.read -> Pois.check -> remove: the surviving bell is discovered from disk.
        var plan = StockPoiUpdates.prepare(directory, before, after, 0, 1, before.sections(), null).orElseThrow();
        try {
            StockPoiUpdates.prepare(directory, before, after, 0, 1, List.of(), null);
            throw new AssertionError("prepared a missing POI removal without a disk terrain witness");
        } catch (IOException absentTerrain) {
            if (!absentTerrain.getMessage().startsWith("saved POI does not match terrain")) throw absentTerrain;
        }
        if (!Arrays.equals(untouched, Files.readAllBytes(path)))
            throw new AssertionError("preparing unlisted POI sections changed the file");
        plan.write(9, () -> {});
        try (var file = AnvilRegionFile.openReadOnly(directory, chunk.regionX(), chunk.regionZ())) {
            var root = ChunkSidecarNbt.read(file.read(chunk).orElseThrow());
            var decoded = PoiChunkData.readCurrent(0, 1, root);
            var remaining = new PoiChunkData.Record(chunk.x()*16+2, 5, chunk.z()*16+1,
                    StockPoiStates.name(14), StockPoiStates.tickets(14));
            if (!extra.equals(root.children().get("test:extra")) || !decoded.diagnostics().isEmpty()
                    || !decoded.chunk().sections().equals(Map.of(0,new PoiChunkData.Section(true,List.of(remaining)))))
                throw new AssertionError("reopened POI sidecar lost its root field or survivors");
            if (file.timestamp(chunk)!=9 || file.timestamp(sibling)!=8
                    || !Arrays.equals(siblingFrame,file.readInlineRecord(sibling).orElseThrow()))
                throw new AssertionError("save changed a neighboring POI frame or timestamp");
        }

        for (var invalid : List.of(
                new CompoundTag(Map.of("DataVersion",new IntTag(version),"Sections",new IntTag(0))),
                new CompoundTag(Map.of("DataVersion",new IntTag(version+1))),
                PoiChunkData.writeCurrent(new PoiChunkData.Chunk(0, 1,
                        Map.of(0,new PoiChunkData.Section(false,List.of())))))) {
            try (var file = AnvilRegionFile.open(directory, chunk.regionX(), chunk.regionZ(), true)) {
                file.write(chunk, ChunkSidecarNbt.write(invalid), AnvilCompression.DEFLATE, 10);
            }
            byte[] current = Files.readAllBytes(path);
            try {
                StockPoiUpdates.prepare(directory, before, after, 0, 1, before.sections(), null);
                throw new AssertionError("opened an invalid POI sidecar for edit");
            } catch (IOException wrongType) {
                if (!List.of("invalid saved POI section map","unverified saved POI section")
                        .contains(wrongType.getMessage())) throw wrongType;
            } catch (IllegalArgumentException future) {
                if (!future.getMessage().contains("explicit conversion")) throw future;
            }
            if (!Arrays.equals(current, Files.readAllBytes(path)))
                throw new AssertionError("failed POI preparation modified the file");
        }
    }

    private static void checkStorage(Path world, ChunkNbtDocument before, ChunkNbtDocument after,
                                     StockPoiUpdates.Plan edit) throws Exception {
        Files.createDirectory(world);
        SavedWorldStartTest.setUp(world);
        var chunk = before.position();
        var dim = world.resolve("dimensions/fixture/deep");
        var fields = new LinkedHashMap<>(before.tag().children());
        fields.put("isLightOn", new ByteTag((byte)1));
        try (var terrain = AnvilRegionFile.open(dim.resolve("region"), chunk.regionX(), chunk.regionZ(), false);
             var poi = AnvilRegionFile.open(dim.resolve("poi"), chunk.regionX(), chunk.regionZ(), false)) {
            before.withTag(new CompoundTag(fields)).writeTo(terrain, AnvilCompression.DEFLATE, 1);
            poi.write(chunk, edit.before(), AnvilCompression.DEFLATE, 2);
        }
        CompoundTag settings;
        try (var stream = new GZIPInputStream(Files.newInputStream(world.resolve("data/minecraft/world_gen_settings.dat")))) {
            var root = (CompoundTag)NbtCodec.readNamed(stream.readAllBytes(), NbtCodec.DEFAULT_LIMITS).tag();
            settings = (CompoundTag)root.children().get("data");
        }
        var names = new SavedChunkTicks.Names() {
            public String name(int kind) { throw new AssertionError("unexpected tick"); }
            public int id(String name) { throw new AssertionError("unexpected tick"); }
        };
        try (var owner = SavedWorldStart.open(world)) {
            var storage = owner.openStockChunkStorage("fixture:deep", settings, new SavedChunkTicks(names, names),
                    FreshStockLighting::project);
            var loaded = storage.load(chunk).orElseThrow().document();
            fields.put("LastUpdate", new LongTag(13));
            var tick = loaded.withTag(new CompoundTag(fields));
            var permitted = new AtomicBoolean(true);
            storage.save(chunk, loaded, tick, permitted);
            try (var poi = AnvilRegionFile.openReadOnly(dim.resolve("poi"), chunk.regionX(), chunk.regionZ())) {
                if (poi.timestamp(chunk) != 2 || !Arrays.equals(poi.read(chunk).orElseThrow(), edit.before()))
                    throw new AssertionError("load or unrelated tick wrote the POI sidecar");
            }
            var updated = tick.withSection(after.sections().stream().filter(s -> s.y()==1).findFirst().orElseThrow());
            storage.save(chunk, tick, updated, permitted);
            try (var poi = AnvilRegionFile.openReadOnly(dim.resolve("poi"), chunk.regionX(), chunk.regionZ())) {
                if (!Arrays.equals(poi.read(chunk).orElseThrow(), edit.after()))
                    throw new AssertionError("stock save lost the original disk sections");
            }
        }
    }

    private static int state(int type, int count) {
        for (int state = 0; state < count; state++) if (StockPoiStates.type(state) == type) return state;
        throw new AssertionError("missing stock POI state " + type);
    }

    private static void exact(byte[] bytes, String expected) throws Exception {
        var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if (!hash.equals(expected)) throw new AssertionError(hash + " != " + expected);
    }
}
