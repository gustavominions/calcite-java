package calcite.world;

import static calcite.world.DensityUnary.bounds;

final class DensityPower {
    private DensityPower() {}

    static DirectDensitySlice.Root compile(DirectDensitySlice.Root base, DirectDensitySlice.Root exponent, Float constant) {
        return new DirectDensitySlice.Root(base.axes() | exponent.axes(), range(base.range(), exponent.range()),
                new DirectDensitySlice.Sampler() {
                    @Override public float sample(int x, int y, int z) {
                        float b = base.sampler().sample(x, y, z);
                        return constant != null ? constantExponent(b, constant) : pow(b, exponent.sampler().sample(x, y, z));
                    }

                    @Override public void beginVolume(TerrainNoise.Volume volume) {
                        base.sampler().beginVolume(volume);
                        if (constant == null && exponent.sampler() != base.sampler()) exponent.sampler().beginVolume(volume);
                    }

                    @Override public float inVolume(int x, int y, int z) {
                        float b = base.sampler().inVolume(x, y, z);
                        return constant != null ? constantExponent(b, constant) : pow(b, exponent.sampler().inVolume(x, y, z));
                    }
                });
    }

    private static float constantExponent(float base, float e) {
        float a = Math.abs(e), value;
        if (a == 0.5f) value = DensityUnary.SQRT.sample(base);
        else if (a == 1f) value = base;
        else if (a == 2f) value = DensityUnary.SQUARE.sample(base);
        else if (a == 3f) value = DensityUnary.CUBE.sample(base);
        else return pow(base, e);
        return e < 0f ? 1f / value : value;
    }

    private static float pow(float base, float e) {
        return (float)StrictMath.pow(base, e);
    }

    // Ranges use general pow, even when the compiler selects a specialized point sampler.
    private static TerrainNoise.Range range(TerrainNoise.Range base, TerrainNoise.Range exponent) {
        if (base == null || exponent == null) return null;
        float min = base.min(), max = base.max();
        if (min == max) return atBase(min, exponent);
        var result = union(atBase(min, exponent), atBase(max, exponent));
        if (min <= 0f && max >= 0f) {
            if (max > 0f) result = union(result, atBase(0f, exponent));
            if (min < 0f) result = union(result, atBase(-0f, exponent));
        }
        return result;
    }

    private static TerrainNoise.Range atBase(float base, TerrainNoise.Range exponent) {
        float lo = exponent.min(), hi = exponent.max();
        if (lo == hi) return exact(pow(base, lo));
        if (base == 0f) {
            var signs = exact(Math.copySign(1f, base));
            return DensityBinary.MUL.range(zeroBase(lo, hi), signs);
        }
        if (base == 1f) return exact(1f);
        if (base < 0f) return negativeBase(base, lo, hi);
        if (Float.isFinite(lo) && Float.isFinite(hi)) return around(pow(base, lo), pow(base, hi));
        if (Float.isInfinite(lo) && Float.isInfinite(hi)) return bounds(0f, Float.POSITIVE_INFINITY);
        if (Float.isInfinite(lo)) {
            float p = pow(base, hi);
            return base < 1f ? bounds(p, Float.POSITIVE_INFINITY) : bounds(0f, p);
        }
        float p = pow(base, lo);
        return base < 1f ? bounds(0f, p) : bounds(p, Float.POSITIVE_INFINITY);
    }

    private static TerrainNoise.Range zeroBase(float lo, float hi) {
        if (lo <= 0f && hi >= 0f) {
            if (hi == 0f) return bounds(1f, Float.POSITIVE_INFINITY);
            if (lo == 0f) return bounds(0f, 1f);
            return bounds(0f, Float.POSITIVE_INFINITY);
        }
        return exact(hi < 0f ? Float.POSITIVE_INFINITY : 0f);
    }

    private static TerrainNoise.Range negativeBase(float base, float lo, float hi) {
        float first = (float)Math.ceil(lo), last = (float)Math.floor(hi);
        if (last < first) return null;
        float left = pow(base, first), right = pow(base, last);
        var result = around(left, right);
        if (Float.isInfinite(first)) result = union(result, exact(-left));
        else if (first + 1f < last) result = union(result, exact(pow(base, first + 1f)));
        if (Float.isInfinite(last)) result = union(result, exact(-right));
        else if (last - 1f > first) result = union(result, exact(pow(base, last - 1f)));
        return result;
    }

    private static TerrainNoise.Range exact(float value) {
        return Float.isNaN(value) ? null : bounds(value, value);
    }

    private static TerrainNoise.Range around(float a, float b) {
        if (Float.isNaN(a)) return exact(b);
        if (Float.isNaN(b)) return exact(a);
        return bounds(Math.min(a, b), Math.max(a, b));
    }

    private static TerrainNoise.Range union(TerrainNoise.Range a, TerrainNoise.Range b) {
        if (a == null) return b;
        if (b == null) return a;
        return bounds(Math.min(a.min(), b.min()), Math.max(a.max(), b.max()));
    }
}
