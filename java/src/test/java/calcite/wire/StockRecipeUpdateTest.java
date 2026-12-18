package calcite.wire;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static calcite.wire.PlayRecipeBookPackets.*;
import static calcite.wire.StockRecipeUpdate.*;
import static calcite.world.StockItemData.id;

public final class StockRecipeUpdateTest {
    private static final String MATERIALS = "minecraft:netherite_tool_materials";
    private static final Ingredient STONE = items("stone");

    public static void main(String[] args) throws IOException {
        List<Row> rows = List.of(
                new Stonecutting(STONE, stack("stone_slab", 2)),
                new Cooking(Heat.SMELTING, items("raw_iron")),
                new Cooking(Heat.SMELTING, items("copper_ore")),
                new Cooking(Heat.BLASTING, items("raw_iron")),
                new Cooking(Heat.SMOKING, items("cod")),
                new Cooking(Heat.CAMPFIRE, items("cod")),
                new Smithing(items("diamond_pickaxe"), Optional.of(items("netherite_upgrade_smithing_template")),
                        Optional.of(new NamedTag(MATERIALS))),
                new Brewing(items("lingering_potion"), items("blaze_powder")),
                new Stonecutting(STONE, stack("cobblestone_slab", 2)));
        var selected = project(rows, Map.of(MATERIALS, List.of(item("netherite_ingot"))));
        var missing = project(rows, Map.of());
        expectNative("selected-stock", selected);
        expectNative("missing-smithing-tag", missing);
        var sets = selected.itemSets();
        equal(List.of("smithing_base", "smithing_template", "smithing_addition", "furnace_input",
                "blast_furnace_input", "smoker_input", "campfire_input", "brewing_input", "brewing_reagent"),
                sets.stream().map(set -> set.key().substring(10)).toList());
        equal(List.of(item("copper_ore"), item("raw_iron")), sets.get(3).itemIds());
        equal(true, missing.itemSets().subList(0, 3).stream().allMatch(set -> set.itemIds().isEmpty()));
        equal(2, selected.stonecutter().count());
        var cuts = new PacketReader(selected.stonecutter().contents());
        checkCut(cuts, "stone_slab");
        checkCut(cuts, "cobblestone_slab");
        cuts.finish();

        // The recipe set deduplicates, while a direct stock stonecutter list keeps holder order.
        var dedup = project(List.of(new Cooking(Heat.SMELTING,
                new Items(List.of(item("raw_iron"), item("copper_ore"), item("raw_iron"))))), Map.of());
        equal(sets.get(3), dedup.itemSets().get(3));
        var directCut = new Stonecutting(new Items(List.of(item("stone"), item("granite"), item("stone"))),
                stack("stone_slab", 2));
        var direct = new PacketReader(project(List.of(directCut), Map.of()).stonecutter().contents());
        equal(4, direct.varInt());
        equal(List.of(item("stone"), item("granite"), item("stone")),
                List.of(direct.varInt(), direct.varInt(), direct.varInt()));
        var tagged = new Stonecutting(new NamedTag(MATERIALS), stack("stone_slab", 2));
        equal(0, project(List.of(tagged), Map.of()).stonecutter().count());
        var named = project(List.of(tagged), Map.of(MATERIALS, List.of(item("netherite_ingot"))));
        var holder = new PacketReader(named.stonecutter().contents());
        equal(0, holder.varInt());
        equal(MATERIALS, holder.string(32767));

        try {
            project(List.of(new Cooking(Heat.SMELTING, new Items(List.of(0)))), Map.of());
            throw new AssertionError("air accepted for a stock ingredient");
        } catch (ProtocolException expected) {
            equal("stock recipe ingredient must not be air", expected.getMessage());
        }
        try {
            PlayRecipePackets.readUpdate(PlayRecipePackets.writeUpdate(selected));
            throw new AssertionError("registry-neutral read decoded unsupported stonecutter data");
        } catch (ProtocolException expected) {
            equal("the stonecutter's recipes are read with the registries", expected.getMessage());
        }
    }

    private static int item(String key) { return id("minecraft:" + key); }
    private static Items items(String key) { return new Items(List.of(item(key))); }
    private static Stack stack(String key, int count) { return new Stack(item(key), count); }

    private static void checkCut(PacketReader reader, String result) throws ProtocolException {
        equal(2, reader.varInt()); // one direct holder
        equal(item("stone"), reader.varInt());
        equal(5, reader.varInt()); // item_stack slot display
        equal(item(result), reader.varInt());
        equal(2, reader.varInt());
        equal(0, reader.varInt());
        equal(0, reader.varInt());
    }

    private static void expectNative(String label, PlayRecipePackets.Update update) throws IOException {
        try (var in = Objects.requireNonNull(StockRecipeUpdateTest.class
                .getResourceAsStream("/calcite/wire/stock-recipe-update-779.tsv"))) {
            String prefix = label + "\t";
            var expected = new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines()
                    .filter(line -> line.startsWith(prefix)).map(line -> HexFormat.of().parseHex(line.substring(prefix.length())))
                    .findFirst().orElseThrow();
            var actual = PlayRecipePackets.writeUpdate(update);
            if (!Arrays.equals(expected, actual)) throw new AssertionError(label + ": " + HexFormat.of().formatHex(actual));
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
