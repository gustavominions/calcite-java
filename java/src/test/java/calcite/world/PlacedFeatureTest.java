package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class PlacedFeatureTest {
    public static void main(String[] args) throws Exception {
        var invalid=Files.createTempFile("calcite-features-invalid-", ".gz");
        try {
            Files.write(invalid,new byte[]{31,-117,8,0});
            try {
                FeatureFacts.open(invalid);
                throw new AssertionError("unauthenticated feature facts accepted");
            } catch(IOException rejected) {
                if(!rejected.getMessage().contains("file SHA-256 mismatch")) throw rejected;
            }
        } finally { Files.deleteIfExists(invalid); }
        String a=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),c=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(a==null||a.isBlank()||s==null||s.isBlank()||c==null||c.isBlank()) {
            System.out.println("Placed features integration skipped: set CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, and CALCITE_TEST_CARVER_ASSETS");
            return;
        }
        var feature=Map.of("feature",Map.of("type","minecraft:simple_block","to_place",Map.of("type","minecraft:weighted",
                "entries",List.of(Map.of("weight",3L,"data",Map.of("id","minecraft:glass")),
                Map.of("weight",1L,"data",Map.of("id","minecraft:stone"))))),
                "placement",List.of(Map.of("type","minecraft:count","count",14L),Map.of("type","minecraft:in_square"),
                Map.of("type","minecraft:block_predicate_filter","predicate",Map.of("type","minecraft:matching_blocks","blocks","minecraft:air"))));
        var input=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_end"),
                "feature",feature,"ops",List.of(List.of("place",2L,-3L,32L,320L,-48L,"81251")));
        var result=PlacedFeatureOracle.run(input,List.of(),SurfaceAssets.open(Path.of(s)),CarverAssets.open(Path.of(c)),Path.of(a));
        if(!result.output().isEmpty()||result.blobs().size()!=1) throw new AssertionError("weighted feature did not produce the serialized region");
        var blob=result.blobs().getFirst();
        var hash=MessageDigest.getInstance("SHA-256");
        hash.update("{}".getBytes(StandardCharsets.US_ASCII));
        hash.update(ByteBuffer.allocate(Long.BYTES).putLong(blob.length).array());
        hash.update(blob);
        String observed=HexFormat.of().formatHex(hash.digest());
        if(!"25f1d8f147a05b98eb1952cea9ff070dc1c3003e7f1ef26c29068eb13c3e98e8".equals(observed))
            throw new AssertionError("weighted feature region digest: "+observed);
    }
}
