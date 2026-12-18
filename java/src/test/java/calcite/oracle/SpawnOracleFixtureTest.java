package calcite.oracle;

import calcite.world.SpawnOracle;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

public final class SpawnOracleFixtureTest {
    private SpawnOracleFixtureTest() {}

    public static void main(String[] args) throws Exception {
        try (var f = SpawnOracleFixtureTest.class.getResourceAsStream("spawn-26.4.1.json")) {
            if (f == null) throw new AssertionError("spawn fixture missing");
            var fixture = Json.object(Json.parse(new String(f.readAllBytes(), StandardCharsets.UTF_8)));
            if (!"2246d8100a78d9ab7784a3907e5d95fb0e051c80".equals(fixture.get("upstream_commit"))) {
                throw new AssertionError("spawn fixture is not pinned");
            }
            for (Object item : (List<?>) fixture.get("cases")) {
                var c = Json.object(item);
                byte[] data = SpawnOracle.run(Json.object(c.get("input")));
                var digest = MessageDigest.getInstance("SHA-256");
                digest.update(new byte[]{'{', '}'});
                digest.update(ByteBuffer.allocate(8).putLong(data.length).array());
                String actual = HexFormat.of().formatHex(digest.digest(data));
                if (!actual.equals(c.get("sha256"))) throw new AssertionError(c.get("id") + " " + actual);
            }
        }
        System.out.println("Spawn search: three pinned flat, filled and wide-radius fixture hashes");
    }
}
