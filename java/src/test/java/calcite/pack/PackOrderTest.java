package calcite.pack;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class PackOrderTest {
    public static void main(String[] args) throws Exception {
        int rows = 0;
        try (var in = PackOrderTest.class.getResourceAsStream("/calcite/pack/pack-order-native.tsv")) {
            if (in == null) throw new AssertionError("pack order vectors missing");
            var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = lines.readLine()) != null;) {
                var fields = line.split("\t", -1);
                if (fields.length != 5) throw new AssertionError(line);
                if (fields[0].equals("place")) {
                    int got = PackOrder.defaultPlace(source(fields[1]), Integer.parseInt(fields[2]));
                    if (got != Integer.parseInt(fields[4])) throw new AssertionError(line + " => " + got);
                } else {
                    var found = names(fields[1]).stream().map(s -> {
                        int colon = s.indexOf(':');
                        return new PackOrder.Found(s.substring(colon + 1), source(s.substring(0, colon)));
                    }).toList();
                    var on = names(fields[2]);
                    var got = switch (fields[0]) {
                        case "rebuild" -> PackOrder.rebuildSelected(on, found);
                        case "reload" -> PackOrder.newPacks(on, found, names(fields[3]));
                        default -> throw new AssertionError(line);
                    };
                    if (!got.equals(names(fields[4]))) throw new AssertionError(line + " => " + got);
                }
                rows++;
            }
        }
        if (rows != 30) throw new AssertionError("expected 30 native pack ordering rows, got " + rows);
    }

    private static List<String> names(String text) {
        return text.equals("-") ? List.of() : List.of(text.split(","));
    }

    private static PackOrder.Source source(String code) {
        return switch (code) {
            case "0" -> PackOrder.Source.BUILT_IN;
            case "1" -> PackOrder.Source.FEATURE;
            case "2" -> PackOrder.Source.WORLD;
            case "3" -> PackOrder.Source.PLUGIN;
            default -> throw new AssertionError(code);
        };
    }
}
