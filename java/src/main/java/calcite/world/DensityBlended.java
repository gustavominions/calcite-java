package calcite.world;

final class DensityBlended implements DirectDensitySlice.Sampler {
    record Parameters(double xzScale, double yScale, double xzFactor, double yFactor, double smear) {
        Parameters {
            checkScale(xzScale, 0.001, 1000.0);
            checkScale(yScale, 0.001, 1000.0);
            checkScale(xzFactor, 0.001, 1000.0);
            checkScale(yFactor, 0.001, 1000.0);
            checkScale(smear, 1.0, 8.0);
        }

        private static void checkScale(double value, double min, double max) {
            if (!(value >= min && value <= max)) throw new IllegalArgumentException("blended noise scale outside codec range");
        }
    }

    private final TerrainNoise lower, upper, center;
    private final double xz, ys, centerX, centerY;

    DensityBlended(WorldgenRandomBits random, Parameters p) {
        xz = 684.412 * p.xzScale();
        ys = 684.412 * p.yScale();
        double spread = ys * p.smear();
        centerX = xz / p.xzFactor();
        centerY = ys / p.yFactor();
        lower = TerrainNoise.fbm(random, -15, spread, 0.99998474f);
        upper = TerrainNoise.fbm(random, -15, spread, 0.99998474f);
        center = TerrainNoise.fbm(random, -7, spread / p.yFactor(), 12.75);
    }

    record Parts(TerrainNoise lower,TerrainNoise upper,TerrainNoise center,double xz,double ys,double centerX,double centerY){}
    Parts nativeParts(){return new Parts(lower,upper,center,xz,ys,centerX,centerY);}

    void nativeNoiseLayers(NativeNoiseLayers.Inventory out) {
        out.use(lower,xz,ys);out.use(upper,xz,ys);out.use(center,centerX,centerY);
    }

    TerrainNoise.Range range() { return lower.range(); }

    @Override public float sample(int x, int y, int z) { return evaluate(x, y, z, false); }

    @Override public float inVolume(int x, int y, int z) { return evaluate(x, y, z, true); }

    private float evaluate(int x, int y, int z, boolean volume) {
        float central = read(center, x, y, z, centerX, centerY, volume);
        float alpha = Math.clamp(central + 0.5f, 0f, 1f);
        if (alpha == 0f) return read(lower, x, y, z, xz, ys, volume);
        if (alpha == 1f) return read(upper, x, y, z, xz, ys, volume);
        float a = read(lower, x, y, z, xz, ys, volume);
        float b = read(upper, x, y, z, xz, ys, volume);
        return a + alpha * (b - a);
    }

    private static float read(TerrainNoise noise, int x, int y, int z, double xz, double ys, boolean volume) {
        return volume ? noise.volumePoint(x, y, z, xz, ys, 1f) : noise.sample(x * xz, y * ys, z * xz);
    }
}
