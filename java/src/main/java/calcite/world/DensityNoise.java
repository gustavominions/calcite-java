package calcite.world;

final class DensityNoise {
    private DensityNoise() {}

    enum Shift {
        A, B, XYZ;

        float point(TerrainNoise n, int x, int y, int z) {
            return switch (this) {
                case A -> n.sample(x * 0.25, 0, z * 0.25) * 4f;
                case B -> n.sample(z * 0.25, x * 0.25, 0) * 4f;
                case XYZ -> n.sample(x * 0.25, y * 0.25, z * 0.25) * 4f;
            };
        }

        float volume(TerrainNoise n, int x, int y, int z) {
            return switch (this) {
                case A -> n.volumePoint(x, y, z, 0.25, 0.0, 1f) * 4f;
                case B -> n.volumePoint(z, x, 0, 0.25, 0.25, 4f);
                case XYZ -> n.volumePoint(x, y, z, 0.25, 0.25, 1f) * 4f;
            };
        }
    }

    record Offset(DirectDensitySlice.Root value, boolean positiveZeroLiteral) {
        float sample(int x, int y, int z, boolean volume) {
            var sampler = value.sampler();
            return volume ? sampler.inVolume(x, y, z) : sampler.sample(x, y, z);
        }
    }

    static DirectDensitySlice.Root shift(TerrainNoise noise, Shift kind) {
        var range = DensityBinary.MUL.range(noise.normalParametersRange(), DensityUnary.bounds(4f, 4f));
        return new DirectDensitySlice.Root(kind == Shift.XYZ ? 7 : 5, range, new DirectDensitySlice.Sampler() {
            @Override public float sample(int x, int y, int z) { return kind.point(noise, x, y, z); }

            @Override public float inVolume(int x, int y, int z) { return kind.volume(noise, x, y, z); }
        });
    }

    static DirectDensitySlice.Root cachedShift(DirectDensitySlice.Root root) {
        // Base pack shift_x and shift_z each own a cell for the last point and most recent volume.
        return new DirectDensitySlice.Root(root.axes(), root.range(), new DirectDensitySlice.Sampler() {
            private long pointKey;
            private float point = Float.NaN;
            private TerrainNoise.Volume lastVolume;

            @Override public float sample(int x, int y, int z) {
                // Uniform-axis rewriting slices both references at Y=0 before looking up the cell.
                long key = ((long)x & 0x3ffffffL) << 38 | ((long)z & 0x3ffffffL) << 12;
                if (key == pointKey && !Float.isNaN(point)) return point;
                var v = lastVolume;
                if (v != null && inside(x - v.x(), v.width(), v.stepX())
                        && inside(z - v.z(), v.depth(), v.stepZ())) return root.sampler().inVolume(x, 0, z);
                pointKey = key;
                return point = root.sampler().sample(x, 0, z);
            }

            @Override public float inVolume(int x, int y, int z) { return root.sampler().inVolume(x, y, z); }

            @Override public void beginVolume(TerrainNoise.Volume v) { lastVolume = v; }
        });
    }

    private static boolean inside(int relative, int count, int step) {
        return relative >= 0 && relative < count * step && relative % step == 0;
    }

    static DirectDensitySlice.Root normal(TerrainNoise noise, double xz, double ys, Offset sx, Offset sy, Offset sz) {
        boolean xyz = !sy.positiveZeroLiteral();
        boolean shifted = xyz || !sx.positiveZeroLiteral() || !sz.positiveZeroLiteral();
        int axes = (xz == 0 ? 0 : 5) | (ys == 0 ? 0 : 2) | sx.value().axes() | sy.value().axes() | sz.value().axes();
        return new DirectDensitySlice.Root(axes, noise.normalParametersRange(), new DirectDensitySlice.Sampler() {
            @Override public float sample(int x, int y, int z) {
                if (!shifted) return noise.sample(x * xz, y * ys, z * xz);
                return shifted(x, y, z, false);
            }

            @Override public float inVolume(int x, int y, int z) {
                return shifted ? shifted(x, y, z, true) : noise.volumePoint(x, y, z, xz, ys, 1f);
            }

            @Override public void beginVolume(TerrainNoise.Volume v) {
                if (!shifted) return;
                sx.value().sampler().beginVolume(v);
                sz.value().sampler().beginVolume(v);
                if (xyz) sy.value().sampler().beginVolume(v);
            }

            private float shifted(int x, int y, int z, boolean volume) {
                double px = x * xz + sx.sample(x, y, z, volume);
                double py = xyz ? y * ys + sy.sample(x, y, z, volume) : (ys == 0 ? 0.0 : y * ys);
                double pz = z * xz + sz.sample(x, y, z, volume);
                return noise.sample(px, py, pz);
            }
        });
    }
}
