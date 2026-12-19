package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.world.ExplicitFeatureCohort.Pass;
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

import static calcite.world.WorldChunk.Heightmap.*;

public final class ExplicitFeatureCohortTest {
    private static final ChunkPos CENTER = new ChunkPos(-2, 3);
    private static final ChunkPos EAST = new ChunkPos(-1, 3);
    private static final NoiseTerrain.Level LEVEL = new NoiseTerrain.Level(0, 16);
    private static final String SETTINGS = "minecraft:overworld";

    public static void main(String[] args) throws Exception {
        var factsPath = System.getenv("CALCITE_TEST_FEATURE_FACTS");
        var surfacePath = System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        var carverPath = System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if (factsPath == null || surfacePath == null || carverPath == null) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS");
            return;
        }
        var facts = FeatureFacts.open(Path.of(factsPath));
        var surface = SurfaceAssets.open(Path.of(surfacePath));
        var carvers = CarverAssets.open(Path.of(carverPath));
        var source = ClimateBiomeSource.read(Map.of("type", "minecraft:fixed", "biome", "minecraft:plains"));
        var generator = new CarverTerrain(surface, carvers, SETTINGS, 42, source, null, null);
        var fresh = new HashMap<ChunkPos, NoiseTerrain.Chunk>();
        for (int z = 1; z <= 5; z++) for (int x = -4; x <= 0; x++)
            fresh.put(new ChunkPos(x, z), generator.chunk(x, z, LEVEL));

        check(new ExplicitFeatureCohort(CENTER, order(false), fresh, facts, surface, SETTINGS, source, 42, selector()),
                order(false), 89, 11, "77794c9eb1be8fb0b21cb7a478c73938e6abcd2d3ab66e7af34b4c45c997f58b");
        check(new ExplicitFeatureCohort(CENTER, order(true), fresh, facts, surface, SETTINGS, source, 42, selector()),
                order(true), 1, 16, "f3fd7738694e3dbc936a84634acee39e1bd807bb0fffd2a3985ff056aa0cbe67");

        reject(() -> new ExplicitFeatureCohort(CENTER, order(false).subList(0, 8), fresh, facts, surface, SETTINGS, source, 42, selector()));
        var duplicate = new ArrayList<>(order(false));
        duplicate.set(8, duplicate.getFirst());
        reject(() -> new ExplicitFeatureCohort(CENTER, duplicate, fresh, facts, surface, SETTINGS, source, 42, selector()));
        var entity = new ExplicitFeatureCohort(CENTER, order(false), fresh, facts, surface, SETTINGS, source, 42, simple("chest"));
        for (int i = 0; i < 9; i++) require(entity.advance(), "block entity case did not run its real pass");
        require(entity.take().isEmpty(), "a pending block entity yielded an entity-free receipt");

