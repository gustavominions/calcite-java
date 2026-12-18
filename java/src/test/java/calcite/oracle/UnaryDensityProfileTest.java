package calcite.oracle;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class UnaryDensityProfileTest {
    public static void main(String[] args) {
        var noise = Map.of("type", "noise", "noise", "erosion", "xz_scale", 0.5, "y_scale", 1,
                "shift_y", Map.of("type", "constant", "value", -1));
        var distance = Map.of("type", "distance_to_point", "metric", "chebyshev", "point", List.of(0L, 64L, 0L));
        var gradient = Map.of("type", "gradient", "axis", "y", "from_coordinate", 0L, "to_coordinate", 4L,
                "from_value", 0, "to_value", 1);
        for (Object leaf : List.of(-1.0, true, noise, distance, gradient, Map.of("type", "beardifier"),
                Map.of("type", "sub", "left", distance, "right", 100), unary("abs", -2))) {
            check(true, envelope(unary("minecraft:negate", leaf)));
        }

        check(false, envelope(gradient));
        check(false, envelope(unary("ABS", 1)));
        check(false, envelope(unary("abs", "minecraft:overworld/erosion")));
        check(false, envelope(unary("abs", Map.of("type", "cache", "input", 1))));
        check(false, envelope(unary("abs", Map.of("type", "sub", "left", -1, "right", 1))));
        check(false, envelope(unary("abs", Map.of("type", "beardifier", "unexpected", 0))));
        check(false, envelope(unary("abs", Map.of("type", "noise", "noise", "other:erosion", "xz_scale", 0.5, "y_scale", 1))));
        check(false, envelope(unary("abs", Map.of("type", "noise", "noise", "erosion", "xz_scale", 0.5, "y_scale", 1,
                "shift_y", "minecraft:shift_z"))));
        var configured = new HashMap<>(envelope(unary("abs", 1)));
        configured.put("settings", "minecraft:overworld");
        check(false, configured);
        var multiple = new HashMap<>(envelope(unary("abs", 1)));
        multiple.put("functions", List.of(Map.of("function", unary("abs", 1)), Map.of("function", unary("log", 2))));
        check(false, multiple);
        Object deep = 1;
        for (int i = 0; i < 18; i++) deep = unary("abs", deep);
        check(false, envelope(deep));
        System.out.println("Unary density profile: admitted literal/stock leaves and rejected broader graphs");
    }

    private static Map<String, Object> envelope(Object function) {
        return Map.of("seed", "1", "legacy_random", false, "cached", true,
                "functions", List.of(Map.of("function", function)), "ops", List.of());
    }

    private static Map<String, Object> unary(String type, Object child) {
        return Map.of("type", type, "input", child);
    }

    private static void check(boolean expected, Map<String, Object> input) {
        if (UnaryDensityProfile.accepts(input) != expected) throw new AssertionError("unexpected unary profile: " + input);
    }
}
