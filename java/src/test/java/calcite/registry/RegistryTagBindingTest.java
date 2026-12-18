package calcite.registry;

import calcite.pack.PackResourceStacks;
import calcite.pack.PackResourceStacks.Id;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class RegistryTagBindingTest {
    public static void main(String[] args) throws Exception {
        int rows = 0;
        try (var in = RegistryTagBindingTest.class.getResourceAsStream("/calcite/registry/registry-tag-bindings-native.tsv")) {
            if (in == null) throw new AssertionError("registry tag binding vectors missing");
            var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = lines.readLine()) != null;) {
                check(line.split("\t", -1));
                rows++;
            }
        }
        require("rows", 18, rows);

        String group = "tags/item";
        var resource = id("fixture:tags/item/trees.json");
        var lower = PackResourceStacks.index(List.of(new PackResourceStacks.Entry<>(resource,
                declaration("oak", false))), List.of(), List.of());
        var higher = PackResourceStacks.index(List.of(new PackResourceStacks.Entry<>(resource,
                declaration("spruce", false))), List.of(), List.of());
        var builder = RegistryTags.fromStacks(group, PackResourceStacks.stacks(List.of(lower, higher), group, ".json"),
                List.of("vanilla", "orchard")::get);
        var binding = builder.bind(List.of(id("oak")), false);
        require("stack source error", List.of("Couldn't load tag fixture:trees as it is missing following references: "
                + "minecraft:spruce (from orchard)"), binding.errors());
    }

    private static void check(String[] fields) {
        if (fields.length != 7) throw new AssertionError(List.of(fields));
        var registry = split(fields[2], ",").stream().map(RegistryTagBindingTest::id).toList();
        var fragments = split(fields[3], ";").stream().map(RegistryTagBindingTest::fragment).toList();
        var result = RegistryTags.merge(fragments).bind(registry, Boolean.parseBoolean(fields[1]));
        var expected = split(fields[4], ";").stream().map(RegistryTagBindingTest::tag).toList();
        require(fields[0] + " tags", expected, result.tags());
        require(fields[0] + " unbound", split(fields[5], ",").stream().map(RegistryTagBindingTest::id).toList(), result.unbound());
        require(fields[0] + " errors", split(fields[6], "\\|"), result.errors());
    }

    private static RegistryTags.Fragment fragment(String text) {
        var f = text.split("~", -1);
        return new RegistryTags.Fragment(id(f[0]), declaration(f[3], Boolean.parseBoolean(f[2])), f[1]);
    }

    private static RegistryTags.Declaration declaration(String refs, boolean replace) {
        return new RegistryTags.Declaration(split(refs, ",").stream().map(RegistryTagBindingTest::entry).toList(), replace);
    }

    private static RegistryTags.Entry entry(String text) {
        boolean tag = text.startsWith("#");
        boolean required = !text.endsWith("?");
        return new RegistryTags.Entry(id(text.substring(tag ? 1 : 0, text.length() - (required ? 0 : 1))), tag, required);
    }

    private static RegistryTags.BoundTag tag(String text) {
        var t = text.split("=", 2);
        return new RegistryTags.BoundTag(id(t[0]), split(t[1], ",").stream().map(Integer::valueOf).toList());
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
