package calcite.oracle;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static calcite.oracle.UnaryDensityProfile.kind;
import static calcite.oracle.UnaryDensityProfile.literal;
import static calcite.oracle.UnaryDensityProfile.noise;
import static calcite.oracle.UnaryDensityProfile.scalar;
import static calcite.oracle.UnaryDensityProfile.unaryKind;

/** One bounded stock arithmetic root in the default density context. */
final class ArithmeticDensityProfile {
    private static final Set<String> INPUT = Set.of("seed", "legacy_random", "cached", "functions", "ops");
    private static final Set<String> BINARY = Set.of("add", "sub", "mul", "div", "min", "max");
    private static final Set<String> BINARY_FIELDS = Set.of("type", "left", "right");
    private static final Set<String> LERP_FIELDS = Set.of("type", "alpha", "first", "second");
    private static final Set<String> CLAMP_FIELDS = Set.of("type", "input", "min", "max");
    private static final Set<String> SLICE_FIELDS = Set.of("type", "axis", "coordinate", "input");
    private static final Set<String> AXES = Set.of("x", "y", "z");
    private static final Set<String> UNARY_FIELDS = Set.of("type", "input");
    private static final Set<String> ROUNDING = Set.of("floor", "round", "ceil", "truncate");
    private static final Set<String> ROUNDING_FIELDS = Set.of("type", "input", "multiple");
    private static final Set<String> POWER_FIELDS = Set.of("type", "base", "exponent");
    private static final Set<String> RANGE_FIELDS = Set.of("type", "input", "min_inclusive", "max_exclusive",
            "when_in_range", "when_out_of_range");
    private static final Set<String> INTERVAL_FIELDS = Set.of("type", "input", "thresholds", "functions");

    private int children;

    static boolean accepts(Map<String, Object> input) {
        var root = root(input);
        return root != null && new ArithmeticDensityProfile().arithmetic(root, kind(root), 0);
    }

    static boolean acceptsAxisSlice(Map<?, ?> root) {
        return new ArithmeticDensityProfile().axisSlice(root, 0);
    }

    private boolean axisSlice(Map<?, ?> node, int depth) {
        if (depth >= 17 || !node.keySet().equals(SLICE_FIELDS)
                || !(node.get("axis") instanceof String axis) || !AXES.contains(axis)
                || !(node.get("coordinate") instanceof Long coordinate)
                || coordinate < Integer.MIN_VALUE || coordinate > Integer.MAX_VALUE) return false;
        var child = node.get("input");
        if (child instanceof Map<?,?> nested && kind(nested).equals("slice"))
            return axisSlice(nested, depth + 1);
        return child(child, depth + 1);
    }

    static boolean acceptsRounding(Map<String, Object> input) {
        var root = root(input);
        if (root == null || !ROUNDING.contains(kind(root)) || !(root.keySet().equals(UNARY_FIELDS)
                || root.keySet().equals(ROUNDING_FIELDS))) return false;
        var bounds = new ArithmeticDensityProfile();
        return bounds.child(root.get("input"), 1) && bounds.child(root.containsKey("multiple") ? root.get("multiple") : 1L, 1);
    }

    static boolean acceptsPower(Map<String, Object> input) {
        var root = root(input);
        if (root == null || !kind(root).equals("pow") || !root.keySet().equals(POWER_FIELDS)) return false;
        var bounds = new ArithmeticDensityProfile();
        return bounds.child(root.get("base"), 1) && bounds.child(root.get("exponent"), 1);
    }

    static boolean acceptsSelector(Map<String, Object> input) {
        var root = root(input);
        if (root == null) return false;
        var bounds = new ArithmeticDensityProfile();
        return switch (kind(root)) {
            case "range_choice" -> root.keySet().equals(RANGE_FIELDS)
                    && scalar(root.get("min_inclusive")) && scalar(root.get("max_exclusive"))
                    && bounds.child(root.get("input"), 1) && bounds.child(root.get("when_in_range"), 1)
                    && bounds.child(root.get("when_out_of_range"), 1);
            case "interval_select" -> root.keySet().equals(INTERVAL_FIELDS)
                    && bounds.interval(root);
            default -> false;
        };
    }

    private boolean interval(Map<?, ?> node) {
        if (!(node.get("thresholds") instanceof List<?> thresholds) || !(node.get("functions") instanceof List<?> functions)
                || thresholds.isEmpty() || functions.size() > 64 || functions.size() != thresholds.size() + 1) return false;
        float previous = Float.NEGATIVE_INFINITY;
        for (Object value : thresholds) {
            if (!(value instanceof Number threshold) || !scalar(threshold) || threshold.floatValue() < previous) return false;
            previous = threshold.floatValue();
        }
        if (!child(node.get("input"), 1)) return false;
        for (Object branch : functions) if (!child(branch, 1)) return false;
        return true;
    }

    private static Map<?, ?> root(Map<String, Object> input) {
        return input.keySet().equals(INPUT) && input.get("functions") instanceof List<?> roots && roots.size() == 1
                && roots.getFirst() instanceof Map<?, ?> root && root.size() == 1
                && root.get("function") instanceof Map<?, ?> function ? function : null;
    }

    private boolean arithmetic(Map<?, ?> node, String type, int depth) {
        if (type.equals("lerp")) return node.keySet().equals(LERP_FIELDS)
                && child(node.get("alpha"), depth + 1) && child(node.get("first"), depth + 1)
                && child(node.get("second"), depth + 1);
        if (type.equals("clamp")) return node.keySet().equals(CLAMP_FIELDS)
                && scalar(node.get("min")) && scalar(node.get("max")) && child(node.get("input"), depth + 1);
        return BINARY.contains(type) && node.keySet().equals(BINARY_FIELDS)
                && child(node.get("left"), depth + 1) && child(node.get("right"), depth + 1);
    }

    private boolean child(Object value, int depth) {
        if (depth > 17 || ++children > 2048) return false;
        if (literal(value)) return true;
        if (!(value instanceof Map<?, ?> node)) return false;
        String type = kind(node);
        return switch (type) {
            case "gradient" -> DirectDensityOracle.gradient(node);
            case "distance_to_point" -> DirectDensityOracle.distance(node);
            case "beardifier" -> node.size() == 1;
            case "noise" -> noise(node);
            default -> unaryKind(type) ? node.keySet().equals(UNARY_FIELDS) && child(node.get("input"), depth + 1)
                    : arithmetic(node, type, depth);
        };
    }
}
