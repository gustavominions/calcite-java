package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PlayBlockActionPackets;
import calcite.world.SavedChunkFeed.LoadedChunk;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Lighting and document projection for one edit in a live, loaded 3x3 neighborhood. */
public final class LiveChunkEditor {
    private static final Comparator<ChunkPos> COLUMN_ORDER = Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z);
    private LiveChunkEditor() {}
    public record Change(ChunkPos position, ChunkPacket packet, ChunkNbtDocument document) {}
    public record LightChange(ChunkPos position, ChunkPacket.Light snapshot, Set<Integer> sky, Set<Integer> block) {
        public LightChange {
            Objects.requireNonNull(position);
            Objects.requireNonNull(snapshot);
            sky = Set.copyOf(sky);
            block = Set.copyOf(block);
            if (sky.stream().anyMatch(i -> i < 0 || i > 256) || block.stream().anyMatch(i -> i < 0 || i > 256))
                throw new IllegalArgumentException("light section mark outside the packet span");
        }
    }
    public record Edit(PlayBlockActionPackets.Update block, List<Change> changes, List<LightChange> lights) {
        public Edit {
            changes = List.copyOf(changes);
            lights = List.copyOf(lights);
        }
        public Edit(PlayBlockActionPackets.Update block, List<Change> changes) { this(block, changes, List.of()); }
    }
    private record Marks(Set<Integer> sky, Set<Integer> block) {
        Marks() { this(new TreeSet<>(), new TreeSet<>()); }
    }

    /** Whether the ordinary editor can replace this block without a block-entity lifecycle. */
    public static boolean canReplace(LoadedChunk middle, BlockPos pos, int state) {
        if (middle == null || state < 0 || state >= LightStates.vanilla26_4_1().stateCount()
                || !middle.position().equals(pos.chunk())
                || pos.y() < middle.world().minY() || pos.y() >= middle.world().maxYExclusive()) return false;
        int old = middle.world().block(pos.x() & 15, pos.y(), pos.z() & 15);
        return old == state || !BlockEntityStates.hasBlockEntity(old) && !BlockEntityStates.hasBlockEntity(state)
                && !middle.entityPositions().contains(pos);
    }

    /**
     * The caller owns all nine mutable columns and must retain them until the resulting changes
     * have been persisted. Block-entity lifecycle belongs to the block-entity owner.
     */
    public static Optional<Edit> replace(Map<ChunkPos, LoadedChunk> neighborhood, BlockPos pos,
                                         int state, boolean hasSky) throws IOException {
        Objects.requireNonNull(pos);
        var center = pos.chunk();
        var middle = neighborhood.get(center);
        if (!canReplace(middle, pos, state)) return Optional.empty();
        int old = middle.world().block(pos.x() & 15, pos.y(), pos.z() & 15);
        if (old == state) return Optional.empty();
        var columns = new LinkedHashMap<ChunkPos, LoadedChunk>();
        for (int x = center.x() - 1; x <= center.x() + 1; x++) for (int z = center.z() - 1; z <= center.z() + 1; z++) {
            var at = new ChunkPos(x, z);
            var chunk = neighborhood.get(at);
            if (chunk == null || chunk.world().minY() != middle.world().minY()
                    || chunk.world().sectionCount() != middle.world().sectionCount()) return Optional.empty();
            columns.put(at, chunk);
        }
        var states = LightStates.vanilla26_4_1();
        var sources = new HashMap<ChunkPos, SkyLightSources>();
        if (hasSky) for (var c : columns.values()) {
            var source = new SkyLightSources(c.world(), states);
            source.fillFrom();
            sources.put(c.position(), source);
        }
        var light = new WorldLighting(middle.world().minY(), middle.world().sectionCount(), hasSky, states,
                at -> columns.containsKey(at) ? columns.get(at).world() : null, sources::get);
        var arrivals = columns.values().stream().map(c ->
                new WorldLighting.Arrival(c.position(), true, c.block(), hasSky ? c.sky() : List.of())).toList();
        light.initializeArrivals(arrivals, List.copyOf(columns.keySet()));
        light.runLightUpdates();
        if (light.editBlock(pos, state) < 0) return Optional.empty();
        var update = light.runLightUpdates();
        var layers = new HashMap<ChunkPos, Set<Integer>>();
        var changed = new TreeSet<ChunkPos>(COLUMN_ORDER);
        changed.add(center);
        var sections = new ArrayList<>(update.block().changed());
        update.sky().ifPresent(s -> sections.addAll(s.changed()));
        for (var section : sections) {
            var at = new ChunkPos(section.x(), section.z());
            if (!columns.containsKey(at)) continue;
            changed.add(at);
            layers.computeIfAbsent(at, ignored -> new TreeSet<>()).add(section.y());
        }
        var results = new ArrayList<Change>();
        for (var at : changed) {
            var chunk = columns.get(at);
            var doc = chunk.originalDocument();
            var registry = VanillaWorldRegistries.v26_4_1();
            var lightSections = layers.getOrDefault(at, Set.of());
            var affected = new TreeSet<>(lightSections);
            if (at.equals(center)) affected.add(pos.sectionY());
            for (int y : affected) {
                var existed = doc.section(y);
                var section = existed.orElseGet(() -> ChunkSectionNbt.create(y));
                if (at.equals(center) && y == pos.sectionY())
                    section = chunk.world().copySectionPalettes(section, registry.blockStates(), registry.biomes());
                if (lightSections.contains(y)) {
                    var location = new LightSectionTopology.Section(at.x(), y, at.z());
                    var block = light.dataForPacket(false, location).filter(l -> !l.isEmpty()).orElse(null);
                    var sky = hasSky ? light.dataForPacket(true, location).filter(l -> !l.isEmpty()).orElse(null) : null;
                    section = section.withLight(false, block);
                    if (hasSky) section = section.withLight(true, sky);
                    if (existed.isEmpty() && !(at.equals(center) && y == pos.sectionY()) && block == null && sky == null) continue;
                }
                doc = doc.withSection(section);
            }
            if (at.equals(center)) {
                var fields = new LinkedHashMap<String, Tag>(doc.tag().children());
                var heights = new LinkedHashMap<String, Tag>();
                if (fields.get("Heightmaps") instanceof CompoundTag prior) heights.putAll(prior.children());
                for (var kind : List.of(WorldChunk.Heightmap.WORLD_SURFACE, WorldChunk.Heightmap.OCEAN_FLOOR,
                        WorldChunk.Heightmap.MOTION_BLOCKING, WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
                    heights.put(kind.name(), new LongArrayTag(chunk.world().heightWords(kind)));
                fields.put("Heightmaps", new CompoundTag(heights));
                doc = doc.withTag(new CompoundTag(fields));
            }
            var packet = ChunkPacket.fromWorld(at, chunk.world(), light.lightData(at), chunk.projected());
            results.add(new Change(at, packet, doc));
        }
        int firstSection = (middle.world().minY() >> 4) - 1;
        int highestMark = middle.world().sectionCount() + 2;
        var marks = new TreeMap<ChunkPos,Marks>(COLUMN_ORDER);
        markLightUpdates(columns, marks, update.block().notificationTargets(), firstSection, highestMark, false);
        update.sky().ifPresent(s -> markLightUpdates(columns, marks, s.notificationTargets(), firstSection, highestMark, true));
        var lights = new ArrayList<LightChange>(marks.size());
        marks.forEach((column, mark) -> lights.add(new LightChange(column, light.lightData(column), mark.sky(), mark.block())));
        return Optional.of(new Edit(new PlayBlockActionPackets.Update(pos.pack(), state), results, lights));
    }

    private static void markLightUpdates(Map<ChunkPos,LoadedChunk> columns, Map<ChunkPos,Marks> marks,
                                         Set<LightSectionTopology.Section> sections, int first, int last, boolean sky) {
        for (var section : sections) {
            int index = section.y() - first;
            var pos = new ChunkPos(section.x(), section.z());
            if (index < 0 || index > last || !columns.containsKey(pos)) continue;
            var mark = marks.computeIfAbsent(pos, ignored -> new Marks());
            (sky ? mark.sky() : mark.block()).add(index);
        }
    }
}
