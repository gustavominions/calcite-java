package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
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
        var facts=FeatureFacts.open(Path.of(features));
        var surfaces=SurfaceAssets.open(Path.of(surface)); var caves=CarverAssets.open(Path.of(carvers));
        check(layers,surfaces,caves,facts,55648,"8b50a24d7077cce581ff11b15e3b2ec7ff51928f3219d9d5686eac73b6e5403b");
        var from=Map.of("id","minecraft:composter","properties",Map.of("level","3"));
        var to=Map.of("id","minecraft:light","properties",Map.of("level","14"));
        var slab=Map.of("id","minecraft:oak_slab","properties",Map.of("type","top"));
        var moss=Map.of("id","minecraft:mossy_stone_brick_slab","properties",Map.of("type","bottom"));
        check(List.of(at(from,0),at(Map.of("type","minecraft:copy_properties","source",to),0),at(slab,1),
                at(Map.of("type","minecraft:copy_properties","source",moss),1)),surfaces,caves,facts,55652,
                "7a0a5d5b32e841c70c9469652a6b7dcd324810a8681201ed3b719af7d7fb9c20");
        var steps=Map.of("id","minecraft:oak_stairs","properties",Map.of("facing","east","waterlogged",true,"half","top"));
        var log=Map.of("id","minecraft:oak_log","properties",List.of());
        check(List.of(at(steps,0),at(log,1)),surfaces,caves,facts,55612,
                "4da3f8ce912abf009739843fc3d98e707fc52387807da171ac5f61465296c1f0");
        var mushroom=Map.of("type","minecraft:huge_brown_mushroom","can_place_on",Map.of("type","minecraft:true"),
                "cap_provider",empty,"stem_provider",state("mushroom_stem"),"foliage_radius",2L);
        var above=Map.of("feature",mushroom,"placement",List.of(Map.of("type","minecraft:offset","x",0,"y",1,"z",0)));
        check(List.of(at(state("dirt"),0),above),surfaces,caves,facts,55668,
                "7e766709b3b7f31803e6547f5340002a6ee9330b85f8edf377f2ce1664f81fb6");
        var floor=Map.of("feature",Map.of("type","minecraft:fill_layer","height",0L,"state","minecraft:stone"),"placement",List.of());
        var plants=Map.of("feature",Map.of("type","minecraft:simple_block","to_place",state("moss_block")),"placement",List.of());
        var patch=Map.ofEntries(Map.entry("type","minecraft:vegetation_patch"),Map.entry("replaceable",List.of("minecraft:stone")),
                Map.entry("ground_state",Map.of("type","minecraft:random_block","blocks",List.of("minecraft:stone","minecraft:dirt","minecraft:gravel"))),
                Map.entry("vegetation_feature",plants),Map.entry("surface","floor"),Map.entry("depth",4L),
                Map.entry("extra_bottom_block_chance",0L),Map.entry("vertical_range",2L),Map.entry("vegetation_chance",.65),
                Map.entry("xz_radius",1L),Map.entry("extra_edge_column_chance",1L));
        var placed=Map.of("feature",patch,"placement",List.of(Map.of("type","minecraft:offset","x",0L,"y",1L,"z",0L)));
        check(List.of(floor,placed),surfaces,caves,facts,56212,"739533bba10b8c8d291bd7184043af91426b13c8a85f93dd043c4d0ea24077e1");
        var dry=new HashMap<String,Object>(patch);
        dry.put("xz_radius",-2L);
        check(List.of(floor,Map.of("feature",dry,"placement",placed.get("placement"))),surfaces,caves,facts,56092,
                "03d1a64f1e899c33a2cb1899d80cdf98194b64b98bd917d8531352986841d121");
        var roots=new HashMap<String,Object>(Map.ofEntries(Map.entry("type","minecraft:root_system"),Map.entry("feature",plants),
                Map.entry("required_vertical_space_for_tree",1),Map.entry("level_test_distance",0),
                Map.entry("max_level_deviation",0),Map.entry("root_radius",1),Map.entry("root_replaceable",List.of("minecraft:dirt")),
                Map.entry("root_state_provider",state("rooted_dirt")),Map.entry("root_placement_attempts",1),
                Map.entry("root_column_max_height",4096),Map.entry("hanging_root_radius",1),Map.entry("hanging_roots_vertical_span",1),
                Map.entry("hanging_root_state_provider",state("hanging_roots")),Map.entry("hanging_root_placement_attempts",1),
                Map.entry("allowed_vertical_water_for_tree",1),Map.entry("allowed_tree_position",Map.of("type","minecraft:true"))));
        var bounds=new CarverProviders.Bounds(-64,384,63);
        new PlacedBlockFeature(Map.of("feature",roots,"placement",List.of()),facts,bounds);
        roots.put("root_column_max_height",4097);
        try {
            new PlacedBlockFeature(Map.of("feature",roots,"placement",List.of()),facts,bounds);
            throw new AssertionError("accepted oversized root column");
        } catch(IllegalArgumentException ex) {
            if(!ex.getMessage().contains("root_column_max_height"))throw ex;
        }
        var meadow=new HashMap<String,Object>(Map.of("type","minecraft:dual_noise","seed",9L,
                "noise",Map.of("base_octave",-3L,"octave_count",2L),"scale",.03,
                "states",List.of("minecraft:dandelion","minecraft:poppy","minecraft:azure_bluet","minecraft:cornflower"),
                "slow_noise",Map.of("base_octave",-3L,"octave_count",2L),"slow_scale",.7));
        var scalar=new HashMap<String,Object>(meadow);
        scalar.put("variety",2L);
        meadow.put("variety",Map.of("min_inclusive",2L,"max_inclusive",4L));
        var turf=Map.of("feature",Map.of("type","minecraft:fill_layer","height",0L,"state","minecraft:grass_block"),"placement",List.of());
        check(List.of(turf,at(scalar,0,1,0),at(meadow,2,1,2)),surfaces,caves,facts,56124,
                "a1597dff09b57e19a4f9138ab2ba882cd9f165f34d40d7aa6f6717042ffc42b9");
        var providers=new FeatureProviders(facts,new FeaturePredicates(facts,bounds));
        meadow.put("variety",List.of(1L,65L));
        try {
            providers.read(meadow);
            throw new AssertionError("accepted a noise variety beyond the native limit");
        } catch(IllegalArgumentException ex) {
            if(!ex.getMessage().contains("noise variety"))throw ex;
        }

    }
    private static void check(List<Map<?,?>> layers,SurfaceAssets surfaces,CarverAssets caves,FeatureFacts facts,
                              int length,String expected) throws Exception {
        var seq=Map.of("feature",Map.of("type","minecraft:sequence","features",layers),"placement",List.of());
        var input=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_void"),"feature",seq,
                "ops",List.of(List.of("place",0L,0L,4L,320L,4L,"2")));
        var frame=PlacedFeatureOracle.run(input,surfaces,caves,facts);
        if(!frame.output().isEmpty()||frame.blobs().size()!=1)throw new AssertionError("missing fallback transcript");
        byte[] body=frame.blobs().getFirst();
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        if(body.length!=length||!digest.equals(expected))
            throw new AssertionError("fallback transcript differs from faf2c24c: "+digest);
    }
    private static Map<?,?> state(String name) { return Map.of("id","minecraft:"+name); }
    private static Map<?,?> at(Map<?,?> provider,int x) { return at(provider,x,0,0); }

    private static Map<?,?> at(Map<?,?> provider,int x,int y,int z) {
        return Map.of("feature",Map.of("type","minecraft:simple_block","to_place",provider),
                "placement",List.of(Map.of("type","minecraft:offset","x",x,"y",y,"z",z)));
    }
}
