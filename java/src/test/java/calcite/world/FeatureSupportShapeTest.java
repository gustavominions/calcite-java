package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class FeatureSupportShapeTest {
    public static void main(String[] args) throws Exception {
        String features=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                carvers=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(features==null||surface==null||carvers==null)StandaloneSkip.missing("feature facts, surface assets and carver assets");
        var layers=List.of(block("composter",0,0),block("rail",0,1),block("hopper",2,0),block("repeater",2,1),
                block("cauldron",4,0),block("comparator",4,1),block("oak_fence_gate",6,1),block("dirt_path",6,0),
                block("composter",8,0),block("sea_pickle",8,1));
        var seq=Map.of("feature",Map.of("type","minecraft:sequence","features",layers),"placement",List.of());
        var input=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_void"),"feature",seq,
                "ops",List.of(List.of("place",0L,0L,4L,320L,4L,"2")));
        var frame=PlacedFeatureOracle.run(input,List.of(),SurfaceAssets.open(Path.of(surface)),
                CarverAssets.open(Path.of(carvers)),Path.of(features));
        if(!frame.output().isEmpty()||frame.blobs().size()!=1)throw new AssertionError("missing support transcript");
        byte[] body=frame.blobs().getFirst();
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        if(body.length!=55908||!digest.equals("aa675d40f1be2f0354ce3f9c504470924a51c9157b8d795f0b02de14f5a86b42"))
            throw new AssertionError("partial support transcript differs from faf2c24c: "+digest);
    }
    private static Map<?,?> block(String name,int x,int y) {
        return Map.of("feature",Map.of("type","minecraft:simple_block","to_place",Map.of("id","minecraft:"+name)),
                "placement",List.of(Map.of("type","minecraft:offset","x",x,"y",y,"z",0)));
    }
}
