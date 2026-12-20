package calcite.runtime;

import calcite.game.PlayerCrafting.Ingredient;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Focused checks for TransmuteResult's source and template component merge. */
public final class StockTransmuteRecipeTest {
    public static void main(String[] args) {
        int stone = StockItemData.id("minecraft:stone"), dirt = StockItemData.id("minecraft:dirt");
        var input = new Ingredient<Stack>(s -> s.item() == stone);
        var material = new Ingredient<Stack>(s -> s.item() == dirt);
        var source = new Stack(stone, 1, List.of(new Change(Component.REPAIR_COST, new NumberValue(3))));
        var grid = Arrays.asList(source, new Stack(dirt, 1, List.of()), null, null);
        var noChange = new StockCraftingRecipes.Transmute(input, material, null, 1, 1, 1, false, List.of());
        if (noChange.make(grid) != null) throw new AssertionError("unchanged input must not match");
        var changed = new StockCraftingRecipes.Transmute(input, material, null, 1, 1, 1, false,
                List.of(new Change(Component.REPAIR_COST, new NumberValue(7))));
        Stack result = changed.make(grid);
        if (result == null || result.item() != stone || !Objects.equals(
                ScalarItemStacks.builtin().effective(result, Component.REPAIR_COST), new NumberValue(7)))
            throw new AssertionError("template must override source components");
        var copied = new StockCraftingRecipes.Transmute(input, material, dirt, 1, 1, 1, true, List.of());
        result = copied.make(grid);
        if (result == null || result.item() != dirt || result.count() != 2 || !Objects.equals(
                ScalarItemStacks.builtin().effective(result, Component.REPAIR_COST), new NumberValue(3)))
            throw new AssertionError("source components and material count must be retained");
    }
}
