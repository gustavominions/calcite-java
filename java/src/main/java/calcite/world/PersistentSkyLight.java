package calcite.world;

import calcite.world.LightSectionTopology.Section;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static calcite.world.LightStates.*;

/**
 * Sky source and indirect attenuation queues over dynamic nibble layers. A region owner supplies
 * current block states and the chunk's direct-source thresholds, and serializes all mutations.
 */
public final class PersistentSkyLight {
    @FunctionalInterface public interface SourceChunks {
        /** The initialized per-column source thresholds, or null when the chunk is absent. */
        SkyLightSources get(ChunkPos pos);
    }

    public record Run(int drainedEntries, BlockLightLayerStore.Publication publication) {}
    private record Work(long key, int level, int ways, boolean virtualAir) {}
    private static final int ALL = 63, WITHOUT_UP = ALL ^ (1 << UP);
    private static final int[] DX = {0, 0, 0, 0, -1, 1},
            DY = {-1, 1, 0, 0, 0, 0}, DZ = {0, 0, -1, 1, 0, 0};
    private final LightStates states;
    private final FixedBlockLight.StateSource blocks;
    private final SourceChunks chunks;
    private final boolean nativeSeedPass;
    private final SkyLightLayerStore store = new SkyLightLayerStore();
    private final FixedBlockLight.PendingChecks checks = new FixedBlockLight.PendingChecks();
    private final ArrayDeque<Work> decreases,increases;
    private final LightPairQueue decreasePairs,increasePairs;

    public PersistentSkyLight(LightStates states, FixedBlockLight.StateSource blocks, SourceChunks chunks) {
        this(states,blocks,chunks,false);
    }

    /** Detached comparison of the same held engine with its native
     * source-seeding implementation; no default owner change yet. */
    PersistentSkyLight(LightStates states, FixedBlockLight.StateSource blocks, SourceChunks chunks,boolean nativeSeedPass) {
        this(states,blocks,chunks,nativeSeedPass,false);
    }

    PersistentSkyLight(LightStates states,FixedBlockLight.StateSource blocks,SourceChunks chunks,boolean nativeSeedPass,boolean nativePairs){
        this.nativeSeedPass=nativeSeedPass;
        decreases=nativePairs?null:new ArrayDeque<>();increases=nativePairs?null:new ArrayDeque<>();
        decreasePairs=nativePairs?new LightPairQueue():null;increasePairs=nativePairs?new LightPairQueue():null;
        this.states = Objects.requireNonNull(states, "light states");
        this.blocks = Objects.requireNonNull(blocks, "block states");
        this.chunks = Objects.requireNonNull(chunks, "sky-source chunks");
    }

    public void updateSectionStatus(Section section, boolean empty) { store.updateSectionStatus(section, empty); }
    void updateSectionStatus(Section section,boolean empty,boolean leaving){store.updateSectionStatus(section,empty,leaving);}
    void setGoesOn(boolean enabled){store.setGoesOn(enabled);}
    void setHere(ChunkPos chunk,boolean present){store.setHere(chunk,present);}
    Optional<NibbleLayer> dataForSave(Section section){return store.dataForSave(section);}
    public void queueSectionData(Section section, NibbleLayer data) { store.queueSectionData(section, data); }
    public void retainData(ChunkPos chunk, boolean retain) { store.retainData(chunk, retain); }
    public boolean lightEnabled(ChunkPos chunk) { return store.lightEnabled(chunk); }
    public void checkBlock(BlockPos position) { checks.add(position.pack()); }
    public int lightValue(BlockPos pos) { return store.visibleLevel(pos); }
    boolean visibleHorizontalRows(ChunkPos at,int first,int sections,byte[] rows){return store.visibleHorizontalRows(at,first,sections,rows);}
    public Optional<NibbleLayer> dataForPacket(Section section) { return store.dataForPacket(section); }
    public Set<Section> visibleSections() { return store.visibleSections(); }

