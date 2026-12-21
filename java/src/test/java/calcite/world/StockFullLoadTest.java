package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/** Exercise the exclusive Anvil admission path, not a detached NBT codec. */
public final class StockFullLoadTest {
    private static final String DIMENSION = "fixture:deep";
    private static final AtomicBoolean PERMITTED = new AtomicBoolean(true);
    private static final TicketedStockChunks.Generate NO_GENERATION = pos -> {
        throw new AssertionError("a saved FULL or spawned column must not generate: " + pos);
    };
    private static volatile long sink;

    public static void main(String[] args) throws Exception {
        boolean benchmark = args.length == 1 && args[0].equals("benchmark");
        if (args.length != 0 && !benchmark) throw new IllegalArgumentException("expected benchmark or no arguments");
        var root = Files.createTempDirectory("calcite-stock-full-load");
        try {
            SavedWorldStartTest.setUp(root);
            var folder = root.resolve("dimensions/fixture/deep/region");
            var lit = new ChunkPos(64, 64);
            var unlit = new ChunkPos(65, 64);
            var spawned = new ChunkPos(66, 64);
            var future = new ChunkPos(67, 64);
            var wrong = new ChunkPos(68, 64);
            var absent = new ChunkPos(69, 64);
            var saved = new ArrayList<ChunkPos>();
            try (var file = AnvilRegionFile.open(folder, 2, 2, true)) {
                write(file, lit, column(lit, "minecraft:full", true, benchmark), 41);
                write(file, unlit, column(unlit, "full", false, benchmark), 42);
                write(file, spawned, column(spawned, "minecraft:spawn", false, false), 43);
                var real = column(future, "minecraft:full", true, false);
                var tags = new LinkedHashMap<>(real.tag().children());
                tags.put("DataVersion", new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1 + 1));
                write(file, future, real.withTag(new CompoundTag(tags)), 44);
                write(file, wrong, real, 45);
                saved.add(lit);
                saved.add(unlit);
                if (benchmark) for (int i = 0; i < 14; i++) {
                    var at = new ChunkPos(64 + i, 66);
                    write(file, at, column(at, "minecraft:full", true, true), 50);
                    saved.add(at);
                }
            }
            var settings = settings(root);
            var names = new SavedChunkTicks.Names() {
                public String name(int kind) { return "minecraft:test_tick"; }
                public int id(String name) {
                    if (!name.equals("minecraft:test_tick")) throw new AssertionError(name);
                    return 7;
                }
            };
            var projections = new java.util.concurrent.atomic.AtomicInteger();
            byte[] initial = Files.readAllBytes(folder.resolve("r.2.2.mca"));
            try (var owner = SavedWorldStart.open(root)) {
                var storage = owner.openStockChunkStorage(DIMENSION, settings, new SavedChunkTicks(names, names),
                        (p, e) -> { projections.incrementAndGet(); return Optional.empty(); });
                for (var at : saved) {
                    var before = projections.get();
                    var expected = storage.load(at).orElseThrow();
                    var actual = storage.load(at, PERMITTED, NO_GENERATION).orElseThrow();
                    var permitOnly = storage.load(at, PERMITTED).orElseThrow();
                    same(expected, actual);
                    same(expected, permitOnly);
                    check(projections.get() == before + 3, "each load projects each valid block entity once");
                    check(actual.ticks().blocks().size() == 1 && actual.ticks().blocks().getFirst().kind() == 7,
                            "saved scheduled block tick missing");
                }
                check(storage.load(lit, new AtomicBoolean(false), NO_GENERATION).isEmpty(), "withdrawn load returned");
                check(storage.load(absent, PERMITTED, NO_GENERATION).isEmpty(), "absent column was published");
                var promoted = storage.load(spawned, PERMITTED, NO_GENERATION).orElseThrow();
                check(promoted.document().status().orElseThrow().equals("minecraft:full"), "spawn promotion changed");
                check(((ByteTag)promoted.document().tag().children().get("isLightOn")).value() == 0, "spawned relight state changed");
                fails(() -> storage.load(future, PERMITTED, NO_GENERATION), "future chunk version");
                fails(() -> storage.load(wrong, PERMITTED, NO_GENERATION), "position differs from its slot");
                if (benchmark) benchmark(storage, saved);
            }
            check(Arrays.equals(initial, Files.readAllBytes(folder.resolve("r.2.2.mca"))), "read altered region bytes");
            System.out.println("Stock full load: exact packet, stored ticks, unlit and spawned state, invalid inputs and untouched region");
        } finally {
            try (var tree = Files.walk(root)) {
                for (var path : tree.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static CompoundTag settings(Path root) throws IOException {
        try (var stream = new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))) {
            var envelope = (CompoundTag)NbtCodec.readNamed(stream.readAllBytes(), NbtCodec.DEFAULT_LIMITS).tag();
            return (CompoundTag)envelope.children().get("data");
        }
    }

    private static void write(AnvilRegionFile file, ChunkPos at, ChunkNbtDocument document, int stamp) throws IOException {
        file.write(at, document.bytes(), AnvilCompression.DEFLATE, stamp);
    }

    private static ChunkNbtDocument column(ChunkPos at, String status, boolean lit, boolean dense) {
        var fields = new LinkedHashMap<>(ChunkNbtDocument.createFull(at, 0).tag().children());
        fields.put("status", new StringTag(status));
        fields.put("isLightOn", new ByteTag((byte)(lit ? 1 : 0)));
        int x = at.x() * 16 + 2, z = at.z() * 16 + 3;
        fields.put("block_ticks", new ListTag(10, List.of(new CompoundTag(Map.of(
                "i", new StringTag("minecraft:test_tick"), "x", new IntTag(x), "y", new IntTag(8),
                "z", new IntTag(z), "t", new IntTag(2), "p", new IntTag(1))))));
        fields.put("block_entities", new ListTag(10, List.of(new CompoundTag(Map.of(
                "id", new StringTag("minecraft:sign"), "x", new IntTag(x), "y", new IntTag(8), "z", new IntTag(z))))));
        var registry = VanillaWorldRegistries.v26_4_1().blockStates();
        var blockIds = new String[]{"air","stone","deepslate","andesite","granite","diorite","gravel","sand","netherrack"};
        int[] candidates = Arrays.stream(blockIds).mapToInt(n -> registry.decode(new StringTag("minecraft:" + n))).toArray();
        var sections = new ArrayList<Tag>();
        var random = new Random(40L + at.pack());
        for (int y = 0; y < (dense ? 16 : 2); y++) {
            var palette = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registry.size(), 0);
            if (dense) for (int i = 0; i < 4096; i++) palette.set(i, candidates[random.nextInt(candidates.length)]);
            else palette.set(2, 8, 3, candidates[1]);
            sections.add(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES, registry, palette).tag());
        }
        fields.put("sections", new ListTag(10, sections));
        return ChunkNbtDocument.createFull(at, 0).withTag(new CompoundTag(fields));
    }

    private static void same(FreshStockLighting.Full expected, FreshStockLighting.Full actual) throws IOException {
        check(Arrays.equals(expected.packet().encode(), actual.packet().encode()), "packet differs from original disk view");
        check(expected.ticks().equals(actual.ticks()), "scheduled ticks differ");
        check(Arrays.equals(expected.document().bytes(), actual.document().bytes()), "document differs");
    }

    private static void benchmark(TicketedStockChunks.Storage storage, List<ChunkPos> saved) throws IOException {
        long checksum = 0;
        int trials = 16, repeat = 4;
        for (int trial = 0; trial < trials; trial++) {
            long start = System.nanoTime();
            for (int r = 0; r < repeat; r++) for (var at : saved) {
                var full = storage.load(at, PERMITTED, NO_GENERATION).orElseThrow();
                checksum = checksum * 31 + full.packet().position().pack();
                checksum = checksum * 31 + full.ticks().blocks().getFirst().kind();
            }
            long elapsed = System.nanoTime() - start;
            sink = checksum;
            if (trial >= 6) System.out.println(elapsed / (double)(saved.size() * repeat));
        }
        System.out.println("digest " + HexFormat.of().toHexDigits(sink));
    }

    @FunctionalInterface private interface Io { void run() throws IOException; }
    private static void fails(Io action, String reason) throws IOException {
        try { action.run(); }
        catch (IOException expected) { if (expected.getMessage().contains(reason)) return; else throw expected; }
        throw new AssertionError("expected refusal: " + reason);
    }
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }
}
