package calcite.world;

import java.util.List;

final class SurfaceTemperatures {
    private SurfaceTemperatures() {}

    static float at(SurfaceAssets assets,String biome,int x,int y,int z,int sea) {
        var data=data(assets,biome);
        return StockClimateNoise.temperatureAt(base(data),frozen(data),x,y,z,sea);
    }

    private static List<?> data(SurfaceAssets assets,String biome){
        var data=(List<?>)assets.biomes.get(biome);
        if(data==null)throw new IllegalArgumentException("unknown surface biome "+biome);
        return data;
    }
    private static float base(List<?> data){return (float)SurfaceAssets.number(data.getFirst());}
    private static boolean frozen(List<?> data){return "frozen".equals(data.get(1));}
    static boolean cold(SurfaceAssets assets,String biome,int x,int y,int z,int sea){
        var data=data(assets,biome);
        return !StockClimateNoise.warmEnoughToRain(base(data),frozen(data),x,y,z,sea);
    }

    /** Last stock biome and native lazy column noise owned by one material or freeze job. */
    static final class Column{
        private final SurfaceAssets assets;
        private final StockClimateNoise.Column samples=new StockClimateNoise.Column();
        private String last;
        private float base;
        private boolean frozen;
        Column(SurfaceAssets assets){this.assets=assets;}
        void reset(int x,int z){samples.reset(x,z);}
        private void biome(String name){
            if(name==last||name.equals(last))return;
            var data=data(assets,name);base=base(data);frozen=frozen(data);last=name;
        }
        float at(String biome,int y,int sea){biome(biome);return samples.at(base,frozen,y,sea);}
        boolean cold(String biome,int y,int sea){biome(biome);return !samples.warm(base,frozen,y,sea);}
    }
}
