package calcite.world;

/** Seeded simplex fields used by biome precipitation temperature. */
public final class StockClimateNoise {
    private StockClimateNoise() {}
    private static final TerrainNoise TEMP=TerrainNoise.simplex(TerrainNoise.RandomKind.LEGACY,1234,true);
    private static final TerrainNoise INFO=TerrainNoise.simplex(TerrainNoise.RandomKind.LEGACY,2345,true);
    private static final TerrainNoise[] FROZEN=frozenLayers();

    private static TerrainNoise[] frozenLayers() {
        var random=new WorldgenRandom.Legacy(3456);
        return new TerrainNoise[]{TerrainNoise.simplex(random,true),TerrainNoise.simplex(random,true),TerrainNoise.simplex(random,true)};
    }
    public static double frozen(double x,double z) {
        return (FROZEN[0].simplexSample(x,z)*4+FROZEN[1].simplexSample(x*.5,z*.5)*2
                +FROZEN[2].simplexSample(x*.25,z*.25))/7;
    }
    public static double info(double x,double z) { return INFO.simplexSample(x,z); }
    public static double temperature(double x,double z) { return TEMP.simplexSample(x,z); }
}
