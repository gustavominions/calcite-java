package calcite.world;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Detached density-v1 slice for direct stock gradient roots. */
public final class DensityGradientSlice {
    private static final int MAX_VALUES = 1_048_576;
    private DensityGradientSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}
    private record Op(DensityGradient gradient, int points, TerrainNoise.Volume volume) {
        int size() { return volume == null ? points : volume.size(); }
    }

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        if (input.containsKey("settings")) throw new UnsupportedOperationException("gradient slice uses the default anchors");
        if (!(input.get("seed") instanceof String seed) || !(input.get("cached") instanceof Boolean)
                || !(input.get("legacy_random") instanceof Boolean))
            throw new IllegalArgumentException("expected density seed and options");
        Long.parseLong(seed);
        if (!(input.get("functions") instanceof List<?> functions) || !(input.get("ops") instanceof List<?> steps))
            throw new IllegalArgumentException("expected density roots and operations");
        if (functions.size() > 256 || steps.size() > 4096) throw new IllegalArgumentException("gradient case exceeds limits");
        var gradients = new ArrayList<DensityGradient>();
        var about = new ArrayList<Map<String,Object>>();
        for (var raw : functions) {
            if (!(raw instanceof Map<?,?> root) || root.size() != 1 || !(root.get("function") instanceof Map<?,?> function))
                throw new UnsupportedOperationException("only direct gradient functions are supported");
            var g = DensityGradient.read(function);
            gradients.add(g);
            var range = g.range();
            about.add(Map.of("axes", g.axes(), "range", List.of(bits(range.min()), bits(range.max()))));
        }
        long points = 0, values = 0;
        var operations = new ArrayList<Op>();
        for (var raw : steps) {
            if (!(raw instanceof Map<?,?> op) || op.size() != 2 || op.containsKey("points") == op.containsKey("volume"))
                throw new IllegalArgumentException("expected a density points or volume operation");
            int f = DensityGradient.integer(op.get("fn"));
            if (f < 0 || f >= gradients.size()) throw new IllegalArgumentException("unknown density root index");
            var g = gradients.get(f);
            Op step;
            if (op.containsKey("points")) {
                int n = DensityGradient.integer(op.get("points"));
                if (n < 0) throw new IllegalArgumentException("negative point count");
                points += n;
                step = new Op(g, n, null);
            } else {
                if (!(op.get("volume") instanceof List<?> volume) || volume.size() != 9)
                    throw new IllegalArgumentException("expected nine volume integers");
                int[] v = volume.stream().mapToInt(DensityGradient::integer).toArray();
                step = new Op(g, 0, new TerrainNoise.Volume(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8]));
            }
            values += step.size();
            if (values > MAX_VALUES) throw new IllegalArgumentException("too many density values");
            operations.add(step);
        }
        if (blobs.size() != 1 || points * 12 != blobs.getFirst().length)
            throw new IllegalArgumentException("expected one exact blob of position triples");
        var src = ByteBuffer.wrap(blobs.getFirst());
        var out = ByteBuffer.allocate((int)values * 4);
        for (var op : operations) {
            var v = op.volume;
            if (v == null) {
                for (int i = 0; i < op.points; i++) sample(out, op.gradient, src.getInt(), src.getInt(), src.getInt());
            } else {
                for (int x = 0; x < v.width(); x++) for (int z = 0; z < v.depth(); z++) for (int y = 0; y < v.height(); y++)
                    sample(out, op.gradient, v.x() + x * v.stepX(), v.y() + y * v.stepY(), v.z() + z * v.stepZ());
            }
        }
        return new Result(Map.of("functions", about), List.of(out.array()));
    }

    private static String bits(float n) { return HexFormat.of().toHexDigits(Float.floatToIntBits(n)); }
    private static void sample(ByteBuffer out, DensityGradient g, int x, int y, int z) {
        out.putInt(Float.floatToIntBits(g.sample(x, y, z)));
    }
}
