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

    private static boolean frozenWarm(int x,int z){
        double large=(float)frozen(x*.05,z*.05)*7.0f,edge=INFO.sample(x*.2,z*.2);
        return large+edge<0.3&&INFO.sample(x*.09,z*.09)<0.8f;
    }
    private static float tempNoise(int x,int z){return TEMP.sample((float)x/8.0f,(float)z/8.0f)*8.0f;}
    private static float altitude(float temperature,float v,int y,int snow){
        return temperature-(v+(float)y-(float)snow)*0.05f/40.0f;
    }

    /** Native biome temperature shared by surface generation and live weather. */
    public static float temperatureAt(float base,boolean frozenBiome,int x,int y,int z,int sea) {
        float temperature=frozenBiome&&frozenWarm(x,z)?0.2f:base;
        int snow=sea+17;
        return y>snow?altitude(temperature,tempNoise(x,z),y,snow):temperature;
    }

    /** Native warm_enough_to_rain, using its conservative simplex bound.
     * All stock temperature inputs are finite and dimension heights are small.
     * Keep the original scalar predicate outside that proven vertical domain. */
    public static boolean warmEnoughToRain(float base,boolean frozenBiome,int x,int y,int z,int sea){
        return warm(base,frozenBiome,x,y,z,sea,null);
    }
    private static boolean warm(float base,boolean frozenBiome,int x,int y,int z,int sea,Column column){
        if(!Float.isFinite(base)||y< -4096||y>4096||sea< -4096||sea>4096)
            return temperatureAt(base,frozenBiome,x,y,z,sea)>=.15f;
        int snow=sea+17;
        float dy=y>snow?(float)y-(float)snow:0f,t=base;
        // Native proof: |simplex2 * 8| < 22 < 25. Preserve f32 order.
        if(frozenBiome){
            float min=Math.min(t,.2f),max=Math.max(t,.2f);
            if(y<=snow){if(min>=.15f)return true;if(max<.15f)return false;}
            else{
                if(min-(25f+dy)*.05f/40f>=.15f)return true;
                if(max-(-25f+dy)*.05f/40f<.15f)return false;
            }
            if(column==null?frozenWarm(x,z):column.frozenWarm())t=.2f;
        }
        if(y<=snow)return t>=.15f;
        if(t-(25f+dy)*.05f/40f>=.15f)return true;
        if(t-(-25f+dy)*.05f/40f<.15f)return false;
        return altitude(t,column==null?tempNoise(x,z):column.noise(),y,snow)>=.15f;
    }

    /** Native material/feature column scratch, reset for every XZ. Both fields
     * are independent of biome and vertical position, and evaluated on demand. */
    static final class Column{
        private int x,z;
        private boolean haveFrozen,haveNoise,frozen;
        private float noise;
        void reset(int x,int z){this.x=x;this.z=z;haveFrozen=haveNoise=false;}
        boolean frozenWarm(){if(!haveFrozen){frozen=StockClimateNoise.frozenWarm(x,z);haveFrozen=true;}return frozen;}
        float noise(){if(!haveNoise){noise=tempNoise(x,z);haveNoise=true;}return noise;}
        float at(float base,boolean frozenBiome,int y,int sea){
            float temperature=frozenBiome&&frozenWarm()?.2f:base;
            int snow=sea+17;return y>snow?altitude(temperature,noise(),y,snow):temperature;
        }
        boolean warm(float base,boolean frozenBiome,int y,int sea){return StockClimateNoise.warm(base,frozenBiome,x,y,z,sea,this);}
    }
}
