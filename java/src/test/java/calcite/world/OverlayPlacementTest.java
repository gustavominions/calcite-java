package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

public final class OverlayPlacementTest {
    public static void main(String[] args) throws Exception {
        String factsPath=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(factsPath==null) StandaloneSkip.missing("feature facts");
        var facts=FeatureFacts.open(Path.of(factsPath));
        var bounds=new CarverProviders.Bounds(0,16,0);
        var level=new NoiseTerrain.Level(0,16);
        var base=new NoiseTerrain.Chunk(level,new int[4096],new int[256],new int[256],List.of(List.of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        var region=new FeatureRegion(0,0,facts,chunks,0L,null,null,0,16);
        var pos=new FeatureRegion.Pos(2,4,2);
        var random=WorldgenRandom.xoroshiro(3L);
        var noOp=placed(Map.of("type","minecraft:no_op"));
        var stone=placed(Map.of("type","minecraft:simple_block","to_place",Map.of("id","minecraft:stone")));

        if(!new PlacedBlockFeature(overlay(noOp),facts,bounds).place(region,random,pos))
            throw new AssertionError("singleton overlay should place its child");
        if(!new PlacedBlockFeature(overlay(List.of(noOp,stone)),facts,bounds).place(region,random,pos)
                ||region.state(pos)!=SurfaceAssets.state("minecraft:stone"))
            throw new AssertionError("all overlay children should run after the first success");

        new PlacedBlockFeature(overlay("minecraft:ore_coal_upper"),facts,bounds);
        new PlacedBlockFeature(placed("minecraft:nylium_bonemeal"),facts,bounds);
        try {
            new PlacedBlockFeature(overlay(List.of()),facts,bounds);
            throw new AssertionError("empty overlay accepted");
        } catch(IllegalArgumentException rejected) {
            if(!rejected.getMessage().equals("Holder set must not be empty")) throw rejected;
        }
    }

    private static Map<String,?> placed(Object feature) {
        return Map.of("feature",feature,"placement",List.of());
    }

    private static Map<String,?> overlay(Object features) {
        return placed(Map.of("type","minecraft:overlay","features",features));
    }
}
