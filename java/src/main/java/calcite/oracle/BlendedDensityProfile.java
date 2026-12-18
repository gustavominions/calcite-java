package calcite.oracle;

import java.util.List;
import java.util.Map;
import java.util.Set;

final class BlendedDensityProfile {
    private static final Set<String> INPUT = Set.of("seed", "legacy_random", "cached", "functions", "ops");
    private static final Set<String> FIELDS = Set.of("type", "xz_scale", "y_scale",
            "xz_factor", "y_factor", "smear_scale_multiplier");

    private BlendedDensityProfile() {}

    static boolean accepts(Map<String,Object> input) {
        return input.keySet().equals(INPUT) && input.get("functions") instanceof List<?> roots && roots.size() == 1
                && roots.getFirst() instanceof Map<?,?> root && root.size() == 1 && expression(root.get("function"));
    }

    private static boolean expression(Object raw) {
        if (raw instanceof String id) return switch (id) {
            case "overworld/base_3d_noise", "minecraft:overworld/base_3d_noise",
                 "nether/base_3d_noise", "minecraft:nether/base_3d_noise",
                 "end/base_3d_noise", "minecraft:end/base_3d_noise" -> true;
            default -> false;
        };
        if (!(raw instanceof Map<?,?> node) || !node.keySet().equals(FIELDS)
                || !UnaryDensityProfile.kind(node).equals("old_blended_noise")) return false;
        return scale(node.get("xz_scale"), 0.001, 1000.0)
                && scale(node.get("y_scale"), 0.001, 1000.0)
                && scale(node.get("xz_factor"), 0.001, 1000.0)
                && scale(node.get("y_factor"), 0.001, 1000.0)
                && scale(node.get("smear_scale_multiplier"), 1.0, 8.0);
    }

    private static boolean scale(Object raw, double min, double max) {
        double value;
        if (raw instanceof Number n) value = n.doubleValue();
        else if (raw instanceof Boolean b) value = b ? 1.0 : 0.0;
        else return false;
        return value >= min && value <= max;
    }
}
