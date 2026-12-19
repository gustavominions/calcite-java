package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.game.ChunkDistanceManager;
import calcite.game.LevelTickReadiness;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.PacketWriter;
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
import java.util.Optional;
import java.util.Set;

public final class ExplicitEndClosureTest {
    private static final ChunkPos CENTER = new ChunkPos(64, 0), EAST = new ChunkPos(65, 0);
    private static final Pos ORIGIN = new Pos(1039, 200, 4);
    private static final String END = "minecraft:end";
    private static final String BARRENS = "minecraft:end_barrens";
    private static final int TIME = 150;

    public static void main(String[] args) throws Exception {
        String factsPath = System.getenv("CALCITE_TEST_FEATURE_FACTS");
        String surfacesPath = System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        String carversPath = System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if (factsPath == null || surfacesPath == null || carversPath == null) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS");
            return;
        }
        var facts = FeatureFacts.open(Path.of(factsPath));
        var surface = SurfaceAssets.open(Path.of(surfacesPath));
        var carvers = CarverAssets.open(Path.of(carversPath));
        check(facts.biomeSteps(BARRENS).isEmpty() && !facts.resolve("worldgen/biome", "#minecraft:has_structure/end_city").contains(BARRENS),
                "not a feature-free, End-city-free stock biome");
        var source = ClimateBiomeSource.read(Map.of("type", "minecraft:fixed", "biome", BARRENS));
        var terrain = new CarverTerrain(surface, carvers, END, 42, source, null, null);
        var level = new NoiseTerrain.Level(0, 256);
        var bodies = new HashMap<ChunkPos, NoiseTerrain.Chunk>();
        for (int z = -2; z <= 2; z++) for (int x = 62; x <= 66; x++)
            bodies.put(new ChunkPos(x, z), terrain.chunk(x, z, level));
        var cohort = new ExplicitFeatureCohort(CENTER, plan(), bodies, facts, surface, END, source, 42, features());

        for (int i = 0; i < 8; i++) {
            check(cohort.advance(), "owner did not execute its plan");
            check(cohort.take().isEmpty(), "receipt escaped before the east pass");
        }
        check(cohort.advance(), "east pass was not retained");
        var receipt = cohort.take().orElseThrow();
        hash("b081fe30672eb67fee57ec55135ac10d074c20ad180a14d912b183a20e325fe3",
                ExplicitFeatureCohortTest.snapshot(receipt, CENTER));
        var center = receipt.columns().get(CENTER);
        var body = center.terrain().column();
        check(center.terrain().postProcessing().get(12).equals(List.of(1183)), "actual generated grass mark");

        var columns = new HashMap<ChunkPos, WorldChunk>();
        receipt.columns().forEach((pos, decorated) -> columns.put(pos, decorated.terrain().column()));
        var light = WorldLighting.initializeFreshNeighborhood(CENTER, columns, true);
        var owner = new StockWaterPostProcessTest.ChunkWaterOwner(CENTER, body, light);
        var post = new GeneratedPostMarks(center, light, owner, facts);
        hash("8e19c8b6e007a8251a0519c293317ebceb350de1b3f1f274948c19e2fe25072f", lightSnapshot(light));
        check(post.takeAfterMarks().isEmpty(), "fresh initialization is not propagated light");
        light.propagateChunk(CENTER);
        check(post.takeAfterMarks().isEmpty(), "pending propagation is not settled light");
        var completed = new ByteArrayOutputStream();
        new DataOutputStream(completed).writeInt(light.runLightUpdates().drainedEntries());
        completed.writeBytes(lightSnapshot(light));
        hash("85ef662f6ffcdf8efe0b260fdd806fe007aaa3161024b7d7098905128b70f9c9", completed.toByteArray());

