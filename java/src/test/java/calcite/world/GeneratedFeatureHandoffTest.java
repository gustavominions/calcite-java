package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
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
import java.util.Optional;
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
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS");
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
        var bases = new ArrayList<NoiseTerrain.Chunk>();
        for (int z = 2; z <= 4; z++) for (int x = -3; x <= -1; x++) bases.add(generator.chunk(x, z, LEVEL));
        var region = region(bases, facts, biome, surface, shape);

        var placed = new PlacedBlockFeature(sequence(), facts, bounds);
        place(placed, region, new Pos(-24, -55, 54), 1);
        place(placed, region, new Pos(-28, -54, 52), 2);
        var result = region.handoff(CENTER, quartNeighborhood(biome, CENTER));
        hash("bb302fde3acdc4b71135d2ca89e472cec7f622d4f26f470fbc380917299d0cae", observe(result));
        checkLight(region, biome, result);
        replayTicks(result.ticks().blocks(), "76d2383c0dc31bea98e39b9e0fb5b2edafb6839846b8fc3a14a73b6338b5956c");
        replayTicks(result.ticks().fluids(), "29d3b725440b1c1586c62b6922bec14784133d6e48846e564b7bbc15cf160cfa");
        System.out.println("Generated feature handoff: native blocks, six heightmaps, marks, deferred ticks and light");

        var water = region(bases, facts, biome, surface, shape);
        var marked = new PlacedBlockFeature(markedSequence(), facts, bounds);
        place(marked, water, new Pos(-24, -55, 54), 1);
        place(marked, water, new Pos(-28, -54, 52), 2);
        checkPostLight(water, biome, facts, false);
        checkPostLight(water, biome, facts, true);
        System.out.println("Generated water marks: settled fresh light, native mark order, deferred owner ticks and incomplete unknown mark");

        var mushrooms = region(bases, facts, biome, surface, shape);
        place(new PlacedBlockFeature(mushroomSequence(), facts, bounds), mushrooms, new Pos(-24, -55, 54), 1);
        checkMushrooms(mushrooms, biome, facts, false);
        checkMushrooms(mushrooms, biome, facts, true);
        System.out.println("Generated mushroom marks: firm support stays, no support clears, unknown support withholds ticks");

        var snowy = region(bases, facts, biome, surface, shape);
        place(new PlacedBlockFeature(snowySequence(), facts, bounds), snowy, new Pos(-24, -55, 54), 1);
        checkSnowy(snowy, biome, facts, false);
        checkSnowy(snowy, biome, facts, true);
        System.out.println("Generated snowy marks: native ground marks, snow tag, both property edits and pending tick guard");
    }

    private static FeatureRegion region(List<NoiseTerrain.Chunk> bases, FeatureFacts facts, ClimateBiomeSource.Resolver biome,
                                        SurfaceAssets surface, SurfaceAssets.Settings shape) {
        return new FeatureRegion(CENTER.x(), CENTER.z(), facts,
                bases.stream().map(FeatureRegion.Chunk::new).toList(), SEED, biome, surface, shape.sea(), shape.height());
    }

    private static void place(PlacedBlockFeature placed, FeatureRegion region, Pos pos, long seed) {
        var rng = WorldgenRandom.xoroshiro(0L);
        rng.setSeed(seed);
        if (!placed.place(region, rng, pos)) throw new AssertionError("feature fixture did not place");
    }

    private static Map<String, Object> sequence() {
        var features = List.of(placement(spring(), List.of()),
                placement(simple("granite", true), offset(2L)), placement(simple("soul_sand", false), offset(4L)),
                placement(simple("glowstone", false), offset(6L)));
        return placement(Map.of("type", "minecraft:sequence", "features", features), List.of());
    }

    private static Map<String, Object> markedSequence() {
        var features = List.of(placement(simple("magma_block", false), List.of()),
                placement(simple("water", false), List.of(Map.of("type", "minecraft:offset", "x", 0L, "y", 1L, "z", 0L))),
                placement(simple("granite", true), offset(2L)), placement(spring(), offset(4L)));
        return placement(Map.of("type", "minecraft:sequence", "features", features), List.of());
    }

    private static Map<String, Object> mushroomSequence() {
        var features = List.of(placement(simple("grass_block", false), offset(0L, -1L)),
                placement(simple("red_mushroom", false), List.of()),
                placement(simple("stone", false), offset(2L, -1L)),
                placement(simple("brown_mushroom", false), offset(2L)),
                placement(simple("air", false), offset(2L, -1L)),
                placement(simple("granite", true), offset(4L)));
        return placement(Map.of("type", "minecraft:sequence", "features", features), List.of());
    }

    private static Map<String, Object> snowySequence() {
        var snowyPodzol = Map.of("type", "minecraft:simple_block",
                "to_place", Map.of("id", "minecraft:podzol", "properties", Map.of("snowy", "true")));
        var features = List.of(placement(simple("magma_block", false), List.of()),
                placement(simple("grass_block", false), offset(0L, 1L)), placement(simple("snow", false), offset(0L, 2L)),
                placement(simple("magma_block", false), offset(2L)), placement(snowyPodzol, offset(2L, 1L)),
                placement(simple("air", false), offset(2L, 2L)), placement(simple("granite", true), offset(4L)));
        return placement(Map.of("type", "minecraft:sequence", "features", features), List.of());
    }

    private static Map<String, Object> spring() {
        return Map.of("type", "minecraft:spring_feature", "state", Map.of("id", "minecraft:water"),
                "valid_blocks", List.of("minecraft:bedrock", "minecraft:stone", "minecraft:deepslate"),
                "rock_count", 5L, "hole_count", 0L);
    }

    private static Map<String, Object> simple(String block, boolean tick) {
        return Map.of("type", "minecraft:simple_block", "to_place", Map.of("id", "minecraft:" + block),
                "schedule_tick", tick);
    }

    private static List<?> offset(long x) { return offset(x, 0); }

    private static List<?> offset(long x, long y) {
        return List.of(Map.of("type", "minecraft:offset", "x", x, "y", y, "z", 0L));
    }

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
        // Seed the native light probe with the nine actual output columns from its features frame.
        var light = WorldLighting.initializeFreshNeighborhood(CENTER, columns(region, biome, center), true);
        hash("b4b0cd8a32965ec6f2a7722efddd084f22ed13e61ee9aec586c403ec78a615c9", observeLight(light));
        light.propagateChunk(CENTER);
        var bytes = new ByteArrayOutputStream();
        new DataOutputStream(bytes).writeInt(light.runLightUpdates().drainedEntries());
        bytes.writeBytes(observeLight(light));
        hash("5b00041ff12f5ba8d569d06ba6951718bfb0918d0971ed624ab024c366e607d9", bytes.toByteArray());
    }

    private static void checkPostLight(FeatureRegion generated, ClimateBiomeSource.Resolver biome, FeatureFacts facts, boolean unknown) throws Exception {
        var center = generated.handoff(CENTER, quartNeighborhood(biome, CENTER));
        hash("5130ef594b47021c386f5600a556982653d2726c51fd288a788756cbe48ec1d5", observe(center));
        var first = new calcite.game.BlockPos(-24, -54, 54);
        var second = new calcite.game.BlockPos(-28, -53, 52);
        var centerColumn = center.terrain().column();
        if (unknown) centerColumn.setBlock(second.x() & 15, second.y(), second.z() & 15, 0);

        var columns = columns(generated, biome, center);
        var light = WorldLighting.initializeFreshNeighborhood(CENTER, columns, true);
        var owner = new StockWaterPostProcessTest.ChunkWaterOwner(CENTER, centerColumn, light);
        require(GeneratedPostMarks.withoutMarks(center, light).isEmpty(), "unmarked route accepted real marks");
        var pass = new GeneratedPostMarks(center, light, owner, facts);
        require(pass.takeAfterMarks().isEmpty() && owner.edits.isEmpty(), "initialized is not lit");
        var onlyEnabled = WorldLighting.initializeFreshNeighborhood(CENTER, columns, true);
        onlyEnabled.setLightEnabled(CENTER, true);
        var notPropagated = new GeneratedPostMarks(center, onlyEnabled, owner, facts);
        require(notPropagated.takeAfterMarks().isEmpty() && owner.edits.isEmpty(), "manually enabled is not propagated");

        light.propagateChunk(CENTER);
        require(pass.takeAfterMarks().isEmpty() && owner.edits.isEmpty(), "propagated is not drained");
        light.runLightUpdates();

        var otherColumn = generated.handoff(CENTER, quartNeighborhood(biome, CENTER)).terrain().column();
        var wrongOwner = new StockWaterPostProcessTest.ChunkWaterOwner(CENTER, otherColumn, null);
        require(new GeneratedPostMarks(center, light, wrongOwner, facts).takeAfterMarks().isEmpty()
                && owner.state(first) == SurfaceAssets.state("minecraft:water"), "a different column's write yielded ticks");

        var queues = pass.takeAfterMarks();
        light.runLightUpdates();
        if (queues.isEmpty()) queues = pass.takeAfterMarks();
        var actual = owner.edits.stream().map(StockWaterPostProcessTest.Edit::at).toList();
        require(actual.equals(unknown ? List.of(first) : List.of(first, second)), "mark order or partial replay changed");
        int dragging = SurfaceAssets.state(Map.of("id", "minecraft:bubble_column", "properties", Map.of("drag", "true")));
        require(owner.edits.stream().allMatch(e -> e.flags() == 2 && e.state() == dragging), "wrong bubble writes");
        require(pass.takeAfterMarks().isEmpty(), "tick handoff can only be taken once");
        require(owner.edits.size() == actual.size(), "completed or blocked marks repeated");
        if (unknown) {
            require(queues.isEmpty() && owner.state(second) == 0, "unknown mark was consumed or yielded ticks");
            return;
        }
        var known = queues.orElseThrow().ticks();
        replayTicks(known.blocks(), "76d2383c0dc31bea98e39b9e0fb5b2edafb6839846b8fc3a14a73b6338b5956c");
        replayTicks(known.fluids(), "aadb9f55d771bb134f9fe2a78688ea00ac9b8312bfeaf0152b71005f5163a85c");
        verifyTickOwner(known);
    }

    private static void checkMushrooms(FeatureRegion generated, ClimateBiomeSource.Resolver biome, FeatureFacts facts,
                                       boolean unknown) throws Exception {
        var center = generated.handoff(CENTER, quartNeighborhood(biome, CENTER));
        hash("44c150cf6b0f466a62e54022c2e0b006a9fd9c7eb3447647152b3b9d98411d60", observe(center));
        var dryRed = new calcite.game.BlockPos(-24, -55, 54);
        var dryBrown = new calcite.game.BlockPos(-22, -55, 54);
        var column = center.terrain().column();
        int red = SurfaceAssets.state("minecraft:red_mushroom"), brown = SurfaceAssets.state("minecraft:brown_mushroom");
        for (int state : new int[]{red, brown}) {
            require(facts.fluid(state) == 0 && facts.shape(state).equals("VegetationBlock")
                    && facts.survive(state).equals("MushroomBlock"), "pinned dry mushroom facts");
        }
        require(StockMushroomPostProcess.after(facts, red, red) == 0, "another mushroom is not native center support");
        if (unknown) {
            column.setBlock(dryRed.x() & 15, dryRed.y() - 1, dryRed.z() & 15, 0);
            column.setBlock(dryBrown.x() & 15, dryBrown.y() - 1, dryBrown.z() & 15, SurfaceAssets.state("minecraft:oak_planks"));
        }

        var light = WorldLighting.initializeFreshNeighborhood(CENTER, columns(generated, biome, center), true);
        var owner = new StockWaterPostProcessTest.ChunkWaterOwner(CENTER, column, light);
        var pass = new GeneratedPostMarks(center, light, owner, facts);
        light.propagateChunk(CENTER);
        light.runLightUpdates();
        var queues = pass.takeAfterMarks();
        light.runLightUpdates();
        if (queues.isEmpty()) queues = pass.takeAfterMarks();
        if (unknown) {
            require(queues.isEmpty() && owner.state(dryBrown) == brown
                    && owner.edits.equals(List.of(new StockWaterPostProcessTest.Edit(dryRed, 0, 276))),
                    "unknown support did not stop at the completed prefix");
        } else {
            require(owner.state(dryRed) == red, "firm static support must preserve red mushroom");
            require(queues.orElseThrow().ticks().equals(center.ticks()) && center.ticks().blocks().size() == 1,
                    "fully processed mushrooms did not release the original queue");
            require(owner.edits.equals(List.of(new StockWaterPostProcessTest.Edit(dryBrown, 0, 276))) && owner.state(dryBrown) == 0,
                    "unsupported mushroom must clear to air once with native post flags");
        }
        require(pass.takeAfterMarks().isEmpty() && owner.edits.size() == 1,
                "mushroom path yielded ticks twice or repeated the completed prefix");
    }

    private static void checkSnowy(FeatureRegion generated, ClimateBiomeSource.Resolver biome, FeatureFacts facts,
                                   boolean unknown) throws Exception {
        var center = generated.handoff(CENTER, quartNeighborhood(biome, CENTER));
        hash("601199350e5aabedde98ae9adcea7dac76ba50af79717c3ba1ce3b708829d9aa", observe(center));
        var grass = new calcite.game.BlockPos(-24, -54, 54);
        var podzol = new calcite.game.BlockPos(-22, -54, 54);
        var column = center.terrain().column();
        if (unknown) column.setBlock(podzol.x() & 15, podzol.y(), podzol.z() & 15, 1);
        var light = WorldLighting.initializeFreshNeighborhood(CENTER, columns(generated, biome, center), true);
        var owner = new StockWaterPostProcessTest.ChunkWaterOwner(CENTER, column, light);
        var pass = new GeneratedPostMarks(center, light, owner, facts);
        light.propagateChunk(CENTER);
        light.runLightUpdates();
        var queues = pass.takeAfterMarks();
        light.runLightUpdates();
        if (queues.isEmpty()) queues = pass.takeAfterMarks();
        var grassEdit = new StockWaterPostProcessTest.Edit(grass, 8, 276);
        require(owner.state(grass) == 8, "marked grass did not become snowy");
        if (unknown) {
            require(queues.isEmpty() && owner.state(podzol) == 1 && owner.edits.equals(List.of(grassEdit)),
                    "unknown mark did not preserve the completed prefix and pending queues");
        } else {
            var podzolEdit = new StockWaterPostProcessTest.Edit(podzol, 13, 276);
            require(owner.edits.equals(List.of(grassEdit, podzolEdit)) && owner.state(podzol) == 13,
                    "snowy property writes did not follow native mark order");
            require(queues.orElseThrow().ticks().equals(center.ticks()), "snowy marks lost the original tick queue");
            for (String cover : List.of("snow", "snow_block", "powder_snow")) {
                int above = SurfaceAssets.state("minecraft:" + cover);
                require(StockSnowyPostProcess.after(facts, 11066, above) == 11065, "mycelium snow tag missed " + cover);
            }
            require(StockSnowyPostProcess.after(facts, 11065, 0) == 11066, "mycelium did not clear stale snowy flag");
        }
        require(pass.takeAfterMarks().isEmpty() && owner.edits.size() == (unknown ? 1 : 2),
                "snowy marks were replayed or released ticks again");
    }

    private static void verifyTickOwner(SavedChunkTicks.Queues pending) {
        var block = new ScheduledBlockTicks();
        var fluid = new ScheduledBlockTicks();
        var pos = new calcite.game.BlockPos.ChunkPos(CENTER.x(), CENTER.z());
        block.register(pos, pending.blocks());
        fluid.register(pos, pending.fluids());
        var level = LevelData.parse(new CompoundTag(Map.of("Time", new LongTag(150))));
        var owner = new PreparedOverworldTick(level, SavedWorldClocks.load(Optional.empty()), block, fluid);
        var actual = new ArrayList<String>();
        var ready = Set.of(pos);
        owner.runScheduled(true, () -> ready, t -> actual.add("block"), t -> actual.add("fluid"));
        require(actual.isEmpty(), "queues unpacked before the owner boundary");
        owner.tickTime(true, ignored -> {});
        owner.makeSendable(List.of(pos));
        owner.runScheduled(true, () -> ready, t -> actual.add("block"), t -> actual.add("fluid"));
        require(owner.gameTime() == 151 && actual.equals(List.of("block", "block", "fluid", "fluid")), "prepared tick owner order");
    }

    private static void require(boolean match, String context) {
        if (!match) throw new AssertionError(context);
    }

    private static Map<ChunkPos, WorldChunk> columns(FeatureRegion generated, ClimateBiomeSource.Resolver biome,
                                                     FeatureRegion.Decorated center) {
        var columns = new HashMap<ChunkPos, WorldChunk>();
        for (int x = -3; x <= -1; x++) for (int z = 2; z <= 4; z++) {
            var pos = new ChunkPos(x, z);
            var decorated = pos.equals(CENTER) ? center : generated.handoff(pos, quartNeighborhood(biome, pos));
            columns.put(pos, decorated.terrain().column());
        }
        return columns;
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
