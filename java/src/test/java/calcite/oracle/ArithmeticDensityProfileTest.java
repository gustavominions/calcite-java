package calcite.oracle;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ArithmeticDensityProfileTest {
    public static void main(String[] args) {
        var noise = Map.of("type", "noise", "noise", "minecraft:erosion", "xz_scale", 0.5, "y_scale", 1,
                "shift_y", Map.of("type", "constant", "value", 2));
        var clamp = Map.of("type", "minecraft:clamp", "input", binary("max", noise, true), "min", -1, "max", 1);
        var arithmetic = binary("minecraft:add", clamp, Map.of("type", "negate", "input", -0.0));
        check(true, envelope(arithmetic));
        check(true, envelope(clamp));
        var unary = envelope(Map.of("type", "negate", "input", -0.0));
        if (!UnaryDensityProfile.accepts(unary) || UnaryDensityProfile.accepts(envelope(arithmetic)))
            throw new AssertionError("arithmetic and unary roots overlap");
        check(false, unary);

        check(false, envelope(binary("add", "minecraft:overworld/depth", 0)));
        check(false, envelope(binary("pow", 1, 2)));
        check(false, envelope(binary("add", Map.of("type", "cache", "input", 0), 1)));
        check(false, envelope(binary("add", Map.of("type", "beardifier", "extra", 1), 0)));
        check(false, envelope(binary("add", Map.of("type", "noise", "noise", Map.of(), "xz_scale", 1, "y_scale", 1), 0)));
        check(false, envelope(binary("add", Map.of("type", "constant", "value", 1, "extra", 0), 0)));
        check(false, envelope(binary("add", 1_000_001, 0)));
        check(false, envelope(Map.of("type", "clamp", "input", 0, "min", Map.of("type", "constant", "value", -1), "max", 1)));
        var multi = new HashMap<>(envelope(arithmetic));
        multi.put("functions", List.of(Map.of("function", arithmetic), Map.of("function", clamp)));
        check(false, multi);
        var configured = new HashMap<>(envelope(arithmetic));
        configured.put("settings", "minecraft:overworld");
        check(false, configured);
        Object deep = 0;
        for (int i = 0; i < 18; i++) deep = binary("add", deep, 1);
        check(false, envelope(deep));
        Object wide = 0;
        for (int i = 0; i < 11; i++) wide = binary("add", wide, wide);
        check(false, envelope(wide));
        System.out.println("Arithmetic density profile: disjoint root families, safe expression bounds and default context only");
    }

    private static Map<String, Object> binary(String type, Object left, Object right) {
        return Map.of("type", type, "left", left, "right", right);
    }

    private static Map<String, Object> envelope(Object function) {
        return Map.of("seed", "1", "legacy_random", false, "cached", false,
                "functions", List.of(Map.of("function", function)), "ops", List.of());
    }

    private static void check(boolean expected, Map<String, Object> input) {
        if (ArithmeticDensityProfile.accepts(input) != expected) throw new AssertionError("unexpected arithmetic profile: " + input);
    }
}
