package calcite.world;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongConsumer;

/**
 * Pinned 26.4.1 block-light queue propagation over a fixed set of tracked sections.
 * The owning light service supplies current block states and section geometry. Loading/removing
 * tracked sections, queued saved layers and lighting notifications are outside this bounded port.
 */
public final class FixedBlockLight {
    public record Section(int x, int y, int z) {}

    interface Backing {
        int levelIfPresent(int x, int y, int z);
        void level(int x, int y, int z, int value);
    }

    /** Return bedrock for missing chunk columns, and air above/below the loaded chunk bounds. */
    @FunctionalInterface public interface StateSource { int get(int x, int y, int z); }

    public static final int MISSING_CHUNK_STATE = 88;
    private static final int ALL = 63;
    // Direction's 3D values: down, up, north, south, west, east.
    private static final int[] DX = {0, 0, 0, 0, -1, 1}, DY = {-1, 1, 0, 0, 0, 0}, DZ = {0, 0, -1, 1, 0, 0};
    private final LightStates states;
    private final StateSource blocks;
    private final Map<Section, NibbleLayer> tracked;
    private final Backing backing;
    private final Set<ChunkPos> lit = new HashSet<>();
    private final LightWorkQueue dec = new LightWorkQueue(), inc = new LightWorkQueue();
    private final PendingChecks checks = new PendingChecks();

    public FixedBlockLight(LightStates states, StateSource blocks, Collection<Section> sections) {
        this(states, blocks, initialSections(sections), null);
    }

    FixedBlockLight(LightStates states, StateSource blocks, Backing dynamicBacking) {
        this(states, blocks, null, Objects.requireNonNull(dynamicBacking, "dynamic backing"));
    }

    private FixedBlockLight(LightStates states, StateSource blocks, Map<Section, NibbleLayer> tracked, Backing dynamic) {
        this.states = Objects.requireNonNull(states, "light states");
        this.blocks = Objects.requireNonNull(blocks, "block state reader");
        this.tracked = tracked;
        if (dynamic != null) {
            backing = dynamic;
        } else {
            backing = new Backing() {
                public int levelIfPresent(int x, int y, int z) {
                    NibbleLayer data = tracked.get(new Section(x >> 4, y >> 4, z >> 4));
                    return data == null ? -1 : data.get(x & 15, y & 15, z & 15);
                }
                public void level(int x, int y, int z, int value) {
                    tracked.get(new Section(x >> 4, y >> 4, z >> 4)).set(x & 15, y & 15, z & 15, value);
                }
            };
        }
    }

    private static Map<Section,NibbleLayer> initialSections(Collection<Section> sections) {
        var values = new HashMap<Section,NibbleLayer>();
        for (Section section : sections) values.put(Objects.requireNonNull(section, "section"), new NibbleLayer(0));
        return values;
    }

    public void setLightEnabled(ChunkPos column, boolean enabled) {
        Objects.requireNonNull(column, "column");
        if (enabled) lit.add(column);
        else lit.remove(column);
    }

    public boolean lightEnabled(ChunkPos column) { return lit.contains(column); }

    /**
     * Enqueues known emitters from an active source chunk in the original caller's Y/Z/X order.
     * The set of tracked sections and source blocks must stay fixed during each drain.
     */
    public void propagateLightSources(ChunkPos column, Iterable<BlockPos> sources) {
        setLightEnabled(column, true);
        for (BlockPos source : sources) {
            if (!source.chunk().equals(column)) throw new IllegalArgumentException("source is not in the chunk");
            if (backing.levelIfPresent(source.x(), source.y(), source.z()) < 0) continue;
            int emit = emission(source);
            if (emit > 0) inc.add(source.pack(), emit, ALL, true);
        }
    }

    /** Schedules a block check after the external state accessor was changed. */
    public void checkBlock(BlockPos pos) { checks.add(pos.pack()); }
    public boolean hasLightWork() { return !checks.isEmpty() || !dec.isEmpty() || !inc.isEmpty(); }

    public int level(BlockPos pos) {
        return Math.max(0, backing.levelIfPresent(pos.x(), pos.y(), pos.z()));
    }

    public Optional<NibbleLayer> snapshot(Section section) {
        if (tracked == null) throw new IllegalStateException("dynamic light snapshots belong to its layer store");
        var layer = tracked.get(section);
        return layer == null ? Optional.empty() : Optional.of(layer.copy());
    }

    /** Checks queued nodes then runs every decrease before increases, returning dequeued count. */
    public int runUpdates() {
        checks.drain(this::checkNode);
        int count = 0;
        while (!dec.isEmpty()) { decrease(dec.firstPosition(), dec.removeFirstWork()); count++; }
        while (!inc.isEmpty()) { increase(inc.firstPosition(), inc.removeFirstWork()); count++; }
        return count;
    }

