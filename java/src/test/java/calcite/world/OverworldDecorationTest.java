package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.data.JsonReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Authored Overworld feature snapshots against both pinned originals. */
public final class OverworldDecorationTest {
    public static void main(String[] args) throws Exception {
        String a=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                c=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(a==null||a.isBlank()||s==null||s.isBlank()||c==null||c.isBlank()) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS");
            return;
        }
        var surface=SurfaceAssets.open(Path.of(s));
        var carvers=CarverAssets.open(Path.of(c));
        var facts=Path.of(a);
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":1,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":2,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":3,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":4,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":5,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":6,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":7,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":8,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:simple","state":{"id":"minecraft:air"}}} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[11,322,8],[12,322,8],[11,323,8],[12,323,8]]}]},{"feature":"minecraft:monster_room" ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,322,8,"81251"]]}
                ""","e3b13680fd670860fb13dc3fc62312d40f079d641b7131632fe812d235334c78");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:multiface_growth","block":"minecraft:glow_lichen","can_be_placed_on":"minecraft:stone","can_place_on_floor":true,"can_place_on_ceiling":true,"can_place_on_wall":true,"chance_of_spreading":1.0,"search_range":4} ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,321,8,"81251"]]}
                ""","a0054068e366c2f450687c6e8daec6865274d6016214cc1ee5da8ebdfab50d9d");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:multiface_growth","block":"minecraft:sculk_vein","can_be_placed_on":"minecraft:stone","can_place_on_floor":true,"can_place_on_ceiling":true,"can_place_on_wall":true,"chance_of_spreading":1.0,"search_range":4} ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,321,8,"81251"]]}
                ""","9bcc5199f8cda84d86cb6885dea02e411dc4c4b3218615870b8616e237d73ac9");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":1,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":2,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":3,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":4,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":5,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":6,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":7,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":8,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":9,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":10,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:lake","fluid":{"id":"minecraft:lava"},"barrier":{"id":"minecraft:andesite"},"can_place_feature":{"type":"minecraft:true"},"can_replace_with_air_or_fluid":{"type":"minecraft:true"},"can_replace_with_barrier":{"type":"minecraft:true"}} ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,328,8,"81251"]]}
                ""","4e6bcc0810d02a37a73b587b62d1e24a2ff289c58c403fbb9e532c2afe6a6c04");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":1,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":2,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":3,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":4,"state":"minecraft:water"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:underwater_magma","floor_search_range":5,"placement_radius_around_floor":1,"placement_probability_per_valid_position":1.0} ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,324,8,"81251"]]}
                ""","585ef19e95cbdcb60ea48d2ce604f06db3e30bd95bb77132b5b368f080c99e61");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":1,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":2,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":3,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":4,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":5,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":6,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":7,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":8,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":9,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":10,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":11,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":12,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":13,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":14,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:fill_layer","height":15,"state":"minecraft:stone"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":{"type":"minecraft:geode","blocks":{"filling_provider":{"id":"minecraft:air"},"inner_layer_provider":{"id":"minecraft:amethyst_block"},"alternate_inner_layer_provider":{"id":"minecraft:budding_amethyst"},"middle_layer_provider":{"id":"minecraft:calcite"},"outer_layer_provider":{"id":"minecraft:smooth_basalt"},"inner_placements":["minecraft:amethyst_cluster"],"cannot_replace":"#minecraft:features_cannot_replace","invalid_blocks":"#minecraft:geode_invalid_blocks"},"layers":{},"crack":{"generate_crack_chance":1.0},"invalid_blocks_threshold":0,"outer_wall_distance":3,"distribution_points":4,"point_offset":2,"min_gen_offset":-4,"max_gen_offset":7,"use_alternate_layer0_chance":0.55,"use_potential_placements_chance":1.0} ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,7,327,7,"81251"]]}
                ""","7bb6c8feb080270c82e0b7478391aa4115f90b0abc61da5f0e419ce58e7e1dea");
        // the dirt floor forces replacements; the stone layer lets them mark above.
        run(surface,carvers,facts,disk(""),"e6b9785d5c7b482d989ec2b3538422a778d5deabd7a2fed43026ebc535ae3118");
        run(surface,carvers,facts,disk("""
                ,{"feature":"minecraft:disk_clay","placement":[]}
                """),"0d9b5762931abcbccbdca1329db4e53b79310ac8677434bc8cd3fa4c40285b78");
    }

    private static String disk(String placed) {
        return """
                {"seed":"1837523","settings":"minecraft:end","level":[320,16],
                 "source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},
                 "feature":{"feature":{"type":"minecraft:sequence","features":[
                     {"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:dirt"},
                      "placement":[{"type":"minecraft:fixed_placement","positions":[[0,320,0]]}]},
                     {"feature":{"type":"minecraft:fill_layer","height":1,"state":"minecraft:stone"},
                      "placement":[{"type":"minecraft:fixed_placement","positions":[[0,320,0]]}]}%s
                 ]},"placement":[]},
                 "ops":[["place",0,0,8,321,8,"81251"]]}
                """.formatted(placed);
    }

    private static void run(SurfaceAssets surface,CarverAssets carvers,Path facts,String input,String expected) throws Exception {
        var result=PlacedFeatureOracle.run((Map<?,?>)JsonReader.parseFrame(input),List.of(),surface,carvers,facts);
        if(!result.output().isEmpty()||result.blobs().size()!=1) throw new AssertionError("Overworld fixture lacks a region");
        var blob=result.blobs().getFirst();
        var hash=MessageDigest.getInstance("SHA-256");
        hash.update("{}".getBytes(StandardCharsets.US_ASCII));
        hash.update(ByteBuffer.allocate(Long.BYTES).putLong(blob.length).array());
        hash.update(blob);
        String fingerprint=HexFormat.of().formatHex(hash.digest());
        if(!expected.equals(fingerprint)) throw new AssertionError("Overworld decoration fingerprint: "+fingerprint);
    }
}
