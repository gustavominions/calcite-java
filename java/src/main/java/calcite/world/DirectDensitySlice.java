package calcite.world;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Common point and volume framing for a single, explicitly selected density profile. */
final class DirectDensitySlice {
    private static final int MAX_VALUES = 1_048_576;
    private DirectDensitySlice() {}

    record Result(Map<String,Object> output, List<byte[]> blobs) {}
    record Root(int axes, TerrainNoise.Range range, Sampler sampler) {}
    @FunctionalInterface
    interface Decode { Root read(Map<?,?> function); }
    @FunctionalInterface
    interface DecodeRoot { Root read(Object function); }
    @FunctionalInterface
    interface Sampler {
        float sample(int x, int y, int z);
        default float inVolume(int x, int y, int z) { return sample(x, y, z); }
        default void beginVolume(TerrainNoise.Volume volume) {}
    }

    private record Op(Sampler sampler, int points, TerrainNoise.Volume volume) {
        int size() { return volume == null ? points : volume.size(); }
    }

    static Result run(Map<?,?> input, List<byte[]> blobs, String name, Decode decoder) {
        return runRoots(input, blobs, name, value -> {
            if (value instanceof Map<?,?> function) return decoder.read(function);
            throw new UnsupportedOperationException("only direct " + name + " functions are supported");
        });
    }

    static Result runRoots(Map<?,?> input, List<byte[]> blobs, String name, DecodeRoot decoder) {
        if (input.containsKey("settings")) throw new UnsupportedOperationException(name + " slice uses the default anchors");
        if (!(input.get("seed") instanceof String seed) || !(input.get("cached") instanceof Boolean)
                || !(input.get("legacy_random") instanceof Boolean))
            throw new IllegalArgumentException("expected density seed and options");
        Long.parseLong(seed);
        if (!(input.get("functions") instanceof List<?> functions) || !(input.get("ops") instanceof List<?> steps))
            throw new IllegalArgumentException("expected density roots and operations");
        if (functions.size() > 256 || steps.size() > 4096) throw new IllegalArgumentException(name + " case exceeds limits");
        var samplers = new ArrayList<Sampler>();
        var about = new ArrayList<Map<String,Object>>();
        for (var raw : functions) {
            if (!(raw instanceof Map<?,?> root) || root.size() != 1 || !root.containsKey("function"))
                throw new UnsupportedOperationException("only direct " + name + " functions are supported");
            var decoded = decoder.read(root.get("function"));
            samplers.add(decoded.sampler());
            var range = decoded.range();
            var info = new LinkedHashMap<String, Object>();
            info.put("axes", decoded.axes());
            info.put("range", range == null ? null : List.of(bits(range.min()), bits(range.max())));
            about.add(Collections.unmodifiableMap(info));
        }
        long points = 0, values = 0;
        var operations = new ArrayList<Op>();
        for (var raw : steps) {
            if (!(raw instanceof Map<?,?> op) || op.size() != 2 || op.containsKey("points") == op.containsKey("volume"))
                throw new IllegalArgumentException("expected a density points or volume operation");
            int f = integer(op.get("fn"));
            if (f < 0 || f >= samplers.size()) throw new IllegalArgumentException("unknown density root index");
            var g = samplers.get(f);
            Op step;
            if (op.containsKey("points")) {
                int n = integer(op.get("points"));
                if (n < 0) throw new IllegalArgumentException("negative point count");
                points += n;
                step = new Op(g, n, null);
            } else {
                if (!(op.get("volume") instanceof List<?> volume) || volume.size() != 9)
                    throw new IllegalArgumentException("expected nine volume integers");
                int[] v = volume.stream().mapToInt(DirectDensitySlice::integer).toArray();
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
                for (int i = 0; i < op.points; i++) out.putInt(Float.floatToIntBits(op.sampler.sample(src.getInt(), src.getInt(), src.getInt())));
            } else {
                op.sampler.beginVolume(v);
                for (int x = 0; x < v.width(); x++) for (int z = 0; z < v.depth(); z++) for (int y = 0; y < v.height(); y++)
                    out.putInt(Float.floatToIntBits(op.sampler.inVolume(v.x() + x * v.stepX(),
                            v.y() + y * v.stepY(), v.z() + z * v.stepZ())));
            }
        }
        return new Result(Map.of("functions", List.copyOf(about)), List.of(out.array()));
    }

    static int integer(Object raw) {
        if (!(raw instanceof Long num) || num < Integer.MIN_VALUE || num > Integer.MAX_VALUE)
            throw new IllegalArgumentException("expected a signed int");
        return num.intValue();
    }

    private static String bits(float n) { return HexFormat.of().toHexDigits(Float.floatToIntBits(n)); }
}
