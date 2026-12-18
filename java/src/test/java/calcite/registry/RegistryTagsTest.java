package calcite.registry;

import calcite.pack.PackResourceStacks;
import calcite.pack.PackResourceStacks.Id;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class RegistryTagsTest {
    public static void main(String[] args) throws Exception {
        int rows = 0;
        try (var in = RegistryTagsTest.class.getResourceAsStream("/calcite/registry/registry-tags-native.tsv")) {
            if (in == null) throw new AssertionError("registry tag vectors missing");
            var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = lines.readLine()) != null;) {
                check(line.split("\t", -1));
                rows++;
            }
        }
        require("rows", 15, rows);

        String group = "tags/block";
        var resource = id("orchard:tags/block/trees/forest.json");
        var lower = PackResourceStacks.index(List.of(new PackResourceStacks.Entry<>(resource,
                declaration("oak", false))), List.of(), List.of());
        var higher = PackResourceStacks.index(List.of(new PackResourceStacks.Entry<>(resource,
                declaration("birch,spruce?", true))), List.of(), List.of());
        var fromStacks = RegistryTags.fromStacks(group, PackResourceStacks.stacks(List.of(lower, higher), group, ".json"));
        require("list to tag merge", Optional.of(List.of(id("birch"))),
                fromStacks.resolve(id("orchard:trees/forest"), Set.of(id("oak"), id("birch"))));
    }

    private static void check(String[] fields) {
        if (fields.length != 6) throw new AssertionError(List.of(fields));
        var id = id(fields[1]);
        var fragments = split(fields[2], ";").stream().map(RegistryTagsTest::fragment).toList();
        var present = Set.copyOf(split(fields[3], ",").stream().map(RegistryTagsTest::id).toList());
        var tags = RegistryTags.merge(fragments);
        require(fields[0] + " flattened", result(fields[4]), tags.entries(id));
        require(fields[0] + " resolved", result(fields[5]), tags.resolve(id, present));
    }

    private static RegistryTags.Fragment fragment(String text) {
        var f = text.split("~", -1);
        return new RegistryTags.Fragment(id(f[0]), declaration(f[2], Boolean.parseBoolean(f[1])));
    }

    private static RegistryTags.Declaration declaration(String refs, boolean replace) {
        return new RegistryTags.Declaration(split(refs, ",").stream().map(RegistryTagsTest::entry).toList(), replace);
    }

    private static RegistryTags.Entry entry(String text) {
        boolean tag = text.startsWith("#");
        boolean required = !text.endsWith("?");
        return new RegistryTags.Entry(id(text.substring(tag ? 1 : 0, text.length() - (required ? 0 : 1))), tag, required);
    }

    private static Optional<List<Id>> result(String text) {
        return text.equals("!") ? Optional.empty() : Optional.of(split(text, ",").stream().map(RegistryTagsTest::id).toList());
    }

    private static Id id(String text) {
        int colon = text.indexOf(':');
        String namespace = colon <= 0 ? "minecraft" : text.substring(0, colon);
        return new Id(namespace, text.substring(colon + 1));
    }

    private static List<String> split(String text, String delim) {
        return text.equals("-") ? List.of() : List.of(text.split(delim));
    }

    private static void require(String label, Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
