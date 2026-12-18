package calcite.oracle;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Shape gate for the detached unary evaluator, independent of fixture names. */
final class UnaryDensityProfile {
    private static final Set<String> INPUT = Set.of("seed", "legacy_random", "cached", "functions", "ops");
    private static final Set<String> UNARY = Set.of("abs", "square", "cube", "sqrt", "half_negative", "quarter_negative",
            "reciprocal", "negate", "squeeze", "log", "sign");
    private static final Set<String> UNARY_FIELDS = Set.of("type", "input");
    private static final Set<String> CONSTANT_FIELDS = Set.of("type", "value");
    private static final Set<String> SUB_FIELDS = Set.of("type", "left", "right");
    private static final Set<String> NOISE_FIELDS = Set.of("type", "noise", "xz_scale", "y_scale");
    private static final Set<String> SHIFTS = Set.of("shift_x", "shift_y", "shift_z");

    private UnaryDensityProfile() {}

    static boolean accepts(Map<String, Object> input) {
        return input.keySet().equals(INPUT) && input.get("functions") instanceof List<?> roots && roots.size() == 1
                && roots.getFirst() instanceof Map<?, ?> root && root.size() == 1
                && root.get("function") instanceof Map<?, ?> function && unary(function, 0);
    }

    private static boolean unary(Map<?, ?> node, int depth) {
        return depth <= 16 && UNARY.contains(kind(node)) && node.keySet().equals(UNARY_FIELDS)
                && child(node.get("input"), depth + 1);
    }

    private static boolean child(Object value, int depth) {
        if (literal(value)) return true;
        if (!(value instanceof Map<?, ?> node)) return false;
        return switch (kind(node)) {
            case "gradient" -> DirectDensityOracle.gradient(node);
            case "distance_to_point" -> DirectDensityOracle.distance(node);
            case "beardifier" -> node.size() == 1;
            case "sub" -> node.keySet().equals(SUB_FIELDS) && node.get("left") instanceof Map<?, ?> left
                    && kind(left).equals("distance_to_point") && DirectDensityOracle.distance(left) && literal(node.get("right"));
            case "noise" -> noise(node);
            default -> unary(node, depth);
        };
    }

    static boolean noise(Map<?, ?> node) {
        if (!node.keySet().containsAll(NOISE_FIELDS) || !(node.get("noise") instanceof String id)
                || !id.matches("(?:minecraft:)?[a-z0-9_./-]+")
                || !(node.get("xz_scale") instanceof Number xz) || !Double.isFinite(xz.doubleValue())
                || !(node.get("y_scale") instanceof Number y) || !Double.isFinite(y.doubleValue())) return false;
        for (var field : node.entrySet())
            if (!NOISE_FIELDS.contains(field.getKey()) && (!SHIFTS.contains(field.getKey()) || !literal(field.getValue()))) return false;
        return true;
    }

    static boolean literal(Object value) {
        if (value instanceof Map<?, ?> node && kind(node).equals("constant") && node.keySet().equals(CONSTANT_FIELDS))
            value = node.get("value");
        return scalar(value);
    }

    static boolean scalar(Object value) {
        if (value instanceof Boolean) return true;
        if (!(value instanceof Number n)) return false;
        float f = n.floatValue();
        return f >= -1_000_000f && f <= 1_000_000f;
    }

    static boolean unaryKind(String kind) {
        return UNARY.contains(kind);
    }

    static String kind(Map<?, ?> node) {
        if (!(node.get("type") instanceof String type)) return "";
        return type.startsWith("minecraft:") ? type.substring(10) : type;
    }
}
