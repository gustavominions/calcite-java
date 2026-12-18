package calcite.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.function.LongToIntFunction;

/**
 * Ordered fixed-point propagation for chunk loading, simulation and player distance graphs.
 * Port of upstream world/levels.calx. Each bucket is FIFO and each node examines neighbors
 * x first, then z; both orders are visible to callers observing changes to holders.
 * Each instance has one owner thread, as each upstream tracker does.
 */
public final class ChunkLevelTracker {
    public static final long SOURCE_CHUNK = 8053347149716602L;
    private static final int SETTLED = 255;

    public interface LevelStore {
        int level(long chunk);
        void setLevel(long chunk, int level);
    }

    private final int count;
    private final ArrayList<LinkedHashSet<Long>> queues;
    private final HashMap<Long, Integer> computed = new HashMap<>();
    private int first;

    public ChunkLevelTracker(int levels) {
        if (levels < 2 || levels > 253) throw new IllegalArgumentException("level count must be 2 through 253");
        count = levels;
        first = levels;
        queues = new ArrayList<>(levels);
        for (int i = 0; i < levels; i++) queues.add(new LinkedHashSet<>());
    }

    public boolean hasWork() { return first < count; }
    public int queueSize() { return computed.size(); }

    /** Set the source edge; no levels settle, and sources are not queried until runUpdates. */
    public void update(long chunk, int level, boolean onlyDecreased, LevelStore levels) {
        if (chunk == SOURCE_CHUNK) return;
        int at = levels.level(chunk), stored = stored(chunk);
        int found = onlyDecreased ? 0 : clamp(fromNeighbors(chunk, SOURCE_CHUNK, clamp(level), levels));
        checkEdge(chunk, level, at, stored, onlyDecreased, found);
    }

    /** Process at most budget queued nodes and return the unused part of that budget. */
    public int runUpdates(int budget, LevelStore levels, LongToIntFunction sources) {
        while (hasWork() && budget > 0) {
            budget--;
            long node = pop();
            int oldLevel = clamp(levels.level(node));
            Integer next = computed.remove(node);
            int newLevel = next == null ? SETTLED : next;
            if (newLevel < oldLevel) {
                levels.setLevel(node, newLevel);
                checkNeighbors(node, newLevel, true, levels, sources);
            } else if (newLevel > oldLevel) {
                int top = count - 1;
                levels.setLevel(node, top);
                if (newLevel != top) {
                    add(node, priority(top, newLevel));
                    computed.put(node, newLevel);
                }
                checkNeighbors(node, oldLevel, false, levels, sources);
            }
        }
        return budget;
    }

    private int clamp(int level) {
        return Math.max(0, Math.min(level, count - 1));
    }

    private int stored(long chunk) {
        return computed.getOrDefault(chunk, SETTLED);
    }

    private int priority(int level, int intended) {
        return Math.min(Math.min(level, intended), count - 1);
    }

    private void add(long node, int level) {
        queues.get(level).add(node);
        if (first > level) first = level;
    }

    private long pop() {
        var queue = queues.get(first);
        long node = queue.removeFirst();
        if (queue.isEmpty()) findFirst(count);
        return node;
    }

    private void remove(long node, int level, int upper) {
        var queue = queues.get(level);
        queue.remove(node);
        if (first == level && queue.isEmpty()) findFirst(upper);
    }

    private void findFirst(int upper) {
        int old = first;
        first = upper;
        for (int i = old + 1; i < upper; i++) {
            if (!queues.get(i).isEmpty()) {
                first = i;
                return;
            }
        }
    }

    private void checkEdge(long node, int fromLevel, int toLevel, int stored, boolean onlyDecreased, int found) {
        int at = clamp(toLevel);
        boolean settled = stored == SETTLED;
        int old = settled ? at : stored;
        int next = onlyDecreased ? Math.min(old, clamp(fromLevel)) : found;
        int oldPriority = priority(at, old);
        if (at != next) {
            int nextPriority = priority(at, next);
            if (oldPriority != nextPriority && !settled) remove(node, oldPriority, nextPriority);
            add(node, nextPriority);
            computed.put(node, next);
        } else if (!settled) {
            remove(node, oldPriority, count);
            computed.remove(node);
        }
    }

    private void checkNeighbors(long from, int level, boolean onlyDecreased, LevelStore levels, LongToIntFunction sources) {
        if (onlyDecreased && level >= count - 2) return;
        int x = (int) from, z = (int)(from >> 32);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                long to = pack(x + dx, z + dz);
                if (to != from) checkNeighbor(from, to, level, onlyDecreased, levels, sources);
            }
        }
    }

    private void checkNeighbor(long from, long to, int level, boolean onlyDecreased,
                               LevelStore levels, LongToIntFunction sources) {
        int stored = stored(to), fromLevel = clamp(level + 1);
        if (onlyDecreased) {
            if (to != SOURCE_CHUNK) checkEdge(to, fromLevel, levels.level(to), stored, true, 0);
            return;
        }
        boolean settled = stored == SETTLED;
        int old = settled ? clamp(levels.level(to)) : stored;
        if (fromLevel != old || to == SOURCE_CHUNK) return;
        int toLevel = settled ? old : levels.level(to);
        int top = count - 1;
        int found = fromNeighbors(to, from, top, levels);
        if (found > 0) found = Math.min(found, sources.applyAsInt(to));
        checkEdge(to, top, toLevel, stored, false, clamp(found));
    }

    private static int fromNeighbors(long node, long parent, int known, LevelStore levels) {
        int lowest = known;
        int x = (int)node, z = (int)(node >> 32);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                long candidate = pack(x + dx, z + dz);
                if (candidate != node && candidate != SOURCE_CHUNK && candidate != parent) {
                    lowest = Math.min(lowest, levels.level(candidate) + 1);
                    if (lowest <= 0) return lowest;
                }
            }
        }
        return lowest;
    }

    static long pack(int x, int z) {
        return Integer.toUnsignedLong(x) | ((long) z << 32);
    }
}
