package calcite.world;

/** Repeated, shifted and strided volumes must match independent per-sample bulk evaluation. */
public final class TerrainBulkCornerCacheTest {
    public static void main(String[] args) {
        int count = 0;
        for (String setting : new String[] {"overworld", "nether", "end", "large_biomes"}) {
            var density = new TerrainDensity(setting, -42);
            var reference = new ClimateRouter(setting, -42, true);
            var context = density.context();
            var uncached = reference.context();
            var volumes = new TerrainNoise.Volume[] {
                    new TerrainNoise.Volume(8,16,8,-41,-29,17,1,1,1),
                    new TerrainNoise.Volume(7,13,6,-40,-32,16,2,3,2),
                    new TerrainNoise.Volume(1,132,1,4001,-35,-3361,1,1,1),
                    new TerrainNoise.Volume(8,16,8,-41,-29,17,1,1,1)
            };
            for (var v : volumes) {
                float[] packed = density.densityVolume(context, v);
                int at = 0;
                for (int x=0; x<v.width(); x++) for (int z=0; z<v.depth(); z++) for (int y=0; y<v.height(); y++) {
                    float expected = reference.terrainBulkValue(uncached, 6,
                            v.x()+x*v.stepX(),v.y()+y*v.stepY(),v.z()+z*v.stepZ(),v);
                    if (Float.floatToRawIntBits(expected) != Float.floatToRawIntBits(packed[at++]))
                        throw new AssertionError(setting + " volume differed at " + (at-1));
                    count++;
                }
            }
        }
        var density = new TerrainDensity("overworld", 42);
        var reference = new ClimateRouter("overworld", 42, true);
        var volume = new TerrainNoise.Volume(8,8,8,-8,-4,8,1,1,1);
        var context = density.context();
        var uncached = reference.context();
        var blended = new Blending();
        var referenceBlend = new Blending();
        context.blendAccess(blended);
        uncached.blendAccess(referenceBlend);
        float[] output = density.densityVolume(context, volume);
        int at = 0;
        for (int x=0; x<8; x++) for (int z=0; z<8; z++) for (int y=0; y<8; y++) {
            float expected = reference.terrainBulkValue(uncached, 6, -8+x, -4+y, 8+z, volume);
            if (Float.floatToRawIntBits(expected) != Float.floatToRawIntBits(output[at++]))
                throw new AssertionError("legacy blending changed");
            count++;
        }
        if (referenceBlend.calls == 0 || blended.calls != referenceBlend.calls)
            throw new AssertionError("blending callbacks did not take the uncached path");
        System.out.println("Terrain corner cache: " + count + " bit-exact density samples");
    }

    private static final class Blending implements ClimateRouter.BlendAccess {
        int calls;
        public float alpha(int x, int z) { calls++; return 0.625f; }
        public float offset(int x, int z) { calls++; return 0.125f; }
        public float density(int x, int y, int z, float input) { calls++; return input - 0.0625f; }
    }
}
