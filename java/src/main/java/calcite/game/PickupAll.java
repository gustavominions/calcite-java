package calcite.game;

import calcite.game.InventoryMenu.World;

/** Stock player inventory double-click collection, from Menu.click_marked PICKUP_ALL. */
final class PickupAll {
    private static final int SIZE = PlayerInventory.MENU_SLOTS;
    private static final int CRAFTING_RESULT = 0;

    private PickupAll() {}

    static <S> void execute(World<S> world, int clicked, int button) {
        if (clicked < 0) return;
        S original = world.carried();
        if (original == null || (world.slot(clicked) != null && world.mayPickup(clicked))) return;

        int maximum = world.itemMaximum(original);
        int start = button == 0 ? 0 : SIZE - 1;
        int step = button == 0 ? 1 : -1;
        for (int pass = 0; pass < 2; pass++) {
            for (int slot = start; slot >= 0 && slot < SIZE; slot += step) {
                S held = world.carried();
                int carried = held == null ? 0 : world.count(held);
                int room = maximum - carried;
                if (room <= 0) return;
                if (slot == CRAFTING_RESULT) continue;
                S donor = world.slot(slot);
                if (donor == null || !world.mayCollectIntoCursor(slot, original, donor)
                        || !world.sameComponents(donor, original) || !world.mayPickup(slot)) continue;

                int count = world.count(donor);
                if (count <= 0 || count > maximum || (pass == 0 && count == world.itemMaximum(donor))) continue;
                // Slot.tryRemove repeats pickup permission. A nonmodifiable stack can only be
                // taken whole, never partially into a nearly full cursor.
                if (!world.mayPickup(slot) || (!world.mayPlace(slot, donor) && room < count)) continue;
                int taken = Math.min(count, room);
                S removed = world.withCount(donor, taken);
                S remainder = taken == count ? null : world.withCount(donor, count - taken);
                world.removeForPickupAll(slot, donor, removed, remainder);
                world.setCarried(world.withCount(original, carried + taken));
                world.taken(slot, removed);
            }
        }
    }
}
