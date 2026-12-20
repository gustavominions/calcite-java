package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class AquaticFloorPlacementTest {
    public static void main(String[] args) throws Exception {
        String features=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(features==null)StandaloneSkip.missing("feature facts");
        var slice=PlacedFeatureSlice.open(null,null,Path.of(features));
        for(String name:List.of("kelp","sea_pickle","seagrass_mid","seagrass_short","seagrass_slightly_less_short","seagrass_tall",
                "birch_tall","swamp_oak","pale_garden_vegetation","mangrove_vegetation","trees_water",
                "trees_old_growth_pine_taiga","trees_old_growth_spruce_taiga","trees_dappled_forest","dark_forest_vegetation","meadow_trees"))
            if(!slice.supportsStockDirect(input(name,"OCEAN_FLOOR",4)))throw new AssertionError("stock final floor rejected: "+name);
        var facts=FeatureFacts.open(Path.of(features));
        var bounds=new CarverProviders.Bounds(-64,384,63);
        for(String name:List.of("trees_badlands","trees_birch","trees_birch_and_oak_leaf_litter","trees_flower_forest",
                "trees_grove","trees_jungle","trees_plains","trees_savanna","trees_snowy","trees_sparse_jungle",
                "trees_taiga","trees_windswept_hills")) {
            var request=input(name,"OCEAN_FLOOR",4);
            if(!slice.supportsStockDirect(request)||slice.supportsStockDirect(input(name,"OCEAN_FLOOR",17)))
                throw new AssertionError("stock tree selector gate: "+name);
            new PlacedBlockFeature(request.get("feature"),facts,bounds);
        }
        if(!slice.supportsStockDirect(input("pale_moss_patch","MOTION_BLOCKING_NO_LEAVES",4)))
            throw new AssertionError("pale moss cannot reach its surface");
        if(!slice.supportsStockDirect(input("firefly_bush","MOTION_BLOCKING_NO_LEAVES",4)))
            throw new AssertionError("firefly bush cannot reach its surface");
        if(slice.supportsStockDirect(input("firefly_bush","OCEAN_FLOOR",4))
                ||slice.supportsStockDirect(input("pale_moss_patch","OCEAN_FLOOR",4))
                ||slice.supportsStockDirect(input("sea_pickle","MOTION_BLOCKING_NO_LEAVES",4))
                ||slice.supportsStockDirect(input("sea_pickle","OCEAN_FLOOR",17))
                ||slice.supportsStockDirect(input("sea_pickle","BAD_HEIGHT",4))
                ||slice.supportsStockDirect(input("forest_rock","OCEAN_FLOOR",4))
                ||slice.supportsStockDirect(input("oak","OCEAN_FLOOR",4)))
            throw new AssertionError("bounds or unrelated feature widened");
    }
    private static Map<?,?> input(String feature,String height,int count) {
        return Map.of("settings","minecraft:overworld","source",Map.of("type","minecraft:fixed","biome","minecraft:warm_ocean"),
                "seed","17","level",List.of(-64L,384L),"ops",List.of(List.of("place",0L,0L,7L,1L,15L,"52")),
                "feature",Map.of("feature","minecraft:"+feature,"placement",List.of(
                        Map.of("type","minecraft:count","count",(long)count),Map.of("type","minecraft:in_square"),
                        Map.of("type","minecraft:heightmap","heightmap",height))));
    }
}
