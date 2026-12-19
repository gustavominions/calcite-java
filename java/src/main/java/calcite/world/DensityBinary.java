package calcite.world;

import static calcite.world.DensityUnary.bounds;

enum DensityBinary {
    ADD, SUB, MUL, DIV, MIN, MAX;

    static DensityBinary named(String name) {
        return switch (name) {
            case "add" -> ADD;
            case "sub" -> SUB;
            case "mul" -> MUL;
            case "div" -> DIV;
            case "min" -> MIN;
            case "max" -> MAX;
            default -> throw new UnsupportedOperationException("expected stock binary arithmetic or clamp");
        };
    }

    DirectDensitySlice.Root compile(DirectDensitySlice.Root l, DirectDensitySlice.Root r, Float lc, Float rc) {
        var range = range(l.range(), r.range());
        int axes = l.axes() | r.axes();
        if (l.range() != null && r.range() != null) {
            if (this == MIN && l.range().max() < r.range().min() || this == MAX && l.range().min() > r.range().max())
                return new DirectDensitySlice.Root(axes, range, l.sampler());
            if (this == MIN && r.range().max() < l.range().min() || this == MAX && r.range().min() > l.range().max())
                return new DirectDensitySlice.Root(axes, range, r.sampler());
        }
        if (lc != null) return new DirectDensitySlice.Root(axes, range, constantSide(r.sampler(), lc));
        if (rc != null) {
            var left = l.sampler();
            var sampler = switch (this) {
                case SUB -> ADD.constantSide(left, -rc);
                case DIV -> MUL.constantSide(left, 1f / rc);
                default -> constantSide(left, rc);
            };
            return new DirectDensitySlice.Root(axes, range, sampler);
        }
        return new DirectDensitySlice.Root(axes, range, new DirectDensitySlice.Sampler() {
            @Override public float sample(int x, int y, int z) {
                float a = l.sampler().sample(x, y, z);
                if ((DensityBinary.this == MUL || DensityBinary.this == DIV) && a == 0f) return 0f;
                if (r.range() != null && (DensityBinary.this == MIN && a <= r.range().min()
                        || DensityBinary.this == MAX && a >= r.range().max())) return a;
                return combine(a, r.sampler().sample(x, y, z), false);
            }

            @Override public void beginVolume(TerrainNoise.Volume volume) {
                l.sampler().beginVolume(volume);
                if(r.sampler()!=l.sampler()) r.sampler().beginVolume(volume);
            }

            @Override public float inVolume(int x, int y, int z) {
                return combine(l.sampler().inVolume(x, y, z), r.sampler().inVolume(x, y, z), true);
            }
        });
    }

    private DirectDensitySlice.Sampler constantSide(DirectDensitySlice.Sampler child, float constant) {
        return new DirectDensitySlice.Sampler() {
            @Override public float sample(int x, int y, int z) {
                return constantResult(child.sample(x, y, z), constant, false);
            }

            @Override public void beginVolume(TerrainNoise.Volume volume) { child.beginVolume(volume); }

            @Override public float inVolume(int x, int y, int z) {
                return constantResult(child.inVolume(x, y, z), constant, true);
            }
        };
    }

    private float constantResult(float v, float c, boolean volume) {
        return switch (this) {
            case SUB -> c - v;
            case DIV -> c / v;
            default -> combine(v, c, volume);
        };
    }

    private float combine(float a, float b, boolean volume) {
        return switch (this) {
            case ADD -> a + b;
            case SUB -> volume ? a + -b : a - b;
            case MUL -> a * b;
            case DIV -> a / b;
            case MIN -> volume ? (b < a ? b : a) : Math.min(a, b);
            case MAX -> volume ? (b > a ? b : a) : Math.max(a, b);
        };
    }

    TerrainNoise.Range range(TerrainNoise.Range l, TerrainNoise.Range r) {
        if (l == null || r == null) return null;
        float a = l.min(), b = l.max(), c = r.min(), d = r.max();
        return switch (this) {
            case ADD -> interval(a + c, b + d);
            case SUB -> interval(a - d, b - c);
            case MUL -> product(l, r);
            case DIV -> product(l, DensityUnary.RECIPROCAL.range(r));
            case MIN -> bounds(Math.min(a,c), Math.min(b,d));
            case MAX -> bounds(Math.max(a,c), Math.max(b,d));
        };
    }

    private static TerrainNoise.Range interval(float lo, float hi) {
        return Float.isNaN(lo) || Float.isNaN(hi) ? null : bounds(lo, hi);
    }

    private static TerrainNoise.Range product(TerrainNoise.Range l, TerrainNoise.Range r) {
        if (r == null) return null;
        float a = boundProduct(l.min(), r.min()), b = boundProduct(l.min(), r.max());
        float c = boundProduct(l.max(), r.min()), d = boundProduct(l.max(), r.max());
        return bounds(Math.min(Math.min(a,b),Math.min(c,d)), Math.max(Math.max(a,b),Math.max(c,d)));
    }

    private static float boundProduct(float a, float b) {
        return a == 0f || b == 0f ? 0f : a * b;
    }

    static DirectDensitySlice.Root clamp(DirectDensitySlice.Root child, float min, float max) {
        if (max < min) throw new IllegalArgumentException("clamp max is below min");
        var r = child.range();
        TerrainNoise.Range range = r == null ? null
                : r.min() >= max ? bounds(max,max)
                : r.max() <= min ? bounds(min,min)
                : bounds(Math.max(r.min(),min), Math.min(r.max(),max));
        return new DirectDensitySlice.Root(child.axes(), range, new DirectDensitySlice.Sampler() {
            @Override public float sample(int x, int y, int z) {
                return clamped(child.sampler().sample(x, y, z), min, max);
            }

            @Override public void beginVolume(TerrainNoise.Volume volume) { child.sampler().beginVolume(volume); }

            @Override public float inVolume(int x, int y, int z) {
                return clamped(child.sampler().inVolume(x, y, z), min, max);
            }
        });
    }

    private static float clamped(float value, float min, float max) {
        return value < min ? min : Math.min(value, max);
    }
}
