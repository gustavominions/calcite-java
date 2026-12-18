package calcite.pack;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

public final class PackMetadataTest {
    private static final HexFormat HEX = HexFormat.of();

    public static void main(String[] args) throws Exception {
        int rows = 0;
        try (var in = PackMetadataTest.class.getResourceAsStream("/calcite/pack/pack-metadata-native.tsv")) {
            if (in == null) throw new AssertionError("pack metadata vectors missing");
            var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            var failures = new ArrayList<String>();
            for (String line; (line = lines.readLine()) != null;) {
                try { check(line.split("\t", -1)); }
                catch (AssertionError error) { failures.add(error.getMessage()); }
                rows++;
            }
            if (!failures.isEmpty()) throw new AssertionError(String.join("\n", failures));
        }
        if (rows != 40) throw new AssertionError("expected 40 native metadata rows, got " + rows);
        outside("""
                {"pack":{"description":{"keybind":"key.jump"},"min_format":129,"max_format":129}}
                """);
        outside("""
                {"pack":{"description":{"text":"label","shadow_color":1234},"min_format":129,"max_format":129}}
                """);
    }

    private static void check(String[] row) {
        if (row.length != 7) throw new AssertionError(List.of(row));
        var got = PackMetadata.decode("file/p", row[1].equals("-") ? null : unhex(row[1]));
        var actual = got.metadata().map(meta -> List.of(meta.compatibility().name(), String.valueOf(meta.features()),
                String.join(",", meta.overlays()), meta.descriptionJson())).orElseGet(() -> List.of("-", "-", "-", "-"));
        var expected = row[2].equals("-") ? List.of("-", "-", "-", "-")
                : List.of(row[2], row[3], unhex(row[4]), unhex(row[5]));
        require(row[0], expected, actual);

        String log = String.join("\u001f", got.logs().stream().map(l -> l.level() + ": " + l.message()).toList());
        require(row[0] + " diagnostic", unhex(row[6]), log);
    }

    private static void outside(String json) {
        try { PackMetadata.decode("file/p", json); }
        catch (UnsupportedOperationException expected) { return; }
        throw new AssertionError("unsupported description was accepted");
    }

    private static String unhex(String text) {
        return text.equals("-") ? "" : new String(HEX.parseHex(text), StandardCharsets.UTF_8);
    }

    private static void require(String label, Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
