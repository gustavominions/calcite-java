package calcite.oracle;

import calcite.world.DensityAxisSlice;
import calcite.world.DensityDistanceSlice;
import calcite.world.DensityGradientSlice;
import calcite.world.DensityMarkerSlice;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Restricts framed density v1 to verified single-root math leaves. */
final class DirectDensityOracle {
    record Result(Map<String, Object> output, List<byte[]> blobs) {}

    private static final Set<String> INPUT = Set.of("seed", "legacy_random", "cached", "functions", "ops");
    private static final Set<String> GRADIENT_FIELDS = Set.of("type", "axis", "from_coordinate", "to_coordinate", "from_value", "to_value");
    private static final Set<String> AXES = Set.of("x", "y", "z");
    private static final Set<String> TILINGS = Set.of("clamp_to_edge", "repeat", "mirrored_repeat");
    private static final Set<String> ANCHORS = Set.of("absolute", "above_bottom", "below_top", "relative_to_sea_level");
    private static final Set<String> DISTANCE_FIELDS = Set.of("type", "point", "metric");
    private static final Set<String> METRICS = Set.of("euclidean", "euclidean_squared", "manhattan", "chebyshev");

    private DirectDensityOracle() {}

    static Result run(Map<String, Object> input, List<byte[]> blobs) {
        if (!input.keySet().equals(INPUT) || !(input.get("functions") instanceof List<?> roots) || roots.size() != 1
                || !(roots.getFirst() instanceof Map<?, ?> root) || root.size() != 1
                || !(root.get("function") instanceof Map<?, ?> function)
                || !(function.get("type") instanceof String type)) throw outside();

        return switch (type) {
            case "slice", "minecraft:slice" -> {
                if (!ArithmeticDensityProfile.acceptsAxisSlice(function)) throw outside();
                var result = DensityAxisSlice.run(input, blobs);
                yield new Result(result.output(), result.blobs());
            }
            case "gradient", "minecraft:gradient" -> {
                if (!gradient(function)) throw outside();
                var result = DensityGradientSlice.run(input, blobs);
                yield new Result(result.output(), result.blobs());
            }
            case "distance_to_point", "minecraft:distance_to_point" -> {
                if (!distance(function)) throw outside();
                var result = DensityDistanceSlice.run(input, blobs);
                yield new Result(result.output(), result.blobs());
            }
            case "blend_alpha", "minecraft:blend_alpha", "blend_offset", "minecraft:blend_offset",
                    "beardifier", "minecraft:beardifier" -> {
                var result = DensityMarkerSlice.run(input, blobs);
                yield new Result(result.output(), result.blobs());
            }
            default -> throw outside();
        };
    }

    static boolean gradient(Map<?, ?> function) {
        return function.keySet().containsAll(GRADIENT_FIELDS)
                && function.size() == GRADIENT_FIELDS.size() + (function.containsKey("tiling") ? 1 : 0)
                && function.get("axis") instanceof String axis && AXES.contains(axis)
                && (!function.containsKey("tiling") || function.get("tiling") instanceof String mode && TILINGS.contains(mode))
                && function.get("from_value") instanceof Number && function.get("to_value") instanceof Number
                && coordinate(function.get("from_coordinate"), axis) && coordinate(function.get("to_coordinate"), axis);
    }

    static boolean distance(Map<?, ?> function) {
        return function.keySet().equals(DISTANCE_FIELDS) && function.get("metric") instanceof String metric
                && METRICS.contains(metric) && function.get("point") instanceof List<?> point && point.size() == 3
                && point.stream().allMatch(Long.class::isInstance);
    }

    private static boolean coordinate(Object raw, String axis) {
        if (raw instanceof Long) return true;
        if (!axis.equals("y") || !(raw instanceof Map<?, ?> map) || map.size() != 1) return false;
        var entry = map.entrySet().iterator().next();
        return entry.getKey() instanceof String key && ANCHORS.contains(key) && entry.getValue() instanceof Long;
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the direct default-context density slice");
    }
}
