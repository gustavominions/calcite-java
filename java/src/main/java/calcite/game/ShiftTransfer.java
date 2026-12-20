package calcite.game;

import calcite.game.InventoryMenu.ActionOutcome;
import calcite.game.InventoryMenu.World;

/** Stock player inventory QUICK_MOVE for ordinary player inventory sources. */
final class ShiftTransfer {
    private static final int MAIN = 9, HOTBAR = 36, OFFHAND = 45;

    private ShiftTransfer() {}

    static <S> ActionOutcome execute(World<S> world, int source, int button) {
        if ((button != 0 && button != 1) || source < 0) return ActionOutcome.DONE;
        S carried = world.slot(source);
        if (carried == null || !world.mayPickup(source)) return ActionOutcome.DONE;
        if (source == 0 || !world.ordinaryPickup(source)) return ActionOutcome.UNSUPPORTED;
        while (carried != null) {
            int amount = world.count(carried);
            int preferred = source >= MAIN ? preferred(world, carried) : -1;
            int from, until;
            if (source < MAIN) {
                from = MAIN;
                until = OFFHAND;
            } else if (preferred >= 0 && world.slot(preferred) == null) {
                from = preferred;
                until = preferred + 1;
            } else if (source < HOTBAR) {
                from = HOTBAR;
                until = OFFHAND;
            } else if (source < OFFHAND) {
                from = MAIN;
                until = HOTBAR;
            } else {
                from = MAIN;
                until = OFFHAND;
            }

            int left = move(world, carried, from, until);
            if (left >= amount) break;
            if (left <= 0) {
                world.setSlot(source, null);
                break;
            }
            carried = world.withCount(carried, left);
            world.putSwapSource(source, carried);
        }
        return ActionOutcome.DONE;
    }

    private static <S> int move(World<S> world, S source, int from, int until) {
        int remaining = world.count(source);
        if (world.quickMoveStackable(source)) {
            for (int n = from; n < until && remaining > 0; n++) {
                S other = world.slot(n);
                if (other == null || !world.sameComponents(source, other)) continue;
                int existing = world.count(other);
                int transferable = Math.min(remaining, capacity(world, n, other) - existing);
                if (transferable <= 0) continue;
                // Merging grows the live destination stack without a set-by-player equip callback.
                world.putSwapSource(n, world.withCount(other, existing + transferable));
                world.changed(n);
                remaining -= transferable;
            }
        }
        if (remaining > 0) {
            S left = remaining == world.count(source) ? source : world.withCount(source, remaining);
            for (int n = from; n < until; n++) {
                if (world.slot(n) != null || !world.mayPlace(n, left)) continue;
                int transferable = Math.min(remaining, capacity(world, n, left));
                if (transferable > 0) {
                    world.setSlot(n, world.withCount(left, transferable));
                    world.changed(n);
                    remaining -= transferable;
                }
                break;
            }
        }
        return remaining;
    }

    private static <S> int preferred(World<S> world, S source) {
        return switch (world.quickMoveEquipment(source)) {
            case HEAD -> 5;
            case CHEST -> 6;
            case LEGS -> 7;
            case FEET -> 8;
            case OFFHAND -> OFFHAND;
            default -> -1;
        };
    }

    private static <S> int capacity(World<S> world, int n, S stack) {
        return Math.min(world.itemMaximum(stack), world.slotMaximum(n, stack));
    }
}
