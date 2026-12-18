package calcite.oracle;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static calcite.oracle.UnaryDensityProfile.kind;
import static calcite.oracle.UnaryDensityProfile.literal;

final class NoiseDensityProfile {
    private static final Set<String> INPUT = Set.of("seed", "legacy_random", "cached", "functions", "ops");
    private static final Set<String> NOISE_FIELDS = Set.of("type", "noise", "xz_scale", "y_scale");
    private static final Set<String> SHIFT_FIELDS = Set.of("type", "noise");
    private static final Set<String> OFFSETS = Set.of("shift_x", "shift_y", "shift_z");
    private int nodes;

    static boolean accepts(Map<String, Object> input) {
        return input.keySet().equals(INPUT) && input.get("functions") instanceof List<?> roots && roots.size() == 1
                && roots.getFirst() instanceof Map<?, ?> root && root.size() == 1
                && new NoiseDensityProfile().expression(root.get("function"), 0);
    }

    private boolean expression(Object raw, int depth) {
        if (depth > 16 || ++nodes > 2048) return false;
        if (raw instanceof String id) return switch (id) {
            case "minecraft:shift_x", "minecraft:shift_z", "shift_x", "shift_z" -> true;
            default -> false;
        };
        if (!(raw instanceof Map<?, ?> node) || !(node.get("noise") instanceof String id)
                || !id.matches("(?:minecraft:)?[a-z0-9_./-]+")) return false;
        return switch (kind(node)) {
            case "shift_a", "shift_b", "shift" -> node.keySet().equals(SHIFT_FIELDS);
            case "noise" -> normal(node, depth);
            default -> false;
        };
    }

    private boolean normal(Map<?, ?> node, int depth) {
        if (!node.keySet().containsAll(NOISE_FIELDS) || !finite(node.get("xz_scale")) || !finite(node.get("y_scale"))) return false;
        for (var field : node.entrySet()) {
            if (NOISE_FIELDS.contains(field.getKey())) continue;
            if (!OFFSETS.contains(field.getKey()) || !(literal(field.getValue()) || expression(field.getValue(), depth + 1)))
                return false;
        }
        return true;
    }

    private static boolean finite(Object value) {
        return value instanceof Number n && Double.isFinite(n.doubleValue());
    }
}
