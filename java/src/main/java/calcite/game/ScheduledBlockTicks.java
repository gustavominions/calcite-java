package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Per-level loaded chunk scheduler translated from world/ticks.calx. Instantiate separately
 * for block and fluid ticks. This is region-owner-thread confined; the caller executes drained
 * callbacks. Cross-container ties follow the fastutil-compatible table used by vanilla.
 */
public final class ScheduledBlockTicks {
    private static int compareIntra(Tick a, Tick b) {
        int p = Integer.compare(a.priority(), b.priority());
        return p != 0 ? p : Long.compare(a.order(), b.order());
    }
    private static final Comparator<Tick> DRAIN_ORDER = (a, b) -> {
        int t = Long.compare(a.trigger(), b.trigger());
        return t != 0 ? t : compareIntra(a, b);
    };
    private static final Comparator<Due> DUE_ORDER = (a, b) -> compareIntra(a.head, b.head);

    public record Saved(int kind, BlockPos position, int delay, int priority) {
        public Saved { Objects.requireNonNull(position); }
    }

    public record Tick(int kind, BlockPos position, long trigger, int priority, long order) {
        public Tick { Objects.requireNonNull(position); }
        public Saved save(long time) { return new Saved(kind, position, (int) (trigger - time), priority); }
        private Place place() { return new Place(kind, position); }
    }

    public record Owned(ChunkPos chunk, Tick tick) {}
    private record Place(int kind, BlockPos position) {}
    private static final class Due {
        final ChunkPos chunk;
        final Container container;
        Tick head;

        Due(ChunkPos chunk, Container container, Tick head) {
            this.chunk = chunk;
            this.container = container;
            this.head = head;
        }

    }

    private static final class Container {
        private final PriorityQueue<Tick> queue = new PriorityQueue<>(DRAIN_ORDER);
        private final Set<Place> places = new HashSet<>();
        private List<Saved> pending;

        private Container(List<Saved> pending) {
            this.pending = List.copyOf(pending);
            for (Saved saved : pending) places.add(new Place(saved.kind(), saved.position()));
        }

        private Tick poll() {
            Tick n = queue.poll();
            if (n != null) places.remove(n.place());
            return n;
        }

        private List<Saved> save(long time) {
            var out = new ArrayList<>(pending);
            var ticks = new ArrayList<>(queue);
            ticks.sort(Comparator.comparingLong(Tick::order));
            for (Tick t : ticks) out.add(t.save(time));
            return List.copyOf(out);
        }
    }

    // Hash the coordinates independently: boxed packed longs hash (x ^ z), so entire
    // chunk diagonals land in the same bucket around spawn.
    private final Map<ChunkPos, Container> containers = new HashMap<>();
    private final ChunkTickTable next = new ChunkTickTable();
    // A conservative bound; unloading a chunk can leave it stale until the next scan.
    private long earliestPossible = Long.MAX_VALUE;
    private final Set<Long> stalled = new HashSet<>();

    public void register(ChunkPos chunk) { register(chunk, List.of()); }

    public void register(ChunkPos chunk, List<Saved> saved) {
        containers.put(Objects.requireNonNull(chunk), new Container(saved));
    }

    public Optional<List<Saved>> unload(ChunkPos chunk, long time) {
        long key = chunk.pack();
        next.remove(key);
        stalled.remove(key);
        Container gone = containers.remove(chunk);
        return gone == null ? Optional.empty() : Optional.of(gone.save(time));
    }

    public boolean loaded(ChunkPos chunk) { return containers.containsKey(Objects.requireNonNull(chunk)); }

    /** Pending saved delays take effect at first tick, not at chunk registration. */
    public void unpack(ChunkPos chunk, long gameTime) {
        long key = chunk.pack();
        Container c = containers.get(chunk);
        if (c == null || c.pending.isEmpty()) return;
        long order = -((long) c.pending.size());
        for (Saved n : c.pending) {
            var tick = new Tick(n.kind(), n.position(), gameTime + n.delay(), n.priority(), order++);
            c.queue.add(tick);
            if (tick.equals(c.queue.peek())) noteNext(key, tick.trigger());
        }
        c.pending = List.of();
    }

