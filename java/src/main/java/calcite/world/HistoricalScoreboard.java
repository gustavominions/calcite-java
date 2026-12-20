package calcite.world;

// Port of the scoreboard migrations in pinned Calcite datafix/saved.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

public final class HistoricalScoreboard {
    private static final Set<String> SPECIAL = Set.of("dummy", "trigger", "deathCount", "playerKillCount",
            "totalKillCount", "health", "food", "air", "armor", "xp", "level");
    private static final Set<String> ITEM_STATS = Set.of("minecraft:crafted", "minecraft:used", "minecraft:broken",
            "minecraft:picked_up", "minecraft:dropped");
    private static final List<String> COLORS = List.of("black", "dark_blue", "dark_green", "dark_aqua", "dark_red",
            "dark_purple", "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white");
    private static final List<String> PLAIN_SLOTS = List.of("list", "sidebar", "below_name");

    private HistoricalScoreboard() {}

    public static final class LoadFailure extends UnsupportedOperationException {
        private LoadFailure(String message) { super(message); }
    }

    /** Upgrade saved scoreboard fields through the requested historical version. */
    public static CompoundTag upgrade(CompoundTag root, int version, int to) {
        int from = Math.max(1343, version);
        if (from >= 5125 || version >= to || !(root.children().get("data") instanceof CompoundTag data)) return root;
        int target = Math.min(5125, to);
        var fields = new LinkedHashMap<>(data.children());
        if (from < 3566 && target >= 3566)
            fields.computeIfPresent("DisplaySlots", (key, tag) -> slots(tag));
        fields.computeIfPresent("Objectives", (key, tag) -> rows(tag, value -> objective(value, from, target)));
        fields.computeIfPresent("Teams", (key, tag) -> rows(tag, value -> labels(value, from, target, "DisplayName",
                "MemberNamePrefix", "MemberNameSuffix")));
        fields.computeIfPresent("PlayerScores", (key, tag) -> rows(tag, value -> labels(value, from, target, "display")));
        var updated = new LinkedHashMap<>(root.children());
        updated.put("data", new CompoundTag(fields));
        return new CompoundTag(updated);
    }

    private static Tag rows(Tag data, UnaryOperator<CompoundTag> update) {
        if (!(data instanceof ListTag list) || !list.elements().stream().allMatch(t -> t instanceof CompoundTag c
                && !(c.children().size() == 1 && c.children().containsKey("")))) return data;
        return new ListTag(list.elementType(), list.elements().stream().map(t -> (Tag)update.apply((CompoundTag)t)).toList());
    }

    private static CompoundTag labels(CompoundTag data, int from, int to, String... keys) {
        var fields = new LinkedHashMap<>(data.children());
        for (String key : keys) fields.computeIfPresent(key, (ignored, tag) -> {
            if (from < 1514 && to >= 1514 && key.equals("DisplayName") && tag instanceof StringTag raw)
                return to >= 4290 ? new CompoundTag(Map.of("text", raw))
                        : new StringTag(HistoricalFlattenedEntities.textJson(raw.value()));
            if (HistoricalItemText.rejectedPrimitive(tag, from, to))
                throw new LoadFailure("legacy scoreboard label does not read as text");
            return HistoricalTextLabels.upgrade(tag, from, to, false);
        });
        return new CompoundTag(fields);
    }

