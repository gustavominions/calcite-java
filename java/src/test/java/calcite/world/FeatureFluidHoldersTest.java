package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class FeatureFluidHoldersTest {
    public static void main(String[] args) throws Exception {
        String factsPath=System.getenv("CALCITE_TEST_FEATURE_FACTS"), surfacePath=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(factsPath==null||surfacePath==null) StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS");
        var facts=FeatureFacts.open(Path.of(factsPath));
        var bounds=new CarverProviders.Bounds(-64,384,63);
        var surface=SurfaceAssets.open(Path.of(surfacePath));
        for(var key:List.of("minecraft:empty","water","minecraft:lava")) {
            new PlacedBlockFeature(feature(key),facts,bounds);
        }
        for(var key:List.of("minecraft:flowing_lava","flowing_water","pack:water")) {
            var input=Map.of("seed","17","settings","minecraft:overworld","level",List.of(-64L,384L),
                    "source",Map.of("type","minecraft:fixed","biome","minecraft:plains"),
                    "feature",feature(List.of("minecraft:water",key)),"ops",List.of(List.of("place",0L,0L,0L,0L,0L,"17")));
            var result=PlacedFeatureOracle.run(input,surface,null,facts);
            if(!result.output().equals(Map.of("invalid","feature"))||!result.blobs().isEmpty())
                throw new AssertionError("unregistered fluid accepted: "+key);
        }
    }

    private static Map<?,?> feature(Object fluids) {
        return Map.of("feature",Map.of("type","minecraft:simple_block","to_place",Map.of("id","minecraft:stone")),
                "placement",List.of(Map.of("type","minecraft:block_predicate_filter",
                "predicate",Map.of("type","minecraft:matching_fluids","fluids",fluids))));
    }
}
