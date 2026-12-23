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
        float frozen=0f;
        frozen+=0.14285715f*FROZEN[0].sample(x,z);
        frozen+=0.2857143f*FROZEN[1].sample(x*.5,z*.5);
        frozen+=0.5714286f*FROZEN[2].sample(x*.25,z*.25);
        return frozen;
    }
    public static double info(double x,double z) { return INFO.simplexSample(x,z); }
    public static double temperature(double x,double z) { return TEMP.simplexSample(x,z); }

    /** Native biome temperature shared by surface generation and live weather. */
    public static float temperatureAt(float base,boolean frozenBiome,int x,int y,int z,int sea) {
        float temperature=base;
        if(frozenBiome) {
            double ax=x*0.05,az=z*0.05;
            double large=(float)frozen(ax,az)*7.0f,edge=INFO.sample(x*.2,z*.2);
            if(large+edge<0.3&&INFO.sample(x*.09,z*.09)<0.8f) temperature=0.2f;
        }
        int snow=sea+17;
        if(y>snow) {
            float v=TEMP.sample((float)x/8.0f,(float)z/8.0f)*8.0f;
            return temperature-(v+(float)y-(float)snow)*0.05f/40.0f;
        }
        return temperature;
    }
}