    /** False if the destination chunk is unloaded; duplicates otherwise leave the prior tick intact. */
    public boolean schedule(Tick tick) {
        ChunkPos chunk = tick.position().chunk();
        Container c = containers.get(chunk);
        if (c == null) return false;
        if (c.places.add(tick.place())) {
            c.queue.add(tick);
            if (tick.equals(c.queue.peek())) noteNext(chunk.pack(), tick.trigger());
        }
        return true;
    }

    public boolean has(int kind, BlockPos position) {
        Container c = containers.get(position.chunk());
        return c != null && c.places.contains(new Place(kind, position));
    }

    public int count(ChunkPos chunk) {
        Container c = containers.get(Objects.requireNonNull(chunk));
        return c == null ? 0 : c.pending.size() + c.queue.size();
    }

    public long count() {
        long count = 0;
        for (Container c : containers.values()) count += (long) c.pending.size() + c.queue.size();
        return count;
    }

    public Optional<List<Saved>> save(ChunkPos chunk, long time) {
        Container c = containers.get(Objects.requireNonNull(chunk));
        return c == null ? Optional.empty() : Optional.of(c.save(time));
    }

    /** Snapshot in hash-table traversal order, as observed by the rig's dump. */
    public List<Map.Entry<Long, Long>> nextTicks() {
        return next.entrySet().stream().map(e -> Map.entry(e.getKey(), e.getValue())).toList();
    }

    /** Snapshot in Java heap-array order (not sorted), as exposed by LevelChunkTicks.getAll(). */
    public List<Tick> scheduled(ChunkPos chunk) {
        var c = containers.get(Objects.requireNonNull(chunk));
        return c == null ? List.of() : List.copyOf(c.queue);
    }

    public List<ChunkPos> due(long time) {
        List<ChunkPos> chunks = new ArrayList<>();
        for (long key : next.keySet().stream().sorted().toList()) {
            Container c = containers.get(ChunkPos.unpack(key));
            if (next.get(key) <= time && c != null && c.queue.peek() != null && c.queue.peek().trigger() <= time) {
                chunks.add(ChunkPos.unpack(key));
            }
        }
        return List.copyOf(chunks);
    }

    /** Recheck this chunk on the next pass, for example when it enters block-ticking range. */
    public void wakeStalled(ChunkPos chunk) {
        if (stalled.remove(chunk.pack())) earliestPossible = Long.MIN_VALUE;
    }

    /** Check all due chunks against current readiness. Results retain the owning container. */
    public List<Owned> collect(long time, int limit, Set<ChunkPos> ticking) {
        return collect(time, limit, ticking, true);
    }

