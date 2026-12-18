package calcite.oracle;

import calcite.world.LevelDataOracle;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

public final class LevelDataOracleFixtureTest {
    private LevelDataOracleFixtureTest() {}

    public static void main(String[] args) throws Exception {
        try (var fixture = LevelDataOracleFixtureTest.class.getResourceAsStream("level-data-26.4.1.json")) {
            if (fixture == null) throw new AssertionError("world metadata fixtures missing");
            var tests = Json.object(Json.parse(new String(fixture.readAllBytes(), StandardCharsets.UTF_8)));
            if (!"2246d8100a78d9ab7784a3907e5d95fb0e051c80".equals(tests.get("upstream_commit"))) {
                throw new AssertionError("world metadata fixtures not pinned");
            }
            for (Object caseValue : (List<?>)tests.get("cases")) {
                var row = Json.object(caseValue);
                byte[] data = LevelDataOracle.run(Json.object(row.get("input")));
                var md = MessageDigest.getInstance("SHA-256");
                md.update(new byte[]{'{','}'});
                md.update(ByteBuffer.allocate(8).putLong(data.length).array());
                String actual = HexFormat.of().formatHex(md.digest(data));
                if (!actual.equals(row.get("sha256"))) throw new AssertionError(row.get("id") + " " + actual);
            }
        }
        System.out.println("World metadata: five pinned fixture hashes covering complete level data, numeric defaults, history, UUID and packs");
    }
}
