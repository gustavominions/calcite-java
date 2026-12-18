package calcite.oracle;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NoiseDensityProfileTest {
    public static void main(String[] args) {
        var a = Map.of("type", "minecraft:shift_a", "noise", "minecraft:offset");
        var b = Map.of("type", "shift_b", "noise", "offset");
        var c = Map.of("type", "shift", "noise", "minecraft:jagged");
        for (var root : List.of(a, b, c, "shift_x", "minecraft:shift_z", noise(a), noise("minecraft:shift_x"),
                noise(noise(b)), noise(Map.of("type", "constant", "value", -0.0)))) accept(true, root);
        for (var root : List.of("minecraft:overworld/depth", "minecraft:shift_y", 2L, noise("minecraft:offset"),
                noise(Map.of("type", "add", "left", 0L, "right", 1L)),
                noise(Map.of("type", "constant", "value", -0.0, "extra", true)),
                Map.of("type", "shift_a", "noise", "mod:offset"),
                Map.of("type", "shift_a", "noise", Map.of("base_octave", 1L)),
                Map.of("type", "shift_a", "noise", "offset", "extra", true),
                Map.of("type", "noise", "noise", "offset", "xz_scale", Double.NaN, "y_scale", 1),
                Map.of("type", "cache", "input", a))) accept(false, root);
        Object deep = a;
        for (int i = 0; i < 17; i++) deep = noise(deep);
        accept(false, deep);
        var multi = new HashMap<>(envelope(a));
        multi.put("functions", List.of(Map.of("function", a), Map.of("function", b)));
        if (NoiseDensityProfile.accepts(multi)) throw new AssertionError("multiple roots entered the noise profile");
        var settings = new HashMap<>(envelope(a));
        settings.put("settings", "minecraft:overworld");
        if (NoiseDensityProfile.accepts(settings)) throw new AssertionError("settings entered the noise profile");
        System.out.println("Named noise profile: limits, two stock references and disjoint root shapes passed");
    }

    private static Map<String,Object> envelope(Object root) {
        return Map.of("seed", "42", "cached", true, "legacy_random", true,
                "functions", List.of(Map.of("function", root)), "ops", List.of());
    }

    private static Map<String,Object> noise(Object offset) {
        return Map.of("type", "noise", "noise", "minecraft:temperature", "xz_scale", 0.5,
                "y_scale", 1, "shift_x", offset);
    }

    private static void accept(boolean expected, Object node) {
        if (NoiseDensityProfile.accepts(envelope(node)) != expected)
            throw new AssertionError("unexpected profile match: " + node);
    }
}
