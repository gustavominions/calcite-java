package calcite.runtime;

import calcite.game.PlayerCrafting;
import calcite.game.PlayerCrafting.Computed;
import calcite.game.PlayerCrafting.Ingredient;
import calcite.game.PlayerCrafting.Recipe;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.EnchantmentValue;
import calcite.wire.ScalarItemStacks.WrittenBook;
import calcite.wire.StockItemEnchantments;
import calcite.wire.StockEnchantmentRegistry;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;

/** Built-in ordinary recipes that fit the player's two-by-two crafting grid. */
public final class StockPlayerRecipes {
    private StockPlayerRecipes() {}
    private static int id(String name) { return StockItemData.id("minecraft:" + name); }
    private static Stack stack(String name, int count) { return new Stack(id(name), count, List.of()); }
    private static Ingredient<Stack> ingredient(String... names) {
        Set<Integer> ids = new HashSet<>();
        for (String name : names) ids.add(id(name));
        Set<Integer> fixed = Set.copyOf(ids);
        return new Ingredient<>(s -> fixed.contains(s.item()));
    }
    private static Recipe<Stack> shape(int w, int h, Stack result, Ingredient<Stack>... cells) {
        return new Recipe<>(w, h, List.of(cells), false, result);
    }
    private static Recipe<Stack> loose(Stack result, Ingredient<Stack>... cells) {
        return new Recipe<>(Math.min(2, cells.length), (cells.length + 1) / 2, List.of(cells), true, result);
    }
    private static Recipe<Stack> square(String result, String input) {
        var i = ingredient(input);
        return shape(2, 2, stack(result, 1), i, i, i, i);
    }
    public static List<Recipe<Stack>> recipes() {
        var recipes = new ArrayList<Recipe<Stack>>();
        var planks = new ArrayList<String>();
        for (String wood : List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove",
                "cherry", "pale_oak", "crimson", "warped", "bamboo")) {
            String plank = wood + "_planks";
            planks.add(plank);
            if (wood.equals("bamboo")) {
                recipes.add(loose(stack(plank, 2), ingredient("bamboo_block", "stripped_bamboo_block")));
            } else if (wood.equals("crimson") || wood.equals("warped")) {
                recipes.add(loose(stack(plank, 4), ingredient(wood + "_stem", "stripped_" + wood + "_stem",
                        wood + "_hyphae", "stripped_" + wood + "_hyphae")));
            } else {
                recipes.add(loose(stack(plank, 4), ingredient(wood + "_log", "stripped_" + wood + "_log",
                        wood + "_wood", "stripped_" + wood + "_wood")));
            }
        }
        var wood = ingredient(planks.toArray(String[]::new));
        recipes.add(shape(2, 2, stack("crafting_table", 1), wood, wood, wood, wood));
        recipes.add(shape(1, 2, stack("stick", 4), wood, wood));
        var fuel = ingredient("coal", "charcoal");
        var stick = ingredient("stick");
        recipes.add(shape(1, 2, stack("torch", 4), fuel, stick));
        recipes.add(square("stone_bricks", "stone"));
        recipes.add(square("bricks", "brick"));
        recipes.add(square("nether_bricks", "nether_brick"));
        recipes.add(square("glowstone", "glowstone_dust"));
        recipes.add(square("snow_block", "snowball"));
        recipes.add(square("clay", "clay_ball"));
        recipes.add(square("quartz_block", "quartz"));
        recipes.add(square("white_wool", "string"));
        recipes.add(square("sandstone", "sand"));
        recipes.add(square("red_sandstone", "red_sand"));
        recipes.add(square("honey_block", "honey_bottle"));
        recipes.add(loose(stack("sugar", 1), ingredient("sugar_cane")));
        recipes.add(loose(stack("bone_meal", 3), ingredient("bone")));
        recipes.add(loose(stack("white_dye", 1), ingredient("bone_meal")));
        recipes.add(loose(stack("white_dye", 1), ingredient("lily_of_the_valley")));
        recipes.add(loose(stack("yellow_dye", 1), ingredient("dandelion")));
        recipes.add(loose(stack("red_dye", 1), ingredient("poppy", "red_tulip", "beetroot")));
        recipes.add(loose(stack("blue_dye", 1), ingredient("cornflower")));
        recipes.add(loose(stack("orange_dye", 2), ingredient("red_dye"), ingredient("yellow_dye")));
        recipes.add(loose(stack("purple_dye", 2), ingredient("red_dye"), ingredient("blue_dye")));
        recipes.add(loose(stack("lime_dye", 2), ingredient("green_dye"), ingredient("white_dye")));
        return List.copyOf(recipes);
    }
    public static PlayerCrafting.Stacks<Stack> stacks(Predicate<Recipe<Stack>> enabled) {
        return stacks(enabled, null);
    }
    public static PlayerCrafting.Stacks<Stack> stacks(Predicate<Recipe<Stack>> enabled, StockCraftingRecipes catalog) {
        return stacks(enabled,catalog,ignored->null,ignored->null);
    }
    /** Native stock crafting_remainder, also used by heat/brewing consumption. */
    static Stack ordinaryRemainder(Stack input){
        if(input==null)return null;
        return switch(StockItemData.name(input.item())){
            case "minecraft:water_bucket","minecraft:lava_bucket","minecraft:milk_bucket" -> stack("bucket",1);
            case "minecraft:honey_bottle","minecraft:dragon_breath" -> stack("glass_bottle",1);
            default -> null;
        };
    }
    static PlayerCrafting.Stacks<Stack> stacks(Predicate<Recipe<Stack>> enabled, StockCraftingRecipes catalog,
            Function<Recipe<Stack>,Consumer<List<Stack>>> receipts,
            Function<String,Consumer<List<Stack>>> specialReceipts) {
        return stacks(enabled, catalog, receipts, specialReceipts, ignored -> null);
    }
    static PlayerCrafting.Stacks<Stack> stacks(Predicate<Recipe<Stack>> enabled, StockCraftingRecipes catalog,
            Function<Recipe<Stack>,Consumer<List<Stack>>> receipts,
            Function<String,Consumer<List<Stack>>> specialReceipts, IntFunction<Integer> mapScales) {
        return stacks(enabled,catalog,receipts,specialReceipts,mapScales,ignored->true);
    }
    static PlayerCrafting.Stacks<Stack> stacks(Predicate<Recipe<Stack>> enabled, StockCraftingRecipes catalog,
            Function<Recipe<Stack>,Consumer<List<Stack>>> receipts,
            Function<String,Consumer<List<Stack>>> specialReceipts, IntFunction<Integer> mapScales,
            Predicate<String> usable) {
        return stacks(enabled,catalog,receipts,specialReceipts,mapScales,usable,
                result->mapScales instanceof StockMapScaling maps?maps.process(result):result);
    }
    static PlayerCrafting.Stacks<Stack> stacks(Predicate<Recipe<Stack>> enabled, StockCraftingRecipes catalog,
            Function<Recipe<Stack>,Consumer<List<Stack>>> receipts,
            Function<String,Consumer<List<Stack>>> specialReceipts, IntFunction<Integer> mapScales,
            Predicate<String> usable,java.util.function.UnaryOperator<Stack> postProcess) {
        return new PlayerCrafting.Stacks<>() {
            @Override public Stack craftedResult(Stack result) {
                return postProcess.apply(result);
            }
            @Override public Consumer<List<Stack>> recipeReceipt(Recipe<Stack> recipe) { return receipts.apply(recipe); }
            @Override public Consumer<List<Stack>> specialReceipt(String recipe) { return specialReceipts.apply(recipe); }
            @Override public Stack remainder(Stack stack) { return ordinaryRemainder(stack); }
            @Override public boolean enabled(Recipe<Stack> recipe) { return enabled.test(recipe); }
            @Override public boolean usable(Recipe<Stack> recipe) {
                return usable.test(catalog==null?null:catalog.recipeId(recipe));
            }
            @Override public boolean usable(Computed<Stack> recipe) {
                // The two legacy computed recipes (repair and book cloning) carry no
                // key, but both are special. Catalog-computed transmute/dye/imbue
                // carry keys and are not all special.
                return recipe.specialRecipe()==null||usable.test(recipe.specialRecipe());
            }
            @Override public Stack special(List<Stack> grid, int width, int height) {
                var match=computed(grid,width,height);
                return match==null?null:match.result();
            }
            @Override public Computed<Stack> computed(List<Stack> grid, int width, int height) {
                Stack repaired = repair(grid);
                if (repaired != null) return new Computed<>(repaired,null);
                Stack copied = cloneBook(grid);
                if (copied != null) return new Computed<>(copied,null);
                return catalog == null ? null : catalog.computed(grid, width, height, mapScales);
            }
            @Override public Stack specialRemainder(Stack stack, List<Stack> grid) {
                if (stack.item() == id("written_book") && cloneBook(grid) != null) return new Stack(stack.item(), 1, stack.patch());
                Stack banner=catalog==null?null:catalog.retainedBanner(stack,grid);
                return banner==null?remainder(stack):banner;
            }
        };
    }

    /** BookCloningRecipe copies one generation and leaves the original in the grid. */
    private static Stack cloneBook(List<Stack> grid) {
        Stack source = null;
        int copies = 0;
        for (Stack stack : grid) {
            if (stack == null) continue;
            if (stack.item() == id("written_book")) {
                if (source != null) return null;
                source = stack;
            } else if (stack.item() == id("writable_book")) copies++;
            else return null;
        }
        if (source == null || copies == 0 || !(ScalarItemStacks.builtin().effective(source, Component.WRITTEN_BOOK) instanceof WrittenBook book)
                || book.generation() < 0 || book.generation() > 1) return null;
        var changes = new LinkedHashMap<Component,Change>();
        for (Change change : source.patch()) changes.put(change.component(), change);
        changes.put(Component.WRITTEN_BOOK, new Change(Component.WRITTEN_BOOK,
                new WrittenBook(book.title(), book.author(), book.generation() + 1, book.pages(), book.resolved())));
        return new Stack(source.item(), copies, List.copyOf(changes.values()));
    }

    /** Two single damageable stacks of the same item, as in RepairItemRecipe. */
    private static Stack repair(List<Stack> grid) {
        Stack first = null, second = null;
        for (Stack stack : grid) {
            if (stack == null) continue;
            if (first == null) first = stack;
            else if (second == null) second = stack;
            else return null;
        }
        if (second == null || first.item() != second.item() || first.count() != 1 || second.count() != 1) return null;
        var items = ScalarItemStacks.builtin();
        if (!(items.effective(first, Component.MAX_DAMAGE) instanceof NumberValue a)
                || !(items.effective(second, Component.MAX_DAMAGE) instanceof NumberValue b)
                || !(items.effective(first, Component.DAMAGE) instanceof NumberValue da)
                || !(items.effective(second, Component.DAMAGE) instanceof NumberValue db)) return null;
        int maximum = Math.max(a.value(), b.value());
        if (maximum <= 0) return null;
        long remaining = (long)a.value() - Math.clamp(da.value(), 0, a.value())
                + b.value() - Math.clamp(db.value(), 0, b.value()) + (long)maximum * 5 / 100;
        int damage = (int)Math.clamp(maximum - remaining, 0L, (long)maximum);
        var patch = new ArrayList<Change>();
        patch.add(new Change(Component.MAX_DAMAGE, new NumberValue(maximum)));
        patch.add(new Change(Component.DAMAGE, new NumberValue(damage)));
        var enchantments = StockEnchantmentRegistry.builtin();
        Component kind = first.item() == id("enchanted_book") ? Component.STORED_ENCHANTMENTS : Component.ENCHANTMENTS;
        var curses = new LinkedHashMap<Integer,Integer>();
        for (Stack stack : List.of(first, second)) {
            var value = items.effective(stack, kind);
            if (value instanceof EnchantmentValue one && !one.empty()) {
                mergeCurse(curses, enchantments, one.index(), one.level());
            } else if (value instanceof StockItemEnchantments.Levels levels) {
                levels.entries().forEach((key, level) -> mergeCurse(curses, enchantments, key, level));
            }
        }
        if (!curses.isEmpty()) patch.add(new Change(kind, ScalarItemStacks.enchantments(new StockItemEnchantments.Levels(curses))));
        return new Stack(first.item(), 1, patch);
    }
    private static void mergeCurse(LinkedHashMap<Integer,Integer> out, StockEnchantmentRegistry registry, int id, int level) {
        String name = registry.name(id);
        if (name.equals("minecraft:binding_curse") || name.equals("minecraft:vanishing_curse")) out.merge(id, level, Math::max);
    }
}