        var queues = post.takeAfterMarks();
        light.runLightUpdates();
        if (queues.isEmpty()) queues = post.takeAfterMarks();
        var delivered = queues.orElseThrow();
        check(owner.edits.equals(List.of(new StockWaterPostProcessTest.Edit(new calcite.game.BlockPos(1039, 201, 4), 8, 276))),
                "native snowy-block result did not reach the owner exactly once");
        check(post.takeAfterMarks().isEmpty() && owner.edits.size() == 1, "mark or queue replayed");
        check(delivered.position().equals(CENTER) && delivered.ticks().equals(center.ticks()),
                "generation's owner or queues changed during the mark pass");
        stagePendingTicks(delivered);
        System.out.println("Explicit End closure: native light, finished mark, pending queues and a synthetic owner readiness replay");
    }

    private static List<Pass> plan() {
        var order = new ArrayList<Pass>();
        for (int x = 63; x <= 65; x++) for (int z = -1; z <= 1; z++) {
            var pos = new ChunkPos(x, z);
            if (!pos.equals(CENTER) && !pos.equals(EAST)) order.add(new Pass(pos, new Pos(x * 16, 200, z * 16), 2));
        }
        order.add(4, new Pass(CENTER, ORIGIN, 7));
        order.add(new Pass(EAST, ORIGIN, 1));
        return order;
    }

    private static Map<?, ?> features() {
        var steps = new ArrayList<Map<?, ?>>(List.of(simple("magma_block", 0, 0, 0, false),
                simple("grass_block", 0, 1, 0, false), simple("glowstone", -1, 2, 0, false),
                simple("granite", -2, 1, 0, true)));
        for (int[] p : new int[][]{{-6,0,0},{-4,0,0},{-5,0,-1},{-5,0,1},{-5,-1,0},{-5,1,0}})
            steps.add(simple("deepslate", p[0], p[1], p[2], false));
        steps.add(place(Map.of("type", "minecraft:spring_feature", "state", Map.of("id", "minecraft:water"),
                "valid_blocks", List.of("minecraft:deepslate"), "rock_count", 5L, "hole_count", 0L), -5, 0, 0));
        return choose(choose(place(Map.of("type", "minecraft:sequence", "features", steps), 0, 0, 0),
                        simple("snow", 0, 2, 0, false)), place(Map.of("type", "minecraft:no_op"), 0, 0, 0));
    }

    private static Map<?, ?> simple(String id, int x, int y, int z, boolean tick) {
        return place(Map.of("type", "minecraft:simple_block", "to_place", Map.of("id", "minecraft:" + id),
                "schedule_tick", tick), x, y, z);
    }

    private static Map<?, ?> choose(Map<?, ?> yes, Map<?, ?> no) {
        return place(Map.of("type", "minecraft:random_boolean_selector", "feature_true", yes, "feature_false", no), 0, 0, 0);
    }

    private static Map<?, ?> place(Map<?, ?> feature, int x, int y, int z) {
        return Map.of("feature", feature, "placement", x == 0 && y == 0 && z == 0 ? List.of()
                : List.of(Map.of("type", "minecraft:offset", "x", (long) x, "y", (long) y, "z", (long) z)));
    }

    private static byte[] lightSnapshot(WorldLighting light) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeBoolean(light.lightEnabled(CENTER));
        out.writeByte(light.lightValue(false, new BlockPos(1038, 202, 4)));
        out.writeByte(light.lightValue(true, new BlockPos(1039, 203, 4)));
        var packet = new PacketWriter();
        light.lightData(CENTER).write(packet);
        out.writeInt(packet.size());
        out.write(packet.toByteArray());
        return bytes.toByteArray();
    }

    private static void stagePendingTicks(GeneratedPostMarks.Pending pending) throws Exception {
        var blocks = new ScheduledBlockTicks();
        var fluids = new ScheduledBlockTicks();
        var key = new calcite.game.BlockPos.ChunkPos(CENTER.x(), CENTER.z());
        var sentinel = new ScheduledBlockTicks.Saved(7, new calcite.game.BlockPos(1039, 202, 4), 5, 0);

        fluids.register(key, List.of(sentinel));
        var prepared = owner(blocks, fluids);
        check(!prepared.registerGeneratedPending(pending) && !blocks.loaded(key)
                && fluids.save(key, TIME).orElseThrow().equals(List.of(sentinel)), "occupied fluids allowed partial registration");
        fluids.unload(key, TIME);
        blocks.register(key, List.of(sentinel));
        check(!prepared.registerGeneratedPending(pending) && !fluids.loaded(key)
                && blocks.save(key, TIME).orElseThrow().equals(List.of(sentinel)), "occupied blocks allowed partial registration");
        blocks.unload(key, TIME);
        check(!owner(blocks, blocks).registerGeneratedPending(pending) && !blocks.loaded(key), "aliased queues accepted generation");

        check(prepared.registerGeneratedPending(pending), "fresh pending handoff was refused");
        var beforeBlock = blocks.save(key, prepared.gameTime()).orElseThrow();
        var beforeFluid = fluids.save(key, prepared.gameTime()).orElseThrow();
        var rejectedBlock = new ScheduledBlockTicks();
        var rejectedFluid = new ScheduledBlockTicks();
        check(!prepared.registerGeneratedPending(pending)
                && !owner(rejectedBlock, rejectedFluid).registerGeneratedPending(pending)
                && rejectedBlock.count() == 0 && rejectedFluid.count() == 0, "pending handoff was accepted twice");

        // There is no holder/ticking/entity-loading result in this detached owner.
        prepared.runScheduled(true, Set::of,
                ignored -> { throw new AssertionError("block tick ran without eligibility"); },
                ignored -> { throw new AssertionError("fluid tick ran without eligibility"); });
        check(blocks.scheduled(key).isEmpty() && fluids.scheduled(key).isEmpty(), "pending queues were unpacked");
        check(beforeBlock.equals(blocks.save(key, TIME).orElseThrow()) && beforeFluid.equals(fluids.save(key, TIME).orElseThrow()),
                "pending queues changed at an empty prepared readiness pass");
        nativePending(beforeBlock, blocks.count(key), "8bd0f876a623f9eab9e6132d971ed8a5b48a5781df155eb850a68dea323b9aef");
        nativePending(beforeFluid, fluids.count(key), "f8cec57b185b557f92cd143435fbbaebceeb41ce794d3d04022fca136afa48f3");

        replayExplicitReadiness(prepared, blocks, fluids, key);
    }

    private static void replayExplicitReadiness(PreparedOverworldTick prepared, ScheduledBlockTicks blocks,
                                                ScheduledBlockTicks fluids, calcite.game.BlockPos.ChunkPos key) throws Exception {
        var ready = new LevelTickReadiness(blocks, fluids, true);
        ready.simulationLevel(key, ChunkDistanceManager.BLOCK_LEVEL);
        ready.applyDistanceWakes();
        var pendingBlocks = ready.takeBlocks(prepared.gameTime(), 65_536, true);
        var pendingFluids = ready.takeFluids(prepared.gameTime(), 65_536, true);
        check(pendingBlocks.isEmpty() && pendingFluids.isEmpty(), "simulation range alone released pending work");

        // only the test owner supplies these events; nothing in generation infers them.
        prepared.tickTime(true, ignored -> {});
        long unpackedAt = prepared.gameTime();
        ready.bodyPromoted(key);
        prepared.makeSendable(List.of(key));
        var blockTrace = new ByteArrayOutputStream();
        var fluidTrace = new ByteArrayOutputStream();
        var blockOut = new DataOutputStream(blockTrace);
        var fluidOut = new DataOutputStream(fluidTrace);
        writeRan(blockOut, pendingBlocks);
        writeRan(fluidOut, pendingFluids);
        writeActive(blockOut, blocks, key);
        writeActive(fluidOut, fluids, key);

        var stalledBlocks = ready.takeBlocks(unpackedAt, 65_536, true);
        var stalledFluids = ready.takeFluids(unpackedAt, 65_536, true);
        check(stalledBlocks.isEmpty() && stalledFluids.isEmpty(), "body promotion substituted for entity attachment");
        writeRan(blockOut, stalledBlocks);
        writeRan(fluidOut, stalledFluids);
        var beforeAttach = ready.epochs();
        ready.entitiesLoaded(key, true);
        check(ready.epochs().equals(beforeAttach), "entity attachment should wake both queues without a new epoch");
        check(ready.takeBlocks(unpackedAt, 65_536, false).isEmpty()
                && ready.takeFluids(unpackedAt, 65_536, false).isEmpty(), "frozen upkeep drained prepared work");

        var ranBlocks = ready.takeBlocks(unpackedAt, 65_536, true);
        check(ranBlocks.size() == 1 && blocks.count(key) == 0 && fluids.count(key) == 1,
                "block phase must select its own work before fluids are collected");
        writeRan(blockOut, ranBlocks);
        var ranFluids = ready.takeFluids(unpackedAt, 65_536, true);
        check(ranFluids.size() == 1 && fluids.count(key) == 0, "fluid phase did not select its work exactly once");
        writeRan(fluidOut, ranFluids);

        prepared.tickTime(true, ignored -> {});
        writeRan(blockOut, ready.takeBlocks(prepared.gameTime(), 65_536, true));
        writeRan(fluidOut, ready.takeFluids(prepared.gameTime(), 65_536, true));
        blockOut.writeInt((int) blocks.count());
        fluidOut.writeInt((int) fluids.count());
        // native ticks: add, tick pending, unpack at 151, dump, no eligibility, eligible twice, count.
        hash("7b2b2ef632852ae2ce50669fb5e1eaf2374193d04565e31b91f9474708b1f0f8", blockTrace.toByteArray());
        hash("5709bf6f38a2791a21791801e6ff54f480543a08b0a1c65cd247fb6ae52a7a8f", fluidTrace.toByteArray());
    }

    private static void writeActive(DataOutputStream out, ScheduledBlockTicks queue,
                                    calcite.game.BlockPos.ChunkPos key) throws Exception {
        var next = queue.nextTicks();
        out.writeInt(next.size());
        for (var entry : next) {
            out.writeLong(entry.getKey());
            out.writeLong(entry.getValue());
        }
        out.writeInt(1);
        out.writeLong(key.pack());
        var scheduled = queue.scheduled(key);
        out.writeInt(scheduled.size());
        for (var tick : scheduled) {
            writeTickPosition(out, tick);
            out.writeLong(tick.trigger());
            out.writeInt(tick.priority());
            out.writeLong(tick.order());
        }
        out.writeInt(queue.count(key));
    }

    private static void writeRan(DataOutputStream out, List<ScheduledBlockTicks.Owned> work) throws Exception {
        out.writeInt(work.size());
        for (var tick : work) {
            check(tick.chunk().x() == CENTER.x() && tick.chunk().z() == CENTER.z(), "scheduled work escaped its owner");
            writeTickPosition(out, tick.tick());
        }
    }

    private static void writeTickPosition(DataOutputStream out, ScheduledBlockTicks.Tick tick) throws Exception {
        out.writeInt(tick.kind());
        out.writeInt(tick.position().x());
        out.writeInt(tick.position().y());
        out.writeInt(tick.position().z());
    }

    private static PreparedOverworldTick owner(ScheduledBlockTicks blocks, ScheduledBlockTicks fluids) {
        var metadata = LevelData.parse(new CompoundTag(Map.of("Time", new LongTag(TIME))));
        return new PreparedOverworldTick(metadata, SavedWorldClocks.load(Optional.empty()), blocks, fluids);
    }

    private static void nativePending(List<ScheduledBlockTicks.Saved> ticks, int count, String expected) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(ticks.size());
        for (var tick : ticks) {
            out.writeInt(tick.kind());
            out.writeInt(tick.position().x());
            out.writeInt(tick.position().y());
            out.writeInt(tick.position().z());
            out.writeInt(tick.delay());
            out.writeInt(tick.priority());
        }
        out.writeInt(0); // no eligible ticks in the native fixture
        out.writeInt(count);
        hash(expected, bytes.toByteArray());
    }

    private static void hash(String expected, byte[] bytes) throws Exception {
        var actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        check(actual.equals(expected), actual + " != " + expected);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
