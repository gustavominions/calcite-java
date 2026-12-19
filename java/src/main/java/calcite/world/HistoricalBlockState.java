package calcite.world;

// Port of pinned Calcite's datafix/blocks.calx, datafix/older.calx and legacy rename tables (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.util.Map.entry;

/** Block-state fixes from the 1.13 release to the lowercase saved-state fields. */
public final class HistoricalBlockState {
    public static final int FIRST_VERSION = 1519;
    public static final int LOWERCASE_FIELDS = 5006;
    private static final String STOCK = "minecraft:";
    private static final List<String> SIDES = List.of("east", "west", "north", "south");
    private static final Set<String> WALLS = Set.of("andesite_wall", "brick_wall", "cobblestone_wall", "diorite_wall",
            "end_stone_brick_wall", "granite_wall", "mossy_cobblestone_wall", "mossy_stone_brick_wall", "nether_brick_wall",
            "prismarine_wall", "red_nether_brick_wall", "red_sandstone_wall", "sandstone_wall", "stone_brick_wall");
    private static final Map<String, String> JIGSAW = Map.of("down", "down_south", "up", "up_north", "north", "north_up",
            "south", "south_up", "west", "west_up", "east", "east_up");
    private record Rename(int version, Map<String, String> names) {}
    private static final List<Rename> NAMES = List.of(
            new Rename(1802, Map.of("sign", "oak_sign", "stone_slab", "smooth_stone_slab", "wall_sign", "oak_wall_sign")),
            new Rename(2209, Map.of("bee_hive", "beehive")),
            new Rename(2508, Map.of("crimson_fungi", "crimson_fungus", "warped_fungi", "warped_fungus")),
            new Rename(2528, Map.of("soul_fire_lantern", "soul_lantern", "soul_fire_torch", "soul_torch",
                    "soul_fire_wall_torch", "soul_wall_torch")),
            new Rename(2680, Map.of("grass_path", "dirt_path")),
            new Rename(2690, Map.ofEntries(
                    entry("lightly_weathered_copper_block", "exposed_copper_block"),
                    entry("lightly_weathered_cut_copper", "exposed_cut_copper"),
                    entry("lightly_weathered_cut_copper_slab", "exposed_cut_copper_slab"),
                    entry("lightly_weathered_cut_copper_stairs", "exposed_cut_copper_stairs"),
                    entry("semi_weathered_copper_block", "weathered_copper_block"),
                    entry("semi_weathered_cut_copper", "weathered_cut_copper"),
                    entry("semi_weathered_cut_copper_slab", "weathered_cut_copper_slab"),
                    entry("semi_weathered_cut_copper_stairs", "weathered_cut_copper_stairs"),
                    entry("waxed_lightly_weathered_copper", "waxed_exposed_copper"),
                    entry("waxed_lightly_weathered_cut_copper", "waxed_exposed_cut_copper"),
                    entry("waxed_lightly_weathered_cut_copper_slab", "waxed_exposed_cut_copper_slab"),
                    entry("waxed_lightly_weathered_cut_copper_stairs", "waxed_exposed_cut_copper_stairs"),
                    entry("waxed_semi_weathered_copper", "waxed_weathered_copper"),
                    entry("waxed_semi_weathered_cut_copper", "waxed_weathered_cut_copper"),
                    entry("waxed_semi_weathered_cut_copper_slab", "waxed_weathered_cut_copper_slab"),
                    entry("waxed_semi_weathered_cut_copper_stairs", "waxed_weathered_cut_copper_stairs"),
                    entry("weathered_copper_block", "oxidized_copper_block"),
                    entry("weathered_cut_copper", "oxidized_cut_copper"),
                    entry("weathered_cut_copper_slab", "oxidized_cut_copper_slab"),
                    entry("weathered_cut_copper_stairs", "oxidized_cut_copper_stairs"))),
            new Rename(2691, Map.of("exposed_copper_block", "exposed_copper", "oxidized_copper_block", "oxidized_copper",
                    "waxed_copper", "waxed_copper_block", "weathered_copper_block", "weathered_copper")),
            new Rename(2696, Map.ofEntries(entry("chiseled_grimstone", "chiseled_deepslate"), entry("grimstone", "deepslate"),
                    entry("grimstone_brick_slab", "deepslate_brick_slab"), entry("grimstone_brick_stairs", "deepslate_brick_stairs"),
                    entry("grimstone_brick_wall", "deepslate_brick_wall"), entry("grimstone_bricks", "deepslate_bricks"),
                    entry("grimstone_slab", "cobbled_deepslate_slab"), entry("grimstone_stairs", "cobbled_deepslate_stairs"),
                    entry("grimstone_tile_slab", "deepslate_tile_slab"), entry("grimstone_tile_stairs", "deepslate_tile_stairs"),
                    entry("grimstone_tile_wall", "deepslate_tile_wall"), entry("grimstone_tiles", "deepslate_tiles"),
                    entry("grimstone_wall", "cobbled_deepslate_wall"), entry("polished_grimstone", "polished_deepslate"),
                    entry("polished_grimstone_slab", "polished_deepslate_slab"),
                    entry("polished_grimstone_stairs", "polished_deepslate_stairs"),
                    entry("polished_grimstone_wall", "polished_deepslate_wall"))),
            new Rename(2700, Map.of("cave_vines_head", "cave_vines", "cave_vines_body", "cave_vines_plant")),
            new Rename(2717, Map.of("azalea_leaves_flowers", "flowering_azalea_leaves")),
            new Rename(3692, Map.of("grass", "short_grass")),
            new Rename(4541, Map.of("chain", "iron_chain")));

    private HistoricalBlockState() {}

