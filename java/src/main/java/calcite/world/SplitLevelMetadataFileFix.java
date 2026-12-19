package calcite.world;

// Detached steps of pinned Calcite datafix/fixes.calx and storage/filefix.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** Metadata preparation (4771) and extraction (4772). */
public final class SplitLevelMetadataFileFix {
    private static final int LAYOUT = 4772;
    private static final List<String> DIFFICULTIES = List.of("peaceful", "easy", "normal", "hard");
    private static final Map<String, String> EXTRACT = Map.of(
            "dragon_fight", dimensionData("the_end", "ender_dragon_fight"),
            "wandering_trader_migration_data", "data/minecraft/wandering_trader.dat",
            "CustomBossEvents", "data/minecraft/custom_boss_events.dat",
            "weather_data", "data/minecraft/weather.dat",
            "scheduled_events", "data/minecraft/scheduled_events.dat",
            "game_rules", SavedGameRulesFileFix.PATH,
            "world_gen_settings", "data/minecraft/world_gen_settings.dat",
            "world_clocks", "data/minecraft/world_clocks.dat");

    private SplitLevelMetadataFileFix() {}

    public record Plan(CompoundTag level, Map<String, CompoundTag> savedData, List<String> info) {
        public Plan {
            savedData = Map.copyOf(savedData);
            info = List.copyOf(info);
        }
    }

    public record PlayerExtraction(Tag uuid, Optional<CompoundTag> nilFile) {}

    /** Plans replacement tags only, given the decoded level file and no existing sidecar files. */
    public static Plan plan(CompoundTag levelFile, long now) {
        return plan(levelFile, now, player -> {
            var extracted = EmbeddedPlayerFileFix.plan(player);
            return new PlayerExtraction(extracted.uuid(), extracted.nilFile());
        });
    }

    /** The embedded player uses its own version, regardless of the enclosing level. */
    public static Plan plan(CompoundTag levelFile, long now, Function<Tag, PlayerExtraction> playerMigration) {
        if (!(levelFile.children().get("Data") instanceof CompoundTag original)) throw outside();
        int from = ChunkSidecarNbt.version(original, -1);
        if (from < 4770 || from >= LAYOUT) throw outside();

        var level = new HashMap<>(original.children());
        if (from == 4770) prepare(level);

        var saved = new HashMap<String, CompoundTag>();
        EXTRACT.forEach((key, path) -> {
            var value = level.remove(key);
            if (value != null) saved.put(path, saved(value));
        });
        // No world generation datafix runs between 4771 and 4772; its tag is moved verbatim.
        var border = level.remove("world_border");
        if (border != null) {
            for (String dim : List.of("overworld", "the_nether", "the_end"))
                saved.put(dimensionData(dim, "world_border"), saved(border(border, dim.equals("the_nether") ? 8.0 : 1.0)));
        }
        var player = level.remove("Player");
        if (player != null) {
            var extracted = playerMigration.apply(player);
            level.put("singleplayer_uuid", extracted.uuid());
            extracted.nilFile().ifPresent(state -> saved.put(EmbeddedPlayerFileFix.NIL_PATH, state));
        }
        if (saved.isEmpty() && player == null) throw outside();

        level.put("DataVersion", new IntTag(LAYOUT));
        var rules = Optional.ofNullable(saved.get(SavedGameRulesFileFix.PATH));
        var stamped = PostLayoutWorldFileFix.plan(new CompoundTag(Map.of("Data", new CompoundTag(level))), rules, now);
        stamped.gameRules().ifPresent(value -> saved.put(SavedGameRulesFileFix.PATH, value));
        return new Plan(stamped.level(), saved, stamped.info());
    }

