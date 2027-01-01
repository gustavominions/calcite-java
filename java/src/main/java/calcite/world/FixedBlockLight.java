package calcite.world;

import java.util.ArrayDeque;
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
        boolean stores(BlockPos pos);
        int level(BlockPos pos);
        void level(BlockPos pos, int value);
    }

    /** Return bedrock for missing chunk columns, and air above/below the loaded chunk bounds. */
    @FunctionalInterface public interface StateSource { int get(int x, int y, int z); }

    private record Work(long key, int level, int directions, boolean emission) {}
    public static final int MISSING_CHUNK_STATE = 88;
    private static final int ALL = 63;
    // Direction's 3D values: down, up, north, south, west, east.
    private static final int[] DX = {0, 0, 0, 0, -1, 1}, DY = {-1, 1, 0, 0, 0, 0}, DZ = {0, 0, -1, 1, 0, 0};
    private final LightStates states;
    private final StateSource blocks;
    private final Map<Section, NibbleLayer> tracked;
    private final Backing backing;
    private final Set<ChunkPos> lit = new HashSet<>();
    private final ArrayDeque<Work> dec,inc;
    private final LightPairQueue decPairs,incPairs;
    private final PendingChecks checks = new PendingChecks();

    public FixedBlockLight(LightStates states, StateSource blocks, Collection<Section> sections) {
        this(states,blocks,sections,false);
    }

    FixedBlockLight(LightStates states,StateSource blocks,Collection<Section> sections,boolean nativePairs){
        this(states,blocks,initialSections(sections),null,nativePairs);
    }

    FixedBlockLight(LightStates states, StateSource blocks, Backing dynamicBacking) {
        this(states,blocks,dynamicBacking,false);
    }

    FixedBlockLight(LightStates states,StateSource blocks,Backing dynamicBacking,boolean nativePairs){
        this(states,blocks,null,Objects.requireNonNull(dynamicBacking,"dynamic backing"),nativePairs);
    }

    private FixedBlockLight(LightStates states, StateSource blocks, Map<Section, NibbleLayer> tracked, Backing dynamic,boolean nativePairs) {
        dec=nativePairs?null:new ArrayDeque<>();inc=nativePairs?null:new ArrayDeque<>();
        decPairs=nativePairs?new LightPairQueue():null;incPairs=nativePairs?new LightPairQueue():null;
        this.states = Objects.requireNonNull(states, "light states");
        this.blocks = Objects.requireNonNull(blocks, "block state reader");
        this.tracked = tracked;
        if (dynamic != null) {
            backing = dynamic;
        } else {
            backing = new Backing() {
                public boolean stores(BlockPos pos) { return tracked.containsKey(section(pos)); }
                public int level(BlockPos pos) {
                    NibbleLayer data = tracked.get(section(pos));
                    return data == null ? 0 : data.get(pos.x() & 15, pos.y() & 15, pos.z() & 15);
                }
                public void level(BlockPos pos, int value) {
                    tracked.get(section(pos)).set(pos.x() & 15, pos.y() & 15, pos.z() & 15, value);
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
            if (!backing.stores(source)) continue;
            int emit = emission(source);
            if (emit > 0) enqueue(true,source.pack(),emit,ALL,true);
        }
    }

    /** Schedules a block check after the external state accessor was changed. */
    public void checkBlock(BlockPos pos) { checks.add(pos.pack()); }
    public boolean hasLightWork() { return !checks.isEmpty()||(decPairs==null?!dec.isEmpty()||!inc.isEmpty():!decPairs.isEmpty()||!incPairs.isEmpty()); }

    public int level(BlockPos pos) {
        return backing.level(pos);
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
        if(decPairs==null){
            while(!dec.isEmpty()){
                Work w=dec.removeFirst();decrease(w.key,w.level,w.directions);count++;
            }
            while(!inc.isEmpty()){
                Work w=inc.removeFirst();increase(w.key,w.level,w.directions,w.emission);count++;
            }
        }else{
            while(!decPairs.isEmpty()){
                decPairs.pop();long e=decPairs.entry();decrease(decPairs.node(),LightPairQueue.level(e),LightPairQueue.ways(e));count++;
            }
            decPairs.shrinkIfLarge();
            while(!incPairs.isEmpty()){
                incPairs.pop();long e=incPairs.entry();
                increase(incPairs.node(),LightPairQueue.level(e),LightPairQueue.ways(e),LightPairQueue.has(e,LightPairQueue.EMISSION));count++;
            }
            incPairs.shrinkIfLarge();
        }
        return count;
    }

    private void checkNode(long key) {
        BlockPos p = BlockPos.unpack(key);
        if (!backing.stores(p)) return;
        int emit = emission(p), was = level(p);
        if (emit < was) {
            level(p, 0);
            enqueue(false,key,was,ALL,false);
        } else {
            // Pull surviving light from all adjacent blocks into a newly transparent block.
            enqueue(false,key,1,ALL,false);
        }
        if (emit > 0) enqueue(true,key,emit,ALL,true);
    }

    private void decrease(long key,int fromLevel,int fromDirections) {
        BlockPos p = BlockPos.unpack(key);
        for (int dir = 0; dir < 6; dir++) {
            if ((fromDirections & 1 << dir) == 0) continue;
            BlockPos to = step(p, dir);
            if (!backing.stores(to)) continue;
            int old = level(to);
            if (old == 0) continue;
            int opposite = 1 << (dir ^ 1);
            if (old > fromLevel - 1) {
                enqueue(true,to.pack(),old,opposite,false);
                continue;
            }
            int emit = emission(to);
            level(to, 0);
            if (emit < old) enqueue(false,to.pack(),old,ALL^opposite,false);
            if (emit > 0) enqueue(true,to.pack(),emit,ALL,true);
        }
    }

    private void increase(long key,int fromLevel,int fromDirections,boolean fromEmission) {
        BlockPos p = BlockPos.unpack(key);
        int was = level(p);
        if (fromEmission && was < fromLevel) {
            level(p, fromLevel);
            was = fromLevel;
        }
        if (was != fromLevel || was <= 1) return;
        int sender = blocks.get(p.x(), p.y(), p.z());
        for (int dir = 0; dir < 6; dir++) {
            if ((fromDirections & 1 << dir) == 0) continue;
            BlockPos target = step(p, dir);
            if (!backing.stores(target)) continue;
            int previous = level(target);
            if (was - 1 <= previous) continue;
            int next = blocks.get(target.x(), target.y(), target.z());
            int after = was - Math.max(1, states.dampening(next));
            if (after <= previous || states.occluded(sender, next, dir)) continue;
            level(target, after);
            if (after > 1) enqueue(true,target.pack(),after,ALL^(1<<(dir^1)),false);
        }
    }

    private void enqueue(boolean increasing,long key,int level,int ways,boolean emission){
        if(decPairs==null)(increasing?inc:dec).addLast(new Work(key,level,ways,emission));
        else (increasing?incPairs:decPairs).push(key,LightPairQueue.entry(level,ways,emission?LightPairQueue.EMISSION:0));
    }

    private int emission(BlockPos p) {
        return lit.contains(p.chunk()) ? states.emission(blocks.get(p.x(), p.y(), p.z())) : 0;
    }

    private static Section section(BlockPos p) { return new Section(p.x() >> 4, p.y() >> 4, p.z() >> 4); }
    private void level(BlockPos p, int newLevel) { backing.level(p, newLevel); }

    private static BlockPos step(BlockPos p, int dir) {
        return new BlockPos(p.x() + DX[dir], p.y() + DY[dir], p.z() + DZ[dir]);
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
            if(size==0)return;
            if (hasZero) action.accept(0);
            for (int i = keys.length - 1; i >= 0; i--) if (keys[i] != 0) action.accept(keys[i]);
            if(keys.length==BASE)java.util.Arrays.fill(keys,0L);
            else keys = new long[BASE];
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
