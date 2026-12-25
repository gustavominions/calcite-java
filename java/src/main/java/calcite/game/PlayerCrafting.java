package calcite.game;

import calcite.game.InventoryMenu.ActionOutcome;
import calcite.game.InventoryMenu.World;
import calcite.wire.PlayContainerPackets.Input;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Consumer;

/** Ordinary crafting on a positioned grid. Recipe order is the loaded recipe manager's order. */
public final class PlayerCrafting<S> {
    /** Slot zero is the result, followed by the grid and the ordinary inventory slots. */
    public record Layout(int width, int height, int inventoryStart, int slotCount) {
        public static final Layout PLAYER = new Layout(2, 2, 9, PlayerInventory.MENU_SLOTS);
        public static final Layout TABLE = new Layout(3, 3, 10, 46);
        public Layout {
            if (width < 1 || width > 3 || height < 1 || height > 3 || inventoryStart < 1 + width * height
                    || slotCount <= inventoryStart || slotCount > 64)
                throw new IllegalArgumentException("invalid crafting layout");
        }
        int cells() { return width * height; }
    }
    public record Ingredient<S>(Predicate<S> accepts) {
        public static <S> Ingredient<S> empty() { return new Ingredient<>(null); }
        public boolean matches(S stack) { return accepts == null ? stack == null : stack != null && accepts.test(stack); }
    }
    public record Recipe<S>(int width, int height, List<Ingredient<S>> ingredients, boolean shapeless, S result) {
        public Recipe {
            ingredients = List.copyOf(ingredients);
            Objects.requireNonNull(result);
            if (width < 1 || width > 3 || height < 1 || height > 3
                    || (shapeless ? ingredients.isEmpty() || ingredients.size() > 9 : ingredients.size() != width * height)
                    || ingredients.stream().allMatch(i -> i.accepts() == null))
                throw new IllegalArgumentException("invalid player crafting recipe");
            if (shapeless && ingredients.stream().anyMatch(i -> i.accepts() == null))
                throw new IllegalArgumentException("shapeless recipes cannot contain empty ingredients");
        }
    }
    public record Computed<S>(S result,String specialRecipe) {}

    /** Registry-owned stack operations and the crafting remainder of one consumed item. */
    public interface Stacks<S> {
        S remainder(S stack);
        boolean enabled(Recipe<S> recipe);
        /** Native setRecipeUsed checks book usability only after finding the recipe.
         * An unknown first match must not fall through to a different matching recipe. */
        default boolean usable(Recipe<S> recipe) { return true; }
        default boolean usable(Computed<S> recipe) { return true; }
        /** Optional recipes whose result is computed from the occupied grid cells. */
        default S special(List<S> grid, int width, int height) { return null; }
        /** A verified special may carry the resource key of the same matched result. */
        default Computed<S> computed(List<S> grid, int width, int height) {
            S result = special(grid,width,height);
            return result == null ? null : new Computed<>(result,null);
        }
        default Consumer<List<S>> specialReceipt(String recipe) { return null; }
        /** A special recipe may return its source item to the grid. */
        default S specialRemainder(S stack, List<S> grid) { return remainder(stack); }
        /** Resolve world-owned post-processing once a result has passed the take checks. */
        default S craftedResult(S result) { return result; }
        /** Optional owner receipt for a registered recipe, invoked only after a successful take. */
        default Consumer<List<S>> recipeReceipt(Recipe<S> recipe) { return null; }
    }
    private final World<S> world;
    private final Stacks<S> stacks;
    private final List<Recipe<S>> recipes;
    private final Layout layout;

    public PlayerCrafting(World<S> world, Stacks<S> stacks, List<Recipe<S>> recipes) {
        this(world, stacks, recipes, Layout.PLAYER);
    }
    public PlayerCrafting(World<S> world, Stacks<S> stacks, List<Recipe<S>> recipes, Layout layout) {
        this.world = Objects.requireNonNull(world);
        this.stacks = Objects.requireNonNull(stacks);
        this.recipes = List.copyOf(recipes);
        this.layout = Objects.requireNonNull(layout);
    }

    private record Match<S>(S result, boolean[] used, Recipe<S> ordinary, String specialRecipe) {
        boolean special() { return ordinary == null; }
    }

