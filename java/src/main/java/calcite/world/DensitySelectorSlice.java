package calcite.world;

import java.util.List;
import java.util.Map;

/** Detached range choice and interval selection over bounded stock inputs. */
public final class DensitySelectorSlice {
    private DensitySelectorSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var reader = new DensitySliceReader(input, true);
        var result = DirectDensitySlice.run(input, blobs, "selector density", reader::selector);
        return new Result(result.output(), result.blobs());
    }
}
