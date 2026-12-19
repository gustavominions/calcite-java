package calcite.runtime;

import calcite.game.InventoryMenu;
import calcite.game.PlayerInventory;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One admitted player's container-zero inventory and its persisted ordinary stock. */
public final class StockPlayInventoryOwner {
    private final Thread owner = Thread.currentThread();
    private final PlayerInventory<Stack> inventory;
    private final ScalarItemStacks items = ScalarItemStacks.builtin();
    private final BooleanSupplier ready;
    private final PlayInventoryIngress ingress;
    private final InventoryMenu<Stack> menu;
    private Stack cursor;
    private int selected;

    public StockPlayInventoryOwner(calcite.wire.NbtCodec.CompoundTag saved, int selected,
                                   BooleanSupplier ready) throws ProtocolException {
        this(saved, selected, ready, StockPlayerRecipes.recipes());
    }
    public StockPlayInventoryOwner(calcite.wire.NbtCodec.CompoundTag saved, int selected,
            BooleanSupplier ready, List<calcite.game.PlayerCrafting.Recipe<Stack>> recipes) throws ProtocolException {
        if (selected < 0 || selected >= PlayerInventory.HOTBAR_SLOTS)
            throw new ProtocolException("invalid saved hotbar selection");
        this.inventory = StockPlayerSlots.restore(saved == null ? new calcite.wire.NbtCodec.CompoundTag(Map.of()) : saved);
        this.selected = selected;
        this.ready = Objects.requireNonNull(ready);
        // Reject a stack that cannot be sent by the admitted stock codec before joining Play.
        for (var slot : inventory.snapshot(selected).items()) StockItemData.toClientboundStack(slot.stack());
        var menus = new ArrayList<InventoryMenu<Stack>>(1);
        ingress = new PlayInventoryIngress(sink -> {
            var world = new MenuWorld(sink);
            var built = new InventoryMenu<>(world, 1);
            built.installCrafting(StockPlayerRecipes.stacks(recipe -> true), recipes);
            built.seedInitialContent();
            menus.add(built);
            return built;
        }, new PlayContainerPackets.Bounds(items.itemCount(), items.componentCount()));
        menu = menus.getFirst();
    }
    PlayInventoryIngress ingress() { check(); return ingress; }
    public int selected() { check(); return selected; }
    public PlayerInventory<Stack> inventory() { check(); return inventory; }
    public Stack held() { check(); return inventory.selected(selected); }
    /** Consume exactly the stack observed by an accepted ordinary placement. */
    public boolean consumeHeld(Stack observed) {
        check();
        if (observed == null || !Objects.equals(held(), observed)) return false;
        inventory.setMenuSlot(36 + selected, observed.count() == 1 ? null
                : new Stack(observed.item(), observed.count() - 1, observed.patch()));
        return true;
    }
    public PlayContainerPackets.ContentUpdate<Stack> initialContent() {
        check();
        var slots = new ArrayList<Stack>(PlayerInventory.MENU_SLOTS);
        for (int n = 0; n < PlayerInventory.MENU_SLOTS; n++) slots.add(inventory.menuSlot(n));
        return new PlayContainerPackets.ContentUpdate<>(0, menu.state(), slots, cursor);
    }
    boolean cleanForTransfer() {
        check();
        if (cursor != null) return false;
        for (int n = 0; n <= 4; n++) if (inventory.menuSlot(n) != null) return false;
        return true;
    }
    byte[] contentPacket() {
        check();
        return encode(() -> PlayContainerPackets.writeContent(initialContent(), items.stockLiteralCodec()));
    }
    /** The client predicts a valid hotbar selection. Invalid slots leave the owner untouched. */
    void select(byte[] body, calcite.game.AuthoritativeMovement.Snapshot motion) throws ProtocolException {
        check();
        if (!(PlayHeldInputPackets.read(body) instanceof PlayHeldInputPackets.Carried carried))
            throw new ProtocolException("expected a carried item selection");
        if (motion.loaded() && !motion.awaitingTeleport() && carried.slot() >= 0 && carried.slot() < PlayerInventory.HOTBAR_SLOTS) {
            selected = carried.slot();
            inventory.watchHand(selected);
        }
    }
    /** Return cursor and grid stock as one plan, before freezing the player save. */
    public void drained(calcite.world.SavedWorldStart.PlayerSession lease, calcite.wire.LoginConfigurationSession.Result source,
                        BoundedPlayTranscript.CloseInfo close) throws IOException {
        check();
        if (close.failure().isPresent() || (close.reason() != BoundedPlayTranscript.CloseReason.PEER_EOF
                && close.reason() != BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN)) {
            lease.drainedSelectedStock(source, close, inventory, cursor, selected);
            return;
        }
        if (!returnTransient()) throw new IOException("inventory close cannot return all cursor and crafting stock");
        lease.drainedSelectedStock(source, close, inventory, cursor, selected);
    }
    void drained(calcite.world.SavedWorldStart.PlayerSession lease,calcite.wire.LoginConfigurationSession.Result source,
                 BoundedPlayTranscript.CloseInfo close,StockPlayVitals vitals)throws IOException {
        check();
        if(!returnTransient())throw new IOException("inventory close cannot return all cursor and crafting stock");
        lease.drainedLiveStock(source,close,inventory,cursor,selected,vitals);
    }
    private boolean returnTransient() throws ProtocolException {
        var copy = PlayerInventory.restore(inventory.snapshot(selected).items(), Map.<PlayerInventory.Equipment,Stack>of());
        var transientStacks = new ArrayList<Stack>();
        if (cursor != null) transientStacks.add(cursor);
        for (int n = 1; n <= 4; n++) if (inventory.menuSlot(n) != null) transientStacks.add(inventory.menuSlot(n));
        for (var stack : transientStacks) {
            var plan = StockCursorReturn.plan(copy, selected, stack);
            if (plan.isEmpty() || !plan.orElseThrow().apply(copy, selected, stack)) return false;
        }
        for (int n = 0; n < PlayerInventory.SLOTS; n++)
            inventory.setSlot(n, selected, copy.slot(n, selected));
        for (int n = 0; n <= 4; n++) inventory.setMenuSlot(n, null);
        cursor = null;
        return true;
    }
    private void check() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("stock inventory belongs to its player owner");
    }
    @FunctionalInterface private interface Encode { byte[] body() throws ProtocolException; }
    private static byte[] encode(Encode operation) {
        try { return operation.body(); } catch (ProtocolException error) { throw new UncheckedIOException(error); }
    }

    private final class MenuWorld implements InventoryMenu.World<Stack> {
        private final Consumer<byte[]> output;
        MenuWorld(Consumer<byte[]> output) { this.output = output; }
        @Override public boolean ready() { return ready.getAsBoolean(); }
        @Override public void acted() {}
        @Override public Stack slot(int n) { return inventory.menuSlot(n); }
        @Override public Stack carried() { return cursor; }
        @Override public void setSlot(int n, Stack stack) { inventory.setMenuSlot(n, stack); }
        @Override public void setCarried(Stack stack) { cursor = stack; }
        @Override public Stack withCount(Stack stack, int count) { return new Stack(stack.item(), count, stack.patch()); }
        @Override public int count(Stack stack) { return stack.count(); }
        @Override public boolean sameStack(Stack a, Stack b) { return Objects.equals(a, b); }
        @Override public boolean sameComponents(Stack a, Stack b) {
            return a != null && b != null && a.item() == b.item() && a.patch().equals(b.patch());
        }
        @Override public boolean mayPickup(int n) { return n >= 0 && n <= 44; }
        @Override public boolean mayPlace(int n, Stack stack) { return n >= 1 && n <= 4 || n >= 9 && n <= 44; }
        @Override public int itemMaximum(Stack stack) {
            return items.effective(stack, Component.MAX_STACK_SIZE) instanceof NumberValue n ? n.value() : 1;
        }
        @Override public int slotMaximum(int n, Stack stack) { return itemMaximum(stack); }
        // Physical item entities are not available on this container owner yet.
        @Override public boolean fitsItemEntity(Stack stack) { return false; }
        @Override public boolean commitCursorThrow(Stack stack) { return false; }
        @Override public PlayContainerPackets.HashedStack hashVisible(Stack stack) {
            try { return StockItemData.hashVisible(stack); } catch (ProtocolException failure) { throw new UncheckedIOException(failure); }
        }
        @Override public void sendFull(int state, List<Stack> slots, Stack carried) {
            output.accept(encode(() -> PlayContainerPackets.writeContent(
                    new PlayContainerPackets.ContentUpdate<>(0, state, slots, carried), items.stockLiteralCodec())));
        }
        @Override public void sendSlot(int state, int n, Stack stack) {
            output.accept(encode(() -> PlayContainerPackets.writeSlot(
                    new PlayContainerPackets.SlotUpdate<>(0, state, (short)n, stack), items.stockLiteralCodec())));
        }
        @Override public void sendCursor(Stack stack) {
            output.accept(encode(() -> PlayContainerPackets.writeCursor(stack, items.stockLiteralCodec())));
        }
        @Override public boolean ordinaryPickup(int n) { return n >= 1 && n <= 4 || n >= 9 && n <= 44; }
        @Override public void closeInventory() {
            try {
                if (!returnTransient()) throw new IllegalStateException("inventory has no room for transient stock");
            } catch (ProtocolException failure) { throw new UncheckedIOException(failure); }
        }
        @Override public InventoryMenu.ActionOutcome specialClick(PlayContainerPackets.Header header) {
            int n = header.slot();
            if (header.input() != PlayContainerPackets.Input.QUICK_MOVE || n < 1 || n > 4)
                return InventoryMenu.ActionOutcome.UNSUPPORTED;
            Stack stack = slot(n);
            if (stack == null) return InventoryMenu.ActionOutcome.DONE;
            // Plan against detached ordinary slots so a full inventory cannot lose the grid stack.
            try {
                var copy = PlayerInventory.restore(inventory.snapshot(selected).items(), Map.<PlayerInventory.Equipment,Stack>of());
                var plan = StockCursorReturn.plan(copy, selected, stack);
                if (plan.isPresent() && plan.orElseThrow().apply(copy, selected, stack)) {
                    for (int i = 0; i < PlayerInventory.SLOTS; i++) inventory.setSlot(i, selected, copy.slot(i, selected));
                    setSlot(n, null);
                }
            } catch (ProtocolException failure) { throw new UncheckedIOException(failure); }
            return InventoryMenu.ActionOutcome.DONE;
        }
    }
}
