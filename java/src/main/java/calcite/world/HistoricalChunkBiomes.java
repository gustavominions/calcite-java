package calcite.world;

// Port of pinned Calcite datafix/chunk.calx biome renames (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Biome palette renames at the two 1.18 chunk stages. */
final class HistoricalChunkBiomes {
    private HistoricalChunkBiomes() {}
    private static final Map<String,String> EARLY = Map.ofEntries(
            Map.entry("extreme_hills","mountains"), Map.entry("swampland","swamp"),
            Map.entry("hell","nether_wastes"), Map.entry("sky","the_end"), Map.entry("ice_flats","snowy_tundra"),
            Map.entry("ice_mountains","snowy_mountains"), Map.entry("mushroom_island","mushroom_fields"),
            Map.entry("mushroom_island_shore","mushroom_field_shore"), Map.entry("beaches","beach"),
            Map.entry("forest_hills","wooded_hills"), Map.entry("smaller_extreme_hills","mountain_edge"),
            Map.entry("stone_beach","stone_shore"), Map.entry("cold_beach","snowy_beach"),
            Map.entry("roofed_forest","dark_forest"), Map.entry("taiga_cold","snowy_taiga"),
            Map.entry("taiga_cold_hills","snowy_taiga_hills"), Map.entry("redwood_taiga","giant_tree_taiga"),
            Map.entry("redwood_taiga_hills","giant_tree_taiga_hills"), Map.entry("extreme_hills_with_trees","wooded_mountains"),
            Map.entry("savanna_rock","savanna_plateau"), Map.entry("mesa","badlands"),
            Map.entry("mesa_rock","wooded_badlands_plateau"), Map.entry("mesa_clear_rock","badlands_plateau"),
            Map.entry("sky_island_low","small_end_islands"), Map.entry("sky_island_medium","end_midlands"),
            Map.entry("sky_island_high","end_highlands"), Map.entry("sky_island_barren","end_barrens"),
            Map.entry("void","the_void"), Map.entry("mutated_plains","sunflower_plains"),
            Map.entry("mutated_desert","desert_lakes"), Map.entry("mutated_extreme_hills","gravelly_mountains"),
            Map.entry("mutated_forest","flower_forest"), Map.entry("mutated_taiga","taiga_mountains"),
            Map.entry("mutated_swampland","swamp_hills"), Map.entry("mutated_ice_flats","ice_spikes"),
            Map.entry("mutated_jungle","modified_jungle"), Map.entry("mutated_jungle_edge","modified_jungle_edge"),
            Map.entry("mutated_birch_forest","tall_birch_forest"), Map.entry("mutated_birch_forest_hills","tall_birch_hills"),
            Map.entry("mutated_roofed_forest","dark_forest_hills"), Map.entry("mutated_taiga_cold","snowy_taiga_mountains"),
            Map.entry("mutated_redwood_taiga","giant_spruce_taiga"), Map.entry("mutated_redwood_taiga_hills","giant_spruce_taiga_hills"),
            Map.entry("mutated_extreme_hills_with_trees","modified_gravelly_mountains"),
            Map.entry("mutated_savanna","shattered_savanna"), Map.entry("mutated_savanna_rock","shattered_savanna_plateau"),
            Map.entry("mutated_mesa","eroded_badlands"), Map.entry("mutated_mesa_rock","modified_wooded_badlands_plateau"),
            Map.entry("mutated_mesa_clear_rock","modified_badlands_plateau"), Map.entry("warm_deep_ocean","deep_warm_ocean"),
            Map.entry("lukewarm_deep_ocean","deep_lukewarm_ocean"), Map.entry("cold_deep_ocean","deep_cold_ocean"),
            Map.entry("frozen_deep_ocean","deep_frozen_ocean"));
    private static final Map<String,String> RENAMES = Map.ofEntries(
            Map.entry("minecraft:badlands_plateau","minecraft:badlands"),
            Map.entry("minecraft:bamboo_jungle_hills","minecraft:bamboo_jungle"),
            Map.entry("minecraft:birch_forest_hills","minecraft:birch_forest"),
            Map.entry("minecraft:dark_forest_hills","minecraft:dark_forest"),
            Map.entry("minecraft:desert_hills","minecraft:desert"),
            Map.entry("minecraft:desert_lakes","minecraft:desert"),
            Map.entry("minecraft:giant_spruce_taiga_hills","minecraft:old_growth_spruce_taiga"),
            Map.entry("minecraft:giant_spruce_taiga","minecraft:old_growth_spruce_taiga"),
            Map.entry("minecraft:giant_tree_taiga_hills","minecraft:old_growth_pine_taiga"),
            Map.entry("minecraft:giant_tree_taiga","minecraft:old_growth_pine_taiga"),
            Map.entry("minecraft:gravelly_mountains","minecraft:windswept_gravelly_hills"),
            Map.entry("minecraft:jungle_edge","minecraft:sparse_jungle"),
            Map.entry("minecraft:jungle_hills","minecraft:jungle"),
            Map.entry("minecraft:modified_badlands_plateau","minecraft:badlands"),
            Map.entry("minecraft:modified_gravelly_mountains","minecraft:windswept_gravelly_hills"),
            Map.entry("minecraft:modified_jungle_edge","minecraft:sparse_jungle"),
            Map.entry("minecraft:modified_jungle","minecraft:jungle"),
            Map.entry("minecraft:modified_wooded_badlands_plateau","minecraft:wooded_badlands"),
            Map.entry("minecraft:mountain_edge","minecraft:windswept_hills"),
            Map.entry("minecraft:mountains","minecraft:windswept_hills"),
            Map.entry("minecraft:mushroom_field_shore","minecraft:mushroom_fields"),
            Map.entry("minecraft:shattered_savanna","minecraft:windswept_savanna"),
            Map.entry("minecraft:shattered_savanna_plateau","minecraft:windswept_savanna"),
            Map.entry("minecraft:snowy_mountains","minecraft:snowy_plains"),
            Map.entry("minecraft:snowy_taiga_hills","minecraft:snowy_taiga"),
            Map.entry("minecraft:snowy_taiga_mountains","minecraft:snowy_taiga"),
            Map.entry("minecraft:snowy_tundra","minecraft:snowy_plains"),
            Map.entry("minecraft:stone_shore","minecraft:stony_shore"),
            Map.entry("minecraft:swamp_hills","minecraft:swamp"),
            Map.entry("minecraft:taiga_hills","minecraft:taiga"),
            Map.entry("minecraft:taiga_mountains","minecraft:taiga"),
            Map.entry("minecraft:tall_birch_forest","minecraft:old_growth_birch_forest"),
            Map.entry("minecraft:tall_birch_hills","minecraft:old_growth_birch_forest"),
            Map.entry("minecraft:wooded_badlands_plateau","minecraft:wooded_badlands"),
            Map.entry("minecraft:wooded_hills","minecraft:forest"),
            Map.entry("minecraft:wooded_mountains","minecraft:windswept_forest"),
            Map.entry("minecraft:lofty_peaks","minecraft:jagged_peaks"),
            Map.entry("minecraft:snowcapped_peaks","minecraft:frozen_peaks")
    );

