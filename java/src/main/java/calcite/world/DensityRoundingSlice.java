package calcite.world;

import java.util.List;
import java.util.Map;

/** Detached floor, round, ceil and truncate over bounded stock density inputs. */
public final class DensityRoundingSlice {
    private DensityRoundingSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var reader = new DensitySliceReader(input, true);
        var result = DirectDensitySlice.run(input, blobs, "rounding density", reader::rounding);
        return new Result(result.output(), result.blobs());
    }
}
