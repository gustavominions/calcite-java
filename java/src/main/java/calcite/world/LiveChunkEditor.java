package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PlayBlockActionPackets;
import calcite.world.SavedChunkFeed.LoadedChunk;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** Lighting and document projection for one edit in a live, loaded 3x3 neighborhood. */
public final class LiveChunkEditor {
    private LiveChunkEditor() {}
    public record Change(ChunkPos position, ChunkPacket packet, ChunkNbtDocument document) {}
    public record Edit(PlayBlockActionPackets.Update block, List<Change> changes) {
        public Edit { changes = List.copyOf(changes); }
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
        for (var c : columns.values()) {
            boolean retained = false;
            for (int i = 0; i < c.block().size(); i++) {
                var block = c.block().get(i);
                var sky = hasSky ? c.sky().get(i) : null;
                if (block == null && sky == null) continue;
                if (!retained) { light.retainData(c.position(), true); retained = true; }
                var section = new LightSectionTopology.Section(c.position().x(), (c.world().minY() >> 4) - 1 + i, c.position().z());
                if (block != null) light.queueSectionData(false, section, block);
                if (sky != null) light.queueSectionData(true, section, sky);
            }
        }
        for (var at : columns.keySet()) light.initializeChunkSections(at);
        light.runLightUpdates();
        for (var at : columns.keySet()) { light.setLightEnabled(at, true); light.retainData(at, false); }
        light.runLightUpdates();
        if (light.editBlock(pos, state) < 0) return Optional.empty();
        var update = light.runLightUpdates();
        var layers = new HashMap<ChunkPos, Set<Integer>>();
        var changed = new TreeSet<ChunkPos>(java.util.Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z));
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
        return Optional.of(new Edit(new PlayBlockActionPackets.Update(pos.pack(), state), results));
    }
}
