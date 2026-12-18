package calcite.oracle;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class BlendedDensityProfileTest {
    public static void main(String[] args) {
        var blended = Map.<String,Object>of("type", "minecraft:old_blended_noise", "xz_scale", 0.001, "y_scale", 1000,
                "xz_factor", true, "y_factor", 0.25, "smear_scale_multiplier", 8);
        check(true, envelope(blended));
        for (var id : List.of("end", "nether", "overworld")) {
            check(true, envelope(id + "/base_3d_noise"));
            check(true, envelope("minecraft:" + id + "/base_3d_noise"));
        }
        for (var f : List.of("minecraft:overworld/final_density", "mod:overworld/base_3d_noise",
                Map.of("type", "cache", "input", blended), Map.of("type", "old_blended_noise"),
                with(blended, "smear_scale_multiplier", 8.0001), with(blended, "xz_factor", Double.NaN),
                with(blended, "y_scale", 0), with(blended, "extra", 5))) check(false, envelope(f));
        check(false, with(envelope(blended), "settings", "minecraft:overworld"));
        check(false, with(envelope(blended), "functions", List.of(Map.of("function", blended), Map.of("function", blended))));
        if (NoiseDensityProfile.accepts(envelope(blended))) throw new AssertionError("blended and named noise overlap");
        System.out.println("Blended density profile: three stock references, finite ranges and strict root shapes passed");
    }

    private static Map<String,Object> envelope(Object function) {
        return Map.of("seed", "1", "legacy_random", false, "cached", false,
                "functions", List.of(Map.of("function", function)), "ops", List.of());
    }

    private static Map<String,Object> with(Map<String,Object> map, String field, Object value) {
        var copy = new HashMap<>(map);
        copy.put(field, value);
        return copy;
    }

    private static void check(boolean accepted, Map<String,Object> input) {
        if (BlendedDensityProfile.accepts(input) != accepted) throw new AssertionError("unexpected blended profile result");
    }
}
