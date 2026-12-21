package calcite.world;

import calcite.world.LightSectionTopology.Section;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 26.4.1 block-light saved layers around the section-topology publication boundary.
 * Operate on the owner thread. This does not run block propagation, update corner skylight,
 * notify external viewers on its own, or load any files.
 */
public final class BlockLightLayerStore {
    public record Publication(Set<Section> removed, Set<Section> changed,
                              Set<Section> notificationTargets, Set<Section> visible) {
        public Publication {
            removed = Set.copyOf(removed);
            changed = Set.copyOf(changed);
            notificationTargets = Set.copyOf(notificationTargets);
            visible = Set.copyOf(visible);
        }
    }

    interface LayerRules {
        NibbleLayer create(Section section);
        void added(Section section);
        void removed(Section section);
        void published(Map<Section, NibbleLayer> layers);
    }

    private final LayerRules rules;
    private final LightSectionTopology topology = new LightSectionTopology();
    private final Map<Section, NibbleLayer> updating = new HashMap<>();
    private volatile Map<Section, NibbleLayer> visible = Map.of();
    private final Map<Section, NibbleLayer> queued = new HashMap<>();
    private final Set<Section> retainedColumns = new HashSet<>();
    private final Set<Section> initialized = new HashSet<>();
    private final Set<Section> payloadChanged = new HashSet<>();
    private final Set<Section> touched = new HashSet<>();
    private boolean queuedWork;
    // Owner-thread caches. The published, concurrently readable map is independent.
    private Section cachedSection, lastTouchedSection;
    private NibbleLayer cachedLayer;
    private Section writingSection;
    private NibbleLayer writingLayer;
    private int lastTouchedEdges;

    public BlockLightLayerStore() { this(null); }

    BlockLightLayerStore(LayerRules rules) { this.rules = rules; }

