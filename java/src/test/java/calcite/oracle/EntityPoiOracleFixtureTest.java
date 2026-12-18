package calcite.oracle;

import calcite.world.EntityPoiOracle;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

public final class EntityPoiOracleFixtureTest {
    private EntityPoiOracleFixtureTest() {}

    public static void main(String[] args) throws Exception {
        try (var resource = EntityPoiOracleFixtureTest.class.getResourceAsStream("entities-poi-26.4.1.json")) {
            if (resource == null) throw new AssertionError("entity/POI fixtures missing");
            var input = Json.object(Json.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8)));
            if (!"2246d8100a78d9ab7784a3907e5d95fb0e051c80".equals(input.get("upstream_commit")))
                throw new AssertionError("entity/POI fixture metadata not pinned");
            var cases = (List<?>) input.get("cases");
            if (cases.size() != 14) throw new AssertionError("missing entity/POI fixture rows");
            for (Object item : cases) {
                var test = Json.object(item);
                byte[] result = EntityPoiOracle.run(Json.object(test.get("input")));
                var hashed = MessageDigest.getInstance("SHA-256");
                hashed.update(new byte[]{'{','}'});
                hashed.update(ByteBuffer.allocate(8).putLong(result.length).array());
                String actual = HexFormat.of().formatHex(hashed.digest(result));
                if (!actual.equals(test.get("sha256"))) throw new AssertionError(test.get("id") + " " + actual);
            }
        }
        System.out.println("Entities and POI: 11 published hashes plus 3 independently executed pinned-native historical POI transforms");
    }
}
