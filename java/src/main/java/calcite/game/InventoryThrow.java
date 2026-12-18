package calcite.game;

import calcite.game.InventoryMenu.ActionOutcome;
import calcite.game.InventoryMenu.World;

/** Container-zero THROW on an ordinary main, hotbar, or off-hand slot. */
final class InventoryThrow {
    private InventoryThrow() {}

    static <S> ActionOutcome execute(World<S> world, int slot, int button) {
        if (slot < 0 || world.carried() != null) return ActionOutcome.DONE;
        S before = world.slot(slot);
        if (before == null || !world.mayPickup(slot)) return ActionOutcome.DONE;
        if (slot < 9 || !world.ordinaryPickup(slot)) return ActionOutcome.UNSUPPORTED;
        if (!world.fitsItemEntity(before)) return ActionOutcome.DONE;
        int count = world.count(before);
        if (count <= 0) return ActionOutcome.DONE;

        int n = button == 0 ? 1 : count;
        S take = n == count ? before : world.withCount(before, n);
        S remainder = n == count ? null : world.withCount(before, count - n);
        world.removeForPickupAll(slot, before, take, remainder);
        world.taken(slot, take);
        // One extraction exhausts any supported ordinary source on whole-stack throws. Crafting
        // result refill and control-throw loops stay in the owner's specialized path.
        world.throwFromSlot(slot, take);
        return ActionOutcome.DONE;
    }
}
