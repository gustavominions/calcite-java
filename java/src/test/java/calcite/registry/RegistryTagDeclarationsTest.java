package calcite.registry;

import calcite.pack.PackResourceStacks;
import calcite.pack.PackResourceStacks.Entry;
import calcite.pack.PackResourceStacks.Id;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;

public final class RegistryTagDeclarationsTest {
    public static void main(String[] args) throws Exception {
        int decodes = 0, stacks = 0;
        try (var in = RegistryTagDeclarationsTest.class.getResourceAsStream("/calcite/registry/registry-tag-declarations-native.tsv")) {
            if (in == null) throw new AssertionError("registry tag declaration vectors missing");
            var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = lines.readLine()) != null;) {
                var row = line.split("\t", -1);
                switch (row[0]) {
                    case "D" -> { decode(row); decodes++; }
                    case "S" -> { collect(row); stacks++; }
                    default -> throw new AssertionError(line);
                }
            }
        }
        require("vector count", List.of(32, 1), List.of(decodes, stacks));
    }

    private static void decode(String[] row) {
        if (row.length != 6) throw new AssertionError(List.of(row));
        var result = RegistryTagDeclarations.decode(HexFormat.of().parseHex(row[2]));
        require(row[1] + " state", row[3], result.state().name());
        if (row[3].equals("DECODED")) {
            var declaration = result.declaration().orElseThrow();
            require(row[1] + " replace", Boolean.parseBoolean(row[4]), declaration.replace());
            var entries = declaration.entries().stream().map(e ->
                    (e.tag() ? "#" : "") + text(e.id()) + (e.required() ? "" : "?")).toList();
            require(row[1] + " entries", split(row[5], ","), entries);
        } else require(row[1] + " declaration", true, result.declaration().isEmpty());
    }

    private static void collect(String[] row) {
        if (row.length != 4) throw new AssertionError(List.of(row));
        var base = PackResourceStacks.index(List.of(
                resource("forest", "{\"values\":[\"oak\"]}"),
                resource("wrong-shape", "{\"values\":true}"),
                resource("no-tag", "{\"values\":"),
                resource("keep", "{\"values\":[\"oak\"]}"),
                resource("untouched", "{\"values\":[\"birch\"]}")), List.of(), List.of());
        var upper = PackResourceStacks.index(List.of(
                resource("forest", """
                        {"replace":true,"values":["birch",{"id":"spruce","required":false}]}
                        """),
                resource("keep", "{\"values\":[],\"replace\":\"yes\"}"),
                resource("untouched", "{\"values\":[\"birch\",]}")), List.of(), List.of());
        var resources = PackResourceStacks.stacks(List.of(base, upper), "tags/block", ".json");
        var collected = RegistryTagDeclarations.collect("tags/block", resources, List.of("base", "upper")::get);
        require("tag file errors", split(row[3], "\\|"), collected.errors());
        var result = collected.tags().bind(List.of(new Id("minecraft", "oak"), new Id("minecraft", "birch")), false);
        require("binding errors", List.of(), result.errors());
        require("tag bindings", split(row[2], ";"), result.tags().stream().map(tag ->
                text(tag.name()) + "=" + (tag.values().isEmpty() ? "-" :
                        String.join(",", tag.values().stream().map(String::valueOf).toList()))).toList());
    }

    private static Entry<byte[]> resource(String name, String text) {
        return new Entry<>(new Id("minecraft", "tags/block/" + name + ".json"), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String text(Id id) { return id.namespace() + ":" + id.path(); }
    private static List<String> split(String value, String separator) {
        return value.equals("-") ? List.of() : List.of(value.split(separator));
    }
    private static void require(String label, Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
