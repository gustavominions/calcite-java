package calcite.plugin;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** An ownership key. The Java host stores opaque bytes, not upstream's NBT save format. */
public record PluginDataKey(Owner owner, String ownerId, Lifetime lifetime, String name)
        implements Comparable<PluginDataKey> {
    public enum Owner { GLOBAL, PLAYER, WORLD }
    public enum Lifetime { SESSION, SAVED }

    public PluginDataKey {
        Objects.requireNonNull(owner);
        Objects.requireNonNull(ownerId);
        Objects.requireNonNull(lifetime);
        Objects.requireNonNull(name);
        if (name.isEmpty() || name.getBytes(StandardCharsets.UTF_8).length > 256
                || name.indexOf('\0') >= 0) throw new IllegalArgumentException("invalid record name");
        if (ownerId.getBytes(StandardCharsets.UTF_8).length > 256 || ownerId.indexOf('\0') >= 0)
            throw new IllegalArgumentException("invalid owner ID");
        switch (owner) {
            case GLOBAL -> {
                if (!ownerId.isEmpty()) throw new IllegalArgumentException("global owner must be empty");
            }
            case PLAYER -> {
                if (!UUID.fromString(ownerId).toString().equals(ownerId))
                    throw new IllegalArgumentException("player ID must be a canonical UUID");
            }
            case WORLD -> {
                if (ownerId.isBlank()) throw new IllegalArgumentException("world ID must be nonblank");
            }
        }
    }

    public static PluginDataKey global(Lifetime lifetime, String name) {
        return new PluginDataKey(Owner.GLOBAL, "", lifetime, name);
    }

    public static PluginDataKey player(UUID player, Lifetime lifetime, String name) {
        return new PluginDataKey(Owner.PLAYER, player.toString(), lifetime, name);
    }

    public static PluginDataKey world(String world, Lifetime lifetime, String name) {
        return new PluginDataKey(Owner.WORLD, world, lifetime, name);
    }

    @Override
    public int compareTo(PluginDataKey other) {
        int result = owner.compareTo(other.owner);
        if (result == 0) result = ownerId.compareTo(other.ownerId);
        if (result == 0) result = lifetime.compareTo(other.lifetime);
        if (result == 0) result = name.compareTo(other.name);
        return result;
    }
}
