package calcite.oracle;

// Port of the post-2700 rules in pinned Calcite datafix/progress.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.world.HistoricalBlockState;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

import static java.util.Map.entry;

/** Detached migrations of typed statistics and advancement criteria from modern JSON saves. */
final class ProgressDataFixOracle {
    private static final String STOCK = "minecraft:";
    private static final String BIOME_CRITERIA = "minecraft:adventure/adventuring_time";
    private static final String CAT_CATALOGUE = "minecraft:husbandry/complete_catalogue";
    private static final Set<String> ENTITY_CRITERIA = Set.of("minecraft:adventure/kill_a_mob",
            "minecraft:adventure/kill_all_mobs", "minecraft:husbandry/bred_all_animals");
    private static final Set<String> ITEM_STATS = Set.of("minecraft:crafted", "minecraft:used", "minecraft:broken",
            "minecraft:picked_up", "minecraft:dropped");
    private static final Set<String> STATS_GROUPS = Set.of("minecraft:mined", "minecraft:crafted", "minecraft:used", "minecraft:broken",
            "minecraft:picked_up", "minecraft:dropped", "minecraft:killed", "minecraft:killed_by", "minecraft:custom");
    private static final Set<String> INPUT = Set.of("type", "json", "version");
    private static final Set<String> FIRST_SHARDS = Set.of("archer", "prize", "arms_up", "skull");
    private static final Set<String> SHARDS = Set.of("angler", "archer", "arms_up", "blade", "brewer", "burn", "danger",
            "explorer", "friend", "heart", "heartbreak", "howl", "miner", "mourner", "plenty", "prize", "sheaf", "shelter", "skull", "snort");
    private static final Set<String> CAT_TEXTURES = Set.of("tabby", "black", "red", "siamese", "british_shorthair", "calico",
            "persian", "ragdoll", "white", "jellie", "all_black");
    private static final Map<String, String> MAP_ITEMS = Map.of("ocean_explorer_map", "ocean_monument_map", "swamp_explorer_map",
            "swamp_hut_map", "trial_explorer_map", "buried_trial_chambers_map", "woodland_explorer_map", "woodland_mansion_map",
            "jungle_explorer_map", "jungle_pyramid_map");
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