    public static CompoundTag upgrade(CompoundTag state, int version) {
        if (version < FIRST_VERSION) throw new IllegalArgumentException("legacy block state predates this slice");
        return upgradeBetween(state,version*10,Integer.MAX_VALUE);
    }

    /** Apply only fixes in the requested version-key interval. */
    static CompoundTag upgradeBetween(CompoundTag state,int after,int upto) {
        if(after<990||upto<after)throw new IllegalArgumentException("invalid block state interval");
        if(after>=LOWERCASE_FIELDS*10)return state;
        if (within(after,upto,14500)) state = HistoricalTemplatePalette.upgrade(state);
        var fields = new LinkedHashMap<>(state.children());
        if (fields.get("Name") instanceof StringTag tag) {
            String name = tag.value();
            if (fields.get("Properties") instanceof CompoundTag properties && after < 25310)
                fields.put("Properties", olderProperties(name, properties, after,upto));
            if (within(after,upto,26790) && name.equals("minecraft:cauldron")) {
                String level = fields.get("Properties") instanceof CompoundTag p ? text(p.children().get("level"), "0") : "0";
                if (level.equals("0")) fields.remove("Properties");
                else name = "minecraft:water_cauldron";
            }
            name = renameBlockBetween(name,after,upto);
            fields.put("Name", new StringTag(name));
            if (fields.get("Properties") instanceof CompoundTag properties) {
                String stock = namespaced(name);
                if (within(after,upto,42940) && stock.equals("minecraft:creaking_heart"))
                    fields.put("Properties", renameProperty(properties, "active", "creaking_heart_state", true));
                if (within(after,upto,43050) && stock.equals("minecraft:test_block"))
                    fields.put("Properties", renameProperty(properties, "test_block_mode", "mode", false));
            }
        }
        if(within(after,upto,LOWERCASE_FIELDS*10)) {
            rename(fields, "Name", "id");
            rename(fields, "Properties", "properties");
        }
        return new CompoundTag(fields);
    }

    private static boolean within(int after,int upto,int key) { return after<key&&key<=upto; }

    public static String renameBlock(String id, int version) {
        if (version < FIRST_VERSION) throw new IllegalArgumentException("legacy block name predates this slice");
        return renameBlockBetween(id,version*10,Integer.MAX_VALUE);
    }
    static String renameBlockBetween(String id,int after,int upto) {
        String renamed=after<27000?HistoricalLegacyItemFormat.renameLegacyBlock(id,after,upto):id;
        String full = namespaced(renamed);
        if (!full.startsWith(STOCK)) return id;
        String base = full.substring(STOCK.length());
        String name = base;
        for (var fix : NAMES) if (fix.version()>=2700&&within(after,upto,fix.version()*10))
            name = fix.names().getOrDefault(name, name);
        return name.equals(base) ? renamed : STOCK + name;
    }

    /** Flat jigsaw states carry an opaque property/SNBT suffix; only the leading block name changes. */
    public static String renameFlatBlockState(String state, int version) {
        if (version < FIRST_VERSION) throw new IllegalArgumentException("legacy block name predates this slice");
        return renameFlatBlockStateBetween(state,version*10,Integer.MAX_VALUE);
    }

    static String renameFlatBlockStateBetween(String state,int after,int upto) {
        int end = state.length();
        int properties = state.indexOf('[');
        int nbt = state.indexOf('{');
        if (properties > 0) end = properties;
        if (nbt > 0 && nbt < end) end = nbt;
        return renameBlockBetween(state.substring(0,end),after,upto) + state.substring(end);
    }

    private static CompoundTag olderProperties(String name, CompoundTag properties, int after,int upto) {
        var fields = new LinkedHashMap<>(properties.children());
        if (within(after,upto,25030) && name.startsWith(STOCK) && WALLS.contains(name.substring(STOCK.length()))) {
            for (String side : SIDES) if (fields.get(side) instanceof StringTag value)
                fields.put(side, new StringTag(value.value().equals("true") ? "low" : "none"));
        } else if (within(after,upto,25180) && namespaced(name).equals("minecraft:jigsaw")) {
            String facing = text(fields.remove("facing"), "north");
            fields.put("orientation", new StringTag(JIGSAW.getOrDefault(facing, facing)));
        } else if (within(after,upto,25310) && name.equals("minecraft:redstone_wire")) {
            var sides = SIDES.stream().map(side -> text(fields.get(side), "none")).toList();
            boolean eastWest = !sides.get(0).equals("none") || !sides.get(1).equals("none");
            boolean northSouth = !sides.get(2).equals("none") || !sides.get(3).equals("none");
            for (int i = 0; i < SIDES.size(); i++) if (fields.containsKey(SIDES.get(i))) {
                String value = sides.get(i);
                fields.put(SIDES.get(i), new StringTag(value.equals("none") && !(i < 2 ? northSouth : eastWest) ? "side" : value));
            }
        }
        return new CompoundTag(fields);
    }

    private static CompoundTag renameProperty(CompoundTag properties, String from, String to, boolean creaking) {
        var fields = new LinkedHashMap<>(properties.children());
        Tag value = fields.remove(from);
        if (value != null) {
            String old = text(value, "");
            fields.put(to, new StringTag(creaking ? (old.equals("true") ? "awake" : "uprooted") : old));
        }
        return new CompoundTag(fields);
    }

    private static void rename(Map<String, Tag> map, String from, String to) {
        Tag value = map.remove(from);
        if (value != null) map.put(to, value);
    }

    private static String namespaced(String id) {
        if (id.equals("DUMMY")) return id;
        int separator = id.indexOf(':');
        return separator < 0 ? STOCK + id : separator == 0 ? "minecraft" + id : id;
    }

    private static String text(Tag tag, String fallback) {
        return tag instanceof StringTag value ? value.value() : fallback;
    }
}
