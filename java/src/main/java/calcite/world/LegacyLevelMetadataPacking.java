package calcite.world;

// Detached fields of pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** Packs the 4189–4769 level scalars into their 4770 fields before the saved-data split. */
public final class LegacyLevelMetadataPacking {
    private LegacyLevelMetadataPacking() {}

    public static int version(CompoundTag levelFile) {
        if (levelFile.children().get("Data") instanceof CompoundTag data) {
            int version = ChunkSidecarNbt.version(data, -1);
            if (version >= 4189 && version < 4770 && !data.children().containsKey("Player")) return version;
        }
        throw new UnsupportedOperationException("outside the 4189–4769 metadata packing slice");
    }

    /** Leaves boss labels and world generation data to their own typed fixers. */
    public static CompoundTag pack(CompoundTag levelFile) {
        int from = version(levelFile);
        var level = new HashMap<>(((CompoundTag)levelFile.children().get("Data")).children());
        if (from < 4424) removeLocatorFlag(level);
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
        level.put("DataVersion", new IntTag(4770));
        return new CompoundTag(Map.of("Data", new CompoundTag(level)));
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

    private static void removeLocatorFlag(Map<String, Tag> level) {
        var flag = new StringTag("minecraft:locator_bar");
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
