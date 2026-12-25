package calcite.world;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pinned 26.4.1 light section data/neighbor membership and publication boundary.
 * Owner thread mutates the topology. Immutable visible lifetime snapshots may be read
 * independently. Light nibbles, queued saved layers and skylight column tops are external.
 */
public final class LightSectionTopology {
    private static final int DATA = 32, NEIGHBORS = 31;
    public enum Type { EMPTY, LIGHT_ONLY, LIGHT_AND_DATA }

    /** Vanilla SectionPos packs signed 22/20/22 bit coordinates; offsets wrap identically. */
    public record Section(int x, int y, int z) {
        public Section {
            x = (x << 10) >> 10;
            y = (y << 12) >> 12;
            z = (z << 10) >> 10;
        }
        public long packed() {
            return ((x & 0x3fffffL) << 42) | ((z & 0x3fffffL) << 20) | (y & 0xfffffL);
        }
        public static Section unpack(long key) {
            return new Section((int) (key >> 42), (int) (key << 44 >> 44), (int) (key << 22 >> 42));
        }
        Section offset(int dx, int dy, int dz) { return new Section(x + dx, y + dy, z + dz); }
    }

    public record Pending(Map<Section,Integer> states, Set<Section> updating, Set<Section> pendingRemoval,
                          Set<Section> changed, Set<Section> notificationTargets, boolean inconsistent) {
        public Pending {
            states = Map.copyOf(states);
            updating = Set.copyOf(updating);
            pendingRemoval = Set.copyOf(pendingRemoval);
            changed = Set.copyOf(changed);
            notificationTargets = Set.copyOf(notificationTargets);
        }
    }

    public record Publication(Set<Section> removed, Set<Section> changed, Set<Section> notificationTargets,
                              Set<Section> visible) {
        public Publication {
            removed = Set.copyOf(removed);
            changed = Set.copyOf(changed);
            notificationTargets = Set.copyOf(notificationTargets);
            visible = Set.copyOf(visible);
        }
    }

    private final Map<Section,Integer> states = new HashMap<>();
    private final Set<Section> updating = new HashSet<>();
    private final Set<Section> removing = new HashSet<>();
    private final Set<Section> changed = new HashSet<>();
    private final Set<Section> affected = new HashSet<>();
    private volatile Set<Section> visible = Set.of();
    private boolean inconsistent;

    public int stateBits(Section section) { return states.getOrDefault(section, 0); }
    public int neighborCount(Section section) { return stateBits(section) & NEIGHBORS; }
    public Type type(Section section) {
        int state = stateBits(section);
        return state == 0 ? Type.EMPTY : (state & DATA) != 0 ? Type.LIGHT_AND_DATA : Type.LIGHT_ONLY;
    }
    public boolean stores(Section section) { return updating.contains(section); }
    public boolean visible(Section section) { return visible.contains(section); }
    public Set<Section> visibleSections() { return visible; }
    public boolean hasWork() { return inconsistent; }

    /** The section and its 26 neighbors change only on a real EMPTY/DATA transition. */
    public void update(Section section, boolean empty) {
        update(section,empty,null);
    }

    /** Identify only topology removals caused by a departing column. */
    void update(Section section,boolean empty,Set<Section> departed) {
        Objects.requireNonNull(section, "section");
        int had = stateBits(section);
        int next = empty ? had & ~DATA : had | DATA;
        if (had == next) return;
        put(section, next, departed);
        int step = empty ? -1 : 1;
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
            if ((dx | dy | dz) == 0) continue;
            Section neighbor = section.offset(dx, dy, dz);
            int before = stateBits(neighbor);
            int count = (before & NEIGHBORS) + step;
            if (count < 0 || count > 26) throw new IllegalStateException("invalid light section neighbor count " + count);
            put(neighbor, (before & DATA) | count, departed);
        }
    }

    /** Equivalent to individual section-status calls in the order supplied. */
    public void updateColumn(int x, int z, List<Integer> ys, boolean empty) {
        for (int y : ys) update(new Section(x, y, z), empty);
    }

    /** Removal remains pending until publication and can be cancelled by reactivation. */
    public Publication publish() {
        Set<Section> removed = Set.copyOf(removing);
        if (inconsistent) {
            inconsistent = false;
            updating.removeAll(removing);
            changed.addAll(removing);
            removing.clear();
        }
        if (!changed.isEmpty()) visible = Set.copyOf(updating);
        var publication = new Publication(removed, changed, affected, visible);
        changed.clear();
        affected.clear();
        return publication;
    }

    public Pending pending() { return new Pending(states, updating, removing, changed, affected, inconsistent); }

    Set<Section> pendingChanges(){return Set.copyOf(changed);}

    private void put(Section section, int state, Set<Section> departed) {
        if (state != 0) {
            if (states.put(section, state) == null) initialize(section);
        } else if (states.remove(section) != null) {
            removing.add(section);
            if(departed!=null)departed.add(section);
            inconsistent = true;
        }
    }

    private void initialize(Section section) {
        if (removing.remove(section)) return;
        updating.add(section);
        changed.add(section);
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++)
            affected.add(section.offset(dx, dy, dz));
        inconsistent = true;
    }
}
