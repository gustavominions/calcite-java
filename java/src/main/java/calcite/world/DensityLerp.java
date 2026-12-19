package calcite.world;

import static calcite.world.DensityUnary.bounds;

final class DensityLerp {
    private DensityLerp() {}

    static DirectDensitySlice.Root compile(DirectDensitySlice.Root alpha, DirectDensitySlice.Root first,
                                           DirectDensitySlice.Root second) {
        var range = range(alpha.range(), first.range(), second.range());
        return new DirectDensitySlice.Root(alpha.axes() | first.axes() | second.axes(), range, new DirectDensitySlice.Sampler() {
            @Override public float sample(int x, int y, int z) {
                float a = alpha.sampler().sample(x, y, z);
                if (a == 0f) return first.sampler().sample(x, y, z);
                if (a == 1f) return second.sampler().sample(x, y, z);
                return lerp(a, first.sampler().sample(x, y, z), second.sampler().sample(x, y, z));
            }

            @Override public void beginVolume(TerrainNoise.Volume volume) {
                alpha.sampler().beginVolume(volume);
                first.sampler().beginVolume(volume);
                second.sampler().beginVolume(volume);
            }

            @Override public float inVolume(int x, int y, int z) {
                float a = alpha.sampler().inVolume(x, y, z);
                if (a == 0f) return first.sampler().inVolume(x, y, z);
                if (a == 1f) return second.sampler().inVolume(x, y, z);
                return lerp(a, first.sampler().inVolume(x, y, z), second.sampler().inVolume(x, y, z));
            }
        });
    }

    private static float lerp(float alpha, float first, float second) {
        return first + alpha * (second - first);
    }

    private static TerrainNoise.Range range(TerrainNoise.Range alpha, TerrainNoise.Range first, TerrainNoise.Range second) {
        if (alpha == null || first == null || second == null) return null;
        float min = Float.POSITIVE_INFINITY, max = Float.NEGATIVE_INFINITY;
        for (var pair : new TerrainNoise.Range[]{
                endpointRange(alpha, first.min(), second.min()),
                endpointRange(alpha, first.max(), second.min()),
                endpointRange(alpha, first.min(), second.max()),
                endpointRange(alpha, first.max(), second.max())}) {
            if (pair != null) {
                min = Math.min(min, pair.min());
                max = Math.max(max, pair.max());
            }
        }
        return max < min ? null : bounds(min, max);
    }

    private static TerrainNoise.Range endpointRange(TerrainNoise.Range alpha, float first, float second) {
        float lo, hi;
        if (Float.isFinite(first) && Float.isFinite(second)) {
            float delta = second - first;
            lo = first + boundProduct(alpha.min(), delta);
            hi = first + boundProduct(alpha.max(), delta);
            if (Float.isNaN(lo)) lo = hi;
            if (Float.isNaN(hi)) hi = lo;
        } else {
            if (first == second) return bounds(first, first);
            lo = infiniteBound(alpha.min(), first, second);
            hi = infiniteBound(alpha.max(), first, second);
        }
        return Float.isNaN(lo) || Float.isNaN(hi) ? null : bounds(Math.min(lo, hi), Math.max(lo, hi));
    }

    private static float boundProduct(float left, float right) {
        return left == 0f || right == 0f ? 0f : left * right;
    }

    private static float infiniteBound(float alpha, float first, float second) {
        float firstPart = boundProduct(1f - alpha, first), secondPart = boundProduct(alpha, second);
        if (!Float.isInfinite(firstPart) || !Float.isInfinite(secondPart)) return firstPart + secondPart;
        if (alpha <= 0f) return second > first ? Float.NEGATIVE_INFINITY : Float.POSITIVE_INFINITY;
        if (alpha >= 1f) return second > first ? Float.POSITIVE_INFINITY : Float.NEGATIVE_INFINITY;
        return Float.NaN;
    }
}
