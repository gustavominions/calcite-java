import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.TcpFrameCodec;
import calcite.world.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Production component pipeline benchmark, not a server scheduler or socket benchmark. */
public final class StockChunkPipelineBench {
    private static final String WORLD = "minecraft:overworld";
    private static final int TIMESTAMP = 1;

    public static void main(String[] args) throws Exception {
        if (args.length < 5 || args.length > 9 || args.length == 8 || (!args[0].equals("flat") && !args[0].equals("noise")))
            throw new IllegalArgumentException("flat|noise SURFACE CARVERS FEATURES ROUNDS [WARMUP=2] [CENTERS=2] [STRUCTURES BUNDLE]");
        int rounds = Integer.parseInt(args[4]);
        int warmup = args.length >= 6 ? Integer.parseInt(args[5]) : 2;
        int centers = args.length >= 7 ? Integer.parseInt(args[6]) : 2;
        if (rounds < 1 || rounds > 100 || warmup < 0 || warmup > 100 || centers < 1 || centers > 2)
            throw new IllegalArgumentException("rounds must be 1..100, warmup 0..100, centers 1..2");
        if (args[0].equals("noise") && args.length != 9)
            throw new IllegalArgumentException("noise may generate block entities; provide verified STRUCTURES and BUNDLE");
        StockWorldGeneration.Structures definitions = null;
        if (args.length == 9) {
            var bundle = Path.of(args[8]);
            definitions = new StockWorldGeneration.Structures(StructureAssets.open(Path.of(args[7]), bundle),
                    JigsawPools.openStock(bundle), StockStructureTemplates.open(bundle));
        }
        var generator = StockWorldGeneration.open(settings(args[0]), WORLD,
                SurfaceAssets.open(Path.of(args[1])), CarverAssets.open(Path.of(args[2])), Path.of(args[3]), definitions);
        // Optional accounting stays outside the I/O witness and existing CSV schema.
        var meter = Boolean.getBoolean("calcite.pipelineAccounting")
                ? java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class) : null;
        if (meter != null) {
            if (!meter.isThreadAllocatedMemorySupported() || !meter.isCurrentThreadCpuTimeSupported())
                throw new IllegalStateException("thread CPU/allocation accounting unavailable");
            meter.setThreadAllocatedMemoryEnabled(true);
            meter.setThreadCpuTimeEnabled(true);
        }
        var ticks = tickCodec();
        var codec = new TcpFrameCodec(256);
        var root = Files.createTempDirectory("calcite-chunk-pipe-");
        System.out.println("phase,round,x,z,generate_and_decorate_ms,light_and_build_ms,"
                + "packet_and_frame_ms,anvil_write_ms,anvil_load_and_packet_ms,total_ms,frame_bytes,raw_sha256,witness_sha256");
        try {
            for (int r = -warmup; r < rounds; r++) {
                Path region = Files.createDirectory(root.resolve("round-" + r));
                // Fixed separated coordinates avoid testing only origin and no cohort is reused.
                for (ChunkPos pos : List.of(new ChunkPos(0, 0), new ChunkPos(-3, 5)).subList(0, centers)) {
                    long allocated = meter == null ? 0 : meter.getCurrentThreadAllocatedBytes();
                    long cpu = meter == null ? 0 : meter.getCurrentThreadCpuTime();
                    long start = System.nanoTime();
                    var cohort = generator.begin(pos);
                    while (cohort.advance()) {}
                    var decorated = cohort.take().orElseThrow(() -> new IllegalStateException("generation refused cohort " + pos));
                    long generated = System.nanoTime();
                    var full = FreshStockLighting.finish(pos, decorated, generator.sky(), ticks, 0);
                    long lit = System.nanoTime();
                    byte[] packet = full.full().packet().encode();
                    var frame = new ByteArrayOutputStream();
                    codec.write(frame, packet);
                    long framed = System.nanoTime();
                    try (var blockRegion = AnvilRegionFile.open(region, pos.regionX(), pos.regionZ(), true)) {
                        full.document().writeTo(blockRegion, AnvilCompression.DEFLATE, TIMESTAMP);
                    }
                    long saved = System.nanoTime();
                    var level = generator.level();
                    var bounds = new SavedChunkFeed.Dimension(level.minY(), level.height() >> 4, generator.sky());
                    var fromDisk = SavedChunkFeed.vanilla(region, bounds, FreshStockLighting::project)
                            .read(pos).orElseThrow().encode();
                    long done = System.nanoTime();
                    if (meter != null) {
                        long usedCpu = meter.getCurrentThreadCpuTime() - cpu;
                        long usedBytes = meter.getCurrentThreadAllocatedBytes() - allocated;
                        System.err.printf(java.util.Locale.ROOT, "accounting,%d,%d,%d,%.6f,%d%n",
                                r, pos.x(), pos.z(), ms(usedCpu), usedBytes);
                    }

                    // Verification is outside all measured phases. Palette order after reload may
                    // differ from the fresh packet, so retain witnesses for each, not a false equality.
                    byte[] framedBytes = frame.toByteArray();
                    var input = new ByteArrayInputStream(framedBytes);
                    if (!Arrays.equals(packet, codec.read(input)) || codec.read(input) != null)
                        throw new AssertionError("framing round trip differs");
                    byte[] disk;
                    try (var blockRegion = AnvilRegionFile.openReadOnly(region, pos.regionX(), pos.regionZ())) {
                        disk = blockRegion.read(pos).orElseThrow();
                    }
                    if (!Arrays.equals(disk, full.document().bytes()) || !ChunkPacket.decode(fromDisk).position().equals(pos))
                        throw new AssertionError("Anvil round trip differs");
                    var named = NbtCodec.readNamed(disk, NbtCodec.DEFAULT_LIMITS);
                    byte[] canonicalDisk = NbtCodec.writeNamed(new Named(named.name(), canonicalTag(named.tag())));
                    System.out.printf(java.util.Locale.ROOT, "%s,%d,%d,%d,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,%d,%s,%s%n",
                            r < 0 ? "warmup" : "timed", r, pos.x(), pos.z(), ms(generated-start), ms(lit-generated),
                            ms(framed-lit), ms(saved-framed), ms(done-saved), ms(done-start), framedBytes.length,
                            digest(packet, disk, fromDisk), digest(canonicalPacket(packet), canonicalDisk, canonicalPacket(fromDisk)));
                }
            }
        } finally {
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new AssertionError("changed scratch root");
            try (var paths = Files.walk(root)) {
                for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
    }

    private static String digest(byte[]... records) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        for (byte[] bytes : records) {
            for (int shift=24; shift>=0; shift-=8) sha.update((byte)(bytes.length >>> shift));
            sha.update(bytes);
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    // Only compound key ordering is normalized; arrays, lists, sections and light stay exact.
    private static Tag canonicalTag(Tag tag) {
        if (tag instanceof CompoundTag compound) {
            var sorted = new java.util.TreeMap<String,Tag>();
            compound.children().forEach((key, child) -> sorted.put(key, canonicalTag(child)));
            return new CompoundTag(sorted);
        }
        if (tag instanceof ListTag list)
            return new ListTag(list.elementType(), list.elements().stream().map(StockChunkPipelineBench::canonicalTag).toList());
        return tag;
    }

    static byte[] canonicalPacket(byte[] bytes) throws Exception {
        var packet = ChunkPacket.decode(bytes);
        var entities = packet.blockEntities().stream().map(entity -> new ChunkPacket.BlockEntity(
                entity.packedXz(), entity.y(), entity.kind(), canonicalTag(entity.data()))).toList();
        return new ChunkPacket(packet.position(), packet.heightmaps(), packet.sections(), entities, packet.light()).encode();
    }

    private static double ms(long ns) { return ns / 1_000_000.0; }
    private static StringTag text(String s) { return new StringTag(s); }
    private static CompoundTag layer(int height, String block) {
        return new CompoundTag(Map.of("height", new IntTag(height), "block", text(block)));
    }
    static CompoundTag settings(String type) {
        var off = new ByteTag((byte)0);
        CompoundTag generator;
        if (type.equals("flat")) {
            var settings = new CompoundTag(Map.of("biome", text("minecraft:plains"), "features", off, "lakes", off,
                    "layers", new ListTag(10, List.of(layer(1, "minecraft:bedrock"),
                            layer(2, "minecraft:dirt"), layer(1, "minecraft:grass_block")))));
            generator = new CompoundTag(Map.of("type", text("minecraft:flat"), "settings", settings));
        } else {
            var source = new CompoundTag(Map.of("type", text("minecraft:multi_noise"), "preset", text(WORLD)));
            generator = new CompoundTag(Map.of("type", text("minecraft:noise"), "settings", text(WORLD),
                    "biome_source", source));
        }
        var stem = new CompoundTag(Map.of("type", text(WORLD), "generator", generator));
        return new CompoundTag(Map.of("seed", new LongTag(42L), "generate_structures", off,
                "dimensions", new CompoundTag(Map.of(WORLD, stem))));
    }

    static SavedChunkTicks tickCodec() {
        var blocks = VanillaWorldRegistries.v26_4_1();
        return new SavedChunkTicks(new SavedChunkTicks.Names() {
            public String name(int id) {
                String text = blocks.commandText(id);
                int bracket = text.indexOf('[');
                return bracket < 0 ? text : text.substring(0, bracket);
            }
            public int id(String name) { return blocks.blockStates().decode(text(name)); }
        }, new SavedChunkTicks.Names() {
            public String name(int id) {
                return switch (id) {
                    case 1 -> "minecraft:water";
                    case 2 -> "minecraft:lava";
                    default -> throw new IllegalArgumentException("unknown fluid tick");
                };
            }
            public int id(String name) {
                return switch (name) {
                    case "minecraft:water", "minecraft:flowing_water" -> 1;
                    case "minecraft:lava", "minecraft:flowing_lava" -> 2;
                    default -> -1;
                };
            }
        });
    }
}
