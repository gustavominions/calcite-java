package calcite.world;

import java.util.List;
import java.util.Map;

/** Opt-in replay of composed detached density transforms. */
public final class DensityExtendedSlice {
    private DensityExtendedSlice() {}
    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var reader = new DensitySliceReader(input, true, true);
        var result = DirectDensitySlice.runRoots(input, blobs, "extended density", reader::extendedRoot);
        return new Result(result.output(), result.blobs());
    }
}