        fresh.remove(new ChunkPos(0, 5));
        reject(() -> new ExplicitFeatureCohort(CENTER, order(false), fresh, facts, surface, SETTINGS, source, 42, selector()));
        System.out.println("Explicit cohort: nine actual passes, sealed receipt, and two native neighboring-write orders");
    }

    private static void check(ExplicitFeatureCohort cohort, List<Pass> plan, int state, int finalFloor, String nativeHash) throws Exception {
        require(cohort.take().isEmpty(), "receipt before any placements");
        for (int i = 0; i < 8; i++) {
            require(cohort.advance(), "the owner failed to execute a planned pass");
            require(cohort.take().isEmpty(), "a contributor has not run yet");
        }
        require(cohort.advance(), "last pass was not executed");
        var receipt = cohort.take().orElseThrow();
        require(receipt.order().equals(plan) && receipt.columns().size() == 9, "receipt order or window");
        require(!cohort.advance() && cohort.take().isEmpty(), "late write or duplicate owner transfer");

        var column = receipt.columns().get(CENTER).terrain().column();
        require(column.block(15, 15, 6) == state, "east pass did not update the center boundary");
        require(column.height(WORLD_SURFACE_WG, 15, 6) == 11 && column.height(OCEAN_FLOOR_WG, 15, 6) == 11,
                "neighbor pass overwrote generation maps");
        require(column.height(WORLD_SURFACE, 15, 6) == 16 && column.height(OCEAN_FLOOR, 15, 6) == finalFloor,
                "neighbor pass did not update final maps");

        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(snapshot(receipt, CENTER)));
        require(hash.equals(nativeHash), "nine native columns differ: " + hash);
        var bodies = new HashMap<ChunkPos, WorldChunk>();
        receipt.columns().forEach((pos, decorated) -> bodies.put(pos, decorated.terrain().column()));
        var light = WorldLighting.initializeFreshNeighborhood(CENTER, bodies, true);
        require(!light.lightEnabled(CENTER), "a decoration receipt must not propagate or publish light");
    }

    private static List<Pass> order(boolean reverse) {
        var plan = new ArrayList<Pass>();
        for (int x = -3; x <= -1; x++) for (int z = 2; z <= 4; z++) {
            var pos = new ChunkPos(x, z);
            if (!pos.equals(CENTER) && !pos.equals(EAST)) plan.add(new Pass(pos, new Pos(x * 16, 15, z * 16), 2));
        }
        var center = new Pass(CENTER, new Pos(-17, 15, 54), 7);
        var east = new Pass(EAST, new Pos(-17, 15, 54), 1);
        plan.addAll(4, reverse ? List.of(east, center) : List.of(center, east));
        return plan;
    }

    private static Map<?, ?> selector() {
        return choice(choice(simple("stone"), simple("water")), placed(Map.of("type", "minecraft:no_op")));
    }

    private static Map<?, ?> choice(Map<?, ?> yes, Map<?, ?> no) {
        return placed(Map.of("type", "minecraft:random_boolean_selector", "feature_true", yes, "feature_false", no));
    }

    private static Map<?, ?> simple(String id) {
        return placed(Map.of("type", "minecraft:simple_block", "to_place", Map.of("id", "minecraft:" + id)));
    }

    private static Map<?, ?> placed(Map<?, ?> feature) {
        return Map.of("feature", feature, "placement", List.of());
    }

    // Native shared features output, restricted to the nine transferred columns with blocks expanded.
    static byte[] snapshot(ExplicitFeatureCohort.Receipt receipt, ChunkPos center) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        for (int cz = center.z() - 1; cz <= center.z() + 1; cz++) for (int cx = center.x() - 1; cx <= center.x() + 1; cx++) {
            var result = receipt.columns().get(new ChunkPos(cx, cz));
            var column = result.terrain().column();
            out.writeInt(cx);
            out.writeInt(cz);
            for (int y = column.minY(); y < column.maxYExclusive(); y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                out.writeInt(column.block(x, y, z));
            heights(out, column, List.of(OCEAN_FLOOR_WG, WORLD_SURFACE_WG));
            for (var marks : result.terrain().postProcessing()) {
                out.writeInt(marks.size());
                for (int offset : marks) out.writeInt(offset);
            }
            heights(out, column, List.of(WORLD_SURFACE, OCEAN_FLOOR, MOTION_BLOCKING, MOTION_BLOCKING_NO_LEAVES));
            out.writeInt(0); // entity-free receipt
            for (var ticks : List.of(result.ticks().blocks(), result.ticks().fluids())) {
                out.writeInt(ticks.size());
                for (var tick : ticks) {
                    out.writeInt(tick.kind());
                    out.writeInt(tick.position().x());
                    out.writeInt(tick.position().y());
                    out.writeInt(tick.position().z());
                    out.writeInt(tick.priority());
                }
            }
            out.writeInt(0);
        }
        return bytes.toByteArray();
    }

    private static void heights(DataOutputStream out, WorldChunk column, List<WorldChunk.Heightmap> kinds) throws Exception {
        for (var kind : kinds) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            out.writeInt(column.height(kind, x, z));
    }

    private static void reject(Runnable operation) {
        try { operation.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid feature dependency window or plan");
    }

    private static void require(boolean match, String message) {
        if (!match) throw new AssertionError(message);
    }
}
