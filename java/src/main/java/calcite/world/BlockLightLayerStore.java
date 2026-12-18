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

    private final LightSectionTopology topology = new LightSectionTopology();
    private final Map<Section, NibbleLayer> updating = new HashMap<>();
    private volatile Map<Section, NibbleLayer> visible = Map.of();
    private final Map<Section, NibbleLayer> queued = new HashMap<>();
    private final Set<Section> retainedColumns = new HashSet<>();
    private final Set<Section> initialized = new HashSet<>();
    private final Set<Section> payloadChanged = new HashSet<>();
    private final Set<Section> touched = new HashSet<>();
    private boolean queuedWork;

    public void updateSectionStatus(Section section, boolean empty) {
        topology.update(section, empty);
        // Only the changed section and its 26 neighboring sections can become newly allocated.
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
            Section neighbor = section.offset(dx, dy, dz);
            if (!topology.stores(neighbor) || updating.containsKey(neighbor)) continue;
            NibbleLayer saved = queued.get(neighbor);
            updating.put(neighbor, saved == null ? new NibbleLayer(0) : saved);
            initialized.add(neighbor);
        }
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
    public boolean hasInconsistencies() { return topology.hasWork() || queuedWork; }

    boolean stores(BlockPos pos) { return updating.containsKey(section(pos)); }

    int storedLevel(BlockPos pos) {
        var layer = updating.get(section(pos));
        return layer == null ? 0 : layer.get(pos.x() & 15, pos.y() & 15, pos.z() & 15);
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
        BlockPos pos = BlockPos.unpack(input.pack());
        Section section = section(pos);
        NibbleLayer current = updating.get(section);
        if (current == null) throw new IllegalArgumentException("section is not storing light");
        if (payloadChanged.add(section) && !initialized.contains(section)) {
            current = current.copy();
            updating.put(section, current);
        }
        current.set(pos.x() & 15, pos.y() & 15, pos.z() & 15, value);
        for (int x = (pos.x() - 1) >> 4; x <= (pos.x() + 1) >> 4; x++) {
            for (int y = (pos.y() - 1) >> 4; y <= (pos.y() + 1) >> 4; y++) {
                for (int z = (pos.z() - 1) >> 4; z <= (pos.z() + 1) >> 4; z++) touched.add(new Section(x, y, z));
            }
        }
    }

    public Publication publish() {
        var before = topology.pending();
        if (before.inconsistent() || queuedWork) {
            queuedWork = false;
            for (Section section : before.pendingRemoval()) {
                NibbleLayer saved = queued.remove(section);
                NibbleLayer removed = updating.remove(section);
                if (retainedColumns.contains(new Section(section.x(), 0, section.z()))) {
                    var retain = saved == null ? removed : saved;
                    if (retain != null) queued.put(section, retain);
                }
            }
            var pending = queued.entrySet().iterator();
            while (pending.hasNext()) {
                var entry = pending.next();
                var old = updating.get(entry.getKey());
                if (old == null) continue;
                if (old != entry.getValue()) {
                    updating.put(entry.getKey(), entry.getValue());
                    payloadChanged.add(entry.getKey());
                }
                pending.remove();
            }
        }
        var membership = topology.publish();
        var changed = new HashSet<>(membership.changed());
        changed.addAll(payloadChanged);
        if (!changed.isEmpty()) visible = Map.copyOf(updating);
        var notifications = new HashSet<>(membership.notificationTargets());
        notifications.addAll(touched);
        var published = new Publication(membership.removed(), changed, notifications, visible.keySet());
        initialized.clear();
        payloadChanged.clear();
        touched.clear();
        return published;
    }

    private static Section section(BlockPos pos) { return new Section(pos.x() >> 4, pos.y() >> 4, pos.z() >> 4); }
    private static Optional<NibbleLayer> copy(NibbleLayer data) {
        return data == null ? Optional.empty() : Optional.of(data.copy());
    }
}
