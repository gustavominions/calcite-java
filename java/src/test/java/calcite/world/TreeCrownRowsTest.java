package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class TreeCrownRowsTest {
    public static void main(String[] args) throws Exception {
        String features=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                carvers=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(features==null||surface==null||carvers==null) StandaloneSkip.missing("feature facts, surface assets and carver assets");
        var trees=List.of(tree("giant","spruce",0,0,Map.of("trunk_height",2L)),
                tree("straight","cherry",11,0,Map.of("height",5L,"hanging_leaves_chance",.5,"hanging_leaves_extension_chance",.5,
                        "wide_bottom_layer_hole_chance",.5,"corner_hole_chance",.5)),
                tree("giant","dark_oak",0,12,Map.of()));
        var input=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_void"),
                "feature",Map.of("feature",Map.of("type","minecraft:sequence","features",trees),"placement",List.of()),
                "ops",List.of(List.of("place",0L,0L,4L,320L,4L,"2")));
        var result=PlacedFeatureOracle.run(input,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carvers)),
                FeatureFacts.open(Path.of(features)));
        if(!result.output().isEmpty()||result.blobs().size()!=1)throw new AssertionError("missing tree transcript");
        byte[] bytes=result.blobs().getFirst();
        var digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(bytes.length!=68132||!digest.equals("338a963ab33115786bf089d87ed84de54832e52a62ed5451fa29e4dafbb88d99"))
            throw new AssertionError("offset or double-trunk canopy differs from faf2c24c: "+digest);
    }

    private static Map<?,?> tree(String trunk,String crown,long x,long z,Map<String,Object> options) {
        var foliage=new HashMap<>(options);
        foliage.put("type","minecraft:"+crown+"_foliage_placer");
        foliage.put("radius",3L);foliage.put("offset",2L);
        var tree=Map.of("type","minecraft:tree","trunk_placer",Map.of("type","minecraft:"+trunk+"_trunk_placer",
                "base_height",5L,"height_rand_a",0L,"height_rand_b",0L),"trunk_provider",Map.of("id","minecraft:oak_log"),
                "foliage_placer",foliage,"foliage_provider",Map.of("id","minecraft:oak_leaves"),
                "below_trunk_provider",Map.of("id","minecraft:dirt"),"minimum_size",Map.of("type","minecraft:two_layers_feature_size"),
                "decorators",List.of(),"ignore_vines",true);
        return Map.of("feature",tree,"placement",List.of(Map.of("type","minecraft:offset","x",x,"y",1L,"z",z)));
    }
}
