package calcite.world;

// Port of pinned Calcite datafix/progress.calx and storage/progress.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader.NumberToken;
import calcite.wire.MinecraftProtocol;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import static java.util.Map.entry;

/** Rules for typed saved statistics and advancement criteria. */
public final class HistoricalPlayerProgress {
    private static final String STOCK = "minecraft:";
    private static final String BIOME_CRITERIA = "minecraft:adventure/adventuring_time";
    private static final String CAT_CATALOGUE = "minecraft:husbandry/complete_catalogue";
    private static final Set<String> ENTITY_CRITERIA = Set.of("minecraft:adventure/kill_a_mob",
            "minecraft:adventure/kill_all_mobs", "minecraft:husbandry/bred_all_animals");
    private static final Set<String> ITEM_STATS = Set.of("minecraft:crafted", "minecraft:used", "minecraft:broken",
            "minecraft:picked_up", "minecraft:dropped");
    private static final Set<String> STATS_GROUPS = Set.of("minecraft:mined", "minecraft:crafted", "minecraft:used", "minecraft:broken",
            "minecraft:picked_up", "minecraft:dropped", "minecraft:killed", "minecraft:killed_by", "minecraft:custom");
    private static final Set<String> CAT_TEXTURES = Set.of("tabby", "black", "red", "siamese", "british_shorthair", "calico",
            "persian", "ragdoll", "white", "jellie", "all_black");
    private static final Map<String, String> ADVANCEMENTS_2846 = Map.of("husbandry/play_jukebox_in_meadows",
            "adventure/play_jukebox_in_meadows", "adventure/caves_and_cliff", "adventure/fall_from_world_height",
            "adventure/ride_strider_in_overworld_lava", "nether/ride_strider_in_overworld_lava");
    private static final Map<String, String> ADVANCEMENTS_4769 = Map.ofEntries(
            entry("building_blocks/chiseled_stone_bricks_stone_from_stonecutting", "building_blocks/chiseled_stone_bricks_from_stone_stonecutting"),
            entry("building_blocks/end_stone_brick_slab_from_end_stone_brick_stonecutting", "building_blocks/end_stone_brick_slab_from_end_stone_bricks_stonecutting"),
            entry("building_blocks/end_stone_brick_stairs_from_end_stone_brick_stonecutting", "building_blocks/end_stone_brick_stairs_from_end_stone_bricks_stonecutting"),
            entry("decorations/end_stone_brick_wall_from_end_stone_brick_stonecutting", "decorations/end_stone_brick_wall_from_end_stone_bricks_stonecutting"),
            entry("building_blocks/mossy_stone_brick_slab_from_mossy_stone_brick_stonecutting", "building_blocks/mossy_stone_brick_slab_from_mossy_stone_bricks_stonecutting"),
            entry("building_blocks/mossy_stone_brick_stairs_from_mossy_stone_brick_stonecutting", "building_blocks/mossy_stone_brick_stairs_from_mossy_stone_bricks_stonecutting"),
            entry("building_blocks/mossy_stone_brick_wall_from_mossy_stone_brick_stonecutting", "decorations/mossy_stone_brick_wall_from_mossy_stone_bricks_stonecutting"),
            entry("building_blocks/prismarine_brick_slab_from_prismarine_stonecutting", "building_blocks/prismarine_brick_slab_from_prismarine_bricks_stonecutting"),
            entry("building_blocks/prismarine_brick_stairs_from_prismarine_stonecutting", "building_blocks/prismarine_brick_stairs_from_prismarine_bricks_stonecutting"),
            entry("building_blocks/quartz_slab_from_stonecutting", "building_blocks/quartz_slab_from_quartz_block_stonecutting"),
            entry("decorations/stone_brick_walls_from_stone_stonecutting", "decorations/stone_brick_wall_from_stone_stonecutting"));

    private static final int NO_VERSION = 1343;
    private HistoricalPlayerProgress() {}

    /** Warning attached to a progress document that keeps its original value. */
    public enum Fallback { NONE, BAD_VERSION, FIXER_REJECTED }
    public record Loaded(Object data, Integer version, Fallback fallback) {}

