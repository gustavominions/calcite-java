package calcite.plugin;

import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Trusted region callback snapshot used by the standalone ABI adapter. The owner provides the
 * already issued chunk directory and immutable loaded documents. Never opens a region file, loads
 * a chunk, or lets a guest select a filesystem path.
 */
public final class CalciteV1ChunkView {
    public record Location(String world, ChunkPos position) {
        public Location { Objects.requireNonNull(world); Objects.requireNonNull(position); }
    }

    static final int CHUNK_KIND = 4;
    static final int NOT_FOUND = -9, OUT_OF_REGION = -11;
    private final List<Location> directory;
    private final Set<String> activeWorlds;
    private final String regionWorld;
    private final Set<ChunkPos> owned;
    private final Map<ChunkPos, ChunkNbtDocument> full;
    private final boolean readablePhase;

    /** Entries in `directory` retain their upstream handle indices (kind=4, generation=1). */
    public CalciteV1ChunkView(List<Location> directory, Set<String> activeWorlds, String regionWorld,
                             Set<ChunkPos> owned, Map<ChunkPos, ChunkNbtDocument> full, boolean readablePhase) {
        this.directory = List.copyOf(directory);
        this.activeWorlds = Set.copyOf(activeWorlds);
        this.regionWorld = Objects.requireNonNull(regionWorld);
        this.owned = Set.copyOf(owned);
        this.full = Map.copyOf(full);
        this.readablePhase = readablePhase;
        for (var entry : this.full.entrySet()) {
            if (!entry.getKey().equals(entry.getValue().position()))
                throw new IllegalArgumentException("chunk NBT snapshot has a mismatched xPos/zPos");
        }
    }

    Location location(CalciteV1.Handle handle) {
        return handle.generation() == 1 && handle.index() < directory.size()
                ? directory.get((int) handle.index()) : null;
    }

    int checkReadable(Location location) {
        if (!readablePhase) return CalciteV1.WRONG_PHASE;
        if (!activeWorlds.contains(location.world())) return NOT_FOUND;
        var pos = location.position();
        if (!blockCoordinateRange(pos.x()) || !blockCoordinateRange(pos.z())) return -3;
        if (!regionWorld.equals(location.world()) || !owned.contains(pos)) return OUT_OF_REGION;
        return CalciteV1.OK;
    }

    byte[] encodeLoaded(ChunkPos position) {
        var document = full.get(position);
        if (document == null) return null;
        try {
            return document.bytes(); // the same named-root, uncompressed encoding used by Anvil saves
        } catch (IOException e) {
            return null; // upstream LentWorlds.chunk_nbt reports unavailable on encode failure
        }
    }

    private static boolean blockCoordinateRange(int coordinate) {
        return coordinate >= (Integer.MIN_VALUE >> 4) && coordinate <= (Integer.MAX_VALUE >> 4);
    }
}