    private Match<S> match(List<S> slots) {
        boolean occupied = false;
        for (int i = 1; i <= layout.cells(); i++) if (slots.get(i) != null) { occupied = true; break; }
        if (!occupied) return null;
        for (var recipe : recipes) {
            if (!stacks.enabled(recipe) || (recipe.shapeless() ? recipe.ingredients().size() > layout.cells()
                    : recipe.width() > layout.width() || recipe.height() > layout.height())) continue;
            if (recipe.shapeless()) {
                boolean[] used = new boolean[layout.cells()];
                int present = 0;
                for (int n = 1; n <= layout.cells(); n++) if (slots.get(n) != null) present++;
                if (present == recipe.ingredients().size() && assign(recipe, slots, 0, used))
                    return stacks.usable(recipe)?new Match<>(recipe.result(), used, recipe, null):null;
            } else {
                for (int y = 0; y <= layout.height() - recipe.height(); y++) for (int x = 0; x <= layout.width() - recipe.width(); x++)
                    for (boolean mirror : new boolean[]{false, true}) {
                        boolean[] used = new boolean[layout.cells()];
                        boolean ok = true;
                        for (int gy = 0; gy < layout.height() && ok; gy++) for (int gx = 0; gx < layout.width(); gx++) {
                            int rx = gx - x, ry = gy - y, slot = gy * layout.width() + gx;
                            Ingredient<S> ingredient = rx >= 0 && rx < recipe.width() && ry >= 0 && ry < recipe.height()
                                    ? recipe.ingredients().get(ry * recipe.width() + (mirror ? recipe.width() - 1 - rx : rx))
                                    : Ingredient.empty();
                            if (!ingredient.matches(slots.get(slot + 1))) { ok = false; break; }
                            used[slot] = ingredient.accepts() != null;
                        }
                        if (ok) return stacks.usable(recipe)?new Match<>(recipe.result(), used, recipe, null):null;
                    }
            }
        }
        var grid = new ArrayList<S>(layout.cells());
        boolean[] used = new boolean[layout.cells()];
        for (int i = 0; i < layout.cells(); i++) {
            S stack = slots.get(i + 1);
            grid.add(stack);
            used[i] = stack != null;
        }
        var found = stacks.computed(Collections.unmodifiableList(grid), layout.width(), layout.height());
        return found == null || !stacks.usable(found) ? null : new Match<>(found.result(), used, null, found.specialRecipe());
    }
    private boolean assign(Recipe<S> recipe, List<S> slots, int index, boolean[] used) {
        if (index == recipe.ingredients().size()) return true;
        var ingredient = recipe.ingredients().get(index);
        for (int i = 0; i < layout.cells(); i++) {
            if (used[i] || !ingredient.matches(slots.get(i + 1))) continue;
            used[i] = true;
            if (assign(recipe, slots, index + 1, used)) return true;
            used[i] = false;
        }
        return false;
    }
    private List<S> snapshot() {
        var slots = new ArrayList<S>(layout.slotCount());
        for (int i = 0; i < layout.slotCount(); i++) slots.add(world.slot(i));
        return slots;
    }
    /** Recompute the result after any grid edit and before broadcasting menu contents. */
    public void refresh() { refresh(false); }
    // Native InventoryMenu.slotsChanged replaces the result even when its visible
    // stack compares equal. In particular, an ephemeral result pick must not survive.
    void refreshCommandResult() { refresh(true); }
    private void refresh(boolean replace) {
        var found = match(snapshot());
        S result = found == null ? null : found.result();
        if (replace || !world.sameStack(world.slot(0), result)) {
            world.setSlot(0, result);
            world.changed(0);
        }
    }
    private S size(S stack, int count) { return count <= 0 ? null : world.withCount(stack, count); }
    private int count(S stack) { return stack == null ? 0 : world.count(stack); }

    static boolean resultHotkey(int button) { return button >= 0 && button < PlayerInventory.HOTBAR_SLOTS; }

