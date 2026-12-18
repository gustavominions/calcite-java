package calcite.config;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.Random;

public final class OrderedPropertiesTest {
    public static void main(String[] args) throws Exception {
        // Selected direct fixtures from upstream src/test/properties.calx.
        check("", List.of());
        check("\\\n", List.of(e("", "")));
        check("\\\n  ", List.of());
        check("\\\r\n", List.of());
        check("\\\n#c\n\\\n!d\nfoo\n", List.of(e("foo", "")));
        check("a=b\\\n\nc=d", List.of(e("a", "b"), e("c", "d")));
        check("a=b\\\n#c", List.of(e("a", "b#c")));
        check("# comment \\\nb=c", List.of(e("b", "c")));
        check("a=b\\\\\nc=d", List.of(e("a", "b\\"), e("c", "d")));
        check("a=b\\\\\\\n  c", List.of(e("a", "b\\c")));
        check("a=b\\\r  c\r", List.of(e("a", "bc")));
        check("key\\=x=1\nkey\\:y:2\nkey\\ z 3", List.of(e("key=x", "1"), e("key:y", "2"), e("key z", "3")));
        check("a=\\uD83D\\uDE00\na=\\uD83D\nz=\\uD83D\\u0061", List.of(e("a", "�"), e("z", "�a")));
        check("a=\\uD83D\\uDE00", List.of(e("a", "😀")));
        check("é=ü\na=1\nb=x\na=2", List.of(e("é", "ü"), e("a", "2"), e("b", "x")));
        for (String text : List.of("a=\\u12", "a=\\u12G4", "a=\\u１２３４", "a=\\uD83D\\u12G4")) {
            try { OrderedProperties.parse(text); throw new AssertionError("accepted " + text); }
            catch (IllegalArgumentException expected) {
                equal("Malformed \\uxxxx encoding.", expected.getMessage());
            }
        }
        equal(false, OrderedProperties.decode("a=é".getBytes(StandardCharsets.UTF_8)).latin1Fallback());
        var fallback = OrderedProperties.decode(new byte[]{'a', '=', (byte) 0xe9});
        equal(true, fallback.latin1Fallback());
        equal("é", fallback.properties().get("a"));

        var p = OrderedProperties.parse("🫠=astral\n�=bmp\n# comment\nb\\ key=\\ x # : !\n");
        equal("#line1\n#kept\n#\\u4E2D\\uD83D\\uDE00\n#\n#D\nb\\ key=\\ x \\# \\: \\!\n🫠=astral\n�=bmp\n",
                p.store("line1\r\n#kept\n中😀\n", "D"));
        equal(p.entries().stream().sorted(java.util.Comparator.comparing(OrderedProperties.Entry::key)).toList(),
                OrderedProperties.parse(p.store(null, "D")).entries());
        p.remove("🫠");
        p.set("🫠", "new");
        equal(3, p.size());
        equal(e("🫠", "new"), p.entries().getLast());

        // Standard Java load for seeded valid ASCII inputs, in addition to Calcite fixtures.
        var random = new Random(229911);
        var alphabet = "abcx #!:123=\t\n\r\f\\";
        for (int n = 0; n < 4000; n++) {
            var text = new StringBuilder();
            for (int i = 0, len = random.nextInt(60); i < len; i++)
                text.append(alphabet.charAt(random.nextInt(alphabet.length())));
            var jdk = new Properties();
            jdk.load(new StringReader(text.toString()));
            var port = OrderedProperties.parse(text.toString());
            equal(jdk.size(), port.size());
            for (String key : jdk.stringPropertyNames()) equal(jdk.getProperty(key), port.get(key));
        }
    }

    private static OrderedProperties.Entry e(String key, String value) { return new OrderedProperties.Entry(key, value); }
    private static void check(String text, List<OrderedProperties.Entry> expected) {
        equal(expected, OrderedProperties.parse(text).entries());
    }
    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