    private void checkNode(long key) {
        int x = BlockPos.x(key), y = BlockPos.y(key), z = BlockPos.z(key);
        int was = backing.levelIfPresent(x, y, z);
        if (was < 0) return;
        int emit = emission(x, y, z);
        if (emit < was) {
            backing.level(x, y, z, 0);
            dec.add(key, was, ALL, false);
        } else {
            // Pull surviving light from all adjacent blocks into a newly transparent block.
            dec.add(key, 1, ALL, false);
        }
        if (emit > 0) inc.add(key, emit, ALL, true);
    }

    private void decrease(long position, int work) {
        int x = BlockPos.x(position), y = BlockPos.y(position), z = BlockPos.z(position);
        int level = work & 15, directions = (work >>> 4) & ALL;
        for (int dir = 0; dir < 6; dir++) {
            if ((directions & 1 << dir) == 0) continue;
            int tx = x + DX[dir], ty = y + DY[dir], tz = z + DZ[dir];
            int old = backing.levelIfPresent(tx, ty, tz);
            if (old <= 0) continue;
            int opposite = 1 << (dir ^ 1);
            if (old > level - 1) {
                inc.add(BlockPos.pack(tx, ty, tz), old, opposite, false);
                continue;
            }
            int emit = emission(tx, ty, tz);
            backing.level(tx, ty, tz, 0);
            if (emit < old) dec.add(BlockPos.pack(tx, ty, tz), old, ALL ^ opposite, false);
            if (emit > 0) inc.add(BlockPos.pack(tx, ty, tz), emit, ALL, true);
        }
    }

    private void increase(long position, int work) {
        int x = BlockPos.x(position), y = BlockPos.y(position), z = BlockPos.z(position);
        int level = work & 15, directions = (work >>> 4) & ALL;
        int was = Math.max(0, backing.levelIfPresent(x, y, z));
        if ((work & 1 << 10) != 0 && was < level) {
            backing.level(x, y, z, level);
            was = level;
        }
        if (was != level || was <= 1) return;
        int sender = blocks.get(x, y, z);
        for (int dir = 0; dir < 6; dir++) {
            if ((directions & 1 << dir) == 0) continue;
            int tx = x + DX[dir], ty = y + DY[dir], tz = z + DZ[dir];
            int previous = backing.levelIfPresent(tx, ty, tz);
            if (previous < 0 || was - 1 <= previous) continue;
            int next = blocks.get(tx, ty, tz);
            int after = was - Math.max(1, states.dampening(next));
            if (after <= previous || states.occluded(sender, next, dir)) continue;
            backing.level(tx, ty, tz, after);
            if (after > 1) inc.add(BlockPos.pack(tx, ty, tz), after, ALL ^ (1 << (dir ^ 1)), false);
        }
    }

    private int emission(BlockPos p) { return emission(p.x(), p.y(), p.z()); }

    private int emission(int x, int y, int z) {
        return lit.contains(new ChunkPos(x >> 4, z >> 4)) ? states.emission(blocks.get(x, y, z)) : 0;
    }

    /**
     * Vanilla uses a long open set at load factor 0.5. Its reverse-table iteration determines
     * check order for a batched tick and therefore the number of dequeued entries.
     */
    static final class PendingChecks {
        private static final int BASE = 1024;
        private long[] keys = new long[BASE];
        private boolean hasZero;
        private int size;

        boolean isEmpty() { return size == 0; }

        void add(long value) {
            if (value == 0) {
                if (hasZero) return;
                hasZero = true;
            } else {
                int at = slot(keys, value);
                if (keys[at] == value) return;
                keys[at] = value;
            }
            if (size++ >= keys.length / 2) {
                var old = keys;
                keys = new long[keys.length * 2];
                for (int i = old.length - 1; i >= 0; i--)
                    if (old[i] != 0) keys[slot(keys, old[i])] = old[i];
            }
        }

        void drain(LongConsumer action) {
            if (size == 0) return;
            if (hasZero) action.accept(0);
            for (int i = keys.length - 1; i >= 0; i--) if (keys[i] != 0) action.accept(keys[i]);
            keys = new long[BASE];
            hasZero = false;
            size = 0;
        }

        private static int slot(long[] keys, long value) {
            long h = value * -7046029254386353131L;
            h ^= h >>> 32;
            h ^= h >>> 16;
            int mask = keys.length - 1;
            int at = (int) h & mask;
            while (keys[at] != 0 && keys[at] != value) at = (at + 1) & mask;
            return at;
        }
    }
}
