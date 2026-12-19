package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.data.JsonReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class BambooDecorationTest {
    private record Trial(String soil,int chance,int x,int z,int seed,int ceiling,String digest) {}

    public static void main(String[] args)throws Exception {
        String f=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                c=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(f==null||s==null||c==null) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS");
            return;
        }
        var surface=SurfaceAssets.open(Path.of(s));
        var carvers=CarverAssets.open(Path.of(c));
        var facts=Path.of(f);
        for(Trial t:List.of(
                new Trial("dirt",0,8,8,123,-1,"f4f72aeb601de7e5b7487251a9184e55da6d291788878033d89e21dfa7b74214"),
                new Trial("dirt",1,8,8,104,-1,"7ca704d0cfbd66c65a85c9bce8b15086966ad7170c85b7df7504f4f9c1956284"),
                new Trial("grass_block",1,15,0,938,-1,"163ff4685afaeb855d3f24a4cc4ed9080097bcdbd987c501f8e41ab5c6beb7b6"),
                new Trial("dirt",1,8,8,123,325,"1233ba76709b97b274b9e92d63caa79946abaf4bb1332573bcc2bd056143e6b4"),
                new Trial("stone",1,8,8,123,-1,"abaead30b6bc8805e45a5d08fdcbd5e9c6530aecdad9b88ec7ed706e94818c98"),
                new Trial("dirt",0,8,8,123,327,"aada75d5c39b1cc3fcc084d3cf23c1f42c84930bed9dc80cece5d60fa2217e0c"),
                new Trial("dirt",0,8,8,123,328,"b663e180509f9022e1294778cd5234c7ca2b1543ff6b5f5d929a38ed175592f6"))) {
            check(surface,carvers,facts,fixture(t),t.digest);
        }
        System.out.println("Bamboo decoration: seven pinned native cases for podzol, support, short stalks and leaf stages");
        if(args.length==1&&args[0].equals("--sealed")) {
            Path repo=Files.isRegularFile(Path.of("cases/features/generated.json"))?Path.of("."):Path.of("..");
            var fixtures=(Map<?,?>)JsonReader.parseFrame(Files.readString(repo.resolve("cases/features/generated.json")));
            var golden=(Map<?,?>)((Map<?,?>)JsonReader.parseFrame(Files.readString(repo.resolve("expected/26.4.1/features.json")))).get("hashes");
            var ids=Set.of("feature-bamboo_no_podzol","feature-bamboo_some_podzol");
            int count=0;
            for(Object raw:(List<?>)fixtures.get("cases")) {
                var row=(Map<?,?>)raw;
                if(!ids.contains(row.get("id"))) continue;
                check(surface,carvers,facts,(Map<?,?>)row.get("input"),(String)golden.get(row.get("id")));
                System.out.println(row.get("id")+" matches");
                count++;
            }
            assert count==ids.size();
        }
    }

    private static Map<?,?> fixture(Trial t) {
        String obstacle=t.ceiling<0?"":("""
                {"feature":{"type":"minecraft:simple_block","to_place":{"id":"minecraft:stone"}},
                 "placement":[{"type":"minecraft:fixed_placement","positions":[[%d,%d,%d]]}]},
                """).formatted(t.x,t.ceiling,t.z);
        // The weighted block after bamboo checks how many random draws the placement consumed.
        return (Map<?,?>)JsonReader.parseFrame("""
                {"seed":"131","settings":"minecraft:end","level":[320,32],
                 "source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},
                 "feature":{"feature":{"type":"minecraft:sequence","features":[
                  {"feature":{"type":"minecraft:fill_layer","height":4,"state":"minecraft:%s"},"placement":[]},
                  %s
                  {"feature":{"type":"minecraft:bamboo","probability":%d},"placement":[]},
                  {"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:weighted","entries":[
                    {"data":{"id":"minecraft:gold_block"},"weight":1},
                    {"data":{"id":"minecraft:diamond_block"},"weight":1},
                    {"data":{"id":"minecraft:iron_block"},"weight":1},
                    {"data":{"id":"minecraft:lapis_block"},"weight":1}]}},
                   "placement":[{"type":"minecraft:fixed_placement","positions":[[5,348,5]]}]}
                 ]},"placement":[]},"ops":[["place",0,0,%d,325,%d,"%d"]]}
                """.formatted(t.soil,obstacle,t.chance,t.x,t.z,t.seed));
    }

    private static void check(SurfaceAssets surface,CarverAssets carvers,Path facts,Map<?,?> input,
                              String expected)throws Exception {
        var result=PlacedFeatureOracle.run(input,List.of(),surface,carvers,facts);
        assert result.output().isEmpty()&&result.blobs().size()==1:result.output();
        var hash=MessageDigest.getInstance("SHA-256");
        var blob=result.blobs().getFirst();
        hash.update("{}".getBytes(StandardCharsets.US_ASCII));
        hash.update(ByteBuffer.allocate(Long.BYTES).putLong(blob.length).array());
        hash.update(blob);
        var actual=HexFormat.of().formatHex(hash.digest());
        assert actual.equals(expected):actual+" != "+expected;
    }
}
