package calcite.world;

import java.util.Arrays;
import java.util.Objects;

/**
 * Detached, deterministic full recomputation of light for a rectangular block volume.
 * Coordinates are relative to the volume and input states are in Y/Z/X order. The top is
 * exposed to the sky when requested; the other five faces receive no external light.
 * This does not model the server's live section lifecycle or incremental update queues.
 */
public final class LightVolume {
    private static final int MAX_CELLS = 8 * 1024 * 1024;
    private final int width, height, depth, plane;
    private final short[] properties;
    private final byte[] block, sky;
    private final LightStates table;

    public LightVolume(int width, int height, int depth, int[] states, boolean withSky, LightStates table) {
        if (width < 1 || height < 1 || depth < 1 || width > MAX_CELLS || height > MAX_CELLS || depth > MAX_CELLS)
            throw new IllegalArgumentException("invalid volume dimension");
        if ((long) width * depth > MAX_CELLS || (long) width * depth * height > MAX_CELLS)
            throw new IllegalArgumentException("too many light cells");
        this.width = width;
        this.height = height;
        this.depth = depth;
        this.plane = width * depth;
        int volume = plane * height;
        if (states.length != volume) throw new IllegalArgumentException("wrong number of block states");
        this.table = Objects.requireNonNull(table, "table");
        properties = new short[volume];
        for (int at = 0; at < volume; at++) properties[at] = (short) table.properties(states[at]);
        block = new byte[volume];
        sky = new byte[volume];
        solveBlock();
        if (withSky) solveSky();
    }

    public int blockLight(int x, int y, int z) { return block[index(x, y, z)]; }
    public int skyLight(int x, int y, int z) { return sky[index(x, y, z)]; }

    /** Returns a copy of a complete 16×16×16 nibble section at the specified local origin. */
    public NibbleLayer blockSection(int x, int y, int z) { return section(block, x, y, z); }
    public NibbleLayer skySection(int x, int y, int z) { return section(sky, x, y, z); }

    private NibbleLayer section(byte[] values, int x, int y, int z) {
        index(x, y, z);
        if (x > width - 16 || y > height - 16 || z > depth - 16)
            throw new IndexOutOfBoundsException("section does not fit in light volume");
        NibbleLayer result = new NibbleLayer(0);
        for (int sy = 0; sy < 16; sy++) {
            for (int sz = 0; sz < 16; sz++) {
                int row = (y + sy) * plane + (z + sz) * width + x;
                for (int sx = 0; sx < 16; sx++) result.set(sx, sy, sz, values[row + sx]);
            }
        }
        return result;
    }

    private int index(int x, int y, int z) {
        if (x < 0 || x >= width || y < 0 || y >= height || z < 0 || z >= depth)
            throw new IndexOutOfBoundsException("block outside light volume");
        return y * plane + z * width + x;
    }

    private void solveBlock() {
        Queue[] byLevel = new Queue[15];
        for (int at = 0; at < block.length; at++) {
            int level = (properties[at] >>> 4) & 15;
            block[at] = (byte) level;
            if (level >= 2 && level < 15) add(byLevel, level, at);
        }
        propagate(block, byLevel);
    }

    private void solveSky() {
        int air = table.properties(0);
        for (int col = 0; col < plane; col++) {
            int above = air;
            for (int at = (height - 1) * plane + col; at >= 0; at -= plane) {
                int below = Short.toUnsignedInt(properties[at]);
                if ((below & 15) != 0 || table.occludedProperties(above, below, LightStates.DOWN)) break;
                sky[at] = 15;
                above = below;
            }
        }
        propagate(sky, new Queue[15]);
    }

    /** Any propagated light loses at least one level; only initial sources can be at level 15. */
    private void propagate(byte[] levels, Queue[] byLevel) {
        for (int at = 0; at < levels.length; at++)
            if (levels[at] == 15) step(levels, byLevel, at, 15);
        for (int level = 14; level >= 2; level--) {
            Queue queue = byLevel[level];
            if (queue == null) continue;
            for (int i = 0; i < queue.size; i++) {
                int at = queue.values[i];
                if (levels[at] == level) step(levels, byLevel, at, level);
            }
            byLevel[level] = null;
        }
    }

    private void step(byte[] levels, Queue[] byLevel, int at, int level) {
        int x = at % width, y = at / plane, z = (at / width) % depth;
        int from = Short.toUnsignedInt(properties[at]);
        if (y > 0) visit(levels, byLevel, level, from, at - plane, LightStates.DOWN);
        if (y + 1 < height) visit(levels, byLevel, level, from, at + plane, LightStates.UP);
        if (z > 0) visit(levels, byLevel, level, from, at - width, LightStates.NORTH);
        if (z + 1 < depth) visit(levels, byLevel, level, from, at + width, LightStates.SOUTH);
        if (x > 0) visit(levels, byLevel, level, from, at - 1, LightStates.WEST);
        if (x + 1 < width) visit(levels, byLevel, level, from, at + 1, LightStates.EAST);
    }

    private void visit(byte[] levels, Queue[] byLevel, int level, int from, int at, int direction) {
        int to = Short.toUnsignedInt(properties[at]);
        int remaining = level - Math.max(1, to & 15);
        if (remaining <= levels[at] || table.occludedProperties(from, to, direction)) return;
        levels[at] = (byte) remaining;
        if (remaining >= 2) add(byLevel, remaining, at);
    }

    private static void add(Queue[] queues, int level, int at) {
        Queue queue = queues[level];
        if (queue == null) queues[level] = queue = new Queue();
        queue.add(at);
    }

    private static final class Queue {
        private int[] values = new int[32];
        private int size;
        void add(int at) {
            if (size == values.length) values = Arrays.copyOf(values, size * 2);
            values[size++] = at;
        }
    }
}
