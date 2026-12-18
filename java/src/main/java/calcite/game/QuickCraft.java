package calcite.game;

import calcite.game.InventoryMenu.ActionOutcome;
import calcite.game.InventoryMenu.World;
import java.util.LinkedHashSet;
import java.util.List;

/** The pinned Menu.click_marked QUICK_CRAFT phases for ordinary inventory slots. */
final class QuickCraft<S> {
    @FunctionalInterface
    interface SinglePickup { ActionOutcome click(int slot, int button); }

    record State(int status, int type, List<Integer> selected) {}

    private final LinkedHashSet<Integer> selected = new LinkedHashSet<>();
    private int status, type = -1;

    State snapshot() { return new State(status, type, List.copyOf(selected)); }
    boolean active() { return status != 0; }

    void reset() {
        status = 0;
        selected.clear();
    }

    ActionOutcome click(World<S> world, int slot, int button, SinglePickup single) {
        int previous = status;
        status = button & 3;
        if ((previous != 1 || status != 2) && previous != status) {
            reset();
            return ActionOutcome.DONE;
        }
        S carried = world.carried();
        if (carried == null) {
            reset();
            return ActionOutcome.DONE;
        }

        if (status == 0) {
            type = (button >> 2) & 3;
            if (type == 0 || type == 1 || (type == 2 && world.infiniteMaterials())) {
                status = 1;
                selected.clear();
            } else reset();
        } else if (status == 1) {
            // As native does, leave phase 1 and its selected slots intact if lookup throws.
            if (slot < 0) return ActionOutcome.THREW;
            if (world.mayQuickCraft(slot, carried) && canReplace(world, world.slot(slot), carried)
                    && world.mayPlace(slot, carried) && (type == 2 || world.count(carried) > selected.size())) {
                selected.add(slot);
            }
        } else if (status == 2) {
            if (selected.size() == 1) {
                int only = selected.iterator().next();
                int buttonForPickup = type;
                reset();
                return single.click(only, buttonForPickup);
            }
            if (!selected.isEmpty()) finish(world, carried);
            reset();
        } else reset();
        return ActionOutcome.DONE;
    }

    private void finish(World<S> world, S source) {
        int sourceCount = world.count(source);
        int remaining = sourceCount;
        int count = selected.size();
        if (type == 2 || sourceCount >= count) {
            int maximum = world.itemMaximum(source);
            int perSlot = type == 0 ? sourceCount / count : type == 1 ? 1 : maximum;
            for (int slot : selected) {
                S here = world.slot(slot);
                if (!world.mayQuickCraft(slot, source) || !canReplace(world, here, source) || !world.mayPlace(slot, source)) {
                    continue; // the original selected count remains the divisor
                }
                int before = here == null ? 0 : world.count(here);
                int placed = Math.min(perSlot + before, Math.min(maximum, world.slotMaximum(slot, source)));
                remaining -= placed - before;
                world.setSlot(slot, placed <= 0 ? null : world.withCount(source, placed));
            }
        }
        world.setCarried(remaining <= 0 ? null : world.withCount(source, remaining));
    }

    private boolean canReplace(World<S> world, S here, S source) {
        return here == null || (world.sameComponents(source, here) && world.count(here) <= world.itemMaximum(source));
    }
}
