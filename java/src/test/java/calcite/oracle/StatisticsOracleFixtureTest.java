package calcite.oracle;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class StatisticsOracleFixtureTest {
    private StatisticsOracleFixtureTest() {}

    public static void main(String[] args) throws Exception {
        try (var fixture = StatisticsOracleFixtureTest.class.getResourceAsStream("stats-26.4.1.json")) {
            if (fixture == null) throw new AssertionError("statistics fixtures missing");
            var tests = Json.object(Json.parse(new String(fixture.readAllBytes(), StandardCharsets.UTF_8)));
            if (!"2246d8100a78d9ab7784a3907e5d95fb0e051c80".equals(tests.get("upstream_commit")))
                throw new AssertionError("statistics fixtures not pinned");
            var cases = (List<?>) tests.get("cases");
            if (cases.size() != 11) throw new AssertionError("statistics fixtures missing rows");
            for (Object raw : cases) {
                var test = Json.object(raw);
                var output = StatisticsOracle.run(Json.object(test.get("input")));
                byte[] canonical = Json.stringify(sorted(output)).getBytes(StandardCharsets.UTF_8);
                String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
                if (!hash.equals(test.get("sha256"))) throw new AssertionError(test.get("id") + " " + hash);
            }
        }
        try {
            Json.parse("{\"stats\":1,\"stats\":2}");
            throw new AssertionError("document profile must not loosen rig frames");
        } catch (IllegalArgumentException expected) {
            if (!expected.getMessage().contains("duplicate")) throw expected;
        }
        System.out.println("Player statistics: 11 published canonical hashes, preserving partial errors, send and save order");
    }

    private static Object sorted(Object node) {
        if (node instanceof Map<?, ?>) {
            var map = new TreeMap<String, Object>();
            Json.object(node).forEach((key, value) -> map.put(key, sorted(value)));
            return map;
        }
        if (node instanceof List<?> list) return list.stream().map(StatisticsOracleFixtureTest::sorted).toList();
        return node;
    }
}
