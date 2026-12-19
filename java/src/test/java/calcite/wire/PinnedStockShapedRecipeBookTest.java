package calcite.wire;

import calcite.test.StandaloneSkip;
import calcite.world.StockItemData;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import static calcite.wire.NbtCodec.*;
import static calcite.wire.PlayRecipeBookPackets.*;

public final class PinnedStockShapedRecipeBookTest {
    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            StandaloneSkip.missing("local shaped recipe catalog and native census exports");
            return;
        }
        if (args.length < 2 || args.length > 4)
            throw new IllegalArgumentException("need shaped export and native census; optionally registry and whole native packet");
        var registry = args.length >= 3 ? PinnedVanillaRegistrySnapshot.load(Path.of(args[2])) : null;
        var path = Path.of(args[0]);
        var shaped = PinnedStockShapedRecipeBook.load(path);
        var entries = shaped.recipes().iterator();
        int recipes = 0;
        int displays = 0;
        var projected = new ArrayList<Entry>();
        int selectors = 0;
        int transforms = 0;
        int trims = 0;
        int stews = 0;
        int withoutDisplay = 0;
        for (String line : Files.readAllLines(Path.of(args[1]))) {
            var fields = line.split("\t");
            byte[] nativeBody = HexFormat.of().parseHex(fields[2]);
            recipes++;
            var reader = new PacketReader(nativeBody);
            equal(0x4c, reader.varInt());
            int firstDisplay = displays;
            displays += reader.varInt();
            var add = readAdd(nativeBody);
            if (add.entries().isEmpty()) withoutDisplay++;
            projected.addAll(add.entries());
            bytes(nativeBody, PlayRecipeBookPackets.writeAdd(add));
            if (fields[1].equals("minecraft:crafting_dye") || fields[1].equals("minecraft:crafting_imbue")) {
                var expected = new Add(List.of(selectorDisplay(fields[0])), false);
                equal(expected, add);
                bytes(nativeBody, writeAdd(expected));
                selectors++;
            }
            if (fields[1].equals("minecraft:smithing_transform") || fields[1].equals("minecraft:smithing_trim")) {
                boolean trim = fields[1].equals("minecraft:smithing_trim");
                equal(1, add.entries().size());
                var original = add.entries().getFirst();
                int patternId = -1;
                if (trim) {
                    var suffix = "_armor_trim_smithing_template_smithing_trim";
                    var pattern = fields[0].substring(0, fields[0].length() - suffix.length());
                    patternId = registry == null ? ((SmithingTrim) ((SmithingDisplay) original.display()).result()).patternId()
                            : registry.networkId("minecraft:trim_pattern", pattern).orElseThrow();
                    trims++;
                } else {
                    transforms++;
                }
                var expected = new Add(List.of(smithingDisplay(fields[0], firstDisplay, patternId)), false);
                equal(expected, add);
                bytes(nativeBody, writeAdd(expected));
            }
            if (fields[0].startsWith("minecraft:suspicious_stew_from_")) {
                equal(1, add.entries().size());
                var expected = new Add(List.of(stewDisplay(fields[0], firstDisplay, add.entries().getFirst())), false);
                equal(expected, add);
                bytes(nativeBody, writeAdd(expected));
                stews++;
            }
            if (!fields[1].equals("minecraft:crafting_shaped")) continue;
            var recipe = entries.next();
            var entry = recipe.displays().getFirst().flags(recipe.notifyOnGrant(), false);
            equal(fields[0], recipe.key());
            bytes(nativeBody, PlayRecipeBookPackets.writeAdd(new PlayRecipeBookPackets.Add(List.of(entry), false)));
        }
        equal(false, entries.hasNext());
        equal(848, shaped.recipes().size());
        equal(2107, recipes);
        equal(1798, displays);
        equal(1798, projected.size());
        equal(316, withoutDisplay);
        equal(7, selectors);
        equal(12, transforms);
        equal(18, trims);
        equal(17, stews);
        var combined = new Add(projected,false);
        byte[] body = writeAdd(combined);
        equal(100395, body.length);
        equal("3a6bb4aa359845f8c53717cbd8e1c03fb4cb7d1a3f8d9fb2a9c9acf60952ab03",
                PinnedVanillaRegistrySnapshot.sha256(body));
        if (args.length == 4) bytes(Files.readAllBytes(Path.of(args[3])), body);
        equal(combined,readAdd(body));

        var book = PlayerRecipeBook.fromSaved(shaped.catalog(), player("minecraft:stick")).orElseThrow();
        var stick = book.snapshot().entries().getFirst();
        equal(1473, stick.displayId());
        equal(73, stick.group().orElseThrow());
        equal(false, PlayerRecipeBook.fromSaved(shaped.catalog(), player("minecraft:stone")).isPresent());

        byte[] tampered = Files.readAllBytes(path);
        tampered[0] ^= 1;
        try {
            PinnedStockShapedRecipeBook.load(new ByteArrayInputStream(tampered));
            throw new AssertionError("modified shaped catalog accepted");
        } catch (ProtocolException refused) {
            if (!refused.getMessage().contains("SHA-256")) throw refused;
        }
        System.out.println("Stock recipe-book: all 1,798 typed displays match, including 17 stock stew patches and the whole native body");
    }

    private static Entry selectorDisplay(String key) {
        var table = new Item(StockItemData.id("minecraft:crafting_table"));
        if (key.equals("minecraft:tipped_arrow")) {
            var arrow = new Items(List.of(StockItemData.id("minecraft:arrow")));
            var potion = new Items(List.of(StockItemData.id("minecraft:lingering_potion")));
            var slots = new ArrayList<Slot>(9);
            var placement = new ArrayList<Ingredient>(9);
            for (int i = 0; i < 9; i++) {
                if (i == 4) {
                    slots.add(new WithAnyPotion(new IngredientSlot(potion)));
                    placement.add(potion);
                } else {
                    slots.add(new IngredientSlot(arrow));
                    placement.add(arrow);
                }
            }
            var result = new WithAnyPotion(new Stack(StockItemData.id(key), 8));
            return new Entry(1560, new Shaped(3, 3, slots, result, table), OptionalInt.empty(), Category.CRAFTING_MISC,
                    Optional.of(placement), true, false);
        }
        int id = switch (key) {
            case "minecraft:leather_boots_dyed" -> 819;
            case "minecraft:leather_chestplate_dyed" -> 821;
            case "minecraft:leather_helmet_dyed" -> 823;
            case "minecraft:leather_horse_armor_dyed" -> 825;
            case "minecraft:leather_leggings_dyed" -> 827;
            case "minecraft:wolf_armor_dyed" -> 1766;
            default -> throw new AssertionError("unexpected stock dye recipe " + key);
        };
        String item = key.substring(0, key.length() - "_dyed".length());
        var equipment = new Items(List.of(StockItemData.id(item)));
        var dyes = new NamedTag("minecraft:dyes");
        var input = new IngredientSlot(equipment);
        var selector = new OnlyWithComponent(new IngredientSlot(dyes), 47); // minecraft:dye
        return new Entry(id, new Shapeless(List.of(input, selector), new Dyed(selector, input), table),
                OptionalInt.of(56), Category.CRAFTING_MISC, Optional.of(List.of(equipment, dyes)), true, false);
    }

    private static Entry smithingDisplay(String key, int id, int patternId) {
        Ingredient template;
        Ingredient base;
        Ingredient addition;
        Slot result;
        if (patternId >= 0) {
            String item = key.substring(0, key.length() - "_smithing_trim".length());
            template = new Items(List.of(StockItemData.id(item)));
            base = new NamedTag("minecraft:trimmable_armor");
            addition = new NamedTag("minecraft:trim_materials");
            result = new SmithingTrim(new IngredientSlot(base), new IngredientSlot(addition), patternId);
        } else {
            String item = key.substring(0, key.length() - "_smithing".length());
            String diamond = "minecraft:diamond_" + item.substring("minecraft:netherite_".length());
            template = new Items(List.of(StockItemData.id("minecraft:netherite_upgrade_smithing_template")));
            base = new Items(List.of(StockItemData.id(diamond)));
            addition = new NamedTag("minecraft:netherite_tool_materials");
            result = new Stack(StockItemData.id(item), 1);
        }
        var display = new SmithingDisplay(new IngredientSlot(template), new IngredientSlot(base), new IngredientSlot(addition),
                result, new Item(StockItemData.id("minecraft:smithing_table")));
        return new Entry(id, display, OptionalInt.empty(), Category.SMITHING,
                Optional.of(List.of(template, base, addition)), true, false);
    }

    private static Entry stewDisplay(String key, int id, Entry original) {
        var result = (StewStack) ((Shapeless) original.display()).result();
        equal(1, result.effects().size());
        equal(1518, StockItemData.id("minecraft:suspicious_stew"));
        if (key.equals("minecraft:suspicious_stew_from_allium"))
            equal(List.of(new StewEffect(11,60)),result.effects()); // fire resistance
        if (key.equals("minecraft:suspicious_stew_from_azure_bluet"))
            equal(List.of(new StewEffect(14,220)),result.effects()); // blindness
        String flower = "minecraft:" + key.substring("minecraft:suspicious_stew_from_".length());
        var bowl = new Items(List.of(StockItemData.id("minecraft:bowl")));
        var mushrooms = new NamedTag("minecraft:mushrooms");
        List<Ingredient> ingredients = List.of(bowl,mushrooms,mushrooms,new Items(List.of(StockItemData.id(flower))));
        var slots = ingredients.stream().<Slot>map(IngredientSlot::new).toList();
        var display = new Shapeless(slots,new StewStack(1,result.effects()),
                new Item(StockItemData.id("minecraft:crafting_table")));
        return new Entry(id,display,OptionalInt.of(75),Category.CRAFTING_MISC,Optional.of(ingredients),true,false);
    }

    private static CompoundTag player(String recipe) {
        return new CompoundTag(Map.of("recipeBook", new CompoundTag(Map.of(
                "recipes", new ListTag(8, List.of(new StringTag(recipe))),
                "toBeDisplayed", new ListTag(0, List.of())))));
    }

    private static void bytes(byte[] expected, byte[] observed) {
        if (!Arrays.equals(expected, observed)) throw new AssertionError("native catalog body differs");
    }

    private static void equal(Object expected, Object observed) {
        if (!Objects.equals(expected, observed)) throw new AssertionError("expected " + expected + ", got " + observed);
    }
}