    private ProgressDataFixOracle() {}

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs) {
        return run(input, blobs, true, false);
    }

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs, boolean modern, boolean legacy) {
        boolean statistics = "stats".equals(input.get("type"));
        if (!(statistics || "advancements".equals(input.get("type"))) || !INPUT.containsAll(input.keySet())
                || !input.containsKey("json")) throw outside();
        if (!blobs.isEmpty()) throw new IllegalArgumentException("progress JSON takes no blobs");
        if (!(input.get("json") instanceof String text)) throw new IllegalArgumentException("`json` must be a string");
        if (text.length() > 65_536) throw outside();
        Object document;
        try { document = JsonReader.parseDocument(text); }
        catch (IllegalArgumentException notStrict) { throw outside(); }
        if (!(document instanceof Map<?, ?> root)) throw outside();
        int from = version(input, root);
        if (from < 1343 || from < 2700 && !legacy || from >= 2700 && !modern
                || from >= (statistics ? 5012 : 4769)) throw outside();

        var source = copy(root);
        if (!statistics) source.remove("DataVersion");
        Map<String, Object> changed = statistics ? stats(source, from) : advancements(source, from);
        if (changed.equals(source)) throw outside();
        return Map.of("json", WorldFolderProgress.encode(sorted(changed), false));
    }

    private static int version(Map<String, Object> input, Map<?, ?> root) {
        if (!input.containsKey("version")) {
            Integer from = WorldFolderProgress.version(root);
            if (from == null) throw outside();
            return from;
        }
        if (!(input.get("version") instanceof String text)) throw new IllegalArgumentException("`version` must be a string");
        try {
            if (!text.matches("[+-]?[0-9]+")) throw new NumberFormatException();
            return (int)Long.parseLong(text);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("`version` must be a decimal 64-bit integer");
        }
    }

    private static Map<String, Object> stats(Map<String, Object> root, int from) {
        Map<String, Object> document = root;
        boolean raw = from * 10 < LegacyProgressTables.GROUPED_COUNTERS;
        if (raw) {
            if (root.containsKey("stats")) throw outside();
            document = LegacyProgressTables.groupCounters(root);
        }
        if (!(document.get("stats") instanceof Map<?, ?> groups) || raw && groups.isEmpty()) throw outside();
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
                catch (NumberFormatException invalid) { throw outside(); }
                if (Math.abs((long)number.scale()) >= 10_000) throw outside();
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
            id = LegacyProgressTables.rename(type, id, Math.max(from * 10, LegacyProgressTables.GROUPED_COUNTERS));
            if (type.equals("block")) id = LegacyProgressTables.rename("block", id, from * 10);
        }
        return switch (type) {
            case "block" -> HistoricalBlockState.renameBlock(id, Math.max(2700, from));
            case "item" -> renameItem(id, from);
            case "stat" -> from < 2710 && id.equals("minecraft:play_one_minute") ? "minecraft:play_time" : id;
            default -> id;
        };
    }

    private static String renameItem(String id, int from) {
        if (!id.startsWith(STOCK)) return id;
        String name = id.substring(STOCK.length());
        if (from < 2717 && name.equals("azalea_leaves_flowers")) name = "flowering_azalea_leaves";
        if (from < 3438 && name.startsWith("pottery_shard_")) {
            String type = name.substring("pottery_shard_".length());
            if (FIRST_SHARDS.contains(type)) name = type + "_pottery_shard";
        }
        if (from < 3447 && name.endsWith("_pottery_shard")) {
            String type = name.substring(0, name.length() - "_pottery_shard".length());
            if (SHARDS.contains(type)) name = type + "_pottery_sherd";
        }
        if (from < 3692 && name.equals("grass")) name = "short_grass";
        if (from < 3800 && name.equals("scute")) name = "turtle_scute";
        if (from < 4541 && name.equals("chain")) name = "iron_chain";
        if (from < 5012) name = MAP_ITEMS.getOrDefault(name, name);
        return STOCK + name;
    }

    private static Map<String, Object> advancements(Map<String, Object> root, int from) {
        var fixed = new LinkedHashMap<>(root);
        fixed.replaceAll((key, value) -> {
            if (key.equals(BIOME_CRITERIA)) return criteria(value, k -> FlatWorldgenDataFixOracle.renameBiome(criterion(k, "biome", from), from), true);
            if (ENTITY_CRITERIA.contains(key)) return criteria(value, k -> criterion(k, "entity", from), true);
            return value;
        });
        if (from < 2700) for (int key : LegacyProgressTables.advancementKeys()) {
            if (key > from * 10) fixed = renameKeys(fixed, name -> {
                String lookup = key == 15010 ? name : qualified(name);
                String renamed = LegacyProgressTables.advancementAt(lookup, key);
                return renamed.equals(lookup) ? name : renamed;
            });
        }
        if (from < 2846) fixed = renameKeys(fixed, name -> renamed(name, STOCK, ADVANCEMENTS_2846));
        if (from < 3086)
            fixed.computeIfPresent(CAT_CATALOGUE, (k, v) -> criteria(v, ProgressDataFixOracle::catTexture, false));
        if (from < 3097)
            fixed.computeIfPresent(CAT_CATALOGUE, (k, v) -> criteria(v, name -> name.equals("minecraft:british") ? "minecraft:british_shorthair" : name, false));
        if (from < 4311) fixed = renameKeys(fixed, name -> qualified(name).equals("minecraft:nether/use_lodestone")
                ? "minecraft:adventure/use_lodestone" : name);
        return renameKeys(fixed, name -> renamed(name, "minecraft:recipes/", ADVANCEMENTS_4769));
    }

    private static String criterion(String name, String type, int from) {
        String id = qualified(name);
        return from < 2700 ? LegacyProgressTables.rename(type, id, from * 10) : id;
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
        if (distinct && target.containsKey(key)) throw outside();
        target.put(key, value);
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
        if (name.equals("DUMMY")) return name;
        int separator = name.indexOf(':');
        return separator < 0 ? STOCK + name : separator == 0 ? "minecraft" + name : name;
    }

    private static LinkedHashMap<String, Object> copy(Map<?, ?> entries) {
        var map = new LinkedHashMap<String, Object>();
        entries.forEach((k, v) -> map.put((String)k, v));
        return map;
    }

    private static Object sorted(Object value) {
        if (value instanceof Map<?, ?> fields) {
            var ordered = new TreeMap<String, Object>((a, b) -> Arrays.compareUnsigned(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8)));
            fields.forEach((k, v) -> ordered.put((String)k, sorted(v)));
            return ordered;
        }
        if (value instanceof List<?> rows) return rows.stream().map(ProgressDataFixOracle::sorted).toList();
        return value;
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the modern progress migration slice");
    }
}
