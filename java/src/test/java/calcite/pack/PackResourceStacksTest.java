package calcite.pack;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class PackResourceStacksTest {
    public static void main(String[] args) throws Exception {
        int rows = 0;
        try (var in = PackResourceStacksTest.class.getResourceAsStream("/calcite/pack/pack-stacks-native.tsv")) {
            if (in == null) throw new AssertionError("pack stack vectors missing");
            var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = lines.readLine()) != null;) {
                check(line.split("\t", -1));
                rows++;
            }
        }
        require("rows", 12, rows);
        var meta = PackMetadata.decode("file/p", """
                {"pack":{"description":"test","min_format":129,"max_format":129},
                 "overlays":{"entries":[{"min_format":128,"max_format":128,"directory":"old"},
                     {"min_format":129,"max_format":129,"directory":"first"},
                     {"min_format":129,"max_format":129,"directory":"missing"},
                     {"min_format":129,"max_format":129,"directory":"last"}]}}
                 """).metadata().orElseThrow();
        var indexed = PackResourceStacks.index(meta, List.of(entry("orchard:biome/plains.json=1")), Map.of(
                "first", List.of(entry("orchard:biome/plains.json=2")),
                "last", List.of(entry("orchard:biome/plains.json=3")),
                "old", List.of(entry("orchard:biome/old.json=4"))), List.of());
        require("metadata layer order", List.of(new PackResourceStacks.Resource<>(
                id("orchard:biome/plains.json"), 0, 3)), PackResourceStacks.list(List.of(indexed), "biome", ".json"));
    }

    private static void check(String[] fields) {
        if (fields.length != 6) throw new AssertionError(List.of(fields));
        String suffix = fields[2].equals("-") ? "" : fields[2];
        var packs = split(fields[3], ";").stream().map(PackResourceStacksTest::pack).toList();
        var stacks = PackResourceStacks.stacks(packs, fields[1], suffix).stream().map(s ->
                printId(s.id()) + "=" + String.join(",", s.resources().stream().map(PackResourceStacksTest::ref).toList()))
                .toList();
        var list = PackResourceStacks.list(packs, fields[1], suffix).stream().map(r -> printId(r.id()) + "=" + ref(r)).toList();
        require(fields[0] + " stacks", split(fields[4], ";"), stacks);
        require(fields[0] + " list", split(fields[5], ";"), list);
    }

    private static PackResourceStacks.Pack<Integer> pack(String text) {
        var p = text.split("@", -1);
        var layers = split(p[0], "\\|").stream()
                .map(s -> split(s, ",").stream().map(PackResourceStacksTest::entry).toList()).toList();
        var rules = split(p[1], ",").stream().map(rule -> {
            var r = rule.split("~", -1);
            return new PackResourceStacks.Block(pattern(r[0]), pattern(r[1]));
        }).toList();
        return PackResourceStacks.index(layers.isEmpty() ? List.of() : layers.getFirst(),
                layers.isEmpty() ? List.of() : layers.subList(1, layers.size()), rules);
    }

    private static Pattern pattern(String re) { return re.equals("-") ? null : Pattern.compile(re); }

    private static PackResourceStacks.Entry<Integer> entry(String text) {
        var e = text.split("=", 2);
        return new PackResourceStacks.Entry<>(id(e[0]), Integer.parseInt(e[1]));
    }

    private static List<String> split(String value, String delimiter) {
        return value.equals("-") ? List.of() : List.of(value.split(delimiter));
    }

    private static PackResourceStacks.Id id(String text) {
        var parts = text.split(":", 2);
        return new PackResourceStacks.Id(parts[0], parts[1]);
    }

    private static String ref(PackResourceStacks.Resource<Integer> r) { return r.pack() + ":" + r.reference(); }
    private static String printId(PackResourceStacks.Id id) { return id.namespace() + ":" + id.path(); }

    private static void require(String label, Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
