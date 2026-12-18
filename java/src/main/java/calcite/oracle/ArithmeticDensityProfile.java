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
    private static final Set<String> CLAMP_FIELDS = Set.of("type", "input", "min", "max");
    private static final Set<String> UNARY_FIELDS = Set.of("type", "input");
    private static final Set<String> ROUNDING = Set.of("floor", "round", "ceil", "truncate");
    private static final Set<String> ROUNDING_FIELDS = Set.of("type", "input", "multiple");
    private static final Set<String> POWER_FIELDS = Set.of("type", "base", "exponent");

    private int children;

    static boolean accepts(Map<String, Object> input) {
        var root = root(input);
        return root != null && new ArithmeticDensityProfile().arithmetic(root, kind(root), 0);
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

    private static Map<?, ?> root(Map<String, Object> input) {
        return input.keySet().equals(INPUT) && input.get("functions") instanceof List<?> roots && roots.size() == 1
                && roots.getFirst() instanceof Map<?, ?> root && root.size() == 1
                && root.get("function") instanceof Map<?, ?> function ? function : null;
    }

    private boolean arithmetic(Map<?, ?> node, String type, int depth) {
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
