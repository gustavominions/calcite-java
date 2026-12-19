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
            if (version >= 2230 && version < 4770) return version;
            if (version >= 1519 && version < 2230 && data.children().get("generatorName") instanceof StringTag name
                    && name.value().equalsIgnoreCase("flat")) return version;
            if (version >= 1343 && version < 2230 && data.children().get("generatorName") instanceof StringTag name
                    && name.value().equalsIgnoreCase("buffet") && !data.children().containsKey("Player")) {
                var options = data.children().get("generatorOptions");
                if (version < 1506 ? options instanceof StringTag : options == null || options instanceof CompoundTag) return version;
            }
            Tag generator = data.children().get("generatorName");
            Tag options = data.children().get("generatorOptions");
            if (version >= 99 && version < 1519 && (generator == null
                    || generator instanceof StringTag name && name.value().equalsIgnoreCase("default"))
                    && (options == null || options instanceof StringTag text && text.value().isEmpty())) return version;
            if (version >= 1343 && version < 1519 && generator instanceof StringTag name
                    && name.value().equalsIgnoreCase("flat") && (options == null
                    || version < 1506 && options instanceof StringTag
                    || version >= 1506 && options instanceof CompoundTag)) return version;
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
        return upgradeLevelFields(input,from);
    }

    /** The logical level migration; leaves the source DataVersion and embedded player unchanged. */
    public static CompoundTag upgradeLevelFields(CompoundTag input,int from) {
        var fixed = upgradeLogicalLevelFields(input,from);
        if (fixed.endOptions()) throw new UnsupportedOperationException("level buffet options need a logical End member");
        return fixed.data();
    }

    public record LogicalLevel(CompoundTag data,boolean endOptions) {
        public String snbt() {
            return endOptions ? NbtInspection.printLogicalEndMember(data,"world_gen_settings","generatorOptions")
                    : NbtInspection.print(data);
        }
    }

    /** Detached level migration which can display a logical End without writing invalid NBT. */
    public static LogicalLevel upgradeLogicalLevelFields(CompoundTag input,int from) {
        if (from >= SAVED_DATA_PREPARATION) return new LogicalLevel(input,false);
        CompoundTag source = input;
        boolean endOptions = false;
        if (from < 1506 && input.children().get("generatorName") instanceof StringTag generator) {
            var fields = new HashMap<>(input.children());
            Tag options = fields.get("generatorOptions");
            if (generator.value().equalsIgnoreCase("flat")) {
                String text = options instanceof StringTag flat ? flat.value() : "";
                fields.put("generatorOptions",LegacyFlatOptions.decode(text,Math.max(1343,from)));
            } else if (generator.value().equalsIgnoreCase("buffet") && options instanceof StringTag buffet) {
                Tag decoded;
                try { decoded = LegacyBuffetOptions.decodeLogical(buffet.value()); }
                catch (LegacyBuffetOptions.MalformedOptions malformed) { throw malformed; }
                catch (IllegalArgumentException unsupported) {
                    throw new UnsupportedOperationException("outside the logical buffet parser");
                }
                if (decoded == null) {
                    fields.remove("generatorOptions");
                    endOptions = true;
                } else fields.put("generatorOptions",decoded);
            }
            source = new CompoundTag(fields);
        }
        var level = packFields(source,from,false);
        if (level.get("CustomBossEvents") instanceof CompoundTag events)
            level.put("CustomBossEvents", SavedBossEventsMigration.upgradeEvents(events, from, SAVED_DATA_PREPARATION));
        SplitLevelMetadataFileFix.prepare(level);
        if (endOptions && level.get("world_gen_settings") instanceof CompoundTag worldgen) {
            var settings = new HashMap<>(worldgen.children());
            settings.remove("generatorOptions");
            level.put("world_gen_settings",new CompoundTag(settings));
        } else endOptions = false;
        return new LogicalLevel(new CompoundTag(level),endOptions);
    }

    private static Map<String, Tag> packFields(CompoundTag input, int from) {
        return packFields(input,from,true);
    }

    private static Map<String, Tag> packFields(CompoundTag input,int from,boolean physical) {
        var level = new HashMap<>(input.children());
        if (physical && from < 2550) LegacyLevelUuids.stockDimensions(level, from < 2514);
        if (from < 2514) {
            if (physical) LegacyLevelUuids.upgrade(level);
            else LegacyLevelUuids.logical(level);
        }
        if (from < 2538) hoistGeneration(level,physical);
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

    private static void hoistGeneration(Map<String,Tag> level,boolean physical) {
        Tag raw = level.getOrDefault("WorldGenSettings",new CompoundTag(Map.of()));
        if (physical && !(raw instanceof CompoundTag))
            throw new UnsupportedOperationException("legacy world generation fields require a compound");
        var packed = raw instanceof CompoundTag settings ? new HashMap<>(settings.children()) : null;
        for (String field : List.of("RandomSeed", "generatorName", "generatorOptions", "generatorVersion",
                "legacy_custom_options", "MapFeatures", "BonusChest")) {
            var value = level.remove(field);
            if (packed != null && value != null) packed.put(field,value);
        }
        level.put("WorldGenSettings",packed == null ? raw : new CompoundTag(packed));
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
