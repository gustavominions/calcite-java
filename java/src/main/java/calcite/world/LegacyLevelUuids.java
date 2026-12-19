package calcite.world;

// Typed LevelUUID fields from pinned Calcite datafix/older.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Only the stock dimension, trader and valid boss-player forms of LevelUUIDFix. */
final class LegacyLevelUuids {
    private static final Set<String> DIMENSIONS = Set.of("-1", "0", "1");

    private LegacyLevelUuids() {}

    static void stockDimensions(Map<String, Tag> level, boolean convert) {
        if (!level.containsKey("DimensionData")) return;
        if (!(level.get("DimensionData") instanceof CompoundTag old)
                || !DIMENSIONS.containsAll(old.children().keySet())) throw outside();
        var dimensions = new HashMap<String, Tag>();
        old.children().forEach((id, raw) -> {
            if (!(raw instanceof CompoundTag dimension)) throw outside();
            if (!dimension.children().containsKey("DragonFight")) {
                dimensions.put(id, dimension);
                return;
            }
            if (!(dimension.children().get("DragonFight") instanceof CompoundTag fight)) throw outside();
            var data = new HashMap<>(dimension.children());
            data.put("DragonFight", convert ? dragon(fight) : fight);
            dimensions.put(id, new CompoundTag(data));
        });
        level.put("DimensionData", new CompoundTag(dimensions));
    }

    static void upgrade(Map<String, Tag> level) {
        if (level.containsKey("WanderingTraderId")) level.put("WanderingTraderId", trader(level.get("WanderingTraderId")));
        if (!level.containsKey("CustomBossEvents")) return;
        if (!(level.get("CustomBossEvents") instanceof CompoundTag old)) throw outside();
        var events = new HashMap<String, Tag>();
        old.children().forEach((id, raw) -> {
            if (!(raw instanceof CompoundTag event)) throw outside();
            var packed = new HashMap<>(event.children());
            if (packed.containsKey("Players")) {
                if (!(packed.get("Players") instanceof ListTag players)) throw outside();
                var ids = new ArrayList<Tag>();
                for (Tag tag : players.elements()) {
                    if (!(tag instanceof CompoundTag halves) || !halves.children().keySet().equals(Set.of("M", "L"))) throw outside();
                    ids.add(pair(halves.children().get("M"), halves.children().get("L")));
                }
                packed.put("Players", new ListTag(ids.isEmpty() ? 0 : 11, ids));
            }
            events.put(id, new CompoundTag(packed));
        });
        level.put("CustomBossEvents", new CompoundTag(events));
    }

    /** The logical level tag retains the unread members and does not require stock format keys. */
    static void logical(Map<String,Tag> level) {
        if (level.get("DimensionData") instanceof CompoundTag old) {
            var dimensions = new HashMap<>(old.children());
            dimensions.replaceAll((name,raw) -> {
                if (!(raw instanceof CompoundTag d) || !(d.children().get("DragonFight") instanceof CompoundTag fight))
                    return raw;
                var fields = new HashMap<>(fight.children());
                var uuid = fromNumbers(fields.get("DragonUUIDMost"),fields.get("DragonUUIDLeast"));
                if (uuid == null) return raw;
                fields.remove("DragonUUIDMost");
                fields.remove("DragonUUIDLeast");
                fields.put("Dragon",uuid);
                var converted = new HashMap<>(d.children());
                converted.put("DragonFight",new CompoundTag(fields));
                return new CompoundTag(converted);
            });
            level.put("DimensionData",new CompoundTag(dimensions));
        }
        if (level.get("WanderingTraderId") instanceof StringTag text) try {
            UUID uuid = UUID.fromString(text.value());
            level.put("WanderingTraderId",integers(uuid.getMostSignificantBits(),uuid.getLeastSignificantBits()));
        } catch (IllegalArgumentException invalid) { /* old text stays readable as a remainder */ }
        if (level.get("CustomBossEvents") instanceof CompoundTag old) {
            var events = new HashMap<>(old.children());
            events.replaceAll((name,raw) -> {
                if (!(raw instanceof CompoundTag event) || !event.children().containsKey("Players")) return raw;
                var fields = new HashMap<>(event.children());
                var input = ChunkSidecarNbt.elements(fields.get("Players"));
                var players = new ArrayList<Tag>();
                if (input != null) for (Tag value : input) {
                    var uuid = value instanceof CompoundTag player
                            ? fromNumbers(player.children().get("M"),player.children().get("L")) : null;
                    players.add(uuid == null ? value : uuid);
                }
                fields.put("Players",ChunkSidecarNbt.mixedList(players));
                return new CompoundTag(fields);
            });
            level.put("CustomBossEvents",new CompoundTag(events));
        }
    }

    private static IntArrayTag fromNumbers(Tag most,Tag least) {
        Number hi = ChunkSidecarNbt.number(most), lo = ChunkSidecarNbt.number(least);
        if (hi == null || lo == null || hi.longValue() == 0 || lo.longValue() == 0) return null;
        return integers(hi.longValue(),lo.longValue());
    }

    private static CompoundTag dragon(CompoundTag fight) {
        var fields = new HashMap<>(fight.children());
        if (fields.containsKey("DragonUUIDMost") || fields.containsKey("DragonUUIDLeast")) {
            if (fields.containsKey("Dragon")) throw outside();
            fields.put("Dragon", pair(fields.remove("DragonUUIDMost"), fields.remove("DragonUUIDLeast")));
        }
        return new CompoundTag(fields);
    }

    private static IntArrayTag trader(Tag tag) {
        if (!(tag instanceof StringTag text)) throw outside();
        try {
            UUID uuid = UUID.fromString(text.value());
            if (!uuid.toString().equalsIgnoreCase(text.value())) throw outside();
            return integers(uuid.getMostSignificantBits(), uuid.getLeastSignificantBits());
        } catch (IllegalArgumentException malformed) {
            throw outside();
        }
    }

    private static IntArrayTag pair(Tag high, Tag low) {
        if (!(high instanceof LongTag most) || most.value() == 0 || !(low instanceof LongTag least) || least.value() == 0)
            throw outside();
        return integers(most.value(), least.value());
    }

    static IntArrayTag integers(long most, long least) {
        return new IntArrayTag(new int[]{(int)(most >>> 32), (int)most, (int)(least >>> 32), (int)least});
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the typed stock level UUID slice");
    }
}
