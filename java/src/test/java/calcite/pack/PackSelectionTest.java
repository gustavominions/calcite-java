package calcite.pack;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class PackSelectionTest {
    public static void main(String[] args) throws Exception {
        int rows = 0;
        try (var in = PackSelectionTest.class.getResourceAsStream("/calcite/pack/pack-selection-native.tsv")) {
            if (in == null) throw new AssertionError("pack selection vectors missing");
            var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = lines.readLine()) != null;) {
                check(line.split("\t", -1));
                rows++;
            }
        }
        if (rows != 18) throw new AssertionError("expected 18 native pack selection rows, got " + rows);
    }

    private static void check(String[] fields) {
        if (fields.length != 13) throw new AssertionError(List.of(fields));
        var found = names(fields[2], ",").stream().map(s -> {
            var descriptor = s.split(":", 3);
            var source = PackOrder.Source.values()[Integer.parseInt(descriptor[0])];
            return new PackOrder.Found(descriptor[2], source, Integer.parseInt(descriptor[1]));
        }).toList();
        var enabled = names(fields[3], ",");
        var disabled = names(fields[4], ",");
        var got = switch (fields[1]) {
            case "select" -> PackOrder.select(found, new PackOrder.BootOptions(enabled, disabled,
                    Integer.parseInt(fields[5]), Boolean.parseBoolean(fields[6]), Boolean.parseBoolean(fields[7])));
            case "reload" -> PackOrder.reselect(found, enabled);
            default -> throw new AssertionError(fields[1]);
        };
        var logs = got.logs().stream().map(line -> line.level() + ": " + line.message()).toList();
        require(fields[0], "order", names(fields[8], ",").stream().map(Integer::parseInt).toList(), got.order());
        require(fields[0], "enabled", names(fields[9], ","), got.enabled());
        require(fields[0], "disabled", names(fields[10], ","), got.disabled());
        require(fields[0], "features", Integer.parseInt(fields[11]), got.features());
        require(fields[0], "logs", names(fields[12], "\\|"), logs);
    }

    private static List<String> names(String text, String delimiter) {
        return text.equals("-") ? List.of() : List.of(text.split(delimiter));
    }

    private static void require(String test, String what, Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError(test + " " + what + ": expected " + expected + ", got " + actual);
        }
    }
}
