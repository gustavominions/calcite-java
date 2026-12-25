package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Binding a block name to an integer must not consume RNG for nonmatches, or drop property variants. */
public final class OreRuleScheduleTest {
    public static void main(String[] args) throws Exception {
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null)StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS");
        var facts=FeatureFacts.open(Path.of(path));
        var level=new NoiseTerrain.Level(-16,16);
        var flat=new NoiseTerrain.Column(-16,new int[16],-16,-16);
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        for(int n=0;n<9;n++)chunks.add(new FeatureRegion.Chunk(level,flat));
        var world=new FeatureRegion(-1,-1,facts,chunks,0,null,null,0,16);
        var p=new FeatureRegion.Pos(-1,-2,-1);
        var random=WorldgenRandom.legacy(7734);
        var control=WorldgenRandom.legacy(7734);
        int log=SurfaceAssets.state("oak_log"),stone=SurfaceAssets.state("stone"),gold=SurfaceAssets.state("gold_block");
        var rule=Map.of("predicate_type","minecraft:random_block_match","block","minecraft:oak_log","probability",.4d);
        var ore=new OreFeatures(Map.of("targets",List.of(Map.of("target",rule,"state","minecraft:gold_block"))),facts);
        int[] states={stone,FeatureFacts.property(log,"axis","x"),log,stone,FeatureFacts.property(log,"axis","z")};
        for(int n=0;n<512;n++) {
            int before=states[n%states.length];
            world.direct(p,before);
            ore.replace(world,random,p);
            int expected=FeatureFacts.block(before).equals("minecraft:oak_log")&&control.nextFloat()<.4f?gold:before;
            if(world.state(p)!=expected)throw new AssertionError("state at attempt "+n);
        }
        if(control.nextLong()!=random.nextLong())throw new AssertionError("changed random draw count");
        try {
            new OreFeatures(Map.of("targets",List.of(Map.of("state","minecraft:gold_block","target",
                    Map.of("predicate_type","minecraft:tag_match","tag","calcite:absent")))),facts);
            throw new AssertionError("must eagerly reject missing target tag");
        } catch(IllegalArgumentException expected) {
            if(!expected.getMessage().contains("unknown or cyclic"))throw expected;
        }
    }
}
