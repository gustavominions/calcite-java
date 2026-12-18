package calcite.game;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** A player's item cooldown clock and simultaneous expiry order from world/cooldowns.calx. */
public final class ItemCooldowns {
    public record Cooldown(String group, int start, int end) {
        public Cooldown { Objects.requireNonNull(group); }
    }

    public record Snapshot(int ticks, int capacity, List<Cooldown> entries) {
        public Snapshot { entries = List.copyOf(entries); }
    }

    private final LinkedHashMap<String, Cooldown> entries = new LinkedHashMap<>();
    private int ticks;
    private int capacity = 16;

    public static ItemCooldowns restore(Snapshot snapshot) {
        if (snapshot.capacity() < 16 || snapshot.entries().size() > 65_536) {
            throw new IllegalArgumentException("invalid cooldown snapshot");
        }
        ItemCooldowns result = new ItemCooldowns();
        result.ticks = snapshot.ticks();
        result.capacity = snapshot.capacity();
        for (Cooldown c : snapshot.entries()) result.entries.put(c.group(), c);
        return result;
    }

    public Snapshot snapshot() { return new Snapshot(ticks, capacity, new ArrayList<>(entries.values())); }

    public float left(String group) {
        Cooldown entry = entries.get(group);
        if (entry == null) return 0;
        float duration = entry.end() - entry.start();
        float remaining = (float) entry.end() - ((float) ticks + 0F);
        float fraction = remaining / duration;
        return fraction < 0 ? 0 : fraction > 1 ? 1 : fraction;
    }

    public boolean isOnCooldown(String group) { return left(group) > 0; }

    public void add(String group, int time) {
        if (entries.put(group, new Cooldown(group, ticks, ticks + time)) == null
                && entries.size() > (long) capacity * 3 / 4 && capacity < 1 << 30) {
            capacity *= 2;
        }
    }

    public void remove(String group) { entries.remove(group); }

    public List<String> tick() {
        ++ticks;
        List<String> expired = null;
        var iterator = entries.values().iterator();
        while (iterator.hasNext()) {
            Cooldown c = iterator.next();
            if (c.end() <= ticks) {
                if (expired == null) expired = new ArrayList<>();
                expired.add(c.group());
                iterator.remove();
            }
        }
        if (expired == null) return List.of();
        int mask = capacity - 1;
        expired.sort(Comparator.comparingInt(group -> hash(group) & mask));
        return List.copyOf(expired);
    }

    public static int fromSeconds(float seconds) { return (int) Math.floor(seconds * 20F); }

    private static int hash(String group) {
        int split = group.indexOf(':');
        String namespace = split >= 0 ? group.substring(0, split) : "minecraft";
        String path = split >= 0 ? group.substring(split + 1) : group;
        int hash = namespace.hashCode() * 31 + path.hashCode();
        return hash ^ (hash >>> 16);
    }
}
