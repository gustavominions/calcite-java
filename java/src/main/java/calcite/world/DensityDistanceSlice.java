package calcite.world;

import java.util.List;
import java.util.Map;

/** Detached density-v1 slice for direct stock distance_to_point roots. */
public final class DensityDistanceSlice {
    private DensityDistanceSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var result = DirectDensitySlice.run(input, blobs, "distance_to_point", function -> {
            var d = DensityDistance.read(function);
            return new DirectDensitySlice.Root(d.axes(), d.range(), d::sample);
        });
        return new Result(result.output(), result.blobs());
    }
}
