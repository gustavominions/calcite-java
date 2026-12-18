package calcite.world;

import calcite.wire.PlayBlockActionPackets;
import calcite.world.LightSectionTopology.Section;
import calcite.world.SavedChunkFeed.LoadedChunk;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * An owner-thread world over one immutable set of saved chunks: the editable center and all
 * eight lighting neighbors. Edits and light updates have no automatic disk side effects.
 * There is no automatic tick dispatch, generation, handoff, or default listener integration.
 */
public final class SavedLightingWorld {
    public record Initialization(int duringLoad, int afterEnable) {}
    public record Edit(int previousState, PlayBlockActionPackets.Update block,
                       List<ChunkPacket.LightUpdate> light, int drainedEntries) {
        public Edit { light = List.copyOf(light); }
    }

    private static final Comparator<ChunkPos> COLUMN_ORDER = Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z);
    private final Thread owner = Thread.currentThread();
    private final ChunkPos center;
    private final SavedChunkFeed.Dimension dimension;
    private final Map<ChunkPos, LoadedChunk> chunks;
    private final WorldLighting lighting;
    private final Initialization initialization;
    private final Map<ChunkPos, Set<Integer>> changedLayers = new HashMap<>();
    private final Set<Integer> changedBlocks = new TreeSet<>();

    /** A missing neighbor leaves no partly initialized world; incompatible saves still fail closed. */
    public static Optional<SavedLightingWorld> open(SavedChunkFeed feed, ChunkPos center) throws IOException {
        Objects.requireNonNull(feed, "feed");
        Objects.requireNonNull(center, "center");
        if (!feed.usesVanillaRegistries())
            throw new IllegalArgumentException("saved lighting requires the pinned vanilla block and biome registries");
        final int limit = 1 << 21;
        if (center.x() <= -limit || center.x() >= limit - 1 || center.z() <= -limit || center.z() >= limit - 1)
            throw new IllegalArgumentException("lighting neighborhood exceeds packed block coordinates");
        var chunks = new LinkedHashMap<ChunkPos, LoadedChunk>();
        for (int x = center.x() - 1; x <= center.x() + 1; x++) {
            for (int z = center.z() - 1; z <= center.z() + 1; z++) {
                var position = new ChunkPos(x, z);
                var data = feed.readLoaded(position);
                if (data.isEmpty()) return Optional.empty();
                chunks.put(position, data.get());
            }
        }
        return Optional.of(new SavedLightingWorld(center, feed.dimension(), chunks));
    }

    /** Input consumed exclusively from an already-checked saved startup cohort. */
    static SavedLightingWorld fromLoaded(SavedChunkFeed.Dimension dimension,ChunkPos center,Map<ChunkPos,LoadedChunk> checked){
        var columns=new LinkedHashMap<ChunkPos,LoadedChunk>();
        for(int x=center.x()-1;x<=center.x()+1;x++)for(int z=center.z()-1;z<=center.z()+1;z++){
            var p=new ChunkPos(x,z);columns.put(p,Objects.requireNonNull(checked.get(p)));
        }
        return new SavedLightingWorld(center,dimension,columns);
    }

    private SavedLightingWorld(ChunkPos center, SavedChunkFeed.Dimension dimension, Map<ChunkPos, LoadedChunk> chunks) {
        this.center = center;
        this.dimension = dimension;
        this.chunks = Map.copyOf(chunks);
        LightStates states = LightStates.vanilla26_4_1();
        var sources = new HashMap<ChunkPos, SkyLightSources>();
        if (dimension.hasSky()) for (var c : chunks.values()) {
            var thresholds = new SkyLightSources(c.world(), states);
            thresholds.fillFrom();
            sources.put(c.position(), thresholds);
        }
        lighting = new WorldLighting(dimension.minY(), dimension.sections(), dimension.hasSky(), states, p -> {
            LoadedChunk c = this.chunks.get(p);
            return c == null ? null : c.world();
        }, sources::get);
        for (var c : chunks.values()) queueSavedLayers(c);
        for (var c : chunks.keySet()) lighting.initializeChunkSections(c);
        int loaded = lighting.runLightUpdates().drainedEntries();
        for (var c : chunks.keySet()) {
            lighting.setLightEnabled(c, true);
            lighting.retainData(c, false);
        }
        initialization = new Initialization(loaded, lighting.runLightUpdates().drainedEntries());
    }

    /** Queue counts from the two initial publication phases, for owner telemetry. */
    public Initialization initialization() {
        requireOwner();
        return initialization;
    }

    private void queueSavedLayers(LoadedChunk c) {
        boolean retaining = false;
        for (int i = 0; i < c.block().size(); i++) {
            NibbleLayer block = c.block().get(i), sky = dimension.hasSky() ? c.sky().get(i) : null;
            if (block == null && sky == null) continue;
            if (!retaining) {
                lighting.retainData(c.position(), true);
                retaining = true;
            }
            var s = new Section(c.position().x(), dimension.minSection() - 1 + i, c.position().z());
            if (block != null) lighting.queueSectionData(false, s, block);
            if (sky != null) lighting.queueSectionData(true, s, sky);
        }
    }

    public Optional<ChunkPacket> snapshot(ChunkPos position) {
        requireOwner();
        var chunk = chunks.get(position);
        return chunk == null ? Optional.empty() : Optional.of(ChunkPacket.fromWorld(position, chunk.world(),
                lighting.lightData(position), chunk.projected()));
    }

    /** Current authoritative global block state, including pending in-memory edits. */
    public int blockState(BlockPos position) {
        requireOwner();
        var chunk = chunks.get(position.chunk());
        if (chunk == null || position.y() < dimension.minY() || position.y() >= dimension.maxY())
            throw new IllegalArgumentException("block is outside the owner neighborhood");
        return chunk.world().block(position.x() & 15, position.y(), position.z() & 15);
    }

    public int lightValue(boolean sky, BlockPos position) {
        requireOwner();
        if (!chunks.containsKey(position.chunk()) || !position.equals(BlockPos.unpack(position.pack())))
            throw new IllegalArgumentException("light position is outside the owner neighborhood");
        return lighting.lightValue(sky, position);
    }

    /** One already-selected vanilla crop tick; the owner supplies its existing level RNG. */
    public Optional<Edit> tickCrop(BlockPos position, WorldgenRandom.Legacy levelRandom) {
        requireOwner();
        Objects.requireNonNull(position, "crop position");
        Objects.requireNonNull(levelRandom, "level random");
        if (!position.chunk().equals(center) || !position.equals(BlockPos.unpack(position.pack()))
                || position.y() < dimension.minY() || position.y() >= dimension.maxY()
                || position.x() < -30_000_000 || position.x() >= 30_000_000
                || position.z() < -30_000_000 || position.z() >= 30_000_000)
            throw new IllegalArgumentException("crop tick is outside the center chunk");
        int previous = blockState(position);
        int next = VanillaCropTick.nextState(previous, position,
                p -> p.y() < dimension.minY() ? 0 : blockState(p),
                () -> Math.max(lightValue(true, position), lightValue(false, position)), levelRandom);
        return next == previous ? Optional.empty() : replaceBlock(position, next);
    }

    /** Applies a center-chunk ordinary block replacement, then produces its block and light packet values. */
    public Optional<Edit> replaceBlock(BlockPos position, int state) {
        requireOwner();
        Objects.requireNonNull(position, "block position");
        if (!position.chunk().equals(center) || position.y() < dimension.minY() || position.y() >= dimension.maxY())
            throw new IllegalArgumentException("block edit is outside the center chunk");
        if (state < 0 || state >= LightStates.vanilla26_4_1().stateCount()) throw new IllegalArgumentException("invalid block state");
        var chunk = chunks.get(center);
        int before = chunk.world().block(position.x() & 15, position.y(), position.z() & 15);
        if (before == state) return Optional.empty();
        if (BlockEntityStates.hasBlockEntity(state) || BlockEntityStates.hasBlockEntity(before)
                || chunk.entityPositions().contains(position))
            throw new IllegalArgumentException("block entity edits require the gameplay owner");
        int previous = lighting.editBlock(position, state);
        if (previous < 0) return Optional.empty();
        var result = lighting.runLightUpdates();
        changedBlocks.add(position.sectionY());
        var changed = new HashSet<ChunkPos>();
        recordLayerChanges(result.block().changed(), changed);
        result.sky().ifPresent(sky -> recordLayerChanges(sky.changed(), changed));
        var updates = new ArrayList<ChunkPacket.LightUpdate>();
        changed.stream().filter(chunks::containsKey).sorted(COLUMN_ORDER)
                .forEach(c -> updates.add(new ChunkPacket.LightUpdate(c, lighting.lightData(c))));
        return Optional.of(new Edit(previous, new PlayBlockActionPackets.Update(position.pack(), state),
                updates, result.drainedEntries()));
    }

    /** Owner-intended ordinary replacement, with its exact expected latest state. */
    public record Replacement(BlockPos position, int expected, int next) {
        public Replacement { Objects.requireNonNull(position, "block position"); }
    }

    /**
     * Apply two coupled ordinary center edits in their specified order. A stale/unsupported
     * member refuses both before block or light mutation. Caller still owns game semantics,
     * recipients and eventual explicit save. There are no callbacks between preflight and edits.
     */
    public Optional<List<Edit>> replaceCoupled(Replacement first, Replacement second) {
        requireOwner();
        Objects.requireNonNull(first);
        Objects.requireNonNull(second);
        if (first.position().equals(second.position()) || !editable(first) || !editable(second)) return Optional.empty();
        Edit a = replaceBlock(first.position(), first.next()).orElseThrow();
        Edit b = replaceBlock(second.position(), second.next()).orElseThrow();
        return Optional.of(List.of(a, b));
    }

    private boolean editable(Replacement choice) {
        var p = choice.position();
        if (!p.chunk().equals(center) || !p.equals(BlockPos.unpack(p.pack()))
                || p.y() < dimension.minY() || p.y() >= dimension.maxY()
                || choice.next() < 0 || choice.next() >= LightStates.vanilla26_4_1().stateCount()) return false;
        int previous = blockState(p);
        return previous == choice.expected() && previous != choice.next()
                && !BlockEntityStates.hasBlockEntity(previous) && !BlockEntityStates.hasBlockEntity(choice.next())
                && !chunks.get(center).entityPositions().contains(p);
    }

    private void recordLayerChanges(Set<Section> sections, Set<ChunkPos> changed) {
        for (var s : sections) {
            var column = new ChunkPos(s.x(), s.z());
            if (!chunks.containsKey(column)) continue;
            changed.add(column);
            if (s.y() < dimension.minSection() - 1 || s.y() > dimension.minSection() + dimension.sections()) continue;
            changedLayers.computeIfAbsent(column, ignored -> new TreeSet<>()).add(s.y());
        }
    }

    /**
     * Freezes all changed block/heightmap and published light fields against the exact files
     * read when this owner opened. Preparing a plan never mutates either a save or this owner.
     */
    public SavedWorldWritePlan prepareSave() throws IOException {
        requireOwner();
        var dirty = new TreeSet<>(COLUMN_ORDER);
        dirty.addAll(changedLayers.keySet());
        if (!changedBlocks.isEmpty()) dirty.add(center);
        var planned = new ArrayList<SavedWorldWritePlan.Entry>();
        for (var p : dirty) {
            var c = chunks.get(p);
            var lights = changedLayers.getOrDefault(p, Set.of());
            var blocks = p.equals(center) ? changedBlocks : Set.<Integer>of();
            planned.add(SavedWorldWritePlan.prepare(c, lights, blocks, lighting, dimension.hasSky()));
        }
        return new SavedWorldWritePlan(planned);
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("saved lighting world accessed outside its owner thread");
    }
}
