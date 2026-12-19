package calcite.world;

import java.util.List;
import java.util.Map;

/** One fixed coordinate over a bounded stock density expression. */
public final class DensityAxisSlice {
    private DensityAxisSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var reader = new DensitySliceReader(input, true);
        var result = DirectDensitySlice.run(input, blobs, "axis slice density", reader::axisSlice);
        return new Result(result.output(), result.blobs());
    }

    enum Axis {
        X(1), Y(2), Z(4);

        private final int bit;
        Axis(int bit) { this.bit = bit; }

        static Axis named(Object name) {
            if ("x".equals(name)) return X;
            if ("y".equals(name)) return Y;
            if ("z".equals(name)) return Z;
            throw new IllegalArgumentException("expected a stock axis");
        }

        DirectDensitySlice.Root compile(DirectDensitySlice.Root child, int at) {
            var sampler = child.sampler();
            return new DirectDensitySlice.Root(child.axes() & ~bit, child.range(), new DirectDensitySlice.Sampler() {
                @Override public float sample(int x, int y, int z) {
                    return sampler.sample(Axis.this == X ? at : x, Axis.this == Y ? at : y, Axis.this == Z ? at : z);
                }

                @Override public float inVolume(int x, int y, int z) {
                    return sampler.inVolume(Axis.this == X ? at : x, Axis.this == Y ? at : y, Axis.this == Z ? at : z);
                }

                @Override public void beginVolume(TerrainNoise.Volume v) {
                    sampler.beginVolume(switch (Axis.this) {
                        case X -> new TerrainNoise.Volume(1, v.height(), v.depth(), at, v.y(), v.z(),
                                v.stepX(), v.stepY(), v.stepZ());
                        case Y -> new TerrainNoise.Volume(v.width(), 1, v.depth(), v.x(), at, v.z(),
                                v.stepX(), v.stepY(), v.stepZ());
                        case Z -> new TerrainNoise.Volume(v.width(), v.height(), 1, v.x(), v.y(), at,
                                v.stepX(), v.stepY(), v.stepZ());
                    });
                }
            });
        }
    }
}
