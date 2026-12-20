package calcite.game;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Inventory layout and deferred held-item invalidation from world/inventory.calx.
 * T must be an immutable stack representation. Null denotes an empty slot.
 * NBT/registry validation stays outside this domain model.
 */
public final class PlayerInventory<T> {
    public static final int SLOTS = 36, MENU_SLOTS = 46, HOTBAR_SLOTS = 9;

    public enum Equipment {
        MAINHAND("mainhand"), OFFHAND("offhand"), FEET("feet"), LEGS("legs"),
        CHEST("chest"), HEAD("head"), BODY("body"), SADDLE("saddle");
        private final String saveKey;
        Equipment(String saveKey) { this.saveKey = saveKey; }
        public String saveKey() { return saveKey; }
    }

    public record Slotted<T>(int slot, T stack) {
        public Slotted { Objects.requireNonNull(stack, "stack"); }
    }

    public record Saved<T>(List<Slotted<T>> items, Map<Equipment, T> equipment, boolean writeEquipment) {
        public Saved {
            items = List.copyOf(items);
            equipment = Map.copyOf(equipment);
        }
    }

    private record Pick<T>(int index, T observed) {}
    public record PickedStack<T>(T stack, int index) {}

    /** Optional representation of the transient bundle mark carried between inventories. */
    public interface StackMarks<T> {
        /** Remove the mark, returning its index even when its snapshot is stale. */
        PickedStack<T> unmark(T stack);
        T mark(T stack, int index);
        /** Return the index only if the stack still matches the mark's snapshot. */
        int keptPick(T stack);
    }

    private final StackMarks<T> marks;

    public PlayerInventory() { this(null); }

    public PlayerInventory(StackMarks<T> marks) { this.marks = marks; }

    private final Object[] items = new Object[SLOTS];
    private final Object[] equipment = new Object[Equipment.values().length];
    private final Object[] crafting = new Object[4];
    private final Map<Integer, Pick<T>> picks = new HashMap<>();
    private T result;
    private int watchedHand = MENU_SLOTS;
    private long handEpoch;

    public static <T> PlayerInventory<T> restore(List<Slotted<T>> saved, Map<Equipment, T> worn) {
        return restore(saved, worn, null);
    }

    public static <T> PlayerInventory<T> restore(List<Slotted<T>> saved, Map<Equipment, T> worn, StackMarks<T> marks) {
        Objects.requireNonNull(saved, "saved");
        Objects.requireNonNull(worn, "worn");
        PlayerInventory<T> out = new PlayerInventory<>(marks);
        for (Slotted<T> entry : saved) {
            if (entry.slot() >= 0 && entry.slot() < SLOTS) out.items[entry.slot()] = entry.stack();
        }
        worn.forEach((slot, stack) -> out.equipment[slot.ordinal()] = stack);
        return out;
    }

    public Saved<T> snapshot(int selected) {
        List<Slotted<T>> saved = new ArrayList<>();
        for (int i = 0; i < SLOTS; i++) {
            T item = get(items, i);
            if (item != null) saved.add(new Slotted<>(i, item));
        }
        EnumMap<Equipment, T> worn = new EnumMap<>(Equipment.class);
        for (Equipment slot : Equipment.values()) {
            T item = get(equipment, slot.ordinal());
            if (item != null) worn.put(slot, item);
        }
        return new Saved<>(saved, worn, !worn.isEmpty() || selected(selected) != null);
    }

    public T selected(int slot) { return hotbar(slot) ? get(items, slot) : null; }
    public T worn(Equipment slot) { return get(equipment, slot.ordinal()); }
    public long handEpoch() { return handEpoch; }

    public long watchHand(int selected) {
        watchedHand = 36 + selected;
        return handEpoch;
    }

    /** An accepted slot change invalidates work captured for the old main hand. */
    public void changeWatchedHand(int selected) {
        if (!hotbar(selected)) throw new IllegalArgumentException("invalid selected slot");
        int watched=36+selected;
        if(watchedHand!=watched){handEpoch++;watchedHand=watched;}
    }

    public T menuSlot(int n) {
        if (n == 0) return result;
        if (n >= 1 && n <= 4) return get(crafting, n - 1);
        if (n >= 5 && n <= 8) return get(equipment, armor(n));
        if (n >= 9 && n <= 35) return get(items, n);
        if (n >= 36 && n <= 44) return get(items, n - 36);
        if (n == 45) return worn(Equipment.OFFHAND);
        return null;
    }

    /** Replacing a held stack invalidates deferred wear even when the new stack compares equal. */
    public void setMenuSlot(int n, T stack) {
        if (n >= 0 && n < MENU_SLOTS && n == watchedHand) handEpoch++;
        changeMenuSlot(n, stack);
    }

