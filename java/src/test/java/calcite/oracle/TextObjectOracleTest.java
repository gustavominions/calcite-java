package calcite.oracle;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class TextObjectOracleTest {
    public static void main(String[] args) throws Exception {
        // Captured through the pinned Calx text probe. Ten cases also have published Vanilla hashes.
        try (var resource = TextObjectOracleTest.class.getResourceAsStream("/oracle/text-objects.json")) {
            var fixtures = (List<?>) Json.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
            check(fixtures.size() == 11, "native fixture count");
            for (var fixture : fixtures) {
                var row = Json.object(fixture);
                var result = TextLiteralOracle.run(Json.object(row.get("input")), List.of());
                check(result.output().equals(row.get("output")), row.get("case") + " stable JSON and text");
                check(result.blobs().size() == 1 && HexFormat.of().formatHex(result.blobs().getFirst()).equals(row.get("nbt")),
                        row.get("case") + " native NBT");
            }
        }

        try {
            TextLiteralOracle.run(Map.of("json", "{\"player\":{\"name\":\"Steve\",\"properties\":[]}}"), List.of());
            throw new AssertionError("profile properties outside this slice");
        } catch (UnsupportedOperationException expected) { }

        System.out.println("Object text oracle: eleven exact native text, stable JSON, and NBT cases");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
