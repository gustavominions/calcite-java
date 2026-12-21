package calcite.world;

import calcite.test.StandaloneSkip;

import java.nio.file.Path;
import java.util.List;

import static calcite.world.FlatWorldSettings.Layer;

/** Flat fill_layer has no neighboring reads or writes; ordinary feature cohorts retain their halo. */
public final class FlatLocalCohortTest {
    public static void main(String[] args) throws Exception {
        String factsPath=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        String surfacePath=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(factsPath==null||surfacePath==null) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS");
            return;
        }
        var surface=SurfaceAssets.open(Path.of(surfacePath));
        var facts=Path.of(factsPath);
        var level=new NoiseTerrain.Level(-64,32);
        var center=new ChunkPos(-4,6);
        var plain=new FlatWorldSettings(List.of(new Layer(1,"minecraft:bedrock"),
                new Layer(2,"minecraft:grass_block")),"minecraft:plains",null,false,false);
        var deferred=new FlatWorldSettings(List.of(new Layer(1,"minecraft:bedrock"),
                new Layer(2,"minecraft:grass_block"), new Layer(1,"minecraft:dandelion")),
                "minecraft:plains",null,false,false);
        if(deferred.fillLayers().size()!=1)throw new AssertionError("fixture must include one local fill");
        verify(FreshFlatDecoration.withoutStructures(center,42L,level,plain,surface,facts),center,level,9,"minecraft:air");
        verify(FreshFlatDecoration.withoutStructures(center,42L,level,deferred,surface,facts),center,level,34,"minecraft:dandelion");
        // Suppressing unrelated terrain cannot bypass the old full dependency plan boundary check.
        try {
            FreshFlatDecoration.withoutStructures(new ChunkPos((30_000_000>>4)-2,0),42L,level,plain,surface,facts);
            throw new AssertionError("relaxed boundary checks");
        } catch(IllegalArgumentException expected) {
            if(!expected.getMessage().contains("boundary"))throw expected;
        }
        var featureWorld=new FlatWorldSettings(List.of(new Layer(4,"minecraft:stone")),"minecraft:plains",null,true,false);
        var features=FreshFlatDecoration.withoutStructures(center,42L,level,featureWorld,surface,facts);
        int terrainJobs=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(center,1)).size();
        for(int i=0;i<terrainJobs;i++)if(!features.advance())throw new AssertionError("feature work was trimmed");
        if(features.take().isPresent())throw new AssertionError("feature world returned before decoration");
    }

    private static void verify(FreshFlatDecoration cohort,ChunkPos center,NoiseTerrain.Level level,
                               int jobs,String upperBlock) {
        int completed=0;
        while(cohort.advance()) {
            if(++completed<jobs&&cohort.take().isPresent())throw new AssertionError("returned unfinished terrain");
        }
        var columns=cohort.take().orElseThrow();
        if(completed!=jobs||columns.size()!=9||cohort.take().isPresent())throw new AssertionError("unexpected job count");
        int expected=SurfaceAssets.state(upperBlock);
        int bottom=SurfaceAssets.state("minecraft:bedrock");
        for(var at:FeatureDependencyPlan.window(center,1)) {
            var column=columns.get(at);
            var world=column.terrain().column();
            for(int x=0;x<16;x++)for(int z=0;z<16;z++) {
                if(world.block(x,level.minY(),z)!=bottom||world.block(x,level.minY()+3,z)!=expected)
                    throw new AssertionError("different flat layer at "+at);
            }
            if(!column.blockEntities().isEmpty()||!column.entities().isEmpty()||!column.pois().isEmpty())
                throw new AssertionError("unexpected generated sidecars");
        }
    }
}
