package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.data.JsonReader;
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
        var wet=Map.of("waterlogged","true");
        check(List.of(block("dripstone_block",0,0),block("oak_fence",wet,0,1,0),block("water",0,2),
                block("sulfur",5,3),block("oak_slab",wet,5,2,0),block("water",5,1),
                speleothem("dripstone_block","pointed_dripstone",0,1),speleothem("sulfur","sulfur_spike",5,2)),
                surfaces,caves,facts,32,55720,"9864c527951fff95563c25defd14cb6ba9b5aa258c44d67f3188fedb05e22e5e");
        var cave=Map.ofEntries(Map.entry("type","minecraft:large_speleothem"),Map.entry("base_block","minecraft:dripstone_block"),
                Map.entry("replaceable_blocks","#minecraft:dripstone_replaceable_blocks"),Map.entry("floor_to_ceiling_search_range",30L),
                Map.entry("column_radius",3L),Map.entry("height_scale",8L),Map.entry("max_column_radius_to_cave_height_ratio",1L),
                Map.entry("stalactite_bluntness",.75),Map.entry("stalagmite_bluntness",.75),Map.entry("wind_speed",0L),
                Map.entry("min_radius_for_wind",4L),Map.entry("min_bluntness_for_wind",1L));
        check(List.of(layer(0,"stone"),layer(10,"lava"),layer(14,"stone"),layer(15,"stone"),layer(16,"stone"),at(cave,4,7,4)),
                surfaces,caves,facts,32,58176,"be0df3414ad7bb249d80c621daf429754f1461111fd03a017c5471423b9afe4e");
        check(List.of(block("water",Map.of("level","4"),0,0,0),block("lily_pad",0,1),
                block("dirt",2,0),block("water",Map.of("level","8"),2,1,0),block("small_dripleaf",2,1),
                block("dirt",4,0),block("water",4,1),block("small_dripleaf",4,1)),surfaces,caves,facts,16,"overlay",
                55700,"c7a9d2f555e3c03842002a559cce992ea4fd253111866190a6763f36a6de74cc");
        var iceberg = (Map<?,?>) JsonReader.parseFrame("""
                {"seed":"1837523","settings":"minecraft:end","level":[-16,48],
                 "source":{"type":"minecraft:fixed","biome":"minecraft:the_void"},
                 "feature":{"feature":{"type":"minecraft:sequence","features":[
                   {"feature":{"type":"minecraft:fill_layer","height":15,"state":"minecraft:water"},
                    "placement":[{"type":"minecraft:offset","x":-8,"y":0,"z":-8}]},
                   {"feature":"minecraft:iceberg_blue","placement":[]}]},"placement":[]},
                 "ops":[["place",0,0,8,0,8,"19"]]}
                """);
        check(iceberg,surfaces,caves,facts,65924,
                "b57b0af538c8c9ab837b825d51c977c0208dff7908d6f43a61e0f6631c22c3e1");
    }
    private static void check(List<Map<?,?>> layers,SurfaceAssets surfaces,CarverAssets caves,FeatureFacts facts,
                              int length,String expected) throws Exception {
        check(layers,surfaces,caves,facts,16,length,expected);
    }
    private static void check(List<Map<?,?>> layers,SurfaceAssets surfaces,CarverAssets caves,FeatureFacts facts,
                              long height,int length,String expected) throws Exception {
        check(layers,surfaces,caves,facts,height,"sequence",length,expected);
    }
    private static void check(List<Map<?,?>> layers,SurfaceAssets surfaces,CarverAssets caves,FeatureFacts facts,
                              long height,String grouping,int length,String expected) throws Exception {
        var seq=Map.of("feature",Map.of("type","minecraft:"+grouping,"features",layers),"placement",List.of());
        var input=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,height),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_void"),"feature",seq,
                "ops",List.of(List.of("place",0L,0L,4L,320L,4L,"2")));
        check(input,surfaces,caves,facts,length,expected);
    }
    private static void check(Map<?,?> input,SurfaceAssets surfaces,CarverAssets caves,FeatureFacts facts,
                              int length,String expected) throws Exception {
        var frame=PlacedFeatureOracle.run(input,surfaces,caves,facts);
        if(!frame.output().isEmpty()||frame.blobs().size()!=1)throw new AssertionError("missing support transcript");
        byte[] body=frame.blobs().getFirst();
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        if(body.length!=length||!digest.equals(expected))
            throw new AssertionError("partial support transcript differs from faf2c24c: "+digest);
    }
    private static Map<?,?> layer(long y,String block) {
        return Map.of("feature",Map.of("type","minecraft:fill_layer","height",y,"state","minecraft:"+block),"placement",List.of());
    }
    private static Map<?,?> block(String name,int x,int y) { return block(name,x,y,0); }
    private static Map<?,?> block(String name,int x,int y,int z) {
        return block(name,Map.of(),x,y,z);
    }
    private static Map<?,?> block(String name,Map<?,?> properties,int x,int y,int z) {
        return at(Map.of("type","minecraft:simple_block","to_place",Map.of("id","minecraft:"+name,"properties",properties)),x,y,z);
    }
    private static Map<?,?> speleothem(String base,String pointed,int x,int y) {
        return at(Map.of("type","minecraft:speleothem","base_block","minecraft:"+base,"pointed_block","minecraft:"+pointed,
                "replaceable_blocks",List.of("minecraft:"+base),"chance_of_taller_generation",1L),x,y,0);
    }
    private static Map<?,?> at(Map<?,?> feature,int x,int y,int z) {
        return Map.of("feature",feature,"placement",List.of(Map.of("type","minecraft:offset","x",x,"y",y,"z",z)));
    }
}
