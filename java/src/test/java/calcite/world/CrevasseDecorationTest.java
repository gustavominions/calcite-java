package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class CrevasseDecorationTest {
    public static void main(String[] args) throws Exception {
        String features=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                carvers=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(features==null||surface==null||carvers==null)StandaloneSkip.missing("feature facts, surface assets and carver assets");
        var stone=Map.of("type","minecraft:matching_blocks","blocks",List.of("minecraft:stone"));
        var crack=new HashMap<String,Object>(Map.ofEntries(Map.entry("type","minecraft:crevasse"),
                Map.entry("max_width",4L),Map.entry("max_length",6L),Map.entry("min_footprint",2L),
                Map.entry("cursor_surface_search_range",8L),Map.entry("column_surface_search_range",3L),
                Map.entry("twistiness",.25),Map.entry("tapering",true),Map.entry("turn_factor",.75),
                Map.entry("carve_depth",4L),Map.entry("fill_depth",3L),
                Map.entry("surface_block",Map.of("id","minecraft:packed_ice")),
                Map.entry("fill_block",Map.of("id","minecraft:water")),
                Map.entry("carvable_blocks",stone),Map.entry("acceptable_barrier",stone)));
        var strata=new ArrayList<Map<?,?>>();
        for(long h=0;h<7;h++)strata.add(Map.of("feature",Map.of("type","minecraft:fill_layer","height",h,"state","minecraft:stone"),
                "placement",List.of()));
        var placed=Map.of("feature",crack,"placement",List.of(Map.of("type","minecraft:offset","x",4L,"y",9L,"z",4L)));
        strata.add(placed);
        var seq=Map.of("feature",Map.of("type","minecraft:sequence","features",strata),"placement",List.of());
        var input=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,32L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_void"),"feature",seq,
                "ops",List.of(List.of("place",0L,0L,4L,320L,4L,"2")));
        var facts=FeatureFacts.open(Path.of(features));
        var result=PlacedFeatureOracle.run(input,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carvers)),facts);
        if(!result.output().isEmpty()||result.blobs().size()!=1)throw new AssertionError("missing crevasse transcript");
        byte[] body=result.blobs().getFirst();
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        if(body.length!=59584||!digest.equals("fc4b4340fadb1e0de96fdae881a37c1b7aeb35f85f7e1eab9a9a25f219232817"))
            throw new AssertionError("crevasse transcript differs from faf2c24c: "+digest);

        var bounds=new CarverProviders.Bounds(320,32,0);
        crack.put("tapering",-0.0f);
        reject(placed,facts,bounds,"tapering");
        crack.put("tapering",true);
        crack.put("max_width",9L);
        reject(placed,facts,bounds,"max_width");
    }

    private static void reject(Map<?,?> placed,FeatureFacts facts,CarverProviders.Bounds bounds,String field) {
        try {
            new PlacedBlockFeature(placed,facts,bounds);
            throw new AssertionError("accepted invalid crevasse field "+field);
        } catch(IllegalArgumentException ex) {
            if(!ex.getMessage().contains(field))throw ex;
        }
    }
}
