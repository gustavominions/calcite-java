package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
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

    /** Handle supplied by the coordinator, not constructed by the callback. */
    public record World(long handle, String name, int dimension) {
        public World {
            if (!new CalciteV1.Handle(handle).isKind(WORLD_KIND)) throw new IllegalArgumentException("not a world handle");
            Objects.requireNonNull(name);
            if (dimension < 0) throw new IllegalArgumentException("negative dimension slot");
        }
    }

    public enum Phase { ORDINARY, MOB_AI, PERMISSION }

    /** Stable, host-owned directory. Callers persist/restore the same order when carrying state. */
    public static final class Directory {
        private static final int MAX_CHUNKS = 1 << 20;
        private final List<Location> entries = new ArrayList<>();
        private final Map<Location, Long> handles = new HashMap<>();

        public Directory(List<Location> carry) {
            if (carry.size() > MAX_CHUNKS) throw new IllegalArgumentException("chunk directory limit");
            for (var entry : carry) {
                if (handles.containsKey(entry)) throw new IllegalArgumentException("duplicate carried chunk");
                remember(Objects.requireNonNull(entry));
            }
        }

        synchronized long remember(Location location) {
            Long found = handles.get(location);
            if (found != null) return found;
            if (entries.size() >= MAX_CHUNKS) return 0;
            long raw = CalciteV1.Handle.make(CHUNK_KIND, entries.size(), 1).raw();
            handles.put(location, raw);
            entries.add(location);
            return raw;
        }

        /** Maps an issued handle to its stable location; this alone is not a residency check. */
        public synchronized Location location(CalciteV1.Handle handle) {
            return handle.isKind(CHUNK_KIND) && handle.generation() == 1 && handle.index() < entries.size()
                    ? entries.get((int) handle.index()) : null;
        }

        public synchronized List<Location> snapshot() { return List.copyOf(entries); }
    }

    static final int WORLD_KIND = 3, CHUNK_KIND = 4;
    static final int NOT_FOUND = -9, OUT_OF_REGION = -11;
    private final List<Location> directory;
    private final Set<String> activeWorlds;
    private final String regionWorld;
    private final Set<ChunkPos> owned;
    private final Map<ChunkPos, ChunkNbtDocument> full;
    private final Set<ChunkPos> fullPositions;
    private final boolean readablePhase;
    private final Directory liveDirectory;
    private final Map<Long, World> worlds;
    private final World region;
    private final RegionLayout.Snapshot layout;
    private final long actor;
    private final Phase phase;
    private final CalciteV1WorldView worldView;

    /** Entries in `directory` retain their upstream handle indices (kind=4, generation=1). */
    public CalciteV1ChunkView(List<Location> directory, Set<String> activeWorlds, String regionWorld,
                             Set<ChunkPos> owned, Map<ChunkPos, ChunkNbtDocument> full, boolean readablePhase) {
        this.directory = List.copyOf(directory);
        this.activeWorlds = Set.copyOf(activeWorlds);
        this.regionWorld = Objects.requireNonNull(regionWorld);
        this.owned = Set.copyOf(owned);
        this.full = Map.copyOf(full);
        this.fullPositions = this.full.keySet();
        this.readablePhase = readablePhase;
        this.liveDirectory = null;
        this.worlds = Map.of(); this.region = null; this.layout = null; this.actor = 0;
        this.phase = readablePhase ? Phase.ORDINARY : Phase.PERMISSION;
        this.worldView = null;
        validateDocumentPositions();
    }

    private CalciteV1ChunkView(Directory directory, Map<Long, World> worlds, World region,
                              RegionLayout.Snapshot layout, long actor, Set<ChunkPos> fullPositions,
                              Map<ChunkPos, ChunkNbtDocument> full, Phase phase) {
        this.directory = List.of();
        this.activeWorlds = Set.copyOf(worlds.values().stream().map(World::name).toList());
        this.regionWorld = region.name();
        this.owned = Set.of();
        this.full = Map.copyOf(full);
        this.fullPositions = Set.copyOf(fullPositions);
        if (!this.fullPositions.containsAll(this.full.keySet()))
            throw new IllegalArgumentException("a supplied chunk document was not marked full");
        this.readablePhase = phase == Phase.ORDINARY;
        this.liveDirectory = Objects.requireNonNull(directory);
        this.worlds = Map.copyOf(worlds);
        this.region = region;
        this.layout = layout;
        this.actor = actor;
        this.phase = Objects.requireNonNull(phase);
        this.worldView = phase == Phase.PERMISSION ? null : new CalciteV1WorldView(
                worlds.values().stream().sorted(java.util.Comparator.comparingInt(World::dimension))
                    .map(w -> new CalciteV1WorldView.Entry(w.dimension(), w.handle(), w.name())).toList(),
                Map.of(), null);
        validateDocumentPositions();
    }

    /** Bind a trusted callback to the exact immutable ownership snapshot lent to its actor. */
    public static CalciteV1ChunkView fromTurn(RegionScheduler.Turn<?> turn, List<World> activeWorlds,
                                             Directory directory, Map<ChunkPos, ChunkNbtDocument> full, Phase phase) {
        return fromTurn(turn, activeWorlds, directory, full.keySet(), full, phase);
    }

    /** Full chunks and successfully serialized NBT are separate facts in upstream LentWorlds. */
    public static CalciteV1ChunkView fromTurn(RegionScheduler.Turn<?> turn, List<World> activeWorlds,
                                             Directory directory, Set<ChunkPos> fullPositions,
                                             Map<ChunkPos, ChunkNbtDocument> full, Phase phase) {
        var worlds = new HashMap<Long, World>();
        var names = new java.util.HashSet<String>();
        var dims = new HashMap<Integer, World>();
        for (World entry : activeWorlds) {
            if (worlds.putIfAbsent(entry.handle(), entry) != null || !names.add(entry.name())
                    || dims.putIfAbsent(entry.dimension(), entry) != null)
                throw new IllegalArgumentException("duplicate world in active directory");
        }
        var layout = turn.layout();
        long actor = turn.actor();
        var boundRegion = layout.regions().stream().filter(r -> r.id() == actor).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("not a region turn"));
        var world = dims.get(boundRegion.dim());
        if (world == null) throw new IllegalArgumentException("region world not active");
        return new CalciteV1ChunkView(directory, worlds, world, layout, actor, fullPositions, full, phase);
    }

    CalciteV1WorldView worldView() { return worldView; }

    private void validateDocumentPositions() {
        for (var entry : this.full.entrySet()) {
            if (!entry.getKey().equals(entry.getValue().position()))
                throw new IllegalArgumentException("chunk NBT snapshot has a mismatched xPos/zPos");
        }
    }

    Location location(CalciteV1.Handle handle) {
        if (liveDirectory != null) return liveDirectory.location(handle);
        return handle.generation() == 1 && handle.index() < directory.size()
                ? directory.get((int) handle.index()) : null;
    }

    int checkReadable(Location location) {
        if (!readablePhase) return CalciteV1.WRONG_PHASE;
        if (!activeWorlds.contains(location.world())) return NOT_FOUND;
        var pos = location.position();
        if (!blockCoordinateRange(pos.x()) || !blockCoordinateRange(pos.z())) return -3;
        if (!regionWorld.equals(location.world()) || !owns(pos)) return OUT_OF_REGION;
        return CalciteV1.OK;
    }

    int checkChunkAt(long worldHandle, ChunkPos pos) {
        if (liveDirectory == null) return CalciteV1.UNSUPPORTED;
        if (phase == Phase.PERMISSION) return CalciteV1.WRONG_PHASE;
        var world = worlds.get(worldHandle);
        if (world == null) return -3;
        if (world.handle() != region.handle() || !owns(pos)) return OUT_OF_REGION;
        if (phase == Phase.MOB_AI) return CalciteV1.WRONG_PHASE;
        return fullPositions.contains(pos) ? CalciteV1.OK : NOT_FOUND;
    }

    long remember(long worldHandle, ChunkPos pos) {
        return liveDirectory.remember(new Location(worlds.get(worldHandle).name(), pos));
    }

    private boolean owns(ChunkPos pos) {
        return layout == null ? owned.contains(pos) : layout.owner(region.dimension(), pos.x(), pos.z()) == actor;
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

    static boolean blockCoordinateRange(int coordinate) {
        return coordinate >= (Integer.MIN_VALUE >> 4) && coordinate <= (Integer.MAX_VALUE >> 4);
    }
}
