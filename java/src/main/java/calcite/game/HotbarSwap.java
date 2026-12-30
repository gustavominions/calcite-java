package calcite.game;

import calcite.game.InventoryMenu.ActionOutcome;
import calcite.game.InventoryMenu.World;

/** The ordinary inventory-slot branch of the pinned Menu.click_marked SWAP action. */
public final class HotbarSwap {
    private HotbarSwap() {}

    static <S> ActionOutcome execute(World<S> world, int targetSlot, int button) {
        if (!(button >= 0 && button < PlayerInventory.HOTBAR_SLOTS) && button != 40) {
            return ActionOutcome.DONE;
        }
        if (targetSlot < 0) return ActionOutcome.THREW;
        int from = button == 40 ? 45 : 36 + button;
        return executeFrom(world, targetSlot, from);
    }

    /** Execute with an explicitly mapped hotbar or offhand slot in another menu. */
    public static <S> ActionOutcome executeFrom(World<S> world, int targetSlot, int from) {
        if (!world.ordinarySwapSlot(from) || !world.ordinarySwapSlot(targetSlot)) {
            return ActionOutcome.UNSUPPORTED;
        }

        S source = world.slot(from), target = world.slot(targetSlot);
        if (source == null && target == null) return ActionOutcome.DONE;
        if (source == null) {
            if (world.mayPickup(targetSlot)) {
                world.putSwapSource(from, target);
                world.setSlot(targetSlot, null);
                world.taken(targetSlot, target);
            }
            return ActionOutcome.DONE;
        }

        if (target != null && !world.mayPickup(targetSlot)) return ActionOutcome.DONE;
        if (!world.mayPlace(targetSlot, source)) return ActionOutcome.DONE;
        int cap = Math.min(world.slotMaximum(targetSlot, source), world.itemMaximum(source));
        int count = world.count(source);
        if (count > cap) {
            if (target != null) {
                if(!world.fitsSwapDisplaced(target))return ActionOutcome.DONE;
                return world.swapOverflow(targetSlot, from, source, target, cap);
            }
            world.putSwapSource(from, sized(world, source, count - cap));
            world.setSlot(targetSlot, sized(world, source, cap));
        } else {
            world.putSwapSource(from, target);
            world.setSlot(targetSlot, source);
            if (target != null) world.taken(targetSlot, target);
        }
        return ActionOutcome.DONE;
    }

    private static <S> S sized(World<S> world, S stack, int count) {
        return count <= 0 ? null : world.withCount(stack, count);
    }
}
