package calcite.oracle;

import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class TextLiteralOracleTest {
    public static void main(String[] args) throws Exception {
        exact("json", "{\"type\":\"text\",\"text\":\"typed\"}", "\"typed\"", "typed", "0800057479706564");
        exact("json", "{\"text\":\"a\",\"color\":\"red\",\"extra\":[\"b\",{\"text\":\"c\",\"color\":\"blue\"}]}",
                "{\"color\":\"red\",\"extra\":[\"b\",{\"color\":\"blue\",\"text\":\"c\"}],\"text\":\"a\"}", "abc",
                "0a080005636f6c6f72000372656409000565787472610a0000000208000000016200080005636f6c6f720004626c756508000474657874000163000800047465787400016100");
        exact("json", "{\"text\":\"é 中 😀 \\u0000 <b>&amp;\"}", "\"é 中 😀 \\u0000 <b>&amp;\"", "é 中 😀 \0 <b>&amp;",
                "080019c3a920e4b8ad20eda0bdedb88020c080203c623e26616d703b");
        exact("snbt", "{text:\"a\",italic:true,bold:0b}", "{\"bold\":false,\"italic\":true,\"text\":\"a\"}", "a",
                "0a08000474657874000161010004626f6c64000100066974616c69630100");
        var rejectedExtra = TextLiteralOracle.run(Map.of("json", "{\"text\":\"a\",\"extra\":[] }"), List.of());
        equal(Map.of("error", "List must have contents"), rejectedExtra.output());
        equal(0, rejectedExtra.blobs().size());
        for (var input : List.of(Map.of("json", "{\"translate\":\"key.jump\"}"),
                Map.of("json", "{\"text\":\"a\",\"hover_event\":{\"action\":\"show_text\",\"value\":\"tip\"}}"),
                Map.of("json", "[\"valid\",7]"), Map.of("json", "\"\\ud800\""),
                Map.of("json", "\"a\"", "snbt", "\"b\""), Map.of("snbt", "\"a\" \"b\""),
                Map.of("snbt", "{text:\"a\",extra:[{translate:\"x\"}]}"))) {
            try {
                TextLiteralOracle.run(Map.copyOf(input), List.of());
                throw new AssertionError("out-of-scope input was accepted: " + input);
            } catch (UnsupportedOperationException expected) { }
        }
        System.out.println("Literal text oracle: stable JSON, exact mixed-list and styled NBT, and scope checks");
    }

    private static void exact(String type, String input, String json, String plain, String bytes) throws Exception {
        var actual = TextLiteralOracle.run(Map.of(type, input), List.of());
        equal(Map.of("json", json, "plain", plain), actual.output());
        equal(1, actual.blobs().size());
        equal(bytes, HexFormat.of().formatHex(actual.blobs().getFirst()));
    }

    private static void equal(Object wanted, Object actual) {
        if (!wanted.equals(actual)) throw new AssertionError("expected " + wanted + ", got " + actual);
    }
}
