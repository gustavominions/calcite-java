package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Bounded survival item return; only a live menu close may merge into a compatible offhand. */
public final class StockCursorReturn {
    private StockCursorReturn() {}
    private static final ScalarItemStacks REGISTRY = ScalarItemStacks.builtin();

    /** Player-inventory slot index rather than the container-zero menu index. */
    public record Placed(int slot, Stack resultingStack) {
        public Placed {
            if (slot < 0 || slot >= PlayerInventory.SLOTS) throw new IllegalArgumentException("ordinary stock placement slot");
            Objects.requireNonNull(resultingStack);
        }
    }

    public static final class Plan {
        private final int selected;
        private final Stack cursor;
        private final List<Stack> before;
        private final List<Placed> placements;
        private final boolean checkOffhand;
        private final Stack offhandBefore,offhandAfter;
        private final Stack remainder;
        private Plan(int selected, Stack cursor, List<Stack> before, List<Placed> placements,
                     boolean checkOffhand, Stack offhandBefore, Stack offhandAfter, Stack remainder) {
            this.selected = selected;
            this.cursor = cursor;
            this.before = Collections.unmodifiableList(new ArrayList<>(before));
            this.placements = List.copyOf(placements);
            this.checkOffhand = checkOffhand;
            this.offhandBefore = offhandBefore;
            this.offhandAfter = offhandAfter;
            this.remainder = remainder;
        }
        public List<Placed> placements() { return placements; }
        public Stack remainder() { return remainder; }

        /**
         * Apply only to the still-matching authoritative owner snapshot. On success the owner
         * must clear this cursor in the same owner step. Failure leaves all slots unchanged.
         */
        public boolean apply(PlayerInventory<Stack> inventory, int selected, Stack stillCarried) {
            if (this.selected != selected || !Objects.equals(stillCarried, cursor)
                    || !clean(inventory, selected) || !before.equals(survey(inventory))
                    || checkOffhand && !Objects.equals(offhandBefore, inventory.menuSlot(45))) return false;
            for (Placed placed : placements) inventory.setSlot(placed.slot(), selected, placed.resultingStack());
            if (checkOffhand && !Objects.equals(offhandBefore, offhandAfter)) inventory.setMenuSlot(45,offhandAfter);
            return true;
        }
    }

    /**
     * Plan native selected-slot, physical merge, then first-empty order.
     * If the cursor does not fit in full, return unsupported without a partial move or a drop.
     */
    public static Optional<Plan> plan(PlayerInventory<Stack> inventory, int selected, Stack cursor) throws ProtocolException {
        return plan(inventory,selected,cursor,false);
    }

    /** Used by trusted live menu close, where native may merge into the existing offhand stack. */
    static Optional<Plan> planMenuClose(PlayerInventory<Stack> inventory,int selected,Stack cursor) throws ProtocolException {
        return plan(inventory,selected,cursor,true,false);
    }

    /** A close returns what fits and physically drops the remaining stack. */
    static Optional<Plan> planMenuClosePartial(PlayerInventory<Stack> inventory,int selected,Stack cursor) throws ProtocolException {
        return plan(inventory,selected,cursor,true,true);
    }

    private static Optional<Plan> plan(PlayerInventory<Stack> inventory,int selected,Stack cursor,boolean allowOffhand)
            throws ProtocolException {
        return plan(inventory,selected,cursor,allowOffhand,false);
    }
    private static Optional<Plan> plan(PlayerInventory<Stack> inventory,int selected,Stack cursor,boolean allowOffhand,
                                       boolean partial)
            throws ProtocolException {
        if (!clean(inventory, selected)) return Optional.empty();
        var before = survey(inventory);
        var offhandBefore = allowOffhand ? inventory.menuSlot(45) : null;
        var offhand = offhandBefore;
        if (cursor == null) return Optional.of(new Plan(selected,null,before,List.of(),allowOffhand,offhandBefore,offhand,null));
        if (offhand!=null) StockPlayerSlots.ordinary(offhand);
        Tag offhandKey=offhand==null?null:savedComponents(offhand);
        StockPlayerSlots.ordinary(cursor);
        Tag components = savedComponents(cursor);
        var after = new ArrayList<>(before);
        var key = new ArrayList<Tag>(before.size());
        for (Stack existing : before) {
            if (existing != null) StockPlayerSlots.ordinary(existing);
            key.add(existing == null ? null : savedComponents(existing));
        }
        var placed = new ArrayList<Placed>();
        int pending = cursor.count();
        while (pending != 0) {
            int chosen = mergeable(after.get(selected), key.get(selected), cursor, components) ? selected : -1;
            if (chosen < 0 && mergeable(offhand,offhandKey,cursor,components)) {
                int transferred=Math.min(capacity(offhand)-offhand.count(),pending);
                offhand=new Stack(offhand.item(),offhand.count()+transferred,offhand.patch());
                pending-=transferred;
                continue;
            }
            if (chosen < 0) {
                for (int n = 0; n < after.size(); n++) {
                    if (mergeable(after.get(n), key.get(n), cursor, components)) { chosen = n; break; }
                }
            }
            if (chosen < 0) chosen = after.indexOf(null);
            if (chosen < 0) {
                if (!partial) return Optional.empty();
                break;
            }

            Stack already = after.get(chosen);
            Stack base = already == null ? cursor : already;
            int present = already == null ? 0 : already.count();
            int transferred = Math.min(capacity(base) - present, pending);
            if (transferred <= 0) return Optional.empty();
            var updated = new Stack(base.item(), present + transferred, base.patch());
            after.set(chosen, updated);
            key.set(chosen, components);
            placed.add(new Placed(chosen, updated));
            pending -= transferred;
        }
        Stack remainder = pending == 0 ? null : new Stack(cursor.item(),pending,cursor.patch());
        return Optional.of(new Plan(selected,cursor,before,placed,allowOffhand,offhandBefore,offhand,remainder));
    }

    private static boolean clean(PlayerInventory<Stack> inventory, int selected) {
        if (selected < 0 || selected >= PlayerInventory.HOTBAR_SLOTS) return false;
        for (int n = 0; n <= 4; n++) if (inventory.menuSlot(n) != null) return false;
        return true;
    }
    private static List<Stack> survey(PlayerInventory<Stack> inventory) {
        var slots = new ArrayList<Stack>(PlayerInventory.SLOTS);
        for (int i = 0; i < PlayerInventory.SLOTS; i++) slots.add(inventory.slot(i, 0));
        return slots;
    }
    private static int capacity(Stack stack) {
        return REGISTRY.effective(stack, Component.MAX_STACK_SIZE) instanceof NumberValue n ? n.value() : 1;
    }
    private static Tag savedComponents(Stack stack) throws ProtocolException {
        var converted = StockItemData.toSavedPlay(stack);
        if (converted == null) throw new ProtocolException("cannot return an empty stock item");
        return converted.children().get("components");
    }
    private static boolean mergeable(Stack current, Tag key, Stack incoming, Tag components) {
        return current != null && current.item() == incoming.item() && Objects.equals(key, components)
                && capacity(current) > 1 && current.count() < capacity(current);
    }
}
