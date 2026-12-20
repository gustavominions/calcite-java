package calcite.world;

enum DensityRounding {
    FLOOR, ROUND, CEIL, TRUNCATE;

    static DensityRounding named(String kind) {
        return switch (kind) {
            case "floor" -> FLOOR;
            case "round" -> ROUND;
            case "ceil" -> CEIL;
            case "truncate" -> TRUNCATE;
            default -> throw new UnsupportedOperationException("expected a stock density rounding function");
        };
    }

    DirectDensitySlice.Root compile(DirectDensitySlice.Root value, DirectDensitySlice.Root multiple, boolean unit) {
        var step = multiple.range();
        var input = DensityBinary.DIV.range(value.range(), step);
        TerrainNoise.Range range = null;
        if (input != null) {
            float a = integer(input.min()), b = integer(input.max());
            range = DensityBinary.MUL.range(DensityUnary.bounds(Math.min(a, b), Math.max(a, b)), step);
        }
        return new DirectDensitySlice.Root(value.axes() | multiple.axes(), range, new DirectDensitySlice.Sampler() {
            @Override public float sample(int x, int y, int z) {
                float v = value.sampler().sample(x, y, z);
                return unit ? integer(v) : nearest(v, multiple.sampler().sample(x, y, z));
            }

            @Override public void beginVolume(TerrainNoise.Volume volume) {
                value.sampler().beginVolume(volume);
                if (!unit && multiple.sampler() != value.sampler()) multiple.sampler().beginVolume(volume);
            }

            @Override public float inVolume(int x, int y, int z) {
                float v = value.sampler().inVolume(x, y, z);
                return unit ? integer(v) : nearest(v, multiple.sampler().inVolume(x, y, z));
            }
        });
    }

    private float nearest(float n, float multiple) {
        return multiple == 0f ? n : integer(n / multiple) * multiple;
    }

    private float integer(float n) {
        return switch (this) {
            case FLOOR -> (float)Math.floor(n);
            case ROUND -> (float)Math.round(n);
            case CEIL -> (float)Math.ceil(n);
            case TRUNCATE -> (float)(n > 0f ? Math.floor(n) : Math.ceil(n));
        };
    }
}