    public boolean hasLightWork() {
        return !checks.isEmpty()||(decreasePairs==null?!decreases.isEmpty()||!increases.isEmpty():!decreasePairs.isEmpty()||!increasePairs.isEmpty())||store.hasPendingPublication();
    }

    /** Turning an enabled column on pre-fills originally empty sections above all source heights. */
    public void setLightEnabled(ChunkPos column, boolean enabled) {
        store.setLightEnabled(column, enabled);
        if (!enabled) return;
        SkyLightSources source = chunks.get(column);
        int highest = source == null ? Integer.MIN_VALUE : source.highestLowestSourceY();
        int low = Math.max(((highest - 1) >> 4) + 1, store.bottomSectionY());
        for (int y = store.topSectionY(column) - 1; y >= low; y--) {
            store.fillEmptyLayer(new Section(column.x(), y, column.z()), 15);
        }
    }

    /** Enables the column then adds direct level-15 sources in section/Y and local Z/X order. */
    public void propagateChunk(ChunkPos column) {
        if(nativeSeedPass)propagateChunkNative(column);
        else propagateChunkScalar(column);
    }

    private void propagateChunkScalar(ChunkPos column) {
        store.setLightEnabled(column, true);
        int bottom = store.bottomSectionY(), top = store.topSectionY(column);
        int minX = column.x() << 4, minZ = column.z() << 4;
        int[] around = null;
        for (int sy = top - 1; sy >= bottom; sy--) {
            var section = new Section(column.x(), sy, column.z());
            NibbleLayer layer = store.borrowedUpdatingLayerForWrite(section);
            if (layer == null) continue;
            if (around == null) {
                around = new int[324];
                for (int z = -1; z <= 16; z++) for (int x = -1; x <= 16; x++)
                    around[x + 1 + 18 * (z + 1)] = lowest(minX + x, minZ + z, Integer.MIN_VALUE);
            }
            int minY = sy << 4, maxY = minY + 15;
            boolean sourcesBelow = false;
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int index = x + 1 + 18 * (z + 1);
                int here = around[index];
                if (here > maxY) continue;
                int north = around[index - 18], south = around[index + 18];
                int west = around[index - 1], east = around[index + 1];
                int highestNeighbor = Math.max(Math.max(north, south), Math.max(west, east));
                for (int y = maxY; y >= Math.max(minY, here); y--) {
                    layer.set(x, y & 15, z, 15);
                    if (y != here && y >= highestNeighbor) continue;
                    int ways = (y == here ? 1 << DOWN : 0) | (y < north ? 1 << NORTH : 0)
                            | (y < south ? 1 << SOUTH : 0) | (y < west ? 1 << WEST : 0) | (y < east ? 1 << EAST : 0);
                    enqueue(true, new BlockPos(minX + x, y, minZ + z), 15, ways, false);
                }
                sourcesBelow |= here < minY;
            }
            if (!sourcesBelow) break;
        }
    }

    private void propagateChunkNative(ChunkPos column) {
        store.setLightEnabled(column, true);
        int bottom = store.bottomSectionY(), top = store.topSectionY(column);
        int minX = column.x() << 4, minZ = column.z() << 4;
        int[] around = null;
        int deepest = Integer.MIN_VALUE, maxAround = Integer.MIN_VALUE;
        for (int sy = top - 1; sy >= bottom; sy--) {
            var section = new Section(column.x(), sy, column.z());
            NibbleLayer layer = store.borrowedUpdatingLayerForWrite(section);
            if (layer == null) continue;
            if (around == null) {
                around = new int[324];
                for (int z = -1; z <= 16; z++) for (int x = -1; x <= 16; x++) {
                    int height = lowest(minX + x, minZ + z, Integer.MIN_VALUE);
                    around[x + 1 + 18 * (z + 1)] = height;
                    maxAround = Math.max(maxAround, height);
                    if (x >= 0 && x < 16 && z >= 0 && z < 16)
                        deepest = Math.max(deepest, height);
                }
            }
            int minY = sy << 4, maxY = minY + 15;
            // Native Engine.propagate_light_sources: first mark all the
            // direct sky cells, whole sections/planes where every column
            // has a source, then the remaining individual columns. Never
            // clear an existing indirect, saved or non-source nibble.
            if (deepest <= minY) {
                layer.fillWith(15);
            } else {
                int y = maxY;
                while (y >= minY && y >= deepest) {
                    layer.setSlice(y & 15, 15);
                    y--;
                }
                if (y >= minY) {
                    for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                        int low = Math.max(minY, around[x + 1 + 18 * (z + 1)]);
                        for (int at = y; at >= low; at--)
                            layer.set(x, at & 15, z, 15);
                    }
                }
            }
            // The marks above do not change which FIFO entries are
            // necessary. Skip the entirely under-source sections and in
            // a fully lit interior visit just the same 60 border cells
            // in Z/X order, rather than rediscovering no-op entries.
            boolean sourcesBelow;
            if (maxAround < minY) {
                sourcesBelow = true;
            } else if (deepest < minY) {
                sourcesBelow = true;
                for (int z = 0; z < 16; z++) {
                    if (z == 0 || z == 15) {
                        for (int x = 0; x < 16; x++)
                            pushSkyColumn(minX, minZ, x, z, minY, maxY, around);
                    } else {
                        pushSkyColumn(minX, minZ, 0, z, minY, maxY, around);
                        pushSkyColumn(minX, minZ, 15, z, minY, maxY, around);
                    }
                }
            } else {
                sourcesBelow = false;
                for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                    sourcesBelow |= pushSkyColumn(minX, minZ, x, z, minY, maxY, around);
            }
            if (!sourcesBelow) break;
        }
    }

    /** Native push_sky_column, FIFO path only (no Dial pruning).
     * Source entries start at the last level that can face a higher
     * neighbor, or simply the lowest downward edge in this section. */
    private boolean pushSkyColumn(int minX,int minZ,int x,int z,int minY,int maxY,int[] around) {
        int index=x+1+18*(z+1), here=around[index];
        if(here>maxY)return false;
        int north=around[index-18],south=around[index+18],west=around[index-1],east=around[index+1];
        int neighbor=Math.max(Math.max(north,south),Math.max(west,east)),low=Math.max(minY,here);
        if(neighbor>low){
            for(int y=Math.min(maxY,neighbor-1);y>=low;y--){
                int ways=(y==here?1<<DOWN:0)|(y<north?1<<NORTH:0)|(y<south?1<<SOUTH:0)
                        |(y<west?1<<WEST:0)|(y<east?1<<EAST:0);
                enqueue(true,new BlockPos(minX+x,y,minZ+z),15,ways,false);
            }
        }else if(here>=minY){
            enqueue(true,new BlockPos(minX+x,here,minZ+z),15,1<<DOWN,false);
        }
        return here<minY;
    }

    public Run runLightUpdates() {
        Set<ChunkPos> checked=store.hasSaveOnly()&&!checks.isEmpty()?new java.util.HashSet<>():null;
        if(checked==null)checks.drain(this::checkNode);
        else checks.drain(key->{checked.add(BlockPos.unpack(key).chunk());checkNode(key);});
        int count = 0;
        if(decreasePairs==null){
            while(!decreases.isEmpty()){
                Work w=decreases.removeFirst();decrease(w.key,w.level,w.ways);count++;
            }
            while(!increases.isEmpty()){
                Work w=increases.removeFirst();increase(w.key,w.level,w.ways,w.virtualAir);count++;
            }
        }else{
            while(!decreasePairs.isEmpty()){
                decreasePairs.pop();long e=decreasePairs.entry();
                decrease(decreasePairs.node(),LightPairQueue.level(e),LightPairQueue.ways(e));count++;
            }
            decreasePairs.shrinkIfLarge();
            while(!increasePairs.isEmpty()){
                increasePairs.pop();long e=increasePairs.entry();
                increase(increasePairs.node(),LightPairQueue.level(e),LightPairQueue.ways(e),LightPairQueue.has(e,LightPairQueue.EMPTY_SHAPE));count++;
            }
            increasePairs.shrinkIfLarge();
        }
        if(checked!=null)store.dropChangedSaveOnly(checked);
        return new Run(count, store.publish());
    }

    private void checkNode(long key) {
        BlockPos pos = BlockPos.unpack(key);
        int lowest = store.lightEnabled(pos.chunk()) ? lowest(pos.x(), pos.z(), Integer.MAX_VALUE) : Integer.MAX_VALUE;
        if (lowest != Integer.MAX_VALUE) {
            int bottom = store.bottomSectionY() << 4;
            removeSourcesBelow(pos.x(), pos.z(), lowest, bottom);
            addSourcesAbove(pos.x(), pos.z(), lowest, bottom);
        }
        if (!stores(pos)) return;
        if (pos.y() >= lowest) {
            enqueue(false, pos, 15, WITHOUT_UP, false);
            enqueue(true, pos, 15, WITHOUT_UP, false);
        } else {
            int old = store.storedLevel(pos);
            if (old > 0) store.setStoredLevel(pos, 0);
            enqueue(false, pos, Math.max(1, old), ALL, false);
        }
    }

    private void removeSourcesBelow(int x, int z, int threshold, int bottom) {
        if (threshold <= bottom) return;
        int start = threshold - 1;
        for (int sy = start >> 4; store.hasDataAtOrBelow(sy); sy--) {
            if (!store.stores(new Section(x >> 4, sy, z >> 4))) continue;
            int sectionBottom = sy << 4;
            for (int y = Math.min(sectionBottom + 15, start); y >= sectionBottom; y--) {
                var pos = new BlockPos(x, y, z);
                if (store.storedLevel(pos) != 15) return;
                store.setStoredLevel(pos, 0);
                enqueue(false, pos, 15, y == start ? ALL : WITHOUT_UP, false);
            }
        }
    }

    private void addSourcesAbove(int x, int z, int threshold, int bottom) {
        int neighbor = Math.max(Math.max(lowest(x - 1, z, Integer.MIN_VALUE), lowest(x + 1, z, Integer.MIN_VALUE)),
                Math.max(lowest(x, z - 1, Integer.MIN_VALUE), lowest(x, z + 1, Integer.MIN_VALUE)));
        int start = Math.max(threshold, bottom);
        int cx = x >> 4, cz = z >> 4;
        for (int sy = start >> 4;; sy++) {
            var section = new Section(cx, sy, cz);
            if (store.aboveData(section)) return;
            if (!store.stores(section)) continue;
            int sectionBottom = sy << 4;
            for (int y = Math.max(sectionBottom, start); y <= sectionBottom + 15; y++) {
                var pos = new BlockPos(x, y, z);
                if (store.storedLevel(pos) == 15) return;
                store.setStoredLevel(pos, 15);
                if (y == threshold || y < neighbor) enqueue(true, pos, 15, WITHOUT_UP, false);
            }
        }
    }

    private void decrease(long key,int fromLevel,int fromWays) {
        BlockPos p = BlockPos.unpack(key);
        int gap = countGapBelowEdge(p);
        for (int dir = 0; dir < 6; dir++) {
            if ((fromWays & 1 << dir) == 0) continue;
            BlockPos to = step(p, dir);
            if (!stores(to)) continue;
            int previous = store.storedLevel(to);
            if (previous == 0) continue;
            int opposite = 1 << (dir ^ 1);
            if (previous > fromLevel - 1) {
                enqueue(true, to, previous, opposite, false);
                continue;
            }
            store.setStoredLevel(to, 0);
            enqueue(false, to, previous, ALL ^ opposite, false);
            propagateFromGap(to, dir, previous, false, gap);
        }
    }

    private void increase(long key,int fromLevel,int fromWays,boolean virtualAir) {
        BlockPos p = BlockPos.unpack(key);
        int level = store.storedLevel(p);
        if (level != fromLevel || level <= 1) return;
        int gap = countGapBelowEdge(p);
        int sender = virtualAir ? 0 : state(p);
        for (int dir = 0; dir < 6; dir++) {
            if ((fromWays & 1 << dir) == 0) continue;
            BlockPos to = step(p, dir);
            if (!stores(to)) continue;
            int previous = store.storedLevel(to);
            if (level - 1 <= previous) continue;
            int receiver = state(to);
            int next = level - Math.max(1, states.dampening(receiver));
            if (next <= previous || states.occluded(sender, receiver, dir)) continue;
            store.setStoredLevel(to, next);
            if (next > 1) enqueue(true, to, next, ALL ^ (1 << (dir ^ 1)), false);
            propagateFromGap(to, dir, next, true, gap);
        }
    }

    private int countGapBelowEdge(BlockPos pos) {
        if ((pos.y() & 15) != 0 || ((pos.x() & 15) != 0 && (pos.x() & 15) != 15
                && (pos.z() & 15) != 0 && (pos.z() & 15) != 15)) return 0;
        int x = pos.x() >> 4, z = pos.z() >> 4, sy = pos.y() >> 4;
        int count = 0, at = sy - 1;
        while (store.hasDataAtOrBelow(at) && !store.stores(new Section(x, at, z))) {
            count++;
            at--;
        }
        return count;
    }

    private void propagateFromGap(BlockPos target, int dir, int level, boolean increase, int gap) {
        if (gap == 0) return;
        boolean crossed = switch (dir) {
            case NORTH -> (target.z() & 15) == 15;
            case SOUTH -> (target.z() & 15) == 0;
            case WEST -> (target.x() & 15) == 15;
            case EAST -> (target.x() & 15) == 0;
            default -> false;
        };
        if (!crossed) return;
        int cy = target.y() >> 4, cx = target.x() >> 4, cz = target.z() >> 4;
        int mask = ALL ^ (1 << (dir ^ 1));
        for (int sy = cy - 1; sy >= cy - gap; sy--) {
            if (!store.stores(new Section(cx, sy, cz))) continue;
            int minY = sy << 4;
            for (int y = minY + 15; y >= minY; y--) {
                BlockPos pos = new BlockPos(target.x(), y, target.z());
                store.setStoredLevel(pos, increase ? level : 0);
                if (!increase || level > 1)
                    enqueue(increase, pos, level, mask, increase);
            }
        }
    }

    private boolean stores(BlockPos pos) { return store.stores(SkyLightLayerStore.section(pos)); }
    private int state(BlockPos pos) { return blocks.get(pos.x(), pos.y(), pos.z()); }
    private int lowest(int x, int z, int missing) {
        SkyLightSources source = chunks.get(new ChunkPos(x >> 4, z >> 4));
        return source == null ? missing : source.lowestSourceY(x & 15, z & 15);
    }

    private void enqueue(boolean increasing,BlockPos p,int level,int ways,boolean air){
        if(decreasePairs==null)(increasing?increases:decreases).addLast(new Work(p.pack(),level,ways,air));
        else (increasing?increasePairs:decreasePairs).push(p.pack(),LightPairQueue.entry(level,ways,air?LightPairQueue.EMPTY_SHAPE:0));
    }

    private static BlockPos step(BlockPos pos, int dir) {
        return BlockPos.unpack(new BlockPos(pos.x() + DX[dir],pos.y() + DY[dir],pos.z() + DZ[dir]).pack());
    }
}
