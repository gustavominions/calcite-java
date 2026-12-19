package calcite.world;

// Port of the marker range, axes and sampling in Calcite worldgen.density and
// worldgen.sampler (MIT). Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.List;
import java.util.Map;

/** Stock markers in the detached density probe, which never installs a blender or beardifier. */
public final class DensityMarkerSlice {
    private static final TerrainNoise.Range UNBOUNDED =
            new TerrainNoise.Range(Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY);

    private DensityMarkerSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var result = DirectDensitySlice.run(input, blobs, "default-context density marker", DensityMarkerSlice::decode);
        return new Result(result.output(), result.blobs());
    }

    private static DirectDensitySlice.Root decode(Map<?,?> function) {
        if (function.size() == 1 && function.get("type") instanceof String type) {
            return switch (type) {
                case "blend_alpha", "minecraft:blend_alpha" -> sampleWithoutContext(5, new TerrainNoise.Range(0f, 1f), 1f);
                case "blend_offset", "minecraft:blend_offset" -> sampleWithoutContext(5, UNBOUNDED, 0f);
                case "beardifier", "minecraft:beardifier" -> beardifierWithoutContext();
                default -> throw unsupported();
            };
        }
        throw unsupported();
    }

    static DirectDensitySlice.Root beardifierWithoutContext() {
        return sampleWithoutContext(7, UNBOUNDED, 0f);
    }

    private static DirectDensitySlice.Root sampleWithoutContext(int axes, TerrainNoise.Range range, float fallback) {
        // Report the marker's full range and domain even when its no-context value is uniform.
        return new DirectDensitySlice.Root(axes, range, (x, y, z) -> fallback);
    }

    private static UnsupportedOperationException unsupported() {
        return new UnsupportedOperationException("expected a stock density marker with no arguments");
    }
}