    /**
     * Take a complete result and consume one item per matched cell. Quick move and ctrl+q
     * repeat for the same item. Each iteration plans the mutation before changing live slots.
     */
    public ActionOutcome take(Input input, int button) {
        int hotbar = -1, throwAmount = 0;
        boolean throwing = input == Input.THROW;
        if (throwing) {
            if ((button!=0&&button!=1)||!stockLayout()) return ActionOutcome.UNSUPPORTED;
            if (world.carried() != null) return ActionOutcome.DONE;
        } else if (input == Input.SWAP) {
            if (!resultHotkey(button)) return ActionOutcome.UNSUPPORTED;
            if (!stockLayout()) return ActionOutcome.UNSUPPORTED;
            hotbar = stockMenuSlot(button);
            if (!world.ordinarySwapSlot(hotbar)) return ActionOutcome.UNSUPPORTED;
        } else if ((input != Input.PICKUP && input != Input.QUICK_MOVE) || (button != 0 && button != 1)) {
            return ActionOutcome.UNSUPPORTED;
        }
        int iterations = throwing ? 99 : 64;
        for (int iteration = 0; iteration < iterations; iteration++) {
            var next = snapshot();
            var match = match(next);
            if (match == null || !world.mayPickup(0)) break;
            boolean table = layout.equals(Layout.TABLE);
            S offhand = table ? world.craftingTableOffhand() : null;
            if (table) next.add(offhand);
            S result = match.result(), cursor = world.carried();
            var overflow = new ArrayList<S>();
            int counted = count(result);
            // ResultContainer takes the whole result; removeCount sees the requested half.
            if (input == Input.PICKUP && button == 1 && cursor == null)
                counted = counted / 2 + counted % 2;
            if (throwing) {
                if (!world.sameStack(next.get(0), result) || !world.fitsItemEntity(result)) break;
                // result slot gives its whole stack but counts no more than the original request.
                if (iteration == 0) throwAmount = button == 0 ? 1 : counted;
                counted = Math.min(throwAmount, counted);
            } else if (hotbar >= 0) {
                // A result cannot swap out a resident hotbar stack or be taken before it is shown.
                if (next.get(hotbar) != null || !world.sameStack(next.get(0), result)
                        || !world.mayPlace(hotbar, result)
                        || count(result) > Math.min(world.itemMaximum(result), world.slotMaximum(hotbar, result))) break;
                next.set(hotbar, result);
            } else if (input == Input.PICKUP) {
                if (cursor != null && !world.sameComponents(cursor, result)) break;
                if ((long)count(cursor) + count(result) > world.itemMaximum(result)) break;
                cursor = size(result, count(cursor) + count(result));
            } else {
                int left = insert(next, result, true);
                if (left == count(result)) break;
                if (left > 0) overflow.add(size(result, left));
            }
            var receipt = match.special()
                    ? match.specialRecipe() == null ? null : stacks.specialReceipt(match.specialRecipe())
                    : stacks.recipeReceipt(match.ordinary());
            List<S> usedGrid = receipt == null ? List.of()
                    : Collections.unmodifiableList(new ArrayList<>(next.subList(1, 1 + layout.cells())));
            List<S> grid = match.special() ? new ArrayList<>(next.subList(1, 1 + layout.cells())) : List.of();
            for (int i = 0; i < layout.cells(); i++) if (match.used()[i]) {
                int n = i + 1;
                S before = next.get(n), remainder = match.special() ? stacks.specialRemainder(before, grid) : stacks.remainder(before);
                next.set(n, size(before, count(before) - 1));
                if (remainder != null) {
                    S left = next.get(n);
                    if (left == null && world.mayPlace(n, remainder)) next.set(n, remainder);
                    else if (left != null && world.sameComponents(left, remainder)
                            && count(left) + count(remainder) <= Math.min(world.itemMaximum(left), world.slotMaximum(n, left)))
                        next.set(n, size(left, count(left) + count(remainder)));
                    else {
                        int remaining = match.special() || !stockLayout()
                                ? insert(next, remainder, false) : insertRemainder(next, remainder, table);
                        if (remaining > 0) overflow.add(size(remainder, remaining));
                    }
                }
            }
            S processed = stacks.craftedResult(result);
            if (processed != result) {
                for (int n = 1; n < next.size(); n++) {
                    S value = next.get(n);
                    if (value != null && world.sameComponents(value, result)) next.set(n, size(processed, count(value)));
                }
                if (cursor != null && world.sameComponents(cursor, result)) cursor = size(processed, count(cursor));
                for (int n = 0; n < overflow.size(); n++) {
                    S value = overflow.get(n);
                    if (world.sameComponents(value, result)) overflow.set(n, size(processed, count(value)));
                }
                result = processed;
            }
            if (throwing && !overflow.isEmpty()) overflow.add(result);
            if (!overflow.isEmpty()) {
                if (!world.commitCraftingOverflow(overflow)) break;
            } else if (throwing && !world.commitCraftingThrow(result)) break;
            for (int n = 1; n < layout.slotCount(); n++) {
                if (!world.sameStack(world.slot(n), next.get(n))) {
                    world.setSlot(n, next.get(n));
                    world.changed(n);
                }
            }
            if (table && !world.sameStack(offhand, next.get(layout.slotCount())))
                world.setCraftingTableOffhand(next.get(layout.slotCount()));
            if (!world.sameStack(world.carried(), cursor)) world.setCarried(cursor);
            world.crafted(result,counted);
            if (receipt != null) receipt.accept(usedGrid);
            refresh();
            if (throwing) world.craftingThrown(result);
            if (input != Input.QUICK_MOVE && !(throwing && button == 1)) break;
            // repeat only for the same item, even if the patch changes.
            S preview = world.slot(0);
            if (preview == null || !world.sameItem(preview, result)) break;
        }
        return ActionOutcome.DONE;
    }
    private boolean stockLayout() { return layout.equals(Layout.PLAYER) || layout.equals(Layout.TABLE); }

