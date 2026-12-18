package calcite.world;

import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.PacketWriter;
import calcite.world.FeatureRegion.Pos;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static calcite.world.WorldChunk.Heightmap.*;

public final class GeneratedFeatureHandoffTest {
    private static final long SEED = 42;
    private static final String SETTINGS = "minecraft:overworld";
    private static final ChunkPos CENTER = new ChunkPos(-2, 3);
    private static final NoiseTerrain.Level LEVEL = new NoiseTerrain.Level(-64, 16);

    public static void main(String[] args) throws Exception {
        String factsPath = System.getenv("CALCITE_TEST_FEATURE_FACTS");
        String surfacePath = System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        String carverPath = System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if (factsPath == null || surfacePath == null || carverPath == null) {
            System.out.println("Generated feature handoff skipped: requires pinned feature, surface and carver exports");
            return;
        }
        var facts = FeatureFacts.open(Path.of(factsPath));
        var surface = SurfaceAssets.open(Path.of(surfacePath));
        var carvers = CarverAssets.open(Path.of(carverPath));
        var source = ClimateBiomeSource.read(Map.of("type", "minecraft:fixed", "biome", "minecraft:plains"));
        var biome = source.resolver(new ClimateRouter(SETTINGS, SEED));
        var generator = new CarverTerrain(surface, carvers, SETTINGS, SEED, source, null, null);
        var shape = surface.readSettings(SETTINGS);
        var bounds = new CarverProviders.Bounds(LEVEL.minY(), LEVEL.height(), shape.sea());
        var chunks = new ArrayList<FeatureRegion.Chunk>();
        for (int z = 2; z <= 4; z++) for (int x = -3; x <= -1; x++)
            chunks.add(new FeatureRegion.Chunk(generator.chunk(x, z, LEVEL)));
        var region = new FeatureRegion(CENTER.x(), CENTER.z(), facts, chunks, SEED, biome, surface, shape.sea(), shape.height());

        var placed = new PlacedBlockFeature(sequence(), facts, bounds);
        place(placed, region, new Pos(-24, -55, 54), 1);
        place(placed, region, new Pos(-28, -54, 52), 2);
        var result = region.handoff(CENTER, quartNeighborhood(biome, CENTER));
        hash("bb302fde3acdc4b71135d2ca89e472cec7f622d4f26f470fbc380917299d0cae", observe(result));
        checkLight(region, biome, result);
        replayTicks(result.ticks().blocks(), "76d2383c0dc31bea98e39b9e0fb5b2edafb6839846b8fc3a14a73b6338b5956c");
        replayTicks(result.ticks().fluids(), "29d3b725440b1c1586c62b6922bec14784133d6e48846e564b7bbc15cf160cfa");
        System.out.println("Generated feature handoff: native blocks, six heightmaps, marks, deferred ticks and light");
    }

    private static void place(PlacedBlockFeature placed, FeatureRegion region, Pos pos, long seed) {
        var rng = WorldgenRandom.xoroshiro(0L);
        rng.setSeed(seed);
        if (!placed.place(region, rng, pos)) throw new AssertionError("feature fixture did not place");
    }

    private static Map<String, Object> sequence() {
        var spring = Map.of("type", "minecraft:spring_feature", "state", Map.of("id", "minecraft:water"),
                "valid_blocks", List.of("minecraft:bedrock", "minecraft:stone", "minecraft:deepslate"),
                "rock_count", 5L, "hole_count", 0L);
        var features = List.of(placement(spring, List.of()),
                placement(simple("granite", true), offset(2L)), placement(simple("soul_sand", false), offset(4L)),
                placement(simple("glowstone", false), offset(6L)));
        return placement(Map.of("type", "minecraft:sequence", "features", features), List.of());
    }

    private static Map<String, Object> simple(String block, boolean tick) {
        return Map.of("type", "minecraft:simple_block", "to_place", Map.of("id", "minecraft:" + block),
                "schedule_tick", tick);
    }

    private static List<?> offset(long x) { return List.of(Map.of("type", "minecraft:offset", "x", x, "y", 0L, "z", 0L)); }

    private static Map<String, Object> placement(Map<?, ?> feature, List<?> placement) {
        return Map.of("feature", feature, "placement", placement);
    }

