package calcite.world;

import java.util.List;
import java.util.Map;

import static calcite.world.DirectDensitySlice.integer;

/** Pinned distance_to_point density function. */
public final class DensityDistance {
    private enum Metric { EUCLIDEAN, SQUARED, MANHATTAN, CHEBYSHEV }
    private static final TerrainNoise.Range RANGE = new TerrainNoise.Range(0f, Float.POSITIVE_INFINITY);
    private final int px, py, pz;
    private final Metric metric;

    private DensityDistance(int px, int py, int pz, Metric metric) {
        this.px = px;
        this.py = py;
        this.pz = pz;
        this.metric = metric;
    }

    static DensityDistance resolved(int px, int py, int pz, int metric) {
        return new DensityDistance(px, py, pz, Metric.values()[metric]);
    }

    public static DensityDistance read(Map<?,?> function) {
        Object type = function.get("type");
        if (!"distance_to_point".equals(type) && !"minecraft:distance_to_point".equals(type))
            throw new UnsupportedOperationException("expected a direct stock distance_to_point");
        if (!(function.get("point") instanceof List<?> point) || point.size() != 3)
            throw new IllegalArgumentException("distance point must have three coordinates");
        if (!(function.get("metric") instanceof String name)) throw new IllegalArgumentException("expected distance metric");
        Metric metric = switch (name) {
            case "euclidean" -> Metric.EUCLIDEAN;
            case "euclidean_squared" -> Metric.SQUARED;
            case "manhattan" -> Metric.MANHATTAN;
            case "chebyshev" -> Metric.CHEBYSHEV;
            default -> throw new IllegalArgumentException("unknown distance metric " + name);
        };
        return new DensityDistance(integer(point.get(0)), integer(point.get(1)), integer(point.get(2)), metric);
    }

    public int axes() { return 7; }

    public TerrainNoise.Range range() { return RANGE; }

    public float sample(int x, int y, int z) {
        // Minecraft subtracts in signed 32-bit coordinates before narrowing to binary32.
        float dx = px - x, dy = py - y, dz = pz - z;
        return switch (metric) {
            case EUCLIDEAN -> (float)Math.sqrt(dx * dx + dy * dy + dz * dz);
            case SQUARED -> dx * dx + dy * dy + dz * dz;
            case MANHATTAN -> Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
            case CHEBYSHEV -> Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
        };
    }
}
