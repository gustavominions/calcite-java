package calcite.wire;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.count;
import static calcite.wire.PlayPacketSupport.expect;
import static calcite.wire.PlayPacketSupport.finish;
import static calcite.wire.PlayPacketSupport.id;

/** Protocol 779 player statistics. An entry's numeric value is local to its stat type's registry. */
public final class PlayStatsPackets {
    private static final int AWARD_STATS = id(CLIENTBOUND, "award_stats");
    // Above the total number of stock entries across the nine known statistic types.
    public static final int MAX_STATS = 65_536;

    private PlayStatsPackets() {}

    /** The pinned built-in stat_type registry, in protocol ID order. */
    public enum Kind {
        MINED("mined", "block"),
        CRAFTED("crafted", "item"),
        USED("used", "item"),
        BROKEN("broken", "item"),
        PICKED_UP("picked_up", "item"),
        DROPPED("dropped", "item"),
        KILLED("killed", "entity_type"),
        KILLED_BY("killed_by", "entity_type"),
        CUSTOM("custom", "custom_stat");

        private static final Kind[] BY_ID = values();
        private final String key;
        private final String valueRegistry;

        Kind(String name, String valueRegistry) {
            this.key = "minecraft:" + name;
            this.valueRegistry = valueRegistry;
        }

        public String key() { return key; }
        /** Built-in registry name without the minecraft namespace. */
        public String valueRegistry() { return valueRegistry; }
        public int wireId() { return ordinal(); }

        static Kind fromWire(int id) throws ProtocolException {
            if (id < 0 || id >= BY_ID.length) throw new ProtocolException("Unknown Play statistic type " + id);
            return BY_ID[id];
        }
    }

    public record Stat(Kind kind, int valueId, int count) {
        public Stat {
            Objects.requireNonNull(kind, "stat type");
            if (valueId < 0) throw new IllegalArgumentException("Negative statistic registry ID");
        }
    }

    /** Counts may be signed. The original server emits no duplicate (type, ID) pairs. */
    public record Award(List<Stat> stats) {
        public Award {
            stats = List.copyOf(stats);
            if (stats.size() > MAX_STATS) throw new IllegalArgumentException("Too many statistics");
            var seen = new HashSet<Long>();
            for (Stat stat : stats) {
                long key = ((long) stat.kind().wireId() << 32) | stat.valueId();
                if (!seen.add(key)) throw new IllegalArgumentException("Duplicate statistic entry");
            }
        }
    }

    public static byte[] writeAward(Award value) throws ProtocolException {
        var w = new PacketWriter().varInt(AWARD_STATS).varInt(value.stats().size());
        for (var stat : value.stats()) {
            w.varInt(stat.kind().wireId()).varInt(stat.valueId()).varInt(stat.count());
        }
        return finish(w);
    }

    public static Award readAward(byte[] body) throws ProtocolException {
        var r = expect(body, AWARD_STATS);
        int size = count(r, MAX_STATS, 3);
        var stats = new ArrayList<Stat>(size);
        for (int i = 0; i < size; i++) {
            Kind kind = Kind.fromWire(r.varInt());
            int valueId = r.varInt();
            if (valueId < 0) throw new ProtocolException("Negative statistic registry ID");
            stats.add(new Stat(kind, valueId, r.varInt()));
        }
        r.finish();
        try {
            return new Award(stats);
        } catch (IllegalArgumentException ex) {
            throw new ProtocolException(ex.getMessage());
        }
    }
}
