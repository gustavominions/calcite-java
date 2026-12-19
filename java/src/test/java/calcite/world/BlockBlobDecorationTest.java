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

public final class BlockBlobDecorationTest {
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
        check(surface,carvers,facts,fixture(2,"minecraft:mycelium",8,8,123),"3fed5fd5b8e06753491afa3d63ab6bad8826606d1ef24da5d5b04a18b93b075d");
        check(surface,carvers,facts,fixture(4,"minecraft:stone",8,8,123),"c7b1e658dbe9202a588e57ff993d8aa41ed8f1a25e3550e393461ba6a70a0c9e");
        check(surface,carvers,facts,fixture(4,"minecraft:mycelium",8,8,123),"ac38565b28351822912d47cb5fd6829830ea766b8560a4e4e2083921d8ba6e6d");
        check(surface,carvers,facts,fixture(4,"minecraft:mycelium",0,15,104),"12450ec1489c25c64e94869c1b1dd528e0424e9f4b9d4d5d3cdb6423b88165d1");
        check(surface,carvers,facts,fixture(5,"minecraft:mycelium",14,0,938),"7979610a71a2e363ed3683bd52ce1bf368b88cc36bfeb687c5be3d04680ceb91");
        if(args.length==1&&args[0].equals("--sealed")) {
            Path repo=Files.isRegularFile(Path.of("cases/features/generated.json"))?Path.of("."):Path.of("..");
            var fixtures=(Map<?,?>)JsonReader.parseFrame(Files.readString(repo.resolve("cases/features/generated.json")));
            var golden=(Map<?,?>)((Map<?,?>)JsonReader.parseFrame(Files.readString(repo.resolve("expected/26.4.1/features.json")))).get("hashes");
            String id="feature-forest_rock";
            for(Object raw:(List<?>)fixtures.get("cases")) {
                var row=(Map<?,?>)raw;
                if(id.equals(row.get("id"))) {
                    check(surface,carvers,facts,(Map<?,?>)row.get("input"),(String)golden.get(id));
                    System.out.println("Block blob decoration: sealed forest rock matches");
                    return;
                }
            }
            throw new AssertionError("missing sealed forest rock case");
        }
        System.out.println("Block blob decoration: five pinned native cases, floor, edge, and downstream random state");
    }

    private static Map<?,?> fixture(int floor,String ground,int x,int z,int randomSeed) {
        // The final placement draws from the same random stream, so missed draws change the result.
        return (Map<?,?>)JsonReader.parseFrame("""
                {"seed":"1253","settings":"minecraft:end","level":[320,32],
                 "source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},
                 "feature":{"feature":{"type":"minecraft:sequence","features":[
                  {"feature":{"type":"minecraft:fill_layer","height":%d,"state":"%s"},"placement":[]},
                  {"feature":{"type":"minecraft:block_blob","state":"minecraft:mossy_cobblestone",
                   "can_place_on":{"type":"minecraft:matching_blocks","blocks":"minecraft:mycelium"}},"placement":[]},
                  {"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:weighted","entries":[
                    {"data":{"id":"minecraft:gold_block"},"weight":1},
                    {"data":{"id":"minecraft:diamond_block"},"weight":1},
                    {"data":{"id":"minecraft:iron_block"},"weight":1},
                    {"data":{"id":"minecraft:lapis_block"},"weight":1}]}},
                   "placement":[{"type":"minecraft:fixed_placement","positions":[[5,336,5]]}]}
                 ]},"placement":[]},"ops":[["place",0,0,%d,329,%d,"%d"]]}
                """.formatted(floor,ground,x,z,randomSeed));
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
