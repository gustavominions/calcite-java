package calcite.world;

import calcite.test.StandaloneSkip;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

public final class FeatureSelectorTest {
    private static final long SEED=83L;

    public static void main(String[] args) throws Exception {
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null) StandaloneSkip.missing("feature facts");
        var facts=FeatureFacts.open(Path.of(path));
        var bounds=new CarverProviders.Bounds(0,16,0);
        var level=new NoiseTerrain.Level(0,16);
        var base=new NoiseTerrain.Chunk(level,new int[4096],new int[256],new int[256],List.of(List.of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        var region=new FeatureRegion(0,0,facts,chunks,0L,null,null,0,16);
        var stone=block("stone");
        var granite=block("granite");
        var blocked=Map.of("feature",Map.of("type","minecraft:no_op"),"placement",List.of(
                Map.of("type","minecraft:block_predicate_filter","predicate",
                        Map.of("type","minecraft:matching_blocks","blocks","minecraft:bedrock"))));
        int st=SurfaceAssets.state("minecraft:stone"), gr=SurfaceAssets.state("minecraft:granite");

        var actual=WorldgenRandom.xoroshiro(SEED);
        var expected=WorldgenRandom.xoroshiro(SEED);
        var pos=new FeatureRegion.Pos(2,4,2);
        var ordered=random(List.of(chance(granite,false),chance(stone,true),chance(granite,true)),granite);
        if(!build(ordered,facts,bounds).place(region,actual,pos)||region.state(pos)!=st)
            throw new AssertionError("selection must use the first passing chance");
        expected.nextFloat();expected.nextFloat();
        if(actual.nextLong()!=expected.nextLong()) throw new AssertionError("wrong chance draw count");

        actual=WorldgenRandom.xoroshiro(SEED);expected=WorldgenRandom.xoroshiro(SEED);
        pos=pos.move(1,0,0);
        var firstFails=random(List.of(chance(blocked,true),chance(granite,true)),stone);
        if(build(firstFails,facts,bounds).place(region,actual,pos)||region.state(pos)!=FeatureRegion.AIR)
            throw new AssertionError("a selected child failure must not try other entries or fallback");
        expected.nextFloat();
        if(actual.nextLong()!=expected.nextLong()) throw new AssertionError("selected failure used extra draws");

        actual=WorldgenRandom.xoroshiro(SEED);expected=WorldgenRandom.xoroshiro(SEED);
        pos=pos.move(1,0,0);
        if(!build(random(List.of(chance(stone,0L)),granite),facts,bounds).place(region,actual,pos)||region.state(pos)!=gr)
            throw new AssertionError("unselected entries must use the fallback");
        expected.nextFloat();
        if(actual.nextLong()!=expected.nextLong()) throw new AssertionError("zero chance did not consume the roll");

        for(Object bad:List.of(-0.0d,new BigDecimal("-1e-100"),-0.25d,1.25d))
            reject(random(List.of(chance(stone,bad)),granite),"chance",facts,bounds);

        actual=WorldgenRandom.xoroshiro(SEED);expected=WorldgenRandom.xoroshiro(SEED);
        pos=pos.move(1,0,0);
        var zero=weighted(List.of(weight(stone,false),weight(granite,new BigDecimal("0.9"))));
        if(build(zero,facts,bounds).place(region,actual,pos)||actual.nextLong()!=expected.nextLong())
            throw new AssertionError("zero sum must fail without drawing");

        actual=WorldgenRandom.xoroshiro(SEED);expected=WorldgenRandom.xoroshiro(SEED);
        var choices=weighted(List.of(weight(stone,4294967297L),weight(granite,true)));
        int chosen=expected.nextInt(2)==0?st:gr;
        if(!build(choices,facts,bounds).place(region,actual,pos)||region.state(pos)!=chosen
                ||actual.nextLong()!=expected.nextLong())
            throw new AssertionError("wrong weight coercion, selection or bounded draw count");
        reject(weighted(List.of(weight(stone,new BigDecimal("-1.1")))),"non-negative",facts,bounds);
        reject(weighted(List.of(weight(stone,2147483647L),weight(granite,true))),"Sum of weights",facts,bounds);
    }

    private static PlacedBlockFeature build(Map<String,?> feature,FeatureFacts facts,CarverProviders.Bounds bounds) {
        return new PlacedBlockFeature(Map.of("feature",feature,"placement",List.of()),facts,bounds);
    }

    private static void reject(Map<String,?> feature,String message,FeatureFacts facts,CarverProviders.Bounds bounds) {
        try {
            build(feature,facts,bounds);
            throw new AssertionError("bad selector accepted: "+feature);
        } catch(IllegalArgumentException rejected) {
            if(!rejected.getMessage().contains(message)) throw rejected;
        }
    }

    private static Map<String,?> block(String name) {
        return Map.of("placement",List.of(),"feature",Map.of("type","minecraft:simple_block",
                "to_place",Map.of("id","minecraft:"+name)));
    }

    private static Map<String,?> random(List<?> rows,Map<String,?> fallback) {
        return Map.of("type","minecraft:random_selector","features",rows,"default",fallback);
    }

    private static Map<String,?> weighted(List<?> rows) {
        return Map.of("type","minecraft:weighted_random_selector","features",rows);
    }

    private static Map<String,?> chance(Map<String,?> child,Object value) {
        return Map.of("feature",child,"chance",value);
    }

    private static Map<String,?> weight(Map<String,?> child,Object value) {
        return Map.of("data",child,"weight",value);
    }
}
