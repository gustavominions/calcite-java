package calcite.oracle;

import calcite.world.LevelsOracle;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

public final class LevelsOracleFixtureTest {
    private LevelsOracleFixtureTest() {}
    public static void main(String[] args) throws Exception {
        try (var f = LevelsOracleFixtureTest.class.getResourceAsStream("chunk-levels-26.4.1.json")) {
            if (f == null) throw new AssertionError("pinned chunk-level fixture missing");
            var fixture = Json.object(Json.parse(new String(f.readAllBytes(), StandardCharsets.UTF_8)));
            if (!"2246d8100a78d9ab7784a3907e5d95fb0e051c80".equals(fixture.get("upstream_commit"))) {
                throw new AssertionError("chunk-level fixture is not pinned");
            }
            for (Object record : (List<?>) fixture.get("cases")) {
                var c = Json.object(record);
                byte[] out = LevelsOracle.run(Json.object(c.get("input")));
                var digest = MessageDigest.getInstance("SHA-256");
                digest.update(new byte[]{'{', '}'});
                digest.update(ByteBuffer.allocate(8).putLong(out.length).array());
                var sha = HexFormat.of().formatHex(digest.digest(out));
                if (!sha.equals(c.get("sha256"))) throw new AssertionError(c.get("id") + " differs: " + sha);
            }
        }
        System.out.println("Chunk level graph: four published loading, stale-level, clamp and boundary fixture hashes");
    }
}
