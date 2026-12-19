package calcite.plugin;

import calcite.world.ClimateRouter.OverworldDensityPoints;

import java.util.Map;

/** An owner-supplied registry snapshot and a private sampler for one worldgen invocation. */
final class CalciteV1DensityStage {
    static final int REGISTRY_ENTRY = 6;
    private static final int DENSITY_GENERATION = 21;
    private final Map<Long, String> entries;
    private final OverworldDensityPoints points;

    CalciteV1DensityStage(Map<Long, String> entries) {
        this(entries, null);
    }

    CalciteV1DensityStage(Map<Long, String> entries, long seed) {
        this(entries, new OverworldDensityPoints(seed));
    }

    private CalciteV1DensityStage(Map<Long, String> entries, OverworldDensityPoints points) {
        this.entries = Map.copyOf(entries);
        this.points = points;
        if (this.entries.keySet().stream().anyMatch(id -> id < 0L || id > 0xffff_ffffL))
            throw new IllegalArgumentException("density registry index outside u32");
    }

    String name(CalciteV1.Handle handle) {
        return handle.generation() == DENSITY_GENERATION ? entries.get(handle.index()) : null;
    }

    boolean hasSampler() { return points != null; }

    float at(String name, int x, int y, int z) {
        return points.at(name, x, y, z);
    }
}
