package calcite.registry;

import calcite.pack.PackMetadata;
import calcite.pack.PackOrder;
import calcite.pack.PackResourceStacks;
import calcite.pack.PackResourceStacks.Entry;
import calcite.pack.PackResourceStacks.Id;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class FluidTagProjectionTest {
    public static void main(String[] args) throws Exception {
        var packs = fixtures();
        int rows = 0;
        try (var in = FluidTagProjectionTest.class.getResourceAsStream("/calcite/registry/fluid-projection-native.tsv")) {
            if (in == null) throw new AssertionError("fluid projection vectors missing");
            var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = lines.readLine()) != null;) {
                var fields = line.split("\t", -1);
                var input = fields[0].equals("wire-collision-growth") ? List.of(collisionPack()) : packs;
                check(fields, input);
                rows++;
            }
        }
        require("rows", 7, rows);
    }

    private static List<FluidTagProjection.IndexedPack> fixtures() {
        var vanilla = pack("vanilla", PackOrder.Source.BUILT_IN, """
                {"pack":{"description":"vanilla","min_format":129,"max_format":129},"features":{"enabled":["vanilla"]}}
                """, List.of(tag("water", "water"), tag("lava", "lava"), tag("mix", "#water", "lava")), Map.of(), List.of());
        var boat = pack("file/boat", PackOrder.Source.WORLD, """
                {"pack":{"description":"boat","min_format":129,"max_format":129},
                 "features":{"enabled":["trade_rebalance"]},
                 "overlays":{"entries":[{"min_format":128,"max_format":128,"directory":"legacy"},
                    {"min_format":129,"max_format":129,"directory":"first"},
                    {"min_format":129,"max_format":129,"directory":"last"}]}}
                """, List.of(tag("water", "empty", "water")), Map.of(
                "legacy", List.of(tag("legacy", "empty")),
                "first", List.of(tag("water", true, "lava", "empty?")),
                "last", List.of(tag("water", true, "water", "lava"), tag("seas", "#water"))), List.of());
        var garden = pack("file/garden", PackOrder.Source.WORLD, """
                {"pack":{"description":"garden","min_format":129,"max_format":129}}
                """, List.of(tag("lava", "fixture:tea"), tag("mist", "#mix")), Map.of(),
                List.of(new PackResourceStacks.Block(Pattern.compile("^minecraft$"), Pattern.compile("^tags/fluid/mix[.]json$"))));
        var empty = pack("file/empty", PackOrder.Source.WORLD, """
                {"pack":{"description":"empty","min_format":129,"max_format":129}}
                """, List.of(), Map.of(), List.of());
        return List.of(boat, empty, garden, vanilla);
    }

    private static FluidTagProjection.IndexedPack collisionPack() {
        var terms = List.of("an", "c0");
        var base = new ArrayList<Entry<RegistryTags.Declaration>>();
        for (String namespace : terms) {
            for (String a : terms) {
                for (String b : terms) {
                    for (String c : terms) {
                        base.add(new Entry<>(new Id(namespace, "tags/fluid/garden/" + a + b + c + ".json"),
                                tag("unused", "water").reference()));
                    }
                }
            }
        }
        for (int i = 0; i < 72; i++) {
            base.add(new Entry<>(new Id("fixture", "tags/fluid/season/" + i + ".json"), tag("unused", "lava").reference()));
        }
        return pack("vanilla", PackOrder.Source.BUILT_IN, """
                {"pack":{"description":"vanilla","min_format":129,"max_format":129},"features":{"enabled":["vanilla"]}}
                """, base, Map.of(), List.of());
    }

    private static FluidTagProjection.IndexedPack pack(String id, PackOrder.Source source, String meta,
                                                       List<Entry<RegistryTags.Declaration>> base,
                                                       Map<String, List<Entry<RegistryTags.Declaration>>> overlays,
                                                       List<PackResourceStacks.Block> filter) {
        var decoded = PackMetadata.decode(id, meta);
        require(id, List.of(), decoded.logs());
        return new FluidTagProjection.IndexedPack(id, source, decoded.metadata().orElseThrow(), base, overlays, filter);
    }

    private static Entry<RegistryTags.Declaration> tag(String name, String... entries) {
        return tag(name, false, entries);
    }

    private static Entry<RegistryTags.Declaration> tag(String name, boolean replace, String... entries) {
        var refs = Stream.of(entries).map(value -> {
            boolean nested = value.startsWith("#");
            boolean required = !value.endsWith("?");
            return new RegistryTags.Entry(id(value.substring(nested ? 1 : 0, value.length() - (required ? 0 : 1))),
                    nested, required);
        }).toList();
        return new Entry<>(new Id("minecraft", "tags/fluid/" + name + ".json"), new RegistryTags.Declaration(refs, replace));
    }

    private static void check(String[] row, List<FluidTagProjection.IndexedPack> packs) throws Exception {
        if (row.length != 8) throw new AssertionError(List.of(row));
        var snapshot = FluidTagProjection.project(packs, options(row[0]));
        require(row[0] + " enabled", split(row[1], ","), snapshot.selection().enabled());
        require(row[0] + " disabled", split(row[2], ","), snapshot.selection().disabled());
        require(row[0] + " features", Integer.parseInt(row[3]), snapshot.selection().features());
        require(row[0] + " entries", split(row[4], ",").stream().map(FluidTagProjectionTest::id).toList(),
                FluidTagProjection.registryEntries());
        require(row[0] + " bindings", split(row[5], ";").stream().map(value -> {
            var parts = value.split("=", 2);
            return new RegistryTags.BoundTag(id(parts[0]), split(parts[1], ",").stream().map(Integer::valueOf).toList());
        }).toList(), snapshot.binding().tags());
        require(row[0] + " logs", split(row[6], "\\|"), Stream.concat(
                snapshot.selection().logs().stream().map(l -> l.level() + ": " + l.message()),
                snapshot.binding().errors().stream().map(error -> "ERROR: " + error)).toList());
        require(row[0] + " packet", row[7], HexFormat.of().formatHex(snapshot.packet()));
    }

    private static PackOrder.BootOptions options(String label) {
        var vanilla = List.of("vanilla");
        var disabled = List.of("file/empty", "file/garden");
        return switch (label) {
            case "wire-collision-growth" -> new PackOrder.BootOptions(vanilla, List.of(), 1, false, false);
            case "startup-overlays" -> new PackOrder.BootOptions(vanilla, disabled, 3, false, false);
            case "feature-disabled" -> new PackOrder.BootOptions(vanilla, disabled, 1, false, false);
            case "new-world-overlays" -> new PackOrder.BootOptions(vanilla, disabled, 1, true, false);
            case "safe-built-in" -> new PackOrder.BootOptions(List.of("file/boat", "file/garden"), List.of(), 3, false, true);
            case "filter-and-binding-errors" -> new PackOrder.BootOptions(vanilla, List.of("file/boat", "file/empty"), 1, false, false);
            case "empty-tag-packet" -> new PackOrder.BootOptions(List.of(), List.of("vanilla", "file/boat", "file/garden"), 1, false, false);
            default -> throw new AssertionError(label);
        };
    }

    private static Id id(String name) {
        int colon = name.indexOf(':');
        return new Id(colon < 0 ? "minecraft" : name.substring(0, colon), name.substring(colon + 1));
    }

    private static List<String> split(String value, String delimiter) {
        return value.equals("-") ? List.of() : List.of(value.split(delimiter));
    }

    private static void require(String label, Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
