package calcite.game;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Twenty-seven player-owned ender slots; registry decoding/encoding is delegated to the storage layer. */
public final class EnderChest<T> {
    public static final int SLOTS = 27;
    private final Object[] slots = new Object[SLOTS];

    public interface StackSize<T> {
        int count(T stack);
        int maximum(T stack);
        T withCount(T stack, int count);
    }

    public static <T> EnderChest<T> restore(List<PlayerInventory.Slotted<T>> items, StackSize<T> size) {
        Objects.requireNonNull(size, "size");
        EnderChest<T> chest = new EnderChest<>();
        for (PlayerInventory.Slotted<T> entry : items) {
            int i = entry.slot();
            if (i < 0 || i >= SLOTS) continue;
            T s = entry.stack();
            int cap = Math.min(99, size.maximum(s));
            chest.set(i, size.count(s) > cap ? size.withCount(s, cap) : s);
        }
        return chest;
    }

    @SuppressWarnings("unchecked")
    public T get(int i) { return i >= 0 && i < SLOTS ? (T) slots[i] : null; }

    public void set(int i, T stack) { if (i >= 0 && i < SLOTS) slots[i] = stack; }

    public List<PlayerInventory.Slotted<T>> save() {
        List<PlayerInventory.Slotted<T>> out = new ArrayList<>();
        for (int i = 0; i < SLOTS; i++) {
            T t = get(i);
            if (t != null) out.add(new PlayerInventory.Slotted<>(i, t));
        }
        return List.copyOf(out);
    }
}
