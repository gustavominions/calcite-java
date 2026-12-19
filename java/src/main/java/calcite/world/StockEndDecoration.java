package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** A bounded fresh stock End cohort, with no structure starts or level side effects. */
final class StockEndDecoration {
    private static final String END = "minecraft:end";
    private static final NoiseTerrain.Level LEVEL = new NoiseTerrain.Level(0, 256);

    private final ChunkPos center;
    private final long seed;
    private final FeatureFacts facts;
    private final SurfaceAssets surfaces;
    private final CarverAssets carvers;
    private final ClimateBiomeSource source = ClimateBiomeSource.read(Map.of("type", "minecraft:the_end"));
    private final StructureStarts resolver;
    private final Set<ChunkPos> unchecked;
    private boolean rejected, consumed;
    private Map<ChunkPos, FeatureRegion.Decorated> lightColumns;

    record Lit(ChunkPos position, int drainedEntries) {}

    static final class Initialized {
        private final ChunkPos center;
        private final List<ChunkPos> initialized;
        private final WorldLighting light;
        private final Optional<GeneratedPostMarks> unmarked;
        private boolean holderFull, lit;

        private Initialized(ChunkPos center, Map<ChunkPos, WorldChunk> columns, FeatureRegion.Decorated middle) {
            this.center = center;
            // the pinned stock End dimension has skylight.
            light = WorldLighting.initializeFreshNeighborhood(center, columns, true);
            initialized = List.copyOf(columns.keySet());
            unmarked = GeneratedPostMarks.withoutMarks(middle, light);
        }

        List<ChunkPos> initializedColumns() { return initialized; }
        boolean hasLightWork() { return light.hasLightWork(); }
        boolean lightEnabled(ChunkPos position) { return light.lightEnabled(position); }
        int lightValue(boolean sky, BlockPos position) { return light.lightValue(sky, position); }
        ChunkPacket.Light lightData(ChunkPos position) { return light.lightData(position); }

        /** Feed holder intent; this cohort has a complete initialized neighborhood only for its center. */
        void holderFull(ChunkPos position, boolean full) {
            if (center.equals(position)) holderFull = full;
        }

        /** One fresh center can be lit after its holder asks for it. This is not chunk admission. */
        Optional<Lit> stepLight() {
            if (!holderFull || lit) return Optional.empty();
            light.propagateChunk(center);
            int drained = light.runLightUpdates().drainedEntries();
            lit = true;
            return Optional.of(new Lit(center, drained));
        }

        Optional<GeneratedPostMarks.Pending> takeUnmarkedTicks() {
            return unmarked.flatMap(GeneratedPostMarks::takeAfterMarks);
        }
    }

    StockEndDecoration(ChunkPos center, long seed, FeatureFacts facts, SurfaceAssets surfaces,
                       CarverAssets carvers, StructureAssets structures) {
        this.center = center;
        this.seed = seed;
        this.facts = facts;
        this.surfaces = surfaces;
        this.carvers = carvers;
        var placement = new StructurePlacements(structures, END, seed, source);
        resolver = new StructureStarts(surfaces, structures, placement, seed, END, LEVEL, source);
        // nine passes write the 5x5 terrain window. each terrain's starts extend eight more.
        unchecked = new HashSet<>(around(center, 10));
    }

    boolean checkStart(ChunkPos position) {
        if (rejected || consumed || !unchecked.contains(position)) return false;
        if (!resolver.startsAt(position.x(), position.z()).isEmpty()) {
            rejected = true;
            return false;
        }
        unchecked.remove(position);
        return true;
    }

    Optional<Map<ChunkPos, FeatureRegion.Chunk>> decorate() {
        if (rejected || consumed || !unchecked.isEmpty()) return Optional.empty();
        consumed = true;
        var router = new ClimateRouter(END, seed);
        var biomeSource = source.resolver(router);
        var quarts = new HashMap<ChunkPos, List<RuntimePalette>>();
        for (var position : around(center, 3)) quarts.put(position, biomeSource.quartPalettes(position, 0, LEVEL.height()));
        var biomeRegistry = VanillaWorldRegistries.v26_4_1().biomes();
        FeatureRegion.QuartBiomes retained = (x, y, z) -> {
            var section = quarts.get(new ChunkPos(x >> 2, z >> 2)).get(y >> 2);
            return ((StringTag) biomeRegistry.encode(section.get(x & 3, y & 3, z & 3))).value();
        };

        var terrain = new CarverTerrain(surfaces, carvers, END, seed, source, null, null);
        var bodies = new HashMap<ChunkPos, FeatureRegion.Chunk>();
        for (var position : around(center, 2))
            bodies.put(position, new FeatureRegion.Chunk(terrain.chunk(position.x(), position.z(), LEVEL)));

        var settings = surfaces.readSettings(END);
        var bounds = new CarverProviders.Bounds(settings.minY(), settings.height(), settings.sea());
        var stock = new StockDecorator(facts, source, router, bounds);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var position = new ChunkPos(center.x() + dx, center.z() + dz);
            var neighborhood = around(position, 1);
            var region = FeatureRegion.withRetainedBiomes(position.x(), position.z(), facts, neighborhood.stream().map(bodies::get).toList(),
                    seed, retained, surfaces, settings.sea(), settings.height(), settings.legacy()).withSkyLight(false);
            stock.decorateRetained(region, position.x(), position.z(), seed, neighborhood.stream().map(quarts::get).toList());
            if (!region.poiChanges().isEmpty()) return Optional.empty();
        }
        for (var body : bodies.values())
            if (!body.blockEntities.isEmpty() || !body.entities.isEmpty()) return Optional.empty();
        var snapshots = new HashMap<ChunkPos, FeatureRegion.Decorated>();
        for (var position : around(center, 1)) {
            var neighborhood = new HashMap<ChunkPos, List<RuntimePalette>>();
            for (var near : around(position, 1)) neighborhood.put(near, quarts.get(near));
            snapshots.put(position, FeatureRegion.handoff(position, bodies.get(position), seed, neighborhood));
        }
        lightColumns = Map.copyOf(snapshots);
        // the light snapshots own separate bodies; these detached originals can no longer edit them.
        return Optional.of(Map.copyOf(bodies));
    }

    Optional<Initialized> initializeLight() {
        if (lightColumns == null) return Optional.empty();
        var decorated = lightColumns;
        lightColumns = null;
        var columns = new LinkedHashMap<ChunkPos, WorldChunk>();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var pos = new ChunkPos(center.x() + dx, center.z() + dz);
            columns.put(pos, decorated.get(pos).terrain().column());
        }
        return Optional.of(new Initialized(center, columns, decorated.get(center)));
    }

    private static List<ChunkPos> around(ChunkPos position, int radius) {
        var result = new ArrayList<ChunkPos>();
        for (int z = -radius; z <= radius; z++) for (int x = -radius; x <= radius; x++)
            result.add(new ChunkPos(Math.addExact(position.x(), x), Math.addExact(position.z(), z)));
        return result;
    }
}
