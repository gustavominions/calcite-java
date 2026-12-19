package calcite.runtime;

import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerItemUse;
import calcite.game.StockConsumables;
import calcite.game.PlayerInventory;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.Objects;
import java.util.function.IntSupplier;

/** Inventory-backed stock use. The level supplies effects, permissions, sounds and item listeners. */
public abstract class StockItemUseWorld implements PlayerItemUse.World<Stack> {
    private final PlayerInventory<Stack> inventory;
    private final IntSupplier selected;

    protected StockItemUseWorld(PlayerInventory<Stack> inventory, IntSupplier selected) {
        this.inventory = Objects.requireNonNull(inventory);
        this.selected = Objects.requireNonNull(selected);
    }

    private int slot(Hand hand) {
        if (hand == Hand.OFF) return 45;
        int slot = selected.getAsInt();
        if (slot < 0 || slot >= PlayerInventory.HOTBAR_SLOTS) throw new IllegalStateException("invalid selected slot");
        return 36 + slot;
    }
    public Stack held(Hand hand) { return inventory.menuSlot(slot(hand)); }
    public void setHeld(Hand hand, Stack stack) { inventory.setMenuSlot(slot(hand), stack); }
    public boolean sameItem(Stack a, Stack b) { return a != null && b != null && a.item() == b.item(); }
    public boolean sameStack(Stack a, Stack b) { return Objects.equals(a, b); }
    public int count(Stack stack) { return stack.count(); }
    public Stack withCount(Stack stack, int count) { return new Stack(stack.item(), count, stack.patch()); }
    public String itemId(Stack stack) { return StockItemData.name(stack.item()); }
    public PlayerItemUse.Consumable consumable(Stack stack) { return StockConsumables.use(stack); }
    public Stack remainder(Stack stack) { return StockConsumables.remainder(stack); }
}
