package calcite.world;

// Port of Calcite worldgen.sampler's island_height and island_value (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

/** The detached End outer-islands density function. */
final class DensityEndIslands {
    private DensityEndIslands() {}

    static DirectDensitySlice.Root root(long seed) {
        // This function uses the legacy stream regardless of the router's random mode.
        var random=new WorldgenRandom.Legacy(seed);
        random.consume(17292);
        var noise=TerrainNoise.simplex(random,true);
        return new DirectDensitySlice.Root(5,new TerrainNoise.Range(-0.84375f,0.5625f),
                (x,y,z)->EndIslandHeights.sample(noise,x,z));
    }
}