    /** Current game fix on JSON already decoded by the save reader. Never serializes or writes it. */
    public static Loaded load(boolean statistics, Object data) {
        Integer version = version(data);
        if (version == null) return new Loaded(data, null, Fallback.BAD_VERSION);
        if (!(data instanceof Map<?, ?> fields) || version >= MinecraftProtocol.DATA_VERSION)
            return new Loaded(data, version, Fallback.NONE);
        var source = copy(fields);
        boolean hasStamp = !statistics && source.containsKey("DataVersion");
        Object stamp = statistics ? null : source.remove("DataVersion");
        try {
            var fixed = fix(statistics, source, version);
            if (hasStamp) fixed.put("DataVersion", stamp);
            return new Loaded(fixed, version, Fallback.NONE);
        } catch (InvalidProgress rejected) {
            return new Loaded(data, version, Fallback.FIXER_REJECTED);
        }
    }

    /** Source data version, or null for a number Gson cannot represent as an int. */
    public static Integer version(Object value) {
        if (!(value instanceof Map<?, ?> fields) || !(fields.get("DataVersion") instanceof NumberToken token))
            return NO_VERSION;
        try {
            var number = new BigDecimal(token.text());
            return Math.abs((long)number.scale()) >= 10_000 ? null : number.intValue();
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    /** Typed rules only: the advancement wrapper, not this function, owns the version field. */
    public static Map<String, Object> fix(boolean statistics, Map<String, Object> root, int from) {
        if (from >= (statistics ? 5012 : 4769)) return copy(root);
        from = Math.max(from, Integer.MIN_VALUE / 10);
        return statistics ? stats(root,from) : advancements(root,from);
    }

    private static Map<String, Object> stats(Map<String, Object> root, int from) {
        Map<String, Object> document = root;
        boolean raw = from * 10 < HistoricalProgressTables.GROUPED_COUNTERS;
        if (raw) document = HistoricalProgressTables.groupCounters(root);
        if (!(document.get("stats") instanceof Map<?, ?> groups)) return document;
        var fixed = copy(groups);
        for (var group : fixed.entrySet()) {
            String kind = group.getKey();
            if (!STATS_GROUPS.contains(kind) || !(group.getValue() instanceof Map<?, ?> counters)
                    || !counters.values().stream().allMatch(NumberToken.class::isInstance)) continue;
            var values = new LinkedHashMap<String, Object>();
            counters.forEach((name, value) -> {
                String id = statisticName(qualified((String)name), kind, from);
                BigDecimal number;
                try { number = new BigDecimal(((NumberToken)value).text()); }
                catch (NumberFormatException invalid) { throw new InvalidProgress("invalid statistic value"); }
                if (Math.abs((long)number.scale()) >= 10_000) throw new InvalidProgress("invalid statistic scale");
                values.put(id, new NumberToken(Integer.toString(number.intValue())));
            });
            group.setValue(values);
        }
        var result = new LinkedHashMap<>(document);
        result.put("stats", fixed);
        return result;
    }

    private static String statisticName(String id, String kind, int from) {
        String type = kind.equals("minecraft:mined") ? "block" : ITEM_STATS.contains(kind) ? "item"
                : kind.equals("minecraft:custom") ? "stat" : "entity";
        if (from < 2700) {
            id = HistoricalProgressTables.rename(type, id, Math.max(from * 10, HistoricalProgressTables.GROUPED_COUNTERS));
            if (type.equals("block")) id = HistoricalProgressTables.rename("block", id, from * 10);
        }
        return switch (type) {
            case "block" -> HistoricalBlockState.renameBlock(id, Math.max(2700, from));
            case "item" -> renameItem(id, from);
            case "stat" -> from < 2710 && id.equals("minecraft:play_one_minute") ? "minecraft:play_time" : id;
            default -> id;
        };
    }

    private static String renameItem(String id, int from) {
        return HistoricalProgressNames.renameItem(id, from);
    }

    private static Map<String, Object> advancements(Map<String, Object> root, int from) {
        var fixed = new LinkedHashMap<>(root);
        fixed.replaceAll((key, value) -> {
            if (key.equals(BIOME_CRITERIA)) return criteria(value, k -> HistoricalChunkBiomes.rename(criterion(k, "biome", from), Math.max(from,2700), 2843), true);
            if (ENTITY_CRITERIA.contains(key)) return criteria(value, k -> criterion(k, "entity", from), true);
            return value;
        });
        if (from < 2700) for (int key : HistoricalProgressTables.advancementKeys()) {
            if (key > from * 10) fixed = renameKeys(fixed, name -> {
                String lookup = key == 15010 ? name : qualified(name);
                String renamed = HistoricalProgressTables.advancementAt(lookup, key);
                return renamed.equals(lookup) ? name : renamed;
            });
        }
        if (from < 2846) fixed = renameKeys(fixed, name -> renamed(name, STOCK, ADVANCEMENTS_2846));
        if (from < 3086)
            fixed.computeIfPresent(CAT_CATALOGUE, (k, v) -> criteria(v, HistoricalPlayerProgress::catTexture, false));
        if (from < 3097)
            fixed.computeIfPresent(CAT_CATALOGUE, (k, v) -> criteria(v, name -> name.equals("minecraft:british") ? "minecraft:british_shorthair" : name, false));
        if (from < 4311) fixed = renameKeys(fixed, name -> qualified(name).equals("minecraft:nether/use_lodestone")
                ? "minecraft:adventure/use_lodestone" : name);
        return renameKeys(fixed, name -> renamed(name, "minecraft:recipes/", ADVANCEMENTS_4769));
    }

    private static String criterion(String name, String type, int from) {
        String id = qualified(name);
        return from < 2700 ? HistoricalProgressTables.rename(type, id, from * 10) : id;
    }

    private static Object criteria(Object value, UnaryOperator<String> rename, boolean typed) {
        if (!(value instanceof Map<?, ?> fields) || !(fields.get("criteria") instanceof Map<?, ?> names)
                || typed && !names.values().stream().allMatch(String.class::isInstance)) return value;
        var fixed = new LinkedHashMap<String, Object>();
        names.forEach((k, v) -> put(fixed, rename.apply((String)k), v, !typed));
        var result = copy(fields);
        result.put("criteria", fixed);
        return result;
    }

    private static LinkedHashMap<String, Object> renameKeys(Map<String, Object> fields, UnaryOperator<String> rename) {
        var fixed = new LinkedHashMap<String, Object>();
        fields.forEach((key, value) -> put(fixed, key.equals(BIOME_CRITERIA) || ENTITY_CRITERIA.contains(key) ? key : rename.apply(key), value, true));
        return fixed;
    }

    private static void put(Map<String, Object> target, String key, Object value, boolean distinct) {
        if (distinct && target.containsKey(key)) throw new InvalidProgress("duplicate historical advancement field " + key);
        target.put(key, value);
    }

    public static final class InvalidProgress extends IllegalArgumentException {
        private InvalidProgress(String message) { super(message); }
    }

    private static String catTexture(String name) {
        String prefix = "textures/entity/cat/";
        if (name.startsWith(prefix) && name.endsWith(".png")) {
            String texture = name.substring(prefix.length(), name.length() - 4);
            if (CAT_TEXTURES.contains(texture)) return STOCK + (texture.equals("british_shorthair") ? "british" : texture);
        }
        return name;
    }

    private static String renamed(String name, String prefix, Map<String, String> names) {
        String full = qualified(name);
        String next = full.startsWith(prefix) ? names.get(full.substring(prefix.length())) : null;
        return next == null ? name : prefix + next;
    }

    private static String qualified(String name) {
        return HistoricalProgressNames.qualified(name);
    }

    private static LinkedHashMap<String, Object> copy(Map<?, ?> entries) {
        var map = new LinkedHashMap<String, Object>();
        entries.forEach((k, v) -> map.put((String)k, v));
        return map;
    }

}