    public void updateSectionStatus(Section section, boolean empty) {
        topology.update(section, empty);
        // Vanilla visits the changed section, then its neighbors in XYZ order. Skylight must
        // preserve it: a lower new neighbor may inherit a layer allocated earlier in this call.
        initialize(section);
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
            if ((dx | dy | dz) != 0) initialize(section.offset(dx, dy, dz));
        }
    }

    private void initialize(Section section) {
        if (!topology.stores(section) || updating.containsKey(section)) return;
        NibbleLayer saved = queued.get(section);
        putUpdating(section, saved != null ? saved : rules == null ? new NibbleLayer(0) : rules.create(section));
        initialized.add(section);
        if (rules != null) rules.added(section);
    }

    /** Null cancels the queued payload; an already allocated light layer is not cleared. */
    public void queueSectionData(Section section, NibbleLayer data) {
        Objects.requireNonNull(section, "section");
        if (data == null) {
            queued.remove(section);
        } else {
            queued.put(section, data.copy());
            queuedWork = true;
        }
    }

    /** Switch retention for later removal; switching it off does not purge existing queued data. */
    public void retainData(ChunkPos chunk, boolean retain) {
        var column = new Section(chunk.x(), 0, chunk.z());
        if (retain) retainedColumns.add(column);
        else retainedColumns.remove(column);
    }

    /** Queued first, otherwise the most recently published section layer. Returns a copy. */
    public Optional<NibbleLayer> dataForPacket(Section section) {
        var pending = queued.get(section);
        return copy(pending != null ? pending : visible.get(section));
    }

    public Optional<NibbleLayer> visibleLayer(Section section) { return copy(visible.get(section)); }
    public Optional<NibbleLayer> updatingLayer(Section section) { return copy(updating.get(section)); }
    public Optional<NibbleLayer> queuedLayer(Section section) { return copy(queued.get(section)); }
    public Set<Section> queuedSections() { return Set.copyOf(queued.keySet()); }
    public Set<Section> visibleSections() { return Set.copyOf(visible.keySet()); }
    public Set<Section> updatingSections() { return Set.copyOf(updating.keySet()); }
    public LightSectionTopology.Pending topology() { return topology.pending(); }
    public boolean hasInconsistencies() {
        return topology.hasWork() || queuedWork;
    }

    /** Owner-side work additionally includes unpublished writes and notification targets. */
    boolean needsPublication() {
        return hasInconsistencies() || !payloadChanged.isEmpty() || !touched.isEmpty();
    }

    boolean stores(BlockPos pos) { return updatingAt(pos.x(), pos.y(), pos.z()) != null; }
    boolean stores(Section section) { return updating.containsKey(section); }
    NibbleLayer borrowedUpdatingLayer(Section section) { return updating.get(section); }

    int storedLevel(BlockPos pos) {
        return Math.max(0, storedLevelIfPresent(pos));
    }

    int storedLevelIfPresent(BlockPos pos) {
        return storedLevelIfPresent(pos.x(), pos.y(), pos.z());
    }

    int storedLevelIfPresent(int x, int y, int z) {
        var layer = updatingAt(x, y, z);
        return layer == null ? -1 : layer.get(x & 15, y & 15, z & 15);
    }

    NibbleLayer updatingAt(int x, int y, int z) {
        int sx = x >> 4, sy = y >> 4, sz = z >> 4;
        if (!at(cachedSection, sx, sy, sz)) {
            cachedSection = new Section(sx, sy, sz);
            cachedLayer = updating.get(cachedSection);
        }
        return cachedLayer;
    }

    private static boolean at(Section section, int x, int y, int z) {
        return section != null && section.x() == x && section.y() == y && section.z() == z;
    }

    private void putUpdating(Section section, NibbleLayer layer) {
        updating.put(section, layer);
        if (section.equals(cachedSection)) cachedLayer = layer;
    }

    /** Does not use a pending queued layer: readers see the published light value at the block. */
    public int visibleLevel(BlockPos input) {
        BlockPos pos = BlockPos.unpack(input.pack());
        var layer = visible.get(section(pos));
        return layer == null ? 0 : layer.get(pos.x() & 15, pos.y() & 15, pos.z() & 15);
    }

    /** A voxel write updates the owner map without altering the published snapshot. */
    public void setStoredLevel(BlockPos input, int value) {
        if (value < 0 || value > 15) throw new IllegalArgumentException("light value must be 0..15");
        setStoredLevel(input.x(), input.y(), input.z(), value);
    }

    void setStoredLevel(int x, int y, int z, int value) {
        if (value < 0 || value > 15) throw new IllegalArgumentException("light value must be 0..15");
        // Preserve coordinate normalization at the packed boundary.
        x = (x << 6) >> 6;
        y = (y << 20) >> 20;
        z = (z << 6) >> 6;
        int sx = x >> 4, sy = y >> 4, sz = z >> 4;
        if (!at(writingSection, sx, sy, sz)) {
            Section section = at(cachedSection, sx, sy, sz) ? cachedSection : new Section(sx, sy, sz);
            writingLayer = layerToWrite(section);
            writingSection = section;
        }
        writingLayer.set(x & 15, y & 15, z & 15, value);
        int edges = edge(x) | (edge(y) << 2) | (edge(z) << 4);
        if (edges == lastTouchedEdges && writingSection.equals(lastTouchedSection)) return;
        lastTouchedEdges = edges;
        lastTouchedSection = writingSection;
        if (edges == 0) {
            touched.add(writingSection);
        } else {
            for (int tx = (x - 1) >> 4; tx <= (x + 1) >> 4; tx++) {
                for (int ty = (y - 1) >> 4; ty <= (y + 1) >> 4; ty++) {
                    for (int tz = (z - 1) >> 4; tz <= (z + 1) >> 4; tz++)
                        touched.add(new Section(tx, ty, tz));
                }
            }
        }
    }

    private static int edge(int coordinate) {
        int local = coordinate & 15;
        return local == 0 ? 1 : local == 15 ? 2 : 0;
    }

    NibbleLayer borrowedUpdatingLayerForWrite(Section section) {
        return stores(section) ? layerToWrite(section) : null;
    }

    void fillStoredLayer(Section section, int value) {
        if (value < 0 || value > 15) throw new IllegalArgumentException("light value must be 0..15");
        layerToWrite(section).fillWith(value);
    }

    void fillEmptyLayer(Section section, int value) {
        var layer = updating.get(section);
        if (layer != null && layer.isEmpty()) fillStoredLayer(section, value);
    }

    private NibbleLayer layerToWrite(Section section) {
        NibbleLayer current = updating.get(section);
        if (current == null) throw new IllegalArgumentException("section is not storing light");
        if (payloadChanged.add(section) && !initialized.contains(section)) {
            current = current.copy();
            putUpdating(section, current);
        }
        return current;
    }

    public Publication publish() {
        writingSection = null;
        writingLayer = null;
        if (topology.hasWork() || queuedWork) {
            queuedWork = false;
            var pendingRemoval = topology.pendingRemoval();
            for (Section section : pendingRemoval) {
                NibbleLayer saved = queued.remove(section);
                NibbleLayer removed = updating.remove(section);
                if (section.equals(cachedSection)) cachedLayer = null;
                if (retainedColumns.contains(new Section(section.x(), 0, section.z()))) {
                    var retain = saved == null ? removed : saved;
                    if (retain != null) queued.put(section, retain);
                }
            }
            if (rules != null) {
                // Top-section recalculation must run after every obsolete layer was detached.
                for (Section section : pendingRemoval) rules.removed(section);
            }
            var pending = queued.entrySet().iterator();
            while (pending.hasNext()) {
                var entry = pending.next();
                var old = updating.get(entry.getKey());
                if (old == null) continue;
                if (old != entry.getValue()) {
                    putUpdating(entry.getKey(), entry.getValue());
                    payloadChanged.add(entry.getKey());
                }
                pending.remove();
            }
        }
        var membership = topology.publish();
        var changed = new HashSet<>(membership.changed());
        changed.addAll(payloadChanged);
        if (!changed.isEmpty()) {
            visible = Map.copyOf(updating);
            if (rules != null) rules.published(visible);
        }
        var notifications = new HashSet<>(membership.notificationTargets());
        notifications.addAll(touched);
        var published = new Publication(membership.removed(), changed, notifications, visible.keySet());
        initialized.clear();
        payloadChanged.clear();
        touched.clear();
        lastTouchedSection = null;
        return published;
    }

    private static Section section(BlockPos pos) { return new Section(pos.x() >> 4, pos.y() >> 4, pos.z() >> 4); }
    private static Optional<NibbleLayer> copy(NibbleLayer data) {
        return data == null ? Optional.empty() : Optional.of(data.copy());
    }
}
