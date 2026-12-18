package calcite.world;

import java.util.List;
import java.util.Map;

/** Detached density-v1 slice for direct stock gradient roots. */
public final class DensityGradientSlice {
    private DensityGradientSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var result = DirectDensitySlice.run(input, blobs, "gradient", function -> {
            var g = DensityGradient.read(function);
            return new DirectDensitySlice.Root(g.axes(), g.range(), g::sample);
        });
        return new Result(result.output(), result.blobs());
    }
}
