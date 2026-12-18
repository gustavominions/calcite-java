package calcite.world;

/**
 * Minimal primitive long-to-int table for chunk levels. The map's observable iteration order
 * matches the pinned OpenHashMap: separate zero-key slot, then descending table positions.
 */
final class LongLevelMap {
    static final int INITIAL_CAPACITY = 32; // expected 16 entries at 0.75 default load
    private static final int MAX_CAPACITY = 1 << 24;
    private long[] keys = new long[INITIAL_CAPACITY];
    private int[] values = new int[INITIAL_CAPACITY];
    private int size;
    private boolean hasZero;
    private int zeroValue;

    @FunctionalInterface
    interface Visit { void accept(long key, int value); }

    int size() { return size; }

    int getOrDefault(long key, int fallback) {
        if (key == 0) return hasZero ? zeroValue : fallback;
        int at = find(key);
        return at >= 0 ? values[at] : fallback;
    }

    void put(long key, int value) {
        if (key == 0) {
            zeroValue = value;
            if (hasZero) return;
            requireCapacity();
            hasZero = true;
        } else {
            int at = find(key);
            if (at >= 0) {
                values[at] = value;
                return;
            }
            requireCapacity();
            at = ~at;
            keys[at] = key;
            values[at] = value;
        }
        if (size++ >= maxFill(keys.length)) grow();
    }

    void remove(long key) {
        if (key == 0) {
            if (!hasZero) return;
            hasZero = false;
        } else {
            int at = find(key);
            if (at < 0) return;
            shift(at);
        }
        size--;
        if (keys.length > INITIAL_CAPACITY && size < maxFill(keys.length) / 4) rehash(keys.length / 2);
    }

    void forEach(Visit visit) {
        if (hasZero) visit.accept(0L, zeroValue);
        for (int i = keys.length - 1; i >= 0; i--) {
            if (keys[i] != 0) visit.accept(keys[i], values[i]);
        }
    }

    private static int hash(long key) {
        long h = key * 0x9E3779B97F4A7C15L;
        h ^= h >>> 32;
        return (int) (h ^ (h >>> 16));
    }

    private static int maxFill(int capacity) {
        return Math.min(capacity - 1, (int) ((capacity * 3L + 3) / 4));
    }

    private int find(long key) {
        int mask = keys.length - 1;
        int at = hash(key) & mask;
        while (keys[at] != 0) {
            if (keys[at] == key) return at;
            at = (at + 1) & mask;
        }
        return ~at;
    }

    private void shift(int hole) {
        int mask = keys.length - 1, at = hole;
        for (;;) {
            int previous = at;
            long key;
            for (;;) {
                at = (at + 1) & mask;
                key = keys[at];
                if (key == 0) {
                    keys[previous] = 0;
                    return;
                }
                int home = hash(key) & mask;
                if (previous <= at ? previous >= home || home > at : previous >= home && home > at) break;
            }
            keys[previous] = key;
            values[previous] = values[at];
        }
    }

    private void requireCapacity() {
        if (keys.length >= MAX_CAPACITY && size >= maxFill(keys.length)) {
            throw new IllegalStateException("chunk level map capacity exceeded");
        }
    }

    private void grow() {
        int capacity = keys.length;
        do {
            if (capacity >= MAX_CAPACITY) throw new IllegalStateException("chunk level map capacity exceeded");
            capacity <<= 1;
        } while ((size + 1L) * 4 > capacity * 3L);
        rehash(capacity);
    }

    private void rehash(int capacity) {
        long[] nextKeys = new long[capacity];
        int[] nextValues = new int[capacity];
        int mask = capacity - 1;
        for (int i = keys.length - 1; i >= 0; i--) {
            long key = keys[i];
            if (key == 0) continue;
            int at = hash(key) & mask;
            while (nextKeys[at] != 0) at = (at + 1) & mask;
            nextKeys[at] = key;
            nextValues[at] = values[i];
        }
        keys = nextKeys;
        values = nextValues;
    }
}
