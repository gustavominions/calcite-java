package calcite.world;

import java.util.List;
import java.util.Map;

/** Detached stock unary transforms and their supported inputs, not a general density codec. */
public final class DensityUnarySlice {
    private DensityUnarySlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var reader = new DensitySliceReader(input, false);
        var result = DirectDensitySlice.run(input, blobs, "unary density", reader::root);
        return new Result(result.output(), result.blobs());
    }

}
