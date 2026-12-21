package calcite.world;

import calcite.world.LightSectionTopology.Section;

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
    private static final int ALL = 63, WITHOUT_UP = ALL ^ (1 << UP);
    private static final int[] DX = {0, 0, 0, 0, -1, 1},
            DY = {-1, 1, 0, 0, 0, 0}, DZ = {0, 0, -1, 1, 0, 0};
    private final LightStates states;
    private final FixedBlockLight.StateSource blocks;
    private final SourceChunks chunks;
    private final SkyLightLayerStore store = new SkyLightLayerStore();
    private final FixedBlockLight.PendingChecks checks = new FixedBlockLight.PendingChecks();
    private final LightWorkQueue decreases = new LightWorkQueue(), increases = new LightWorkQueue();

    public PersistentSkyLight(LightStates states, FixedBlockLight.StateSource blocks, SourceChunks chunks) {
        this.states = Objects.requireNonNull(states, "light states");
        this.blocks = Objects.requireNonNull(blocks, "block states");
        this.chunks = Objects.requireNonNull(chunks, "sky-source chunks");
    }

    public void updateSectionStatus(Section section, boolean empty) { store.updateSectionStatus(section, empty); }
    public void queueSectionData(Section section, NibbleLayer data) { store.queueSectionData(section, data); }
    public void retainData(ChunkPos chunk, boolean retain) { store.retainData(chunk, retain); }
    public boolean lightEnabled(ChunkPos chunk) { return store.lightEnabled(chunk); }
    public void checkBlock(BlockPos position) { checks.add(position.pack()); }
    public int lightValue(BlockPos pos) { return store.visibleLevel(pos); }
    public Optional<NibbleLayer> dataForPacket(Section section) { return store.dataForPacket(section); }
    public Set<Section> visibleSections() { return store.visibleSections(); }

    public boolean hasLightWork() {
        return !checks.isEmpty() || !decreases.isEmpty() || !increases.isEmpty() || store.needsPublication();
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
                // The 18x18 footprint spans at most nine chunks. Resolve each source
                // once, then read its column thresholds directly.
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    int x0 = dx < 0 ? -1 : dx == 0 ? 0 : 16;
                    int x1 = dx < 0 ? -1 : dx == 0 ? 15 : 16;
                    int z0 = dz < 0 ? -1 : dz == 0 ? 0 : 16;
                    int z1 = dz < 0 ? -1 : dz == 0 ? 15 : 16;
                    SkyLightSources source = chunks.get(new ChunkPos((minX + x0) >> 4, (minZ + z0) >> 4));
                    for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++)
                        around[x + 1 + 18 * (z + 1)] = source == null
                                ? Integer.MIN_VALUE : source.lowestSourceY(x & 15, z & 15);
                }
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
                    enqueue(increases, new BlockPos(minX + x, y, minZ + z), 15, ways, false);
                }
                sourcesBelow |= here < minY;
            }
            if (!sourcesBelow) break;
        }
    }

    public Run runLightUpdates() {
        checks.drain(this::checkNode);
        int count = 0;
        while (!decreases.isEmpty()) { decrease(decreases.firstPosition(), decreases.removeFirstWork()); count++; }
        while (!increases.isEmpty()) { increase(increases.firstPosition(), increases.removeFirstWork()); count++; }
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
            enqueue(decreases, pos, 15, WITHOUT_UP, false);
            enqueue(increases, pos, 15, WITHOUT_UP, false);
        } else {
            int old = store.storedLevel(pos);
            if (old > 0) store.setStoredLevel(pos, 0);
            enqueue(decreases, pos, Math.max(1, old), ALL, false);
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
                enqueue(decreases, pos, 15, y == start ? ALL : WITHOUT_UP, false);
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
                if (y == threshold || y < neighbor) enqueue(increases, pos, 15, WITHOUT_UP, false);
            }
        }
    }

    private void decrease(long position, int work) {
        BlockPos p = BlockPos.unpack(position);
        int queued = work & 15, ways = (work >>> 4) & ALL;
        int gap = countGapBelowEdge(p);
        for (int dir = 0; dir < 6; dir++) {
            if ((ways & 1 << dir) == 0) continue;
            BlockPos to = step(p, dir);
            int previous = store.storedLevelIfPresent(to);
            if (previous <= 0) continue;
            int opposite = 1 << (dir ^ 1);
            if (previous > queued - 1) {
                enqueue(increases, to, previous, opposite, false);
                continue;
            }
            store.setStoredLevel(to, 0);
            enqueue(decreases, to, previous, ALL ^ opposite, false);
            propagateFromGap(to, dir, previous, false, gap);
        }
    }

    private void increase(long position, int work) {
        BlockPos p = BlockPos.unpack(position);
        int queued = work & 15, ways = (work >>> 4) & ALL;
        NibbleLayer local = store.borrowedLayerAt(p);
        if (local == null) return;
        int x = p.x() & 15, y = p.y() & 15, z = p.z() & 15;
        int index = (y << 8) | (z << 4) | x;
        int level = local.get(index);
        if (level != queued || level <= 1) return;
        int gap = countGapBelowEdge(p);
        int sender = (work & 1 << 10) != 0 ? 0 : -1;
        for (int dir = 0; dir < 6; dir++) {
            if ((ways & 1 << dir) == 0) continue;
            // Each direction reads a distinct voxel, before this entry can write it.
            // Across a face, use the ordinary lookup (including packed-coordinate wrapping).
            int neighbor = switch (dir) {
                case DOWN -> y > 0 ? index - 256 : -1;
                case UP -> y < 15 ? index + 256 : -1;
                case NORTH -> z > 0 ? index - 16 : -1;
                case SOUTH -> z < 15 ? index + 16 : -1;
                case WEST -> x > 0 ? index - 1 : -1;
                default -> x < 15 ? index + 1 : -1;
            };
            BlockPos to = null;
            int previous = neighbor >= 0 ? local.get(neighbor) : store.storedLevelIfPresent(to = step(p, dir));
            if (previous < 0 || level - 1 <= previous) continue;
            if (to == null) to = step(p, dir);
            int receiver = state(to);
            int next = level - Math.max(1, states.dampening(receiver));
            if (next <= previous) continue;
            if (sender < 0) sender = state(p);
            if (states.occluded(sender, receiver, dir)) continue;
            store.setStoredLevel(to, next);
            if (next > 1) enqueue(increases, to, next, ALL ^ (1 << (dir ^ 1)), false);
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
                    enqueue(increase ? increases : decreases, pos, level, mask, increase);
            }
        }
    }

    private boolean stores(BlockPos pos) { return store.stores(SkyLightLayerStore.section(pos)); }
    private int state(BlockPos pos) { return blocks.get(pos.x(), pos.y(), pos.z()); }
    private int lowest(int x, int z, int missing) {
        SkyLightSources source = chunks.get(new ChunkPos(x >> 4, z >> 4));
        return source == null ? missing : source.lowestSourceY(x & 15, z & 15);
    }

    private static void enqueue(LightWorkQueue queue, BlockPos p, int level, int ways, boolean air) {
        queue.add(p.pack(), level, ways, air);
    }

    private static BlockPos step(BlockPos pos, int dir) {
        return BlockPos.unpack(new BlockPos(pos.x() + DX[dir],pos.y() + DY[dir],pos.z() + DZ[dir]).pack());
    }
}
