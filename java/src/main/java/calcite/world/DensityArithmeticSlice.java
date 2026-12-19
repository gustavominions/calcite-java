package calcite.world;

import java.util.List;
import java.util.Map;

/** Bounded stock binary arithmetic, clamp and linear interpolation. */
public final class DensityArithmeticSlice {
    private DensityArithmeticSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var reader = new DensitySliceReader(input, true);
        var result = DirectDensitySlice.run(input, blobs, "arithmetic density", reader::root);
        return new Result(result.output(), result.blobs());
    }
}
