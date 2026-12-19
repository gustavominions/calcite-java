package calcite.oracle;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class TextContextContentsOracleTest {
    public static void main(String[] args) throws Exception {
        try (var resource = TextContextContentsOracleTest.class.getResourceAsStream("/oracle/text-context-contents.json")) {
            var fixtures = (List<?>) Json.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
            check(fixtures.size() == 11, "fixture count");
            for (var fixture : fixtures) {
                var row = Json.object(fixture);
                var result = TextLiteralOracle.run(Json.object(row.get("input")), List.of(), Map.of());
                check(result.output().equals(row.get("output")), row.get("case") + " stable JSON and plain text");
                check(result.blobs().size() == 1 && HexFormat.of().formatHex(result.blobs().getFirst()).equals(row.get("nbt")),
                        row.get("case") + " network NBT");
            }
        }
        outside("json", """
                {"score":{"name":"a"}}
                """);
        outside("json", """
                {"selector":"@e[limit=0]"}
                """);
        outside("json", """
                {"selector":"@s trailing"}
                """);
        outside("json", """
                {"nbt":"Name","storage":"example:x","interpret":true,"plain":true}
                """);
        outside("json", """
                {"nbt":"Name","source":"storage","block":"~ ~ ~"}
                """);
        outside("snbt", "{nbt:'Name', storage:'example:x', interpret:1b, plain:0.5d}");
        outside("snbt", "{nbt:'a b', entity:'@s'}");

        System.out.println("Context text oracle: 11 exact output rows and detached scope checks");
    }

    private static void outside(String key, String input) throws Exception {
        try {
            TextLiteralOracle.run(Map.of(key, input), List.of());
            throw new AssertionError("accepted unsupported text input: " + input);
        } catch (UnsupportedOperationException expected) { }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