    /** Retags the same stack, for example after a durability change; not a replacement epoch. */
    public void changeMenuSlot(int n, T stack) {
        forgetPick(n);
        retagMenuSlot(n, stack);
    }

    /** Updates the stored stack without discarding the prior pick snapshot. */
    public void retagMenuSlot(int n, T stack) {
        if (n == 0) result = stack;
        else if (n >= 1 && n <= 4) crafting[n - 1] = stack;
        else if (n >= 5 && n <= 8) equipment[armor(n)] = stack;
        else if (n >= 9 && n <= 35) items[n] = stack;
        else if (n >= 36 && n <= 44) items[n - 36] = stack;
        else if (n == 45) equipment[Equipment.OFFHAND.ordinal()] = stack;
    }

    public int bundlePick(int n) {
        Pick<T> picked = picks.get(n);
        T stack = menuSlot(n);
        if (picked != null) return Objects.equals(picked.observed(), stack) ? picked.index() : -1;
        return marks != null && stack != null ? marks.keptPick(stack) : -1;
    }

    public void pickBundleItem(int n, int index) {
        forgetPick(n);
        T stack = menuSlot(n);
        if (stack == null) return;
        if (marks != null) {
            PickedStack<T> bare = marks.unmark(stack);
            if (!Objects.equals(stack, bare.stack())) {
                stack = bare.stack();
                retagMenuSlot(n, stack);
            }
        }
        if (index >= 0) picks.put(n, new Pick<>(index, stack));
    }

    public int itemPick(int i) { return i >= 0 && i < SLOTS ? bundlePick(hotbar(i) ? 36 + i : i) : -1; }

    public int equipmentPick(Equipment slot) {
        int menu = menuEquipmentSlot(slot);
        return menu >= 0 ? bundlePick(menu) : -1;
    }

    /** Ephemeral selection can move with the stack but is excluded from saved stacks. */
    public PickedStack<T> pickedStack(int n) {
        return new PickedStack<>(menuSlot(n), bundlePick(n));
    }

    /** Read a stack with its live selection attached for transfer to another owner. */
    public T markedMenuSlot(int n) {
        T stack = menuSlot(n);
        int index = bundlePick(n);
        return marks != null && stack != null && index >= 0 ? marks.mark(stack, index) : stack;
    }

    /** Accept a transferred stack, keeping its selection beside the slot. */
    public void setMarkedMenuSlot(int n, T stack) {
        PickedStack<T> bare = marks != null && stack != null ? marks.unmark(stack) : new PickedStack<>(stack, -1);
        setMenuSlot(n, bare.stack());
        if (bare.index() >= 0) pickBundleItem(n, bare.index());
    }

    public void setPickedStack(int n, PickedStack<T> picked) {
        Objects.requireNonNull(picked);
        setMenuSlot(n, picked.stack());
        pickBundleItem(n, picked.index());
    }

    public void forgetPick(int n) { picks.remove(n); }

    public void setWorn(Equipment slot, T stack) {
        forgetPick(menuEquipmentSlot(slot));
        equipment[slot.ordinal()] = stack;
    }

    public T slot(int id, int selected) {
        if (id >= 0 && id < SLOTS) return get(items, id);
        if (id == 98) return selected(selected);
        Equipment slot = commandEquipment(id);
        return slot == null ? null : worn(slot);
    }

    public void setSlot(int id, int selected, T stack) {
        if (id == 98) {
            if (hotbar(selected)) setMenuSlot(36 + selected, stack);
        } else if (id >= 0 && id < SLOTS) {
            setMenuSlot(hotbar(id) ? 36 + id : id, stack);
        } else {
            Equipment slot = commandEquipment(id);
            if (slot != null) setWorn(slot, stack);
        }
    }

    private static boolean hotbar(int n) { return n >= 0 && n < HOTBAR_SLOTS; }
    private static int armor(int n) { return Equipment.HEAD.ordinal() - (n - 5); }
    private static int menuEquipmentSlot(Equipment slot) {
        return switch (slot) {
            case OFFHAND -> 45;
            case FEET, LEGS, CHEST, HEAD -> 5 + Equipment.HEAD.ordinal() - slot.ordinal();
            default -> -1;
        };
    }

    private static Equipment commandEquipment(int id) {
        return switch (id) {
            case 99 -> Equipment.OFFHAND; case 100 -> Equipment.FEET; case 101 -> Equipment.LEGS;
            case 102 -> Equipment.CHEST; case 103 -> Equipment.HEAD; case 105 -> Equipment.BODY;
            case 106 -> Equipment.SADDLE; default -> null;
        };
    }

    @SuppressWarnings("unchecked")
    private T get(Object[] array, int i) { return (T) array[i]; }
}
