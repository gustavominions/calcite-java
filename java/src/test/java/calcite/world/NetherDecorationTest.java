package calcite.world;

import calcite.data.JsonReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Authored Nether feature snapshots against both pinned originals. */
public final class NetherDecorationTest {
    public static void main(String[] args) throws Exception {
        String a=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                c=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(a==null||a.isBlank()||s==null||s.isBlank()||c==null||c.isBlank()) {
            System.out.println("Nether decoration integration skipped: set CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, and CALCITE_TEST_CARVER_ASSETS");
            return;
        }
        var surface=SurfaceAssets.open(Path.of(s));
        var carvers=CarverAssets.open(Path.of(c));
        var facts=Path.of(a);
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:random_neighbor_spread","accepted_neighbors":"minecraft:glowstone","attempts":32,"block":{"id":"minecraft:glowstone"},"can_replace":{"tag":"minecraft:air","type":"minecraft:matching_block_tag"},"xz_offset":{"type":"minecraft:uniform","min_inclusive":-1,"max_inclusive":1},"y_offset":{"type":"minecraft:uniform","min_inclusive":-1,"max_inclusive":1}} ,
                     "placement":[]},
                     "ops":[["place",0,0,5,322,5,"81251"]]}
                ""","6fc83dee0908865735d32442af53b613046b86b190b00e5b608de8fd30afd667");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:netherrack"} ,
                     "placement":[]},{"feature":{"type":"minecraft:fill_layer","height":1,"state":"minecraft:netherrack"} ,
                     "placement":[]},{"feature":{"type":"minecraft:fill_layer","height":2,"state":"minecraft:netherrack"} ,
                     "placement":[]},{"feature":{"type":"minecraft:fill_layer","height":3,"state":"minecraft:netherrack"} ,
                     "placement":[]},{"feature":{"type":"minecraft:netherrack_replace_blobs","radius":2,"target":"minecraft:netherrack","state":"minecraft:basalt"} ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,0,325,0,"81251"]]}
                ""","8715b48e10c914a6da5ee5c632202aaf988c690c5a7bb4f7aae65bdc36f2826b");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:netherrack"} ,
                     "placement":[]},{"feature":{"type":"minecraft:fill_layer","height":1,"state":"minecraft:netherrack"} ,
                     "placement":[]},{"feature":{"type":"minecraft:fill_layer","height":2,"state":"minecraft:netherrack"} ,
                     "placement":[]},{"feature":{"type":"minecraft:fill_layer","height":3,"state":"minecraft:netherrack"} ,
                     "placement":[]},{"feature":{"type":"minecraft:delta_feature","contents":"minecraft:lava","rim":"minecraft:magma_block","rim_size":1,"size":3} ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,0,323,0,"81251"]]}
                ""","36971ff4dadabb1439e1136b8da9c5b403f54db482ab26365e5fe3a9cf28025a");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:simple","state":{"id":"minecraft:crimson_nylium"}}} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[5,321,5]]}]},{"feature":{"type":"minecraft:huge_fungus","valid_base_block":"minecraft:crimson_nylium","stem_state":"minecraft:crimson_stem","hat_state":"minecraft:nether_wart_block","decor_state":"minecraft:shroomlight","planted":true,"replaceable_blocks":{"blocks":"minecraft:air","type":"minecraft:matching_blocks"}} ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,5,322,5,"81251"]]}
                ""","5e41920fd487a599c936ae8981be5c3c4b78212733795d55e88f578780df242e");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:simple","state":{"id":"minecraft:netherrack"}}} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[5,323,5]]}]},{"feature":{"type":"minecraft:single_block_pillar","block":{"id":"minecraft:basalt"},"direction":"down","can_replace":{"tag":"minecraft:air","type":"minecraft:matching_block_tag"},"cap_feature":{"feature":{"type":"minecraft:projected_random_patchy_square","block":{"id":"minecraft:blackstone"},"project_through":{"tag":"minecraft:air","type":"minecraft:matching_block_tag"},"size":2,"max_projection_height":2} ,
                     "placement":[]}} ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,5,327,5,"81251"]]}
                ""","74e6de647c66350354149bcd22b97ee137cc841d07b9d1e50a354cbb71b82822");
    }

    private static void run(SurfaceAssets surface,CarverAssets carvers,Path facts,String input,String expected) throws Exception {
        var result=PlacedFeatureOracle.run((Map<?,?>)JsonReader.parseFrame(input),List.of(),surface,carvers,facts);
        if(!result.output().isEmpty()||result.blobs().size()!=1) throw new AssertionError("Nether fixture lacks a region");
        var blob=result.blobs().getFirst();
        var hash=MessageDigest.getInstance("SHA-256");
        hash.update("{}".getBytes(StandardCharsets.US_ASCII));
        hash.update(ByteBuffer.allocate(Long.BYTES).putLong(blob.length).array());
        hash.update(blob);
        String fingerprint=HexFormat.of().formatHex(hash.digest());
        if(!expected.equals(fingerprint)) throw new AssertionError("Nether decoration fingerprint: "+fingerprint);
    }
}
