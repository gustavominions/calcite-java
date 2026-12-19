package calcite.world;

// Detached fields of pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Packs supported old level scalars into their 4770 fields before the saved-data split. */
public final class LegacyLevelMetadataPacking {
    private static final int LAST_BOSS_TEXT_FIX = 4292;
    private static final int SAVED_DATA_PREPARATION = 4771;

    private LegacyLevelMetadataPacking() {}

    public static int version(CompoundTag levelFile) {
        if (levelFile.children().get("Data") instanceof CompoundTag data) {
            int version = ChunkSidecarNbt.version(data, -1);
            if ((version >= 2230 && version < 2550) || (version >= 2730 && version < 4770)) return version;
            if (version >= 1519 && version < 2230 && data.children().get("generatorName") instanceof StringTag name
                    && name.value().equalsIgnoreCase("flat")) return version;
            if (version >= 1343 && version < 2230 && data.children().get("generatorName") instanceof StringTag name
                    && name.value().equalsIgnoreCase("buffet") && !data.children().containsKey("Player")) {
                var options = data.children().get("generatorOptions");
                if (version < 1506 ? options instanceof StringTag : options == null || options instanceof CompoundTag) return version;
            }
            if (version >= 1343 && version < 1519 && data.children().get("generatorName") instanceof StringTag name) {
                var options = data.children().get("generatorOptions");
                if (name.value().equalsIgnoreCase("flat")
                        && (options == null || version < 1506 && options instanceof StringTag
                        || version >= 1506 && options instanceof CompoundTag)) return version;
                if (name.value().equalsIgnoreCase("default") && !data.children().containsKey("Player")
                        && (options == null || options instanceof StringTag text && text.value().isEmpty())) return version;
            }
        }
        throw new UnsupportedOperationException("outside the stock legacy metadata packing slice");
    }

    /** Leaves boss labels, world generation data and embedded players to their own typed fixers. */
    public static CompoundTag pack(CompoundTag levelFile) {
        int from = version(levelFile);
        var level = packFields((CompoundTag)levelFile.children().get("Data"), from);
        level.put("DataVersion", new IntTag(4770));
        return new CompoundTag(Map.of("Data", new CompoundTag(level)));
    }

    /** Upgrades level data after the boss text fixes without moving out any saved data. */
    public static CompoundTag upgradeLevelTail(CompoundTag input, int from) {
        if (from < LAST_BOSS_TEXT_FIX)
            throw new UnsupportedOperationException("outside the modern level metadata tail");
        if (from >= SAVED_DATA_PREPARATION) return input;
        if (input.children().get("CustomBossEvents") instanceof CompoundTag events)
            for (Tag value : events.children().values())
                if (value instanceof CompoundTag boss && hasItemHover(boss.children().get("Name")))
                    throw new UnsupportedOperationException("boss label item migrations are not ported");
        var level = packFields(input, from);
        SplitLevelMetadataFileFix.prepare(level);
        return new CompoundTag(level);
    }

    private static boolean hasItemHover(Tag name) {
        if (name instanceof ListTag list) return list.elements().stream().anyMatch(LegacyLevelMetadataPacking::hasItemHover);
        if (!(name instanceof CompoundTag label)) return false;
        var fields = label.children();
        if (fields.get("hover_event") instanceof CompoundTag hover) {
            var action = hover.children().get("action");
            if (new StringTag("show_item").equals(action)) return true;
            if (new StringTag("show_text").equals(action) && hasItemHover(hover.children().get("value"))) return true;
        }
        return hasItemHover(fields.get("extra")) || hasItemHover(fields.get("separator"));
    }

    private static Map<String, Tag> packFields(CompoundTag input, int from) {
        var level = new HashMap<>(input.children());
        if (from < 2550) LegacyLevelUuids.stockDimensions(level, from < 2514);
        if (from < 2514) LegacyLevelUuids.upgrade(level);
        if (from < 2538) hoistGeneration(level);
        if (from < 3440) removeFlag(level, "minecraft:update_1_20");
        if (from < 3459 && !level.containsKey("DragonFight")) level.put("DragonFight", legacyDragonFight(level));
        if (from < 3939) removeFlag(level, "minecraft:update_1_21");
        if (from < 4067) removeFlag(level, "minecraft:bundle");
        if (from < 4180) removeFlag(level, "minecraft:winter_drop");
        if (from < 4424) removeFlag(level, "minecraft:locator_bar");
        if (from < 4544) level.put("world_border", legacyBorder(level));
        if (from < 4548) level.put("spawn", legacySpawn(level));
        if (from < 4658) {
            var rules = level.remove("GameRules");
            if (rules != null) level.put("game_rules", rules instanceof CompoundTag map ? LegacyGameRulePacking.pack(map) : rules);
        }
        if (from < 4766) {
            long gameTime = number(level.get("Time"), 0).longValue();
            long dayTime = number(level.remove("DayTime"), gameTime).longValue();
            var clock = new CompoundTag(Map.of("total_ticks", new LongTag(dayTime), "paused", new ByteTag((byte)0)));
            level.put("world_clocks", new CompoundTag(Map.of("minecraft:overworld", clock)));
        }
        return level;
    }