    private static CompoundTag objective(CompoundTag data, int from, int to) {
        var fields = new LinkedHashMap<>(labels(data, from, to, "DisplayName").children());
        if (from <= 1451 && to >= 1452 && fields.get("CriteriaName") instanceof StringTag text && !special(text.value())) {
            var old = HistoricalProgressTables.unpack(text.value());
            fields.put("CriteriaName", new StringTag(old == null ? "dummy" : packed(old.group(), old.name())));
        }
        // 1514 uses the remainder's name, not the typed criteria name that gets written at the end.
        if (from < 1514 && to >= 1514 && !(fields.get("RenderType") instanceof StringTag)) {
            boolean health = new StringTag("health").equals(fields.get("CriteriaName"));
            fields.put("RenderType", new StringTag(health ? "hearts" : "integer"));
        }
        // CriteriaType is only read and written once the grouped-criteria schema is in use.
        // Older saves can contain an unrelated remainder field with the same name.
        if (from <= 1451 && to < 1452) return new CompoundTag(fields);
        if (fields.get("CriteriaName") instanceof StringTag text) {
            String name = text.value();
            int separator = name.indexOf(':');
            String kind = separator < 0 ? "_special" : replace(name.substring(0, separator), '.', ':');
            String id = separator < 0 ? name : replace(name.substring(separator + 1), '.', ':');
            fields.remove("CriteriaType");
            fields.put("CriteriaName", new StringTag(packed(kind, renamed(kind, id, from, to))));
        } else if (fields.get("CriteriaType") instanceof CompoundTag typed
                && typed.children().get("type") instanceof StringTag kind && typed.children().get("id") instanceof StringTag id) {
            fields.remove("CriteriaType");
            fields.put("CriteriaName", new StringTag(packed(kind.value(), renamed(kind.value(), id.value(), from, to))));
        }
        return new CompoundTag(fields);
    }

    private static String renamed(String kind, String id, int from, int to) {
        if (kind.equals("minecraft:mined")) return HistoricalBlockState.renameBlockBetween(id, from * 10, to * 10);
        if (ITEM_STATS.contains(kind)) {
            id = legacyRename("item", id, from, to);
            String full = HistoricalProgressNames.qualified(id);
            String fixed = HistoricalProgressNames.renameItem(full, from, to);
            return fixed.equals(full) ? id : fixed;
        }
        if (kind.equals("minecraft:killed") || kind.equals("minecraft:killed_by"))
            return legacyRename("entity", id, from, to);
        if (kind.equals("minecraft:custom")) {
            if (from < 1510 && to >= 1510 && id.equals("minecraft:swim_one_cm")) return "minecraft:walk_on_water_one_cm";
            if (from < 1510 && to >= 1510 && id.equals("minecraft:dive_one_cm")) return "minecraft:walk_under_water_one_cm";
            if (from < 2710 && to >= 2710 && id.equals("minecraft:play_one_minute")) return "minecraft:play_time";
        }
        return id;
    }

    private static String legacyRename(String type, String id, int from, int to) {
        if (from >= 2700) return id;
        String full = HistoricalProgressNames.qualified(id);
        String fixed = HistoricalProgressTables.rename(type, full, from * 10, Math.min(26999, to * 10));
        return fixed.equals(full) ? id : fixed;
    }

    private static boolean special(String name) {
        if (SPECIAL.contains(name)) return true;
        return COLORS.stream().anyMatch(color -> name.equals("killedByTeam." + color) || name.equals("teamkill." + color));
    }

    private static String packed(String kind, String id) {
        return kind.equals("_special") ? id : replace(kind, ':', '.') + ":" + replace(id, ':', '.');
    }

    private static String replace(String name, char from, char to) {
        int i = name.indexOf(from);
        return i < 0 ? "minecraft" + to + name : (i == 0 ? "minecraft" : name.substring(0, i)) + to + name.substring(i + 1);
    }

    private static Tag slots(Tag data) {
        if (!(data instanceof CompoundTag slots)) return data;
        var changed = new LinkedHashMap<String, Tag>();
        slots.children().forEach((key, value) -> {
            if (changed.put(slotName(key), value) != null) throw new LoadFailure("duplicate historical scoreboard display slot");
        });
        return new CompoundTag(changed);
    }

    private static String slotName(String key) {
        for (int i = 0; i < PLAIN_SLOTS.size(); i++) if (key.equals("slot_" + i)) return PLAIN_SLOTS.get(i);
        for (int i = 0; i < COLORS.size(); i++) if (key.equals("slot_" + (3 + i))) return "sidebar.team." + COLORS.get(i);
        return key;
    }
}
