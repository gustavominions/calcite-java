package calcite.game;

import calcite.wire.PlayCreativeSlotPackets;
import calcite.wire.PlayCreativeSlotPackets.StackDecoder;
import calcite.wire.PlayCreativeSlotPackets.UnsupportedStack;
import calcite.wire.ProtocolException;
import java.util.Objects;

/** Pinned owner-thread creative inventory slot and drop policy, with no listener registration. */
public final class CreativeInventory<S> {
    private static final int STEP = 20, THRESHOLD = 1480;

    public enum Outcome {
        VIRTUAL_MENU_REFRESH, UNREADY, UNSUPPORTED_STACK, INVALID_STACK, NOT_CREATIVE, DISABLED_ITEM,
        IGNORED_SLOT, REFUSED_REPLACEMENT, SET_SLOT, DROPPED, EMPTY_DROP, DROP_THROTTLED
    }

    /** Only the trusted registry owner interprets a projected, protected custom stack. */
    public record Restoration<S>(S stack, boolean keepOut) {}

    public interface World<S> extends InventoryMenu.World<S> {
        int selectedHotbar();
        boolean creativeItemEnabled(S stack);
        void refreshVirtualMenu();
        void flushCreativeEffects();
        void queueCreativeDrop(S stack);
        default Restoration<S> restoreCreativeStack(S stack) { return new Restoration<>(stack, false); }
        default S markCreativeStack(S stack) { return stack; }
        default boolean holdsUncreative(S stack) { return false; }
        default void warnUnsupportedCreativeStack(String reason) {}
        default void warnCreativeDropRate() {}
    }

    private final World<S> world;
    private final InventoryMenu<S> menu;
    private final StackDecoder<S> decoder;
    private int dropBudget;

    public CreativeInventory(World<S> world, InventoryMenu<S> menu, StackDecoder<S> decoder, int savedDropBudget) {
        this.world = Objects.requireNonNull(world);
        this.menu = Objects.requireNonNull(menu);
        this.decoder = Objects.requireNonNull(decoder);
        if (menu.world() != world) throw new IllegalArgumentException("inventory owner differs");
        if (savedDropBudget < 0 || savedDropBudget >= THRESHOLD + STEP) throw new IllegalArgumentException("drop budget outside stock range");
        dropBudget = savedDropBudget;
    }

    public int dropBudget() { return dropBudget; }
    public void tickDropBudget() { if (dropBudget > 0) dropBudget--; }

    public Outcome receive(byte[] body) throws ProtocolException {
        var packet = PlayCreativeSlotPackets.read(body);
        InventoryMenu.Open open = world.open();
        if (open != null && open.virtual()) {
            world.refreshVirtualMenu();
            return Outcome.VIRTUAL_MENU_REFRESH;
        }
        if (!world.ready()) return Outcome.UNREADY;
        S decoded;
        try {
            decoded = PlayCreativeSlotPackets.decodeStack(packet, decoder);
        } catch (UnsupportedStack e) {
            world.warnUnsupportedCreativeStack(e.getMessage());
            return Outcome.UNSUPPORTED_STACK;
        }
        int slot = packet.slot();
        var restored = decoded == null ? new Restoration<S>(null, false) : world.restoreCreativeStack(decoded);
        S item = restored.keepOut() ? decoded : restored.stack();
        if (!restored.keepOut()) {
            if (item != null && (world.count(item) < 1 || world.count(item) > world.itemMaximum(item)
                    || (slot < 0 && !world.fitsItemEntity(item)))) return Outcome.INVALID_STACK;
            if (item != null) item = world.markCreativeStack(item);
        }
        // This flag belongs to the authenticated owner, never to the packet or decoder result.
        if (!world.infiniteMaterials()) return Outcome.NOT_CREATIVE;
        if (item != null && !world.creativeItemEnabled(item)) return Outcome.DISABLED_ITEM;
        if (slot >= 1 && slot < PlayerInventory.MENU_SLOTS) {
            S before = world.slot(slot);
            if (restored.keepOut() || (before != null && world.holdsUncreative(before))) {
                menu.rememberCreativePrediction(slot, item);
                menu.broadcast();
                return Outcome.REFUSED_REPLACEMENT;
            }
            if (slot == 36 + world.selectedHotbar()) world.handMoving();
            world.setSlot(slot, item);
            world.flushCreativeEffects();
            menu.rememberCreativePrediction(slot, item);
            menu.broadcast();
            return Outcome.SET_SLOT;
        }
        if (slot >= 0 || restored.keepOut()) return Outcome.IGNORED_SLOT;
        if (dropBudget >= THRESHOLD) {
            world.warnCreativeDropRate();
            return Outcome.DROP_THROTTLED;
        }
        dropBudget += STEP;
        if (item == null) return Outcome.EMPTY_DROP;
        world.queueCreativeDrop(item);
        return Outcome.DROPPED;
    }
}