    private static Map<ChunkPos, List<RuntimePalette>> quartNeighborhood(ClimateBiomeSource.Resolver biome, ChunkPos center) {
        var result = new HashMap<ChunkPos, List<RuntimePalette>>();
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            var pos = new ChunkPos(center.x() + dx, center.z() + dz);
            result.put(pos, biome.quartPalettes(pos, LEVEL.minY(), LEVEL.height()));
        }
        return result;
    }

    // The native features frame: expanded section, _WG maps, marks, final maps and generated proto ticks.
    private static byte[] observe(FeatureRegion.Decorated result) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        var world = result.terrain().column();
        for (int y = LEVEL.minY(); y < LEVEL.topExclusive(); y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            out.writeInt(world.block(x, y, z));
        writeHeights(out, world, List.of(OCEAN_FLOOR_WG, WORLD_SURFACE_WG));
        for (var section : result.terrain().postProcessing()) {
            out.writeInt(section.size());
            for (int v : section) out.writeInt(v);
        }
        writeHeights(out, world, List.of(WORLD_SURFACE, OCEAN_FLOOR, MOTION_BLOCKING, MOTION_BLOCKING_NO_LEAVES));
        for (var queue : List.of(result.ticks().blocks(), result.ticks().fluids())) {
            out.writeInt(queue.size());
            for (var tick : queue) {
                if (tick.delay() != 0) throw new AssertionError("generated tick was rebased too early");
                writeTick(out, tick.kind(), tick.position());
                out.writeInt(tick.priority());
            }
        }
        return bytes.toByteArray();
    }

    private static void writeHeights(DataOutputStream out, WorldChunk column, List<WorldChunk.Heightmap> kinds) throws Exception {
        for (var kind : kinds) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            out.writeInt(column.height(kind, x, z));
    }

    private static void checkLight(FeatureRegion region, ClimateBiomeSource.Resolver biome,
                                   FeatureRegion.Decorated center) throws Exception {
        var columns = new HashMap<ChunkPos, WorldChunk>();
        for (int x = -3; x <= -1; x++) for (int z = 2; z <= 4; z++) {
            var pos = new ChunkPos(x, z);
            var decorated = pos.equals(CENTER) ? center : region.handoff(pos, quartNeighborhood(biome, pos));
            columns.put(pos, decorated.terrain().column());
        }
        // Seed the native light probe with the nine actual output columns from its features frame.
        var light = WorldLighting.initializeFreshNeighborhood(CENTER, columns, true);
        hash("b4b0cd8a32965ec6f2a7722efddd084f22ed13e61ee9aec586c403ec78a615c9", observeLight(light));
        light.propagateChunk(CENTER);
        var bytes = new ByteArrayOutputStream();
        new DataOutputStream(bytes).writeInt(light.runLightUpdates().drainedEntries());
        bytes.writeBytes(observeLight(light));
        hash("5b00041ff12f5ba8d569d06ba6951718bfb0918d0971ed624ab024c366e607d9", bytes.toByteArray());
    }

    private static byte[] observeLight(WorldLighting light) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var data = new DataOutputStream(bytes);
        data.writeBoolean(light.lightEnabled(CENTER));
        data.writeByte(light.lightValue(false, new BlockPos(-18, -55, 54)));
        data.writeByte(light.lightValue(false, new BlockPos(-22, -54, 52)));
        var packet = new PacketWriter();
        light.lightData(CENTER).write(packet);
        data.writeInt(packet.size());
        data.write(packet.toByteArray());
        return bytes.toByteArray();
    }

    private static void replayTicks(List<Saved> pending, String nativeHash) throws Exception {
        var ticks = new ScheduledBlockTicks();
        var pos = new calcite.game.BlockPos.ChunkPos(CENTER.x(), CENTER.z());
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        ticks.register(pos, pending);
        collect(out, ticks, pos, 150);
        ticks.unpack(pos, 151);
        for (int time = 150; time <= 152; time++) collect(out, ticks, pos, time);
        hash(nativeHash, bytes.toByteArray());
    }

    private static void collect(DataOutputStream out, ScheduledBlockTicks ticks, calcite.game.BlockPos.ChunkPos pos,
                                long time) throws Exception {
        var due = ticks.collect(time, 100, Set.of(pos));
        out.writeInt(due.size());
        for (var entry : due) writeTick(out, entry.tick().kind(), entry.tick().position());
    }

    private static void writeTick(DataOutputStream out, int kind, calcite.game.BlockPos pos) throws Exception {
        out.writeInt(kind);
        out.writeInt(pos.x());
        out.writeInt(pos.y());
        out.writeInt(pos.z());
    }

    private static void hash(String expected, byte[] bytes) throws Exception {
        String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if (!actual.equals(expected)) throw new AssertionError(actual + " != " + expected);
    }
}
