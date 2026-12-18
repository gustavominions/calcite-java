package calcite.world;

import calcite.data.JsonReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Authored Forest and retained feature snapshots against both pinned originals. */
public final class ForestDecorationTest {
    public static void main(String[] args) throws Exception {
        String a=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                c=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(a==null||a.isBlank()||s==null||s.isBlank()||c==null||c.isBlank()) {
            System.out.println("Forest decoration integration skipped: set CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, and CALCITE_TEST_CARVER_ASSETS");
            return;
        }
        var surface=SurfaceAssets.open(Path.of(s));
        var carvers=CarverAssets.open(Path.of(c));
        var facts=Path.of(a);
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:simple","state":{"id":"minecraft:grass_block"}}} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[8,320,8]]}]},{"feature":"minecraft:oak" ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,321,8,"81251"]]}
                ""","4f1587c2da5f92f46da975d88e9b32c6727d85578b6ca1436bca87585d3cbe62");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:simple","state":{"id":"minecraft:grass_block"}}} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[8,320,8]]}]},{"feature":"minecraft:fancy_oak" ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,321,8,"574"]]}
                ""","f3b5d304a7b26c5200db6584d414c690af41af9f91d664de7edcbb76653970c3");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:simple","state":{"id":"minecraft:grass_block"}}} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[8,320,8]]}]},{"feature":"minecraft:super_birch_bees" ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,321,8,"191581"]]}
                ""","ad5f31ddb41466ca6b496e436de56be1ebd3bbe90e87cf84d1bf6f283cef10e5");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:grass_block"} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[0,322,0]]}]},{"feature":"minecraft:fallen_oak_tree" ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,321,8,"81251"]]}
                ""","9cc38c54b5779cf0a0ef528114e11bdfb4a90fa56492879e250682353fba9f69");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:simple","state":{"id":"minecraft:grass_block"}}} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[8,320,8]]}]},{"feature":"minecraft:pine" ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,321,8,"81251"]]}
                ""","9ee39c6a730a1149fd2f90d03354cc0075bfa78eac4cd335e6f44e2855ae5d54");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:simple","state":{"id":"minecraft:grass_block"}}} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[8,320,8]]}]},{"feature":"minecraft:spruce" ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,321,8,"81251"]]}
                ""","afa6d68a6acff17ee7e869e10e73adc2d101cc392d76de055057be2cec9a281f");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:sequence","features":[{"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:simple","state":{"id":"minecraft:grass_block"}}} ,
                     "placement":[{"type":"minecraft:fixed_placement","positions":[[8,320,8]]}]},{"feature":"minecraft:acacia" ,
                     "placement":[]}]} ,
                     "placement":[]},
                     "ops":[["place",0,0,8,321,8,"81251"]]}
                ""","a7159a959a1638943199d8a3ceef92dc939ed0581c31eb49a762e12349691b67");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:simple_block","to_place":{"id":"minecraft:composter"}} ,
                     "placement":[]},
                     "ops":[["place",0,0,15,320,3,"81251"],["place",1,0,16,320,3,"81524"],["place",0,0,7,320,3,"3421"]],"shared":true}
                ""","d0c2c457889eb4436f72ab77630293cb79aed5e5229094385e5ca03d8c99efdc");
        run(surface,carvers,facts,"""
                     {"seed":"1837523","settings":"minecraft:end","level":[320,16],"source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":{"type":"minecraft:simple_block","to_place":{"id":"minecraft:composter"}} ,
                     "placement":[]},
                     "ops":[["place",0,0,15,320,3,"81251"],["place",1,0,16,320,3,"81524"],["place",0,0,7,320,3,"3421"]],"shared":true,"final":true}
                ""","1630fd473ceced1471b3320b12c5c51179aa55632b89f7e1cec5646c5cac3e6d");
    }

    private static void run(SurfaceAssets surface,CarverAssets carvers,Path facts,String input,String expected) throws Exception {
        var result=PlacedFeatureOracle.run((Map<?,?>)JsonReader.parseFrame(input),List.of(),surface,carvers,facts);
        if(!result.output().isEmpty()||result.blobs().size()!=1) throw new AssertionError("Forest fixture lacks a region");
        var blob=result.blobs().getFirst();
        var hash=MessageDigest.getInstance("SHA-256");
        hash.update("{}".getBytes(StandardCharsets.US_ASCII));
        hash.update(ByteBuffer.allocate(Long.BYTES).putLong(blob.length).array());
        hash.update(blob);
        String fingerprint=HexFormat.of().formatHex(hash.digest());
        if(!expected.equals(fingerprint)) throw new AssertionError("Forest decoration fingerprint: "+fingerprint);
    }
}
