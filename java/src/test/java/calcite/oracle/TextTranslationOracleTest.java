package calcite.oracle;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class TextTranslationOracleTest {
    private static final Map<String, String> ENGLISH = Map.of("chat.type.text", "<%s> %s");

    public static void main(String[] args) throws Exception {
        verify(ENGLISH);
    }

    public static void verify(Map<String,String> english)throws Exception {
        // JSON, plain output and network NBT captured from the pinned original text probe.
        try (var resource = TextTranslationOracleTest.class.getResourceAsStream("/oracle/text-translations.json")) {
            var fixtures = (List<?>) Json.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
            check(fixtures.size() == 14, "native fixture count");
            for (Object fixture : fixtures) {
                var row = Json.object(fixture);
                var result = TextLiteralOracle.run(Json.object(row.get("input")), List.of(), english);
                check(result.output().equals(row.get("output")), row.get("case") + " JSON and plain text");
                check(result.blobs().size() == 1 && HexFormat.of().formatHex(result.blobs().getFirst()).equals(row.get("nbt")),
                        row.get("case") + " network NBT");
            }
        }

        var keybind = TextLiteralOracle.run(Map.of("json", "{\"keybind\":\"key.jump\"}"), List.of());
        check(keybind.output().get("plain").equals("key.jump"), "keybinds do not require the language asset");
        outside("{\"translate\":\"chat.type.text\",\"with\":[\"a\",\"b\"]}", null);
        var arguments=TextLiteralOracle.run(Map.of("json","{\"translate\":\"%s/%s/%s/%s\",\"with\":[true,1,false,0]}"),
                List.of(),english);
        check(arguments.output().get("plain").equals("true/1/false/0"),"boolean and numeric argument text stays distinct");
        check(arguments.output().get("json").equals("{\"translate\":\"%s/%s/%s/%s\",\"with\":[true,1,false,0]}"),
                "boolean and numeric JSON arguments stay distinct");
        outside("{\"translate\":\"%s\",\"with\":[{\"selector\":\"@s[limit=1]\"}]}", english);

        Object nested = "ab";
        for (int i = 0; i < 3; i++) nested = Map.of("translate", "%1$s".repeat(40), "with", List.of(nested));
        outside(Json.stringify(nested), english);

        System.out.println("Text translations: 14 pinned original JSON, plain text and network NBT rows");
    }

    private static void outside(String input, Map<String, String> language) throws Exception {
        try {
            TextLiteralOracle.run(Map.of("json", input), List.of(), language);
            throw new AssertionError("accepted unsupported text input");
        } catch (UnsupportedOperationException expected) { }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