    private static void hoistGeneration(Map<String, Tag> level) {
        var raw = level.getOrDefault("WorldGenSettings", new CompoundTag(Map.of()));
        if (!(raw instanceof CompoundTag settings))
            throw new UnsupportedOperationException("legacy world generation fields require a compound");
        var packed = new HashMap<>(settings.children());
        for (String field : List.of("RandomSeed", "generatorName", "generatorOptions", "generatorVersion",
                "legacy_custom_options", "MapFeatures", "BonusChest")) {
            var value = level.remove(field);
            if (value != null) packed.put(field, value);
        }
        level.put("WorldGenSettings", new CompoundTag(packed));
    }

    private static CompoundTag legacyBorder(Map<String, Tag> level) {
        return new CompoundTag(Map.of(
                "center_x", new DoubleTag(number(level.remove("BorderCenterX"), 0).doubleValue()),
                "center_z", new DoubleTag(number(level.remove("BorderCenterZ"), 0).doubleValue()),
                "size", new DoubleTag(number(level.remove("BorderSize"), 5.999997e7f).doubleValue()),
                "lerp_time", new LongTag(number(level.remove("BorderSizeLerpTime"), 0).longValue()),
                "lerp_target", new DoubleTag(number(level.remove("BorderSizeLerpTarget"), 0).doubleValue()),
                "safe_zone", new DoubleTag(number(level.remove("BorderSafeZone"), 5).doubleValue()),
                "damage_per_block", new DoubleTag(number(level.remove("BorderDamagePerBlock"), 0.2d).doubleValue()),
                "warning_blocks", new IntTag(number(level.remove("BorderWarningBlocks"), 5).intValue()),
                "warning_time", new IntTag(number(level.remove("BorderWarningTime"), 15).intValue())));
    }

    private static CompoundTag legacySpawn(Map<String, Tag> level) {
        int x = number(level.remove("SpawnX"), 0).intValue();
        int y = number(level.remove("SpawnY"), 0).intValue();
        int z = number(level.remove("SpawnZ"), 0).intValue();
        float yaw = number(level.remove("SpawnAngle"), 0).floatValue();
        return new CompoundTag(Map.of(
                "dimension", new StringTag("minecraft:overworld"), "pos", new IntArrayTag(new int[]{x, y, z}),
                "yaw", new FloatTag(yaw), "pitch", new FloatTag(0)));
    }

    private static Tag legacyDragonFight(Map<String, Tag> level) {
        if (!(level.get("DimensionData") instanceof CompoundTag dimensions)
                || !(dimensions.children().get("1") instanceof CompoundTag end)
                || !end.children().containsKey("DragonFight")) return new CompoundTag(Map.of());
        var old = end.children().get("DragonFight");
        if (!(old instanceof CompoundTag fight)
                || !(fight.children().get("ExitPortalLocation") instanceof CompoundTag location)) return old;
        var x = ChunkSidecarNbt.number(location.children().get("X"));
        var y = ChunkSidecarNbt.number(location.children().get("Y"));
        var z = ChunkSidecarNbt.number(location.children().get("Z"));
        if (x == null || y == null || z == null) return old;
        var fields = new HashMap<>(fight.children());
        fields.put("ExitPortalLocation", new IntArrayTag(new int[]{x.intValue(), y.intValue(), z.intValue()}));
        return new CompoundTag(fields);
    }

    private static void removeFlag(Map<String, Tag> level, String name) {
        var flag = new StringTag(name);
        var removed = new ArrayList<Tag>();
        var oldRemoved = ChunkSidecarNbt.elements(level.get("removed_features"));
        if (oldRemoved != null) removed.addAll(oldRemoved);
        var enabled = ChunkSidecarNbt.elements(level.get("enabled_features"));
        if (enabled != null) {
            var kept = new ArrayList<Tag>();
            for (var feature : enabled) {
                if (flag.equals(feature)) removed.add(feature);
                else kept.add(feature);
            }
            level.put("enabled_features", ChunkSidecarNbt.mixedList(kept));
        }
        if (!removed.isEmpty()) level.put("removed_features", ChunkSidecarNbt.mixedList(removed));
    }

    private static Number number(Tag value, Number fallback) {
        var number = ChunkSidecarNbt.number(value);
        return number == null ? fallback : number;
    }
}
