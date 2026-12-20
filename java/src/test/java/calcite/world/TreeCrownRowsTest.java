package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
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
        var surfaces=SurfaceAssets.open(Path.of(surface));var caves=CarverAssets.open(Path.of(carvers));
        var facts=FeatureFacts.open(Path.of(features));
        check(surfaces,caves,facts,trees,68132,"338a963ab33115786bf089d87ed84de54832e52a62ed5451fa29e4dafbb88d99");
        check(surfaces,caves,facts,List.of(beside("oak_fence",1,0),beside("iron_bars",-1,0),
                beside("cobblestone_wall",0,-1),tree("straight","spruce",0,0,Map.of("trunk_height",2L))),
                57292,"db9e979bb7cbd35928338ae0fefc1322d70d4a8de3c68423fe2142aefab6a2dd");
        var alter=Map.of("type","minecraft:alter_ground","provider",Map.of("type","minecraft:random_block",
                "blocks",List.of("minecraft:dirt","minecraft:coarse_dirt","minecraft:podzol")));
        var moss=Map.of("type","minecraft:pale_moss","leaves_probability",1L,"trunk_probability",1L,"ground_probability",0L);
        check(surfaces,caves,facts,List.of(tree("straight","spruce",0,0,Map.of("trunk_height",2L),
                        Map.of("decorators",List.of(alter))),
                tree("straight","spruce",12,0,Map.of("trunk_height",2L),Map.of("decorators",List.of(moss),
                        "below_trunk_provider",Map.of("type","minecraft:rule_based","rules",List.of())))),
                60344,"0f0eb4aa5c0484a0c5e496b97518bffbeb4fe5079065a8af3964d61b51a73541");
        var partner=Map.of("id","minecraft:oxidized_copper_chest","properties",Map.of("facing","north","type","right"));
        var log=Map.of("id","minecraft:copper_chest","properties",Map.of("facing","north","type","left","waterlogged","true"));
        check(surfaces,caves,facts,List.of(beside(partner,1,0),tree("straight","spruce",0,0,
                Map.of("trunk_height",2L),Map.of("trunk_provider",log))),57588,
                "b7118eb88392e03ecc124567cd7ef3dd5db37a7da82e1e72fed93972e7369c0b");
        var single=Map.of("id","minecraft:bell","properties",Map.of("facing","east","attachment","single_wall"));
        var both=Map.of("id","minecraft:bell","properties",Map.of("facing","east","attachment","double_wall"));
        check(surfaces,caves,facts,List.of(beside("stone",2,0),beside(single,1,0),
                tree("straight","spruce",0,0,Map.of("trunk_height",2L)),
                tree("straight","spruce",8,0,Map.of("trunk_height",2L),Map.of("trunk_provider",both))),
                60522,"6d76fb91f32db51199c5ab1a1b762349f071596f1dcd7a799139a6a32463a668");
        var main=Map.of("id","minecraft:repeater","properties",Map.of("facing","north","locked","false"));
        var side=Map.of("id","minecraft:repeater","properties",Map.of("facing","east","powered","true"));
        check(surfaces,caves,facts,List.of(at(Map.of("id","minecraft:stone"),1,0,0),at(Map.of("id","minecraft:stone"),2,0,0),
                beside(side,2,0),beside(main,1,0),tree("straight","spruce",0,0,Map.of("trunk_height",2L))),
                57284,"ebcb4e71c7efc3186216abe1fb059b28c7ca4916188d50af8fa0b8cf96aba44a");
        var attach=new HashMap<String,Object>(Map.of("type","minecraft:attached_to_logs","probability",1,
                "block_provider",Map.of("id","minecraft:shroomlight"),"directions",List.of("east"),
                "required_empty_blocks",3,"exclusion_radius_xz",50,"exclusion_radius_y",50));
        var besideLogs=new ArrayList<Map<?,?>>();
        for(int y=1;y<=5;y++)besideLogs.add(at(Map.of("id","minecraft:stone"),2,y,0));
        var decorated=tree("straight","spruce",0,0,Map.of("trunk_height",2L),Map.of("decorators",List.of(attach)));
        besideLogs.add(decorated);
        check(surfaces,caves,facts,besideLogs,57280,"8444e6dec0fd6d22341e90c90b5d6f8265f9a556c172a9bbe4e869ef8a0cab19");
        var ground=Map.of("feature",Map.of("type","minecraft:fill_layer","height",0L,"state","minecraft:grass_block"),
                "placement",List.of());
        var poplar=Map.of("feature","minecraft:red_poplar_leaf_litter",
                "placement",List.of(Map.of("type","minecraft:offset","x",2L,"y",1L,"z",2L)));
        var scatter=new HashMap<String,Object>(Map.of("type","minecraft:place_on_ground","tries",128L,"radius",4L,"height",true,
                "block_state_provider",Map.of("id","minecraft:leaf_litter")));
        var litter=tree("straight","spruce",8,8,Map.of("trunk_height",2L),Map.of("decorators",List.of(scatter),
                "below_trunk_provider",Map.of("type","minecraft:rule_based","rules",List.of())));
        var litterFrame=new HashMap<>(input(List.of(ground,poplar,litter)));
        litterFrame.put("level",List.of(320L,32L));
        check(surfaces,caves,facts,litterFrame,61508,"f57564c7fa97bb8f3430c9330ca3a1c1ec64a98ec5cd73bca71c1fe1363431ad");
        scatter.put("tries",0L);
        try {
            new PlacedBlockFeature(litter,facts,new CarverProviders.Bounds(320,32,0));
            throw new AssertionError("accepted zero ground attempts");
        } catch(IllegalArgumentException ex) {
            if(!ex.getMessage().contains("tries"))throw ex;
        }
        var patch=Map.of("type","minecraft:pale_moss","leaves_probability",.5,"trunk_probability",.75,"ground_probability",1L);
        var fallen=Map.of("feature",Map.of("type","minecraft:fallen_tree","trunk_provider",Map.of("id","minecraft:oak_log"),
                "log_length",7L,"stump_decorators",List.of(patch),"log_decorators",List.of(patch)),
                "placement",List.of(Map.of("type","minecraft:offset","x",0L,"y",1L,"z",0L)));
        check(surfaces,caves,facts,List.of(ground,fallen,tree("straight","spruce",9,0,Map.of("trunk_height",2L),
                Map.of("decorators",List.of(patch)))),58236,"93e8c5a998998c7dd35a35e184ad4d1914f713d13ee26820d72b13e614a751a3");
        var empty=tree("straight","random_spread",0,0,Map.of("radius",0L,"foliage_height",3L,"leaf_placement_attempts",0L));
        check(surfaces,caves,facts,List.of(empty),55684,"f286c800c4ff345f5c1f7fd10e5d4f600696c0d4862eb237eb3ca86866ecb5e9");
        var invalidDraw=tree("straight","random_spread",0,0,Map.of("radius",0L,"foliage_height",3L,"leaf_placement_attempts",1L));
        var failure=PlacedFeatureOracle.run(input(List.of(invalidDraw)),surfaces,caves,facts);
        if(!failure.output().equals(Map.of("exception","IllegalArgumentException","error","Bound must be positive"))
                ||!failure.blobs().isEmpty())throw new AssertionError("positive-bound failure lost");
        var missing=tree("straight","random_spread",0,0,Map.of("radius",0L,"foliage_height",3L));
        var unread=new HashMap<>(input(List.of(missing)));
        unread.put("settings","minecraft:overworld");unread.put("level",List.of(-64L,384L));
        unread.put("ops",List.of(List.of("place",0L,0L,4L,100L,4L,"2")));
        var rejected=PlacedFeatureSlice.open(surfaces,caves,Path.of(features)).run(unread,List.of());
        if(!rejected.output().equals(Map.of("invalid","feature"))||!rejected.blobs().isEmpty())
            throw new AssertionError("missing attempts confused with a runtime failure");
        var notes=new ArrayList<Map<?,?>>();
        var note=Map.of("id","minecraft:note_block","properties",Map.of("instrument","harp","note","23","powered","true"));
        for(long x:List.of(0L,8L)) {
            notes.add(at(Map.of("id",x==0?"minecraft:stone":"minecraft:gold_block"),x,0,0));
            notes.add(beside(note,x,0));
            var trunk=tree("straight","spruce",x,0,Map.of("trunk_height",2L),
                    Map.of("below_trunk_provider",Map.of("id",x==0?"minecraft:dirt":"minecraft:zombie_head")));
            notes.add(Map.of("feature",trunk.get("feature"),
                    "placement",List.of(Map.of("type","minecraft:offset","x",x,"y",3L,"z",0L))));
        }
        check(surfaces,caves,facts,notes,60246,"1d5b66131625a4838077c2767cc15b86c84b21780526fe3639854c71105c9ac4");
        portals(surfaces,caves,facts);
        roots(surfaces,caves,facts);
    }

    private static void portals(SurfaceAssets surfaces,CarverAssets caves,FeatureFacts facts) throws Exception {
        var blocks=new ArrayList<Map<?,?>>();
        var portal=Map.of("id","minecraft:nether_portal");
        var obsidian=Map.of("id","minecraft:obsidian");
        var spruce=Map.<String,Object>of("trunk_height",2L);
        blocks.add(beside(portal,1,0));
        blocks.add(tree("straight","spruce",0,0,spruce));
        for(int y=1;y<4;y++) {
            blocks.add(at(obsidian,7,y,8));blocks.add(at(obsidian,10,y,8));
            blocks.add(at(portal,8,y,8));blocks.add(at(portal,9,y,8));
        }
        for(int x=8;x<=9;x++) {
            blocks.add(at(obsidian,x,0,8));blocks.add(at(obsidian,x,4,8));
        }
        var cap=tree("straight","spruce",8,8,spruce,Map.of("below_trunk_provider",obsidian));
        blocks.add(Map.of("feature",cap.get("feature"),
                "placement",List.of(Map.of("type","minecraft:offset","x",8L,"y",5L,"z",8L))));
        var frame=new HashMap<>(input(blocks));frame.put("level",List.of(320L,32L));
        check(surfaces,caves,facts,frame,60440,"afa1570a406acd12bb0c135dd8653ad02ae0ee5844e68d7d209b46d3fdc7fb75");
    }

    private static void roots(SurfaceAssets surfaces,CarverAssets caves,FeatureFacts facts) throws Exception {
        var stone=Map.of("feature",Map.of("type","minecraft:simple_block","to_place",Map.of("id","minecraft:stone")),
                "placement",List.of(Map.of("type","minecraft:fixed_placement","positions",List.of(
                        List.of(3L,385L,4L),List.of(5L,385L,4L),List.of(4L,385L,3L),List.of(4L,385L,5L)))));
        var limits=new HashMap<String,Object>(Map.of("can_grow_through",List.of("minecraft:mud"),"muddy_roots_in",List.of("minecraft:mud"),
                "muddy_roots_provider",Map.of("id","minecraft:muddy_mangrove_roots"),"max_root_width",1L,"max_root_length",4L,"random_skew_chance",0L));
        var roots=new HashMap<String,Object>(Map.of("type","minecraft:mangrove_root_placer","trunk_offset_y",65L,
                "root_provider",Map.of("id","minecraft:mangrove_roots"),"mangrove_root_placement",limits));
        var rooted=tree("straight","spruce",0,0,Map.of("trunk_height",2L),Map.of("root_placer",roots));
        var frame=new HashMap<>(input(List.of(stone,rooted)));frame.put("level",List.of(320L,96L));
        check(surfaces,caves,facts,frame,57456,"458fd7822c9a943de172e7a7ddf883b5cfbd08a853edb908d5f90aa6dd8135d3");
        roots.put("trunk_offset_y",1000000L);
        check(surfaces,caves,facts,frame,55832,"38c0f2673efa0a9564b69e29418118f40c11ad26b04b532d0c69f7b1eabfb2bc");
        limits.put("max_root_length",65L);
        try { new PlacedBlockFeature(rooted,facts,new CarverProviders.Bounds(320,96,0)); }
        catch(IllegalArgumentException expected) { return; }
        throw new AssertionError("unbounded root simulation");
    }

    private static void check(SurfaceAssets surfaces,CarverAssets caves,FeatureFacts facts,List<? extends Map<?,?>> trees,
                              int length,String expected) throws Exception {
        check(surfaces,caves,facts,input(trees),length,expected);
    }

    private static void check(SurfaceAssets surfaces,CarverAssets caves,FeatureFacts facts,Map<String,Object> frame,
                              int length,String expected) throws Exception {
        var result=PlacedFeatureOracle.run(frame,surfaces,caves,facts);
        if(!result.output().isEmpty()||result.blobs().size()!=1)throw new AssertionError("missing tree transcript");
        byte[] bytes=result.blobs().getFirst();
        var digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(bytes.length!=length||!digest.equals(expected))
            throw new AssertionError("tree transcript differs from faf2c24c: "+digest);
    }

    private static Map<String,Object> input(List<? extends Map<?,?>> trees) {
        return Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_void"),
                "feature",Map.of("feature",Map.of("type","minecraft:sequence","features",trees),"placement",List.of()),
                "ops",List.of(List.of("place",0L,0L,4L,320L,4L,"2")));
    }

    private static Map<?,?> beside(String state,long x,long z) {
        return beside(Map.of("id","minecraft:"+state),x,z);
    }

    private static Map<?,?> beside(Map<?,?> state,long x,long z) { return at(state,x,1,z); }

    private static Map<?,?> at(Map<?,?> state,long x,long y,long z) {
        return Map.of("feature",Map.of("type","minecraft:simple_block","to_place",state),
                "placement",List.of(Map.of("type","minecraft:offset","x",x,"y",y,"z",z)));
    }

    private static Map<?,?> tree(String trunk,String crown,long x,long z,Map<String,Object> options) {
        return tree(trunk,crown,x,z,options,Map.of());
    }

    private static Map<?,?> tree(String trunk,String crown,long x,long z,Map<String,Object> options,Map<String,?> fields) {
        var foliage=new HashMap<>(options);
        foliage.put("type","minecraft:"+crown+"_foliage_placer");
        foliage.putIfAbsent("radius",3L);foliage.putIfAbsent("offset",2L);
        var tree=new HashMap<String,Object>(Map.of("type","minecraft:tree","trunk_placer",Map.of("type","minecraft:"+trunk+"_trunk_placer",
                "base_height",5L,"height_rand_a",0L,"height_rand_b",0L),"trunk_provider",Map.of("id","minecraft:oak_log"),
                "foliage_placer",foliage,"foliage_provider",Map.of("id","minecraft:oak_leaves"),
                "below_trunk_provider",Map.of("id","minecraft:dirt"),"minimum_size",Map.of("type","minecraft:two_layers_feature_size"),
                "decorators",List.of(),"ignore_vines",true));
        tree.putAll(fields);
        return Map.of("feature",tree,"placement",List.of(Map.of("type","minecraft:offset","x",x,"y",1L,"z",z)));
    }
}
