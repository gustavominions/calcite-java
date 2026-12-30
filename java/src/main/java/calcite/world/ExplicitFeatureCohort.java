package calcite.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Owner-confined fresh plan of nine explicit placements, not a stock decoration scheduler. */
final class ExplicitFeatureCohort {
    record Pass(ChunkPos center, FeatureRegion.Pos origin, long seed) {}

    static final class Receipt {
        private final List<Pass> order;
        private final Map<ChunkPos, FeatureRegion.Decorated> columns;

        private Receipt(List<Pass> order, Map<ChunkPos, FeatureRegion.Decorated> columns) {
            this.order = order;
            this.columns = Map.copyOf(columns);
        }

        List<Pass> order() { return order; }
        Map<ChunkPos, FeatureRegion.Decorated> columns() { return columns; }
    }

    private final ChunkPos center;
    private final List<Pass> plan;
    private final Map<ChunkPos, FeatureRegion.Chunk> terrain = new HashMap<>();
    private final Map<ChunkPos, List<RuntimePalette>> quarts = new HashMap<>();
    private final FeatureFacts facts;
    private final SurfaceAssets surface;
    private final SurfaceAssets.Settings settings;
    private final ClimateBiomeSource.Resolver biomes;
    private final PlacedBlockFeature feature;
    private final long seed;
    private int next;
    private boolean failed, taken;

    ExplicitFeatureCohort(ChunkPos center, List<Pass> plan, Map<ChunkPos, NoiseTerrain.Chunk> fresh,
                          FeatureFacts facts, SurfaceAssets surface, String settingsId,
                          ClimateBiomeSource source, long seed, Object feature) {
        this.center = center;
        this.plan = List.copyOf(plan);
        this.facts = facts;
        this.surface = surface;
        this.seed = seed;
        if (source.possibleBiomes().size() != 1) throw new UnsupportedOperationException("explicit cohort needs one possible biome");
        if (this.plan.size() != 9 || !new HashSet<>(window(center, 1)).equals(new HashSet<>(this.plan.stream().map(Pass::center).toList())))
            throw new IllegalArgumentException("expected one pass for each of the nine centers");
        if (fresh.size() != 25 || fresh.get(center) == null)
            throw new IllegalArgumentException("expected the 5x5 owned terrain window");
        var level = fresh.get(center).level();
        for (var pass : this.plan) {
            var origin = pass.origin();
            if (origin.y() < level.minY() || origin.y() >= level.topExclusive()
                    || !window(pass.center(), 1).contains(new ChunkPos(origin.x() >> 4, origin.z() >> 4)))
                throw new IllegalArgumentException("explicit placement origin outside its write region");
        }

        settings = surface.readSettings(settingsId);
        biomes = source.resolver(new ClimateRouter(settingsId, seed));
        for (var pos : window(center, 2)) {
            var chunk = fresh.get(pos);
            if (chunk == null || !level.equals(chunk.level()))
                throw new IllegalArgumentException("missing or mismatched terrain column");
            terrain.put(pos, new FeatureRegion.Chunk(chunk));
            quarts.put(pos, biomes.quartPalettes(pos, level.minY(), level.height()));
        }
        this.feature = new PlacedBlockFeature(feature, facts,
                // Material feature providers own the complete noise shape;
                // only actual writes are limited by the held level.
                new CarverProviders.Bounds(settings.minY(), settings.height(), settings.sea()));
    }

    boolean advance() {
        if (failed || taken || next == plan.size()) return false;
        var pass = plan.get(next);
        try {
            var region = region(pass.center());
            var random = WorldgenRandom.xoroshiro(0L);
            random.setSeed(pass.seed());
            feature.place(region, random, pass.origin());
            if (!region.poiChanges().isEmpty()) throw new UnsupportedOperationException("explicit cohort does not retain POI edits");
        } catch (RuntimeException rejected) {
            // Placement may already have changed its writable neighbors; do not replay that pass.
            failed = true;
            throw rejected;
        }
        next++;
        return true;
    }

    Optional<Receipt> take() {
        if (failed || taken || next != plan.size()) return Optional.empty();
        for (var column : terrain.values()) {
            if (!column.blockEntities.isEmpty() || !column.entities.isEmpty()) {
                failed = true;
                return Optional.empty();
            }
        }
        var snapshots = new LinkedHashMap<ChunkPos, FeatureRegion.Decorated>();
        for (var pos : window(center, 1)) {
            var neighbors = new HashMap<ChunkPos, List<RuntimePalette>>();
            for (var near : window(pos, 1)) neighbors.put(near, quarts.get(near));
            snapshots.put(pos, region(pos).handoff(pos, neighbors));
        }
        taken = true;
        return Optional.of(new Receipt(plan, snapshots));
    }

    private FeatureRegion region(ChunkPos pos) {
        var local = window(pos, 1).stream().map(terrain::get).toList();
        return new FeatureRegion(pos.x(), pos.z(), facts, local, seed, biomes, surface, settings.sea(), settings.height(), settings.legacy())
                .withSkyLight(!settings.name().equals("minecraft:nether")&&!settings.name().equals("minecraft:end"));
    }

    private static List<ChunkPos> window(ChunkPos center, int reach) {
        var list = new ArrayList<ChunkPos>();
        for (int z = -reach; z <= reach; z++) for (int x = -reach; x <= reach; x++)
            list.add(new ChunkPos(Math.addExact(center.x(), x), Math.addExact(center.z(), z)));
        return list;
    }
}
