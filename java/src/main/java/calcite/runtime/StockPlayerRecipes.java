package calcite.runtime;

import calcite.game.PlayerCrafting;
import calcite.game.PlayerCrafting.Ingredient;
import calcite.game.PlayerCrafting.Recipe;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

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
        return new PlayerCrafting.Stacks<>() {
            @Override public Stack remainder(Stack stack) {
                return stack.item() == id("honey_bottle") ? stack("glass_bottle", 1) : null;
            }
            @Override public boolean enabled(Recipe<Stack> recipe) { return enabled.test(recipe); }
        };
    }
}
