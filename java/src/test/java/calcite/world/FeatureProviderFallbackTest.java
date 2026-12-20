package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class FeatureProviderFallbackTest {
    public static void main(String[] args) throws Exception {
        String features=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                carvers=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(features==null||surface==null||carvers==null)StandaloneSkip.missing("feature facts, surface assets and carver assets");
        var empty=Map.of("type","minecraft:rule_based","rules",List.of());
        var none=Map.of("type","minecraft:random_block","blocks",List.of());
        var rules=Map.of("type","minecraft:rule_based","rules",List.of(Map.of("if_true",Map.of("type","minecraft:true"),
                "then",none)),"fallback",state("bricks"));
        var layers=List.of(at(state("oak_log"),0),at(Map.of("type","minecraft:rotated","state",empty,"direction","east"),0),
                at(state("stone"),1),at(Map.of("type","minecraft:copy_properties","source",none),1),
                at(state("composter"),2),at(Map.of("type","minecraft:randomized_int","source",none,"property","level","values",3),2),
                at(state("stone"),3),at(empty,3),at(rules,4));
        var seq=Map.of("feature",Map.of("type","minecraft:sequence","features",layers),"placement",List.of());
        var input=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_void"),"feature",seq,
                "ops",List.of(List.of("place",0L,0L,4L,320L,4L,"2")));
        var frame=PlacedFeatureOracle.run(input,List.of(),SurfaceAssets.open(Path.of(surface)),
                CarverAssets.open(Path.of(carvers)),Path.of(features));
        if(!frame.output().isEmpty()||frame.blobs().size()!=1)throw new AssertionError("missing fallback transcript");
        byte[] body=frame.blobs().getFirst();
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        if(body.length!=55648||!digest.equals("8b50a24d7077cce581ff11b15e3b2ec7ff51928f3219d9d5686eac73b6e5403b"))
            throw new AssertionError("fallback transcript differs from faf2c24c: "+digest);
    }
    private static Map<?,?> state(String name) { return Map.of("id","minecraft:"+name); }
    private static Map<?,?> at(Map<?,?> provider,int x) {
        return Map.of("feature",Map.of("type","minecraft:simple_block","to_place",provider),
                "placement",List.of(Map.of("type","minecraft:offset","x",x,"y",0,"z",0)));
    }
}
