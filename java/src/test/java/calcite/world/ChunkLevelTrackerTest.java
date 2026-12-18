package calcite.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.SplittableRandom;

public final class ChunkLevelTrackerTest {
    private ChunkLevelTrackerTest() {}

    public static void main(String[] args) {
        checkOrderAndRemoval();
        checkPrimitiveMapChurn();
        System.out.println("Chunk levels: FIFO ties, deferred propagation, remove/recompute, sentinel and primitive-map churn passed");
    }

    private static void checkOrderAndRemoval() {
        var tracker = new ChunkLevelTracker(5);
        var live = new HashMap<Long, Integer>();
        var trace = new ArrayList<Long>();
        var levels = new ChunkLevelTracker.LevelStore() {
            @Override public int level(long at) { return live.getOrDefault(at, 4); }
            @Override public void setLevel(long at, int level) {
                trace.add(at);
                if (level == 4) live.remove(at); else live.put(at, level);
            }
        };
        long center = ChunkLevelTracker.pack(0, 0);
        tracker.update(ChunkLevelTracker.SOURCE_CHUNK, 0, true, levels);
        check(!tracker.hasWork(), "sentinel is not a graph node");
        tracker.update(center, 2, true, levels);
        check(tracker.queueSize() == 1 && trace.isEmpty(), "update queues but does not settle");
        check(tracker.runUpdates(-7, levels, n -> 2) == -7 && trace.isEmpty(), "negative budget preserved");
        check(tracker.runUpdates(1, levels, n -> n == center ? 2 : 4) == 0, "first budget consumed");
        check(tracker.queueSize() == 8 && trace.equals(List.of(center)), "source then eight neighbors");
        check(tracker.runUpdates(20, levels, n -> n == center ? 2 : 4) == 12, "equal neighbors all settled");
        var want = new ArrayList<Long>();
        want.add(center);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            if (x != 0 || z != 0) want.add(ChunkLevelTracker.pack(x, z));
        }
        check(trace.equals(want) && !tracker.hasWork(), "x-first z-second FIFO order");
        tracker.update(center, 4, false, levels);
        check(tracker.runUpdates(20, levels, n -> 4) == 11, "all nine levels raised");
        check(live.isEmpty() && !tracker.hasWork(), "unreachable levels removed");
    }

    private static void checkPrimitiveMapChurn() {
        var map = new LongLevelMap();
        var mirror = new HashMap<Long, Integer>();
        var prng = new SplittableRandom(0xC41C17E);
        for (int i = 0; i < 12000; i++) {
            long key = prng.nextLong(-1200, 1201);
            if ((i & 7) < 5) {
                int n = prng.nextInt();
                map.put(key, n);
                mirror.put(key, n);
            } else {
                map.remove(key);
                mirror.remove(key);
            }
            check(map.size() == mirror.size(), "map size after churn");
            check(map.getOrDefault(key, 99) == mirror.getOrDefault(key, 99), "map value after churn");
        }
        for (long key = -1200; key <= 1200; key++) {
            if (key % 3 != 0) {
                map.remove(key);
                mirror.remove(key);
            }
        }
        map.put(0, Integer.MIN_VALUE);
        mirror.put(0L, Integer.MIN_VALUE);
        var actual = new HashMap<Long, Integer>();
        var order = new ArrayList<Long>();
        map.forEach((key, value) -> {
            order.add(key);
            check(actual.put(key, value) == null, "iteration returns each key once");
        });
        check(order.getFirst() == 0L && mirror.equals(actual), "zero sentinel first and exact entries");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
