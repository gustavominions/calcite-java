package calcite.world;

import java.util.Map;
import java.util.Set;

/** Item identifiers used by saved progress and scoreboard criteria. */
public final class HistoricalProgressNames {
    private static final Set<String> FIRST_SHARDS = Set.of("archer", "prize", "arms_up", "skull");
    private static final Set<String> SHARDS = Set.of("angler", "archer", "arms_up", "blade", "brewer", "burn", "danger",
            "explorer", "friend", "heart", "heartbreak", "howl", "miner", "mourner", "plenty", "prize", "sheaf", "shelter", "skull", "snort");
    private static final Map<String, String> MAP_ITEMS = Map.of("ocean_explorer_map", "ocean_monument_map",
            "swamp_explorer_map", "swamp_hut_map", "trial_explorer_map", "buried_trial_chambers_map",
            "woodland_explorer_map", "woodland_mansion_map", "jungle_explorer_map", "jungle_pyramid_map");
    private HistoricalProgressNames() {}

    public static String qualified(String name) {
        if (name.equals("DUMMY")) return name;
        int colon = name.indexOf(':');
        return colon < 0 ? "minecraft:" + name : colon == 0 ? "minecraft" + name : name;
    }

    public static String renameItem(String id, int from) {
        return renameItem(id, from, Integer.MAX_VALUE);
    }

    static String renameItem(String id, int from, int to) {
        if (!id.startsWith("minecraft:")) return id;
        String name = id.substring(10);
        if (from < 2717 && to >= 2717 && name.equals("azalea_leaves_flowers")) name = "flowering_azalea_leaves";
        if (from < 3438 && to >= 3438 && name.startsWith("pottery_shard_")) {
            String type = name.substring("pottery_shard_".length());
            if (FIRST_SHARDS.contains(type)) name = type + "_pottery_shard";
        }
        if (from < 3447 && to >= 3447 && name.endsWith("_pottery_shard")) {
            String type = name.substring(0, name.length() - "_pottery_shard".length());
            if (SHARDS.contains(type)) name = type + "_pottery_sherd";
        }
        if (from < 3692 && to >= 3692 && name.equals("grass")) name = "short_grass";
        if (from < 3800 && to >= 3800 && name.equals("scute")) name = "turtle_scute";
        if (from < 4541 && to >= 4541 && name.equals("chain")) name = "iron_chain";
        if (from < 5012 && to >= 5012) name = MAP_ITEMS.getOrDefault(name, name);
        return "minecraft:" + name;
    }
}