    /** Recheck stalled chunks only when readiness changes, not just when their region changes. */
    public List<Owned> collect(long time, int limit, Set<ChunkPos> ticking, boolean recheckStalled) {
        if (limit < 0) throw new IllegalArgumentException("negative tick limit");
        Objects.requireNonNull(ticking, "ticking");
        if (recheckStalled && !stalled.isEmpty()) {
            stalled.clear();
            earliestPossible = Long.MIN_VALUE;
        }
        if (earliestPossible > time || next.isEmpty()) return List.of();
        PriorityQueue<Due> due = null;
        var entries = next.cursor();
        long earliestRemaining = Long.MAX_VALUE;
        while (entries.advance()) {
            long key = entries.key(), trigger = entries.value();
            // A stalled head cannot fire until wakeStalled, noteNext or a readiness recheck.
            if (stalled.contains(key)) continue;
            if (trigger > time) {
                earliestRemaining = Math.min(earliestRemaining, trigger);
                continue;
            }
            ChunkPos chunk = ChunkPos.unpack(key);
            Container c = containers.get(chunk);
            Tick n = c == null ? null : c.queue.peek();
            if (n == null) entries.remove();
            else if (n.trigger() > time) {
                entries.setValue(n.trigger());
                earliestRemaining = Math.min(earliestRemaining, n.trigger());
            } else if (ticking.contains(chunk)) {
                if (due == null) due = new PriorityQueue<>(DUE_ORDER);
                due.add(new Due(chunk, c, n));
                entries.remove();
            } else stalled.add(key);
        }
        earliestPossible = earliestRemaining;
        if (due == null) return List.of();

        List<Owned> out = new ArrayList<>();
        while (out.size() < limit && !due.isEmpty()) {
            Due work = due.remove();
            ChunkPos chunk = work.chunk;
            Container c = work.container;
            out.add(new Owned(chunk, c.poll()));
            Due other = due.peek();
            Tick n = c.queue.peek();
            while (out.size() < limit && n != null && n.trigger() <= time
                    && (other == null || compareIntra(n, other.head) <= 0)) {
                out.add(new Owned(chunk, c.poll()));
                n = c.queue.peek();
            }
            if (n == null) continue;
            if (out.size() < limit && n.trigger() <= time) {
                work.head = n; // Work is no longer part of the heap.
                due.add(work);
            } else noteByPosition(n);
        }
        for (Due d : due) noteByPosition(d.head);
        return List.copyOf(out);
    }

    private void noteByPosition(Tick n) {
        // Upstream records this by tick position, not by the owning saved chunk.
        noteNext(n.position().chunk().pack(), n.trigger());
    }

    private void noteNext(long key, long trigger) {
        next.put(key, trigger);
        earliestPossible = Math.min(earliestPossible, trigger);
        stalled.remove(key);
    }

    public List<Tick> inArea(BlockPos min, BlockPos max) {
        var out = new ArrayList<Tick>();
        visitArea(min, max, chunk -> {
            Container c = containers.get(chunk);
            for (Tick t : c.queue) if (inside(t.position(), min, max)) out.add(t);
        });
        return List.copyOf(out);
    }

    public void clearArea(BlockPos min, BlockPos max) {
        visitArea(min, max, chunk -> {
            Container c = containers.get(chunk);
            Tick before = c.queue.peek();
            // PriorityQueue.removeIf repairs the heap once, rather than while its iterator advances.
            c.queue.removeIf(t -> {
                if (!inside(t.position(), min, max)) return false;
                c.places.remove(t.place());
                return true;
            });
            Tick after = c.queue.peek();
            if (Objects.equals(before, after)) return;
            if (after == null) {
                next.remove(chunk.pack());
                stalled.remove(chunk.pack());
            } else noteNext(chunk.pack(), after.trigger());
        });
    }

    private void visitArea(BlockPos min, BlockPos max, Consumer<ChunkPos> consumer) {
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) return;
        ChunkPos first = min.chunk(), last = max.chunk();
        List<ChunkPos> selected = new ArrayList<>();
        for (ChunkPos c : containers.keySet()) {
            if (c.x() >= first.x() && c.x() <= last.x() && c.z() >= first.z() && c.z() <= last.z()) selected.add(c);
        }
        selected.sort(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z));
        for (ChunkPos c : selected) consumer.accept(c);
    }

    private static boolean inside(BlockPos p, BlockPos min, BlockPos max) {
        return p.x() >= min.x() && p.x() <= max.x() && p.y() >= min.y() && p.y() <= max.y()
                && p.z() >= min.z() && p.z() <= max.z();
    }

    public void scheduleMoved(List<Tick> ticks, int dx, int dy, int dz) {
        if (ticks.isEmpty()) return;
        long low = ticks.getFirst().order(), high = low;
        for (Tick t : ticks) {
            low = Math.min(low, t.order());
            high = Math.max(high, t.order());
        }
        for (Tick t : ticks) schedule(new Tick(t.kind(), t.position().offset(dx, dy, dz),
                t.trigger(), t.priority(), t.order() - low + high + 1));
    }
}
