package calcite.runtime;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerBlockUse.Interaction;
import calcite.game.PlayerBlockUse.View;
import calcite.game.PlayerInventory;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.SavedLightingWorld;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/** Explicit survival main-hand adapter for unmodified pinned stock glowstone in an editable saved cohort. */
public final class StockHeldPlacement {
    private static final String GLOWSTONE = "minecraft:glowstone";
    private static final int ITEM = StockItemData.id(GLOWSTONE);
    private static final int STATE = VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(GLOWSTONE));

    public record Held(int slot, long selectionEpoch, long stackEpoch, Stack stack) {
        public Held { Objects.requireNonNull(stack); }
    }

    private final Thread owner = Thread.currentThread();
    private final PlayerInventory<Stack> inventory;
    private final SavedOrdinaryPlacement<Held> placement;
    private int selected;
    private long selectionEpoch;
    private Held committing;

    public StockHeldPlacement(PlayerInventory<Stack> inventory, int selected, SavedLightingWorld world,
                              SavedOrdinaryPlacement.Site site) {
        this.inventory = Objects.requireNonNull(inventory);
        Objects.requireNonNull(site);
        if (!valid(selected)) throw new IllegalArgumentException("invalid saved hotbar selection");
        this.selected = selected;
        this.inventory.watchHand(selected);
        placement = new SavedOrdinaryPlacement<>(world, new SavedOrdinaryPlacement.Held<>() {
            public Held current(Hand hand) { return held(hand); }
            public OptionalInt fullCubeState(Held stack) {
                return isCurrent(stock(stack)) ? OptionalInt.of(STATE) : OptionalInt.empty();
            }
            public int count(Held stack) { return stack.stack.count(); }
            public Held withCount(Held stack, int count) {
                return new Held(stack.slot, stack.selectionEpoch, stack.stackEpoch, new Stack(stack.stack.item(), count, stack.stack.patch()));
            }
            public void put(Hand hand, Held stack) {
                if (hand != Hand.MAIN || !isCurrent(committing))
                    throw new IllegalStateException("authoritative held stack changed inside placement commit");
                inventory.setMenuSlot(36 + committing.slot, stack == null ? null : stack.stack);
            }
        }, (click, to, box) -> site.allows(click, to, box) && isCurrent(committing));
    }

    /** Only selection changes permitted by the ordinary hotbar binding reach this owner. */
    public boolean select(int slot) {
        checkOwner();
        if (!valid(slot)) return false;
        if (slot != selected) {
            selectionEpoch++;
            selected = slot;
            inventory.watchHand(slot);
        }
        return true;
    }

    public int selected() { checkOwner(); return selected; }

    public Held held(Hand hand) {
        checkOwner();
        if (hand != Hand.MAIN) return null;
        var stack = inventory.selected(selected);
        return stack == null ? null : new Held(selected, selectionEpoch, inventory.handEpoch(), stack);
    }

    public boolean supports(Held held) { checkOwner(); return isCurrent(stock(held)); }

    public Optional<SavedLightingWorld.Edit> place(Interaction<Held> click, View current) {
        checkOwner();
        if (committing != null) throw new IllegalStateException("nested authoritative held placement");
        if (click.player().mode() != Mode.SURVIVAL || current.mode() != Mode.SURVIVAL
                || click.hit().hand() != Hand.MAIN || !supports(click.held())) return Optional.empty();
        committing = click.held();
        try { return placement.place(click, current); }
        finally { committing = null; }
    }

    private static Held stock(Held held) {
        return held != null && held.stack.item() == ITEM && held.stack.count() > 0 && held.stack.count() <= 64
                && held.stack.patch().isEmpty() ? held : null;
    }
    private boolean isCurrent(Held held) { return held != null && held.equals(held(Hand.MAIN)); }
    private void checkOwner() { if (Thread.currentThread() != owner) throw new IllegalStateException("stock held placement owner thread"); }
    private static boolean valid(int slot) { return slot >= 0 && slot < PlayerInventory.HOTBAR_SLOTS; }
}
