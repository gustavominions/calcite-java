package calcite.world;

import java.util.List;

final class SurfaceTemperatures {
    private static final TerrainNoise TEMPERATURE=TerrainNoise.simplex(TerrainNoise.RandomKind.LEGACY,1234,true);
    private static final TerrainNoise INFO=TerrainNoise.simplex(TerrainNoise.RandomKind.LEGACY,2345,true);
    private static final TerrainNoise[] FROZEN=frozen();

    private static TerrainNoise[] frozen() {
        var r=new WorldgenRandom.Legacy(3456);
        return new TerrainNoise[] {TerrainNoise.simplex(r,true),TerrainNoise.simplex(r,true),TerrainNoise.simplex(r,true)};
    }

    private SurfaceTemperatures() {}

    static float at(SurfaceAssets assets,String biome,int x,int y,int z,int sea) {
        var data=(List<?>)assets.biomes.get(biome);
        if(data==null) throw new IllegalArgumentException("unknown surface biome "+biome);
        float temperature=(float)SurfaceAssets.number(data.getFirst());
        if("frozen".equals(data.get(1))) {
            double ax=x*0.05, az=z*0.05;
            float frozen=0f;
            frozen+=0.14285715f*FROZEN[0].sample(ax,az);
            frozen+=0.2857143f*FROZEN[1].sample(ax*.5,az*.5);
            frozen+=0.5714286f*FROZEN[2].sample(ax*.25,az*.25);
            double large=frozen*7.0f, edge=INFO.sample(x*.2,z*.2);
            if(large+edge<0.3 && INFO.sample(x*.09,z*.09)<0.8f) temperature=0.2f;
        }
        int snow=sea+17;
        if(y>snow) {
            float v=TEMPERATURE.sample((float)x/8.0f,(float)z/8.0f)*8.0f;
            return temperature-(v+(float)y-(float)snow)*0.05f/40.0f;
        }
        return temperature;
    }
}
