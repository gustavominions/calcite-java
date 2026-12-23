package calcite.world;

import java.util.List;

final class SurfaceTemperatures {
    private SurfaceTemperatures() {}

    static float at(SurfaceAssets assets,String biome,int x,int y,int z,int sea) {
        var data=(List<?>)assets.biomes.get(biome);
        if(data==null) throw new IllegalArgumentException("unknown surface biome "+biome);
        return StockClimateNoise.temperatureAt((float)SurfaceAssets.number(data.getFirst()),
                "frozen".equals(data.get(1)),x,y,z,sea);
    }
}