    private int stockMenuSlot(int physical) {
        if (physical < PlayerInventory.HOTBAR_SLOTS)
            return layout.inventoryStart() + PlayerInventory.SLOTS - PlayerInventory.HOTBAR_SLOTS + physical;
        return layout.inventoryStart() + physical - PlayerInventory.HOTBAR_SLOTS;
    }

    // Inventory.add for plain crafting remainders that could not stay in the grid.
    private int insertRemainder(List<S> next, S stack, boolean table) {
        int pending = count(stack);
        int selected = world.craftingSelectedHotbar();
        if (resultHotkey(selected))
            pending = mergeRemainder(next, stockMenuSlot(selected), stack, pending);
        int offhand = table ? layout.slotCount() : PlayerInventory.MENU_SLOTS - 1;
        pending = mergeRemainder(next, offhand, stack, pending);
        for (int i = 0; i < PlayerInventory.SLOTS && pending > 0; i++)
            pending = mergeRemainder(next, stockMenuSlot(i), stack, pending);
        for (int i = 0; i < PlayerInventory.SLOTS && pending > 0; i++) {
            int slot = stockMenuSlot(i);
            if (next.get(slot) != null || !world.mayPlace(slot, stack)) continue;
            int moved = Math.min(pending, Math.min(world.itemMaximum(stack), world.slotMaximum(slot, stack)));
            if (moved > 0) {
                next.set(slot, size(stack, moved));
                pending -= moved;
            }
        }
        return pending;
    }

    private int mergeRemainder(List<S> next, int slot, S incoming, int pending) {
        if (pending == 0) return 0;
        S current = next.get(slot);
        if (current == null || !world.sameComponents(current, incoming) || !world.quickMoveStackable(current))
            return pending;
        int moved = Math.min(pending, world.itemMaximum(current) - count(current));
        if (moved <= 0) return pending;
        next.set(slot, size(current, count(current) + moved));
        return pending - moved;
    }

    /** Insert into ordinary inventory, returning the number that did not fit. */
    private int insert(List<S> slots, S stack, boolean reverse) {
        var planned = slots;
        int left = count(stack);
        int end = layout.equals(Layout.PLAYER) ? layout.slotCount() - 1 : layout.slotCount();
        for (int pass = 0; pass < 2; pass++) for (int i = 0; i < end - layout.inventoryStart() && left > 0; i++) {
            int n = reverse ? end - 1 - i : layout.inventoryStart() + i;
            S current = planned.get(n);
            if (pass == 0 && (current == null || !world.sameComponents(current, stack))) continue;
            if (pass == 1 && current != null) continue;
            if (!world.mayPlace(n, stack)) continue;
            int room = Math.min(world.itemMaximum(stack), world.slotMaximum(n, stack)) - count(current);
            int moved = Math.min(left, Math.max(0, room));
            if (moved > 0) {
                planned.set(n, size(current == null ? stack : current, count(current) + moved));
                left -= moved;
            }
        }
        return left;
    }
}
