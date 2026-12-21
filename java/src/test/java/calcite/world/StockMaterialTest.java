package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.util.Map;

/** An explicitly named material rule exercises the original recursive compiler. */
public final class StockMaterialTest {
    public static void main(String[] args) throws Exception {
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        String carvers=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(surface==null||carvers==null) {
            StandaloneSkip.missing("CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS");
            return;
        }
        var assets=SurfaceAssets.open(Path.of(surface));
        var caves=CarverAssets.open(Path.of(carvers));
        var level=new NoiseTerrain.Level(-64,384);
        int checked=0;
        for(String setting:new String[]{"overworld","amplified","large_biomes"}) {
            for(String biome:new String[]{"multi","ice_caves","sulfur_caves","eroded_badlands","frozen_ocean"}) {
                var source=ClimateBiomeSource.read(biome.equals("multi")
                        ?Map.of("type","minecraft:multi_noise","preset","minecraft:overworld")
                        :Map.of("type","minecraft:fixed","biome","minecraft:"+biome));
                long seed=biome.equals("multi")?-5274268198116465999L:42L;
                var fast=new CarverTerrain(assets,caves,setting,seed,source,null,null);
                var generic=new CarverTerrain(assets,caves,setting,seed,source,"minecraft:overworld",null);
                for(var pos:new int[][]{{-1,2},{0,0},{12,-19}}) {
                    FixedSurfaceTest.compare(fast.chunk(pos[0],pos[1],level),generic.chunk(pos[0],pos[1],level));
                    if(!fast.history().equals(generic.history()))throw new AssertionError("biome history");
                    checked++;
                }
            }
        }
        System.out.println("Stock material and carver results matched "+checked+" chunks");
    }
}
