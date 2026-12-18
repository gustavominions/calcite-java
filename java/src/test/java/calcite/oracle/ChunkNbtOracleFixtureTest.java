package calcite.oracle;

import calcite.world.ChunkNbtOracle;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class ChunkNbtOracleFixtureTest {
    private ChunkNbtOracleFixtureTest() {}

    public static void main(String[] args) throws Exception {
        check("chunk-nbt-corrected-26.4.1.json", 16, 0);
        check("chunk-nbt-modern-26.4.1.json", 9, 6);
        byte[] absent = ChunkNbtOracle.run(Map.of("snbt","{Status:full,sections:[{bad:1}]}","min_y",0L,"sections",1L));
        if (!Arrays.equals(absent, new byte[5])) throw new AssertionError("legacy property alone does not enter the parser");
        System.out.println("Chunk NBT: real corrected cases, distinct modern Calx/Vanilla snapshots and legacy absence");
    }

    private static void check(String fixtureName, int expectedCases, int expectedDivergence) throws Exception {
        int differences = 0;
        try (var resource = ChunkNbtOracleFixtureTest.class.getResourceAsStream(fixtureName)) {
            if (resource == null) throw new AssertionError("missing " + fixtureName);
            var data = Json.object(Json.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8)));
            if (!"2246d8100a78d9ab7784a3907e5d95fb0e051c80".equals(data.get("upstream_commit")))
                throw new AssertionError("fixture metadata not pinned");
            var cases = (List<?>) data.get("cases");
            if (cases.size() != expectedCases) throw new AssertionError("missing cases: " + fixtureName);
            for (Object row : cases) {
                var test = Json.object(row);
                byte[] actual = ChunkNbtOracle.run(Json.object(test.get("input")));
                var sha = MessageDigest.getInstance("SHA-256");
                sha.update(new byte[]{'{','}'});
                sha.update(ByteBuffer.allocate(8).putLong(actual.length).array());
                String hash = HexFormat.of().formatHex(sha.digest(actual));
                if (!hash.equals(test.get("native_sha256"))) throw new AssertionError(test.get("id") + " " + hash);
                if (!hash.equals(test.get("vanilla_sha256"))) differences++;
            }
        }
        if (differences != expectedDivergence)
            throw new AssertionError("incorrect dual-axis fixture classification: " + differences);
    }
}
