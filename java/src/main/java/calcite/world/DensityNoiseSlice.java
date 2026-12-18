package calcite.world;

import java.util.List;
import java.util.Map;

/** Stock named normal noises, shifts and the two stock shift references. */
public final class DensityNoiseSlice {
    private DensityNoiseSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var reader = new DensitySliceReader(input, false);
        var result = DirectDensitySlice.runRoots(input, blobs, "named noise", reader::noiseRoot);
        return new Result(result.output(), result.blobs());
    }
}
