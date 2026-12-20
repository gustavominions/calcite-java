package calcite.runtime;

import calcite.game.PlayerCrafting.Ingredient;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.List;
import java.util.Objects;

public final class StockDyeRecipeTest {
    public static void main(String[] args) {
        int stone = StockItemData.id("minecraft:stone"), dirt = StockItemData.id("minecraft:dirt");
        int red = StockItemData.id("minecraft:red_dye");
        var target = new Stack(stone, 1, List.of(new Change(Component.REPAIR_COST, new NumberValue(3))));
        var template = new Stack(dirt, 1, List.of(new Change(Component.REPAIR_COST, new NumberValue(7))));
        var recipe = new StockCraftingRecipes.Dye(new Ingredient<>(s -> s.item() == stone),
                new Ingredient<>(s -> s.item() == red), template);
        Stack result = recipe.make(List.of(target, new Stack(red, 1, List.of())));
        if (result == null || result.item() != dirt || !Objects.equals(
                ScalarItemStacks.builtin().effective(result, Component.REPAIR_COST), new NumberValue(7))
                || ScalarItemStacks.builtin().effective(result, Component.DYED_COLOR) == null)
            throw new AssertionError("template components must override the target before dyeing");
    }
}
