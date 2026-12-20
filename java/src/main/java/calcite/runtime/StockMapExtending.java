package calcite.runtime;

import calcite.game.PlayerCrafting.Ingredient;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemTransient.MapStep;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.IntFunction;

/** The map-extending recipe. The owner supplies the saved map scales for its world. */
public final class StockMapExtending {
    private StockMapExtending() {}

    /**
     * Match a full 3-by-3 grid and assemble the scale request. A missing scale means the
     * referenced map has no saved data. A null template keeps the source map's item type.
     */
    public static Stack make(List<Stack> grid, int width, int height, Ingredient<Stack> map,
            Ingredient<Stack> material, Stack template, IntFunction<Integer> scales) {
        Objects.requireNonNull(map);
        Objects.requireNonNull(material);
        Objects.requireNonNull(scales);
        if (width != 3 || height != 3 || grid.size() != 9) return null;
        for (int i = 0; i < 9; i++) {
            if (grid.get(i) == null || !((i == 4 ? map : material).matches(grid.get(i)))) return null;
        }
        Stack source = grid.get(4);
        Integer id = null;
        for (Change change : source.patch()) {
            if (change.component() == Component.MAP_ID && change.value() instanceof NumberValue value) {
                id = value.value();
            }
        }
        if (id == null) return null;
        Integer scale = scales.apply(id);
        if (scale == null || scale >= 4) return null;

        var changes = new LinkedHashMap<Component, Change>();
        for (Change change : source.patch()) changes.put(change.component(), change);
        if (template != null) {
            for (Change change : template.patch()) changes.put(change.component(), change);
        }
        changes.put(Component.MAP_POST_PROCESSING, new Change(Component.MAP_POST_PROCESSING, MapStep.SCALE));
        return new Stack(template == null ? source.item() : template.item(),
                template == null ? 1 : template.count(), List.copyOf(changes.values()));
    }
}
