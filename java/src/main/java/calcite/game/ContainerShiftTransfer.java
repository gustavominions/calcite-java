package calcite.game;

import calcite.game.InventoryMenu.ActionOutcome;

/** QUICK_MOVE for chest, shulker, dispenser/dropper and hopper menus. */
public final class ContainerShiftTransfer {
    private ContainerShiftTransfer() {}

    /** Slots use the open menu's indices: container first, then 27 inventory and 9 hotbar slots. */
    public interface Slots<S> {
        S get(int slot);
        int count(S stack);
        S withCount(S stack, int count);
        boolean sameComponents(S a, S b);
        boolean stackable(S stack);
        boolean mayPickup(int slot);
        boolean mayPlace(int slot, S stack);
        int maximum(int slot, S stack);
        /** Check whether the stack can be saved at the destination range's first slot. */
        default boolean fitsRange(int first, S stack) { return true; }
        /** Set a slot through the player's slot setter, including its callbacks. */
        void setByPlayer(int slot, S stack);
        /** Replace the stored stack without a player setter callback. */
        void replace(int slot, S stack);
        void changed(int slot);
    }

    /** Execute one ordinary container quick move. Null denotes an empty stack. */
    public static <S> ActionOutcome execute(Slots<S> slots, int containerSize, int source, int button) {
        if (containerSize < 1 || containerSize > Integer.MAX_VALUE - 36)
            throw new IllegalArgumentException("invalid container size");
        int end = containerSize + 36;
        if ((button != 0 && button != 1) || source < 0 || source >= end || !slots.mayPickup(source))
            return ActionOutcome.DONE;
        S original = slots.get(source);
        if (original == null) return ActionOutcome.DONE;
        int first = source < containerSize ? containerSize : 0;
        int until = source < containerSize ? end : containerSize;
        boolean backwards = source < containerSize;
        if (!slots.fitsRange(first, original)) return ActionOutcome.DONE;
        int remaining = slots.count(original);
        if (slots.stackable(original)) {
            for (int n = backwards ? until - 1 : first;
                 remaining > 0 && n >= first && n < until; n += backwards ? -1 : 1) {
                S here = slots.get(n);
                if (here == null || !slots.sameComponents(original, here)) continue;
                int before = slots.count(here);
                int moved = Math.min(remaining, slots.maximum(n, here) - before);
                if (moved <= 0) continue;
                slots.replace(n, slots.withCount(here, before + moved));
                slots.changed(n);
                remaining -= moved;
            }
        }
        if (remaining > 0) {
            S left = slots.withCount(original, remaining);
            for (int n = backwards ? until - 1 : first;
                 n >= first && n < until; n += backwards ? -1 : 1) {
                if (slots.get(n) != null || !slots.mayPlace(n, left)) continue;
                int moved = Math.min(remaining, slots.maximum(n, left));
                if (moved > 0) {
                    slots.setByPlayer(n, slots.withCount(left, moved));
                    slots.changed(n);
                    remaining -= moved;
                }
                break;
            }
        }
        if (remaining == slots.count(original)) return ActionOutcome.DONE;
        if (remaining <= 0) slots.setByPlayer(source, null);
        else {
            slots.replace(source, slots.withCount(original, remaining));
            slots.changed(source);
        }
        return ActionOutcome.DONE;
    }
}
