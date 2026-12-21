package calcite.world;

import java.util.LinkedHashMap;

/**
 * Per generator, fresh stock pre-decoration transitions. The input resolver leaves
 * are part of the key because multi-noise tie-breaking depends on search history.
 * A hit replays the exact resulting leaves. It never shares a decorated column,
 * lighting, mutable block arrays, or a saved/blended/structure generation result.
 */
final class StockTerrainMemo {
    record Leaves(ClimateBiomeSource.History carvers, ClimateBiomeSource.History surface) {}
    private record Key(ChunkPos position, NoiseTerrain.Level level, Leaves before) {}
    private record Entry(NoiseTerrain.Chunk.Compact terrain, Leaves after, long bytes) {}
    record Snapshot(long hits, long misses, int entries, long bytes, long limit) {}

    private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>(256, .75f, true);
    private final long limit;
    private long bytes, hits, misses;

    StockTerrainMemo(long limit) {
        if (limit < 0) throw new IllegalArgumentException("negative terrain memo budget");
        this.limit = limit;
    }

    static StockTerrainMemo bounded() {
        return new StockTerrainMemo(Math.min(128L << 20, Runtime.getRuntime().maxMemory() / 8));
    }

    NoiseTerrain.Chunk terrain(CarverTerrain generator, ChunkPos position, NoiseTerrain.Level level) {
        if (limit == 0) return generator.chunk(position.x(), position.z(), level);
        var key = new Key(position, level, generator.history());
        var hit = get(key);
        if (hit != null) {
            generator.restoreHistory(hit.after());
            return hit.terrain().expand();
        }
        // No locks during generation. Independent owners may compute the same immutable
        // transition concurrently; either exact result can be retained.
        var made = generator.chunk(position.x(), position.z(), level);
        var packed = made.compactStock();
        if (packed != null) {
            long retained = packed.retainedBytes() + 256; // entry/key/leaf wrappers and map overhead
            if (retained <= limit) put(key, new Entry(packed, generator.history(), retained));
        }
        return made;
    }

    private synchronized Entry get(Key key) {
        var entry = entries.get(key);
        if (entry == null) misses++; else hits++;
        return entry;
    }

    private synchronized void put(Key key, Entry entry) {
        var old = entries.put(key, entry);
        bytes += entry.bytes() - (old == null ? 0 : old.bytes());
        var iterator = entries.values().iterator();
        while (bytes > limit) {
            bytes -= iterator.next().bytes();
            iterator.remove();
        }
    }

    synchronized Snapshot snapshot() {
        return new Snapshot(hits, misses, entries.size(), bytes, limit);
    }
}
