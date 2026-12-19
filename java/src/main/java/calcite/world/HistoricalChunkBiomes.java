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
                    String renamed = version == 2838 ? RENAMES.getOrDefault(name,name)
                            : name.equals("minecraft:deep_warm_ocean") ? "minecraft:warm_ocean" : name;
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