    static void prepare(Map<String, Tag> level) {
        int difficulty = intOr(level.remove("Difficulty"), 2);
        level.put("difficulty_settings", new CompoundTag(Map.of(
                "difficulty", new StringTag(DIFFICULTIES.get(difficulty >= 0 && difficulty < DIFFICULTIES.size() ? difficulty : 2)),
                "hardcore", truth(level.remove("hardcore")),
                "locked", truth(level.remove("DifficultyLocked")))));
        var oldFight = level.remove("DragonFight");
        if (oldFight != null) {
            var fight = oldFight;
            if (oldFight instanceof CompoundTag compound) {
                var body = new HashMap<>(compound.children());
                rename(body, "NeedsStateScanning", "needs_state_scanning");
                rename(body, "DragonKilled", "dragon_killed");
                rename(body, "PreviouslyKilled", "previously_killed");
                rename(body, "Dragon", "dragon_uuid");
                rename(body, "ExitPortalLocation", "exit_portal_location");
                rename(body, "Gateways", "gateways");
                if (truth(body.remove("IsRespawning")).value() != 0) {
                    body.put("respawn_stage", new StringTag("start"));
                    body.put("respawn_time", new IntTag(0));
                }
                fight = new CompoundTag(body);
            }
            level.put("dragon_fight", fight);
        }
        level.put("wandering_trader_migration_data", new CompoundTag(Map.of(
                "spawn_delay", new IntTag(intOr(level.remove("WanderingTraderSpawnDelay"), 24_000)),
                "spawn_chance", new IntTag(intOr(level.remove("WanderingTraderSpawnChance"), 25)))));
        level.remove("WanderingTraderId");
        level.put("weather_data", new CompoundTag(Map.of(
                "clear_weather_time", new IntTag(intOr(level.remove("clearWeatherTime"), 0)),
                "rain_time", new IntTag(intOr(level.remove("rainTime"), 0)),
                "thunder_time", new IntTag(intOr(level.remove("thunderTime"), 0)),
                "raining", truth(level.remove("raining")),
                "thundering", truth(level.remove("thundering")))));
        var events = new ArrayList<Tag>();
        var oldEvents = ChunkSidecarNbt.elements(level.remove("ScheduledEvents"));
        if (oldEvents != null) for (Tag event : oldEvents) events.add(event(event));
        level.put("scheduled_events", new CompoundTag(Map.of("events", ChunkSidecarNbt.mixedList(events))));
        var oldSettings = level.remove("WorldGenSettings");
        if (oldSettings != null) {
            var settings = oldSettings;
            if (oldSettings instanceof CompoundTag compound) {
                var body = new HashMap<>(compound.children());
                rename(body, "generate_features", "generate_structures");
                settings = new CompoundTag(body);
            }
            level.put("world_gen_settings", settings);
        }
    }

    private static Tag event(Tag old) {
        if (!(old instanceof CompoundTag compound)) return old;
        var body = new HashMap<>(compound.children());
        rename(body, "Name", "id");
        rename(body, "TriggerTime", "trigger_time");
        var oldCallback = body.remove("Callback");
        if (oldCallback != null) {
            var callback = oldCallback;
            if (oldCallback instanceof CompoundTag data) {
                var fields = new HashMap<>(data.children());
                rename(fields, "Type", "type");
                rename(fields, "Name", "id");
                callback = new CompoundTag(fields);
            }
            body.put("callback", callback);
        }
        return new CompoundTag(body);
    }

    private static Tag border(Tag tag, double divisor) {
        if (!(tag instanceof CompoundTag compound)) return tag;
        var border = new HashMap<>(compound.children());
        for (String key : List.of("center_x", "center_z")) border.computeIfPresent(key, (name, value) -> {
            var number = ChunkSidecarNbt.number(value);
            return new DoubleTag(number == null ? 0.0 : number.doubleValue() / divisor);
        });
        return new CompoundTag(border);
    }

    private static String dimensionData(String dimension, String name) {
        return "dimensions/minecraft/" + dimension + "/data/minecraft/" + name + ".dat";
    }

    private static void rename(Map<String, Tag> fields, String old, String name) {
        var tag = fields.remove(old);
        if (tag != null) fields.put(name, tag);
    }

    private static int intOr(Tag tag, int fallback) {
        var number = ChunkSidecarNbt.number(tag);
        return number == null ? fallback : number.intValue();
    }

    private static ByteTag truth(Tag tag) {
        var number = ChunkSidecarNbt.number(tag);
        return new ByteTag((byte)(number != null && number.doubleValue() != 0.0 ? 1 : 0));
    }

    private static CompoundTag saved(Tag tag) {
        return new CompoundTag(Map.of("DataVersion", new IntTag(LAYOUT), "data", tag));
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the 4770–4771 metadata-only filefix split");
    }
}
