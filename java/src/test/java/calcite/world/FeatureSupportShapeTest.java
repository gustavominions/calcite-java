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
        var facts=FeatureFacts.open(Path.of(features));
        var surfaces=SurfaceAssets.open(Path.of(surface));
        var caves=CarverAssets.open(Path.of(carvers));
        check(layers,surfaces,caves,facts,55908,"aa675d40f1be2f0354ce3f9c504470924a51c9157b8d795f0b02de14f5a86b42");
        check(List.of(block("stone",0,0),block("stone",0,2),block("oak_door",0,1),block("stone",2,0),
                block("iron_door",2,1),block("dirt",4,0),block("sunflower",4,1)),surfaces,caves,facts,55716,
                "513bfd87aa14d0184c64c1af8e515b6fb9b3dfdf15487088c76011e93f74e836");
        check(List.of(block("dirt",-2,0,-7),block("bamboo",-2,1,-7),block("brown_mushroom",-2,2,-7),
                block("dirt",-1,0,-7),block("bamboo",-1,1,-7),block("brown_mushroom",-1,2,-7)),surfaces,caves,facts,
                55640,"08b7a009a4d883d569df7e673bdd270263de344990ad611d1c1b3b939e42b5f8");
    }
    private static void check(List<Map<?,?>> layers,SurfaceAssets surfaces,CarverAssets caves,FeatureFacts facts,
                              int length,String expected) throws Exception {
        var seq=Map.of("feature",Map.of("type","minecraft:sequence","features",layers),"placement",List.of());
        var input=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_void"),"feature",seq,
                "ops",List.of(List.of("place",0L,0L,4L,320L,4L,"2")));
        var frame=PlacedFeatureOracle.run(input,surfaces,caves,facts);
        if(!frame.output().isEmpty()||frame.blobs().size()!=1)throw new AssertionError("missing support transcript");
        byte[] body=frame.blobs().getFirst();
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        if(body.length!=length||!digest.equals(expected))
            throw new AssertionError("partial support transcript differs from faf2c24c: "+digest);
    }
    private static Map<?,?> block(String name,int x,int y) { return block(name,x,y,0); }
    private static Map<?,?> block(String name,int x,int y,int z) {
        return Map.of("feature",Map.of("type","minecraft:simple_block","to_place",Map.of("id","minecraft:"+name)),
                "placement",List.of(Map.of("type","minecraft:offset","x",x,"y",y,"z",z)));
    }
}