    static String rename(String raw, int from, int to) {
        int colon = raw.indexOf(':');
        String name = colon < 0 ? "minecraft:" + raw : raw.startsWith(":") ? "minecraft" + raw : raw;
        if (name.startsWith("minecraft:")) {
            String path = name.substring(10);
            if (from < 2552 && to >= 2552 && path.equals("nether")) path = "nether_wastes";
            if (from < 2553 && to >= 2553) path = EARLY.getOrDefault(path, path);
            name = "minecraft:" + path;
        }
        if (from < 2838 && to >= 2838) name = RENAMES.getOrDefault(name, name);
        if (from < 2843 && to >= 2843 && name.equals("minecraft:deep_warm_ocean")) name = "minecraft:warm_ocean";
        return name;
    }

    static void upgrade(Map<String,Tag> chunk,String sectionsKey,int version) {
        if (version != 2838 && version != 2843) throw new IllegalArgumentException("unknown biome stage");
        if (!(chunk.get(sectionsKey) instanceof ListTag sections)) return;
        var out = new ArrayList<Tag>();
        for (Tag section : ChunkSidecarNbt.elements(sections)) {
            if (!(section instanceof CompoundTag c) || !(c.children().get("biomes") instanceof CompoundTag biomes)
                    || !(biomes.children().get("palette") instanceof ListTag palette)) {
                out.add(section);
                continue;
            }
            var names = new ArrayList<Tag>();
            for (Tag entry : ChunkSidecarNbt.elements(palette)) {
                if (entry instanceof StringTag s) {
                    String name = s.value();
                    int colon = name.indexOf(':');
                    name = colon < 0 ? "minecraft:" + name : name.startsWith(":") ? "minecraft" + name : name;
                    String renamed = rename(name, version - 1, version);
                    names.add(new StringTag(renamed));
                } else names.add(entry);
            }
            var b = new LinkedHashMap<>(biomes.children());
            b.put("palette",ChunkSidecarNbt.mixedList(names));
            var s = new LinkedHashMap<>(c.children());
            s.put("biomes",new CompoundTag(b));
            out.add(new CompoundTag(s));
        }
        chunk.put(sectionsKey,ChunkSidecarNbt.mixedList(out));
    }
}
