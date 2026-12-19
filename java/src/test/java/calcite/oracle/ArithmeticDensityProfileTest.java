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
        var lerp = Map.of("type", "minecraft:lerp", "alpha", clamp, "first", -0.0, "second", noise);
        check(true, envelope(lerp));
        check(true, envelope(binary("add", lerp, 1)));
        var extended = new HashMap<String,Object>(lerp);
        extended.put("settings", "minecraft:overworld");
        check(false, envelope(extended));
        check(false, envelope(Map.of("type", "lerp", "alpha", 0, "first", 1,
                "second", Map.of("type", "cache", "input", 2))));
        rounding();
        power();
        selectors();
        System.out.println("Arithmetic density profile: disjoint root families, safe expression bounds and default context only");
    }

    private static void rounding() {
        var floor = Map.of("type", "minecraft:floor", "input", binary("add", 2.5, -0.25));
        checkRounding(true, envelope(floor));
        for (String type : List.of("round", "ceil", "truncate"))
            checkRounding(true, envelope(Map.of("type", type, "input", -1.25, "multiple", binary("max", 0.5, 0.25))));
        checkRounding(false, envelope(binary("add", 2, 3)));
        checkRounding(false, envelope(Map.of("type", "floor", "input", floor)));
        checkRounding(false, envelope(Map.of("type", "round", "input", 0, "multiple", floor)));
        checkRounding(false, envelope(Map.of("type", "ceil", "input", binary("add", "minecraft:overworld/ridges", 1))));
        checkRounding(false, envelope(Map.of("type", "truncate", "input", 0, "multiple", Map.of("type", "cache", "input", 1))));
        checkRounding(false, envelope(Map.of("type", "floor", "input", 1, "rounding_mode", "closest")));
        var multipleRoots = new HashMap<>(envelope(floor));
        multipleRoots.put("functions", List.of(Map.of("function", floor), Map.of("function", floor)));
        checkRounding(false, multipleRoots);
        var configured = new HashMap<>(envelope(floor));
        configured.put("settings", "minecraft:overworld");
        checkRounding(false, configured);
        Object wide = 0;
        for (int i = 0; i < 10; i++) wide = binary("add", wide, wide);
        checkRounding(false, envelope(Map.of("type", "round", "input", wide, "multiple", wide)));
    }

    private static void power() {
        var power = Map.of("type", "minecraft:pow", "base", binary("add", 2.5, -0.25),
                "exponent", Map.of("type", "negate", "input", -2));
        checkPower(true, envelope(power));
        checkPower(true, envelope(Map.of("type", "pow", "base", -0.0, "exponent", 2)));
        checkPower(false, envelope(binary("mul", 2, 3)));
        checkPower(false, envelope(Map.of("type", "pow", "base", 2)));
        checkPower(false, envelope(Map.of("type", "pow", "base", 0, "exponent", power)));
        checkPower(false, envelope(Map.of("type", "pow", "base", Map.of("type", "round", "input", 1), "exponent", 2)));
        checkPower(false, envelope(Map.of("type", "pow", "base", 0, "exponent", "minecraft:overworld/depth")));
        checkPower(false, envelope(Map.of("type", "pow", "base", 2, "exponent", 3, "extra", 1)));
        var configured = new HashMap<>(envelope(power));
        configured.put("settings", "minecraft:overworld");
        checkPower(false, configured);
        var multipleRoots = new HashMap<>(envelope(power));
        multipleRoots.put("functions", List.of(Map.of("function", power), Map.of("function", power)));
        checkPower(false, multipleRoots);
        Object wide = 0;
        for (int i = 0; i < 10; i++) wide = binary("add", wide, wide);
        checkPower(false, envelope(Map.of("type", "pow", "base", wide, "exponent", wide)));
    }

    private static void selectors() {
        var range = Map.of("type", "minecraft:range_choice", "input", binary("add", -1, 0.5),
                "min_inclusive", -1, "max_exclusive", 1, "when_in_range", 0, "when_out_of_range", 2);
        checkSelector(true, envelope(range));
        var interval = Map.of("type", "interval_select", "input", binary("add", 1, 0.5),
                "thresholds", List.of(-0.0, 0.0), "functions", List.of(0, 1, binary("sub", 2, 5)));
        checkSelector(true, envelope(interval));
        var changes = new HashMap<String, Object>(interval);
        for (var wrong : List.of(List.of(1.0, 0.0), List.of(1.0, true), List.of(0.0), List.of(1.0, 1_000_001.0))) {
            changes.put("thresholds", wrong);
            checkSelector(false, envelope(changes));
        }
        changes.put("thresholds", java.util.Collections.nCopies(64, 0));
        changes.put("functions", java.util.Collections.nCopies(65, 1));
        checkSelector(false, envelope(changes));
        changes = new HashMap<>(interval);
        changes.put("functions", List.of(0, 1, range));
        checkSelector(false, envelope(changes));
        changes.put("functions", List.of(0, 1, "minecraft:overworld/depth"));
        checkSelector(false, envelope(changes));
        var configured = new HashMap<>(envelope(interval));
        configured.put("settings", "minecraft:overworld");
        checkSelector(false, configured);
        checkSelector(false, envelope(binary("add", 1, 1)));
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

    private static void checkRounding(boolean expected, Map<String, Object> input) {
        if (ArithmeticDensityProfile.acceptsRounding(input) != expected || (expected && ArithmeticDensityProfile.accepts(input)))
            throw new AssertionError("unexpected rounding profile: " + input);
    }

    private static void checkPower(boolean expected, Map<String, Object> input) {
        if (ArithmeticDensityProfile.acceptsPower(input) != expected
                || (expected && (ArithmeticDensityProfile.accepts(input) || ArithmeticDensityProfile.acceptsRounding(input))))
            throw new AssertionError("unexpected power profile: " + input);
    }

    private static void checkSelector(boolean expected, Map<String, Object> input) {
        if (ArithmeticDensityProfile.acceptsSelector(input) != expected || expected && (ArithmeticDensityProfile.accepts(input)
                || ArithmeticDensityProfile.acceptsRounding(input) || ArithmeticDensityProfile.acceptsPower(input)))
            throw new AssertionError("unexpected selector profile: " + input);
    }
}
