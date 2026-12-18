package calcite.world;

import java.util.List;
import java.util.Map;

/** Detached stock power roots over the bounded arithmetic inputs. */
public final class DensityPowerSlice {
    private DensityPowerSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var reader = new DensitySliceReader(input, true);
        var result = DirectDensitySlice.run(input, blobs, "power density", reader::power);
        return new Result(result.output(), result.blobs());
    }
}
