package calcite.wire;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static calcite.wire.PlayStatsPackets.MAX_STATS;

/**
 * Owner-thread statistics and dirty-send projection from Calcite's world.stats.PlayerStats.
 * This neither accrues gameplay stats itself nor reads a player's files or authorizes requests.
 */
public final class PlayerStatsCounter {
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z0-9_.-]+:[a-z0-9/._-]+");
    private final OrderedTable stored = new OrderedTable();
    private final HashSet<String> dirty = new HashSet<>();

    /**
     * Resolved, whole built-in registry keys from the caller's approved stock view. Return -1 if
     * absent. A missing view can be represented by a lookup that always returns -1.
     */
    @FunctionalInterface
    public interface RegistryView {
        int id(String registry, String key);
        default boolean shownAsBaseItem(String itemKey) { return false; }
    }

    public record Key(PlayStatsPackets.Kind kind, String value) {
        public Key {
            Objects.requireNonNull(kind, "stat type");
            if (value == null || !IDENTIFIER.matcher(value).matches()) {
                throw new IllegalArgumentException("Expected whole statistic value identifier");
            }
        }

        public String persistentName() { return kind.key().replace(':', '.') + ':' + value.replace(':', '.'); }
    }

    public record Counted(Key key, int count) { public Counted { Objects.requireNonNull(key); } }

    public PlayerStatsCounter() {}

    /**
     * Bind decoded records in their already-resolved native insertion order. No record starts
     * dirty; call markAllDirty at a join. This does not implement the stats JSON/DFU loader.
     */
    public static PlayerStatsCounter fromDecoded(List<Counted> insertionOrder) {
        Objects.requireNonNull(insertionOrder);
        if (insertionOrder.size() > MAX_STATS) throw new IllegalArgumentException("Too many decoded statistics");
        var state = new PlayerStatsCounter();
        state.stored.reserve(insertionOrder.size());
        for (Counted count : insertionOrder) state.stored.put(count);
        return state;
    }

    public int value(Key key) {
        var value = stored.get(key.persistentName());
        return value == null ? 0 : value.count();
    }

    public void set(Key key, int count) {
        String name = key.persistentName();
        var previous = stored.get(name);
        // Native keeps the first key's registry spelling if names alias.
        stored.put(new Counted(previous == null ? key : previous.key(), count));
        dirty.add(name);
    }

    /** As native increment: upper saturation, with signed wrapping below Integer.MIN_VALUE. */
    public void award(Key key, int increment) {
        set(key, (int) Math.min(Integer.MAX_VALUE, (long) value(key) + increment));
    }

    public void markAllDirty() {
        stored.forEach(entry -> dirty.add(entry.key().persistentName()));
    }

    /** For an already-authenticated player's owner; other client commands do not drain state. */
    public Optional<PlayStatsPackets.Award> respond(PlayRespawnPackets.ClientCommand request, RegistryView registry) {
        Objects.requireNonNull(request);
        if (request != PlayRespawnPackets.ClientCommand.REQUEST_STATS) return Optional.empty();
        return Optional.of(takeDirty(registry));
    }

    /**
     * Snapshot exact pinned order: copy dirty in hash-set iteration order with its reserved
     * capacity, insert into a fresh fastutil-style open map, clear dirty and project resolved IDs.
     * Missing entries are omitted even in the middle of the list; an empty snapshot is emitted.
     */
    public PlayStatsPackets.Award takeDirty(RegistryView registry) {
        Objects.requireNonNull(registry);
        if (dirty.isEmpty()) return new PlayStatsPackets.Award(List.of());
        int expected = Math.max(12, dirty.size());
        var copied = new HashSet<String>((4 * expected + 2) / 3);
        for (String name : dirty) copied.add(name); // don't let addAll recompute capacity
        var ordered = new OrderedTable();
        for (String name : copied) ordered.put(stored.get(name));
        dirty.clear();
        var resolved = new ArrayList<PlayStatsPackets.Stat>(ordered.size);
        ordered.forEach(entry -> {
            Key key = entry.key();
            var kind = key.kind();
            int typeId = registry.id("stat_type", kind.key());
            if (typeId != kind.wireId()) return; // don't write undeclared or reordered stock IDs
            String values = kind.valueRegistry();
            if (values.equals("item") && registry.shownAsBaseItem(key.value())) return;
            int id = registry.id(values, key.value());
            if (id >= 0) resolved.add(new PlayStatsPackets.Stat(kind, id, entry.count()));
        });
        return new PlayStatsPackets.Award(resolved);
    }

    /** Native D107 open hash layout for nonnull keys and non-removing operations. */
    private static final class OrderedTable {
        private String[] names = new String[32];
        private Counted[] values = new Counted[32];
        private int size;

        Counted get(String name) {
            return values[slot(name, names)];
        }

        void put(Counted entry) {
            String name = entry.key().persistentName();
            int index = slot(name, names);
            if (names[index] != null) {
                values[index] = entry;
                return;
            }
            if (size == MAX_STATS) throw new IllegalStateException("Statistic capacity exceeded");
            names[index] = name;
            values[index] = entry;
            if (size++ >= names.length * 3 / 4) reserve(size + 1);
        }

        void forEach(Consumer<Counted> action) {
            for (int i = values.length - 1; i >= 0; i--) {
                if (values[i] != null) action.accept(values[i]);
            }
        }

        void reserve(int expected) {
            int next = names.length;
            while (expected > next * 3 / 4) next <<= 1;
            if (next == names.length) return;
            String[] newNames = new String[next];
            Counted[] newValues = new Counted[next];
            for (int i = names.length - 1; i >= 0; i--) {
                if (names[i] == null) continue;
                int at = slot(names[i], newNames);
                newNames[at] = names[i];
                newValues[at] = values[i];
            }
            names = newNames;
            values = newValues;
        }

        private static int slot(String name, String[] names) {
            int hash = name.hashCode() * 0x9e3779b9;
            int mask = names.length - 1;
            int index = (hash ^ (hash >>> 16)) & mask;
            while (names[index] != null && !names[index].equals(name)) index = (index + 1) & mask;
            return index;
        }
    }
}
