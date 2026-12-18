package calcite.oracle;

// Detached profile of pinned Calcite datafix/world_gen.calx and datafix/chunk.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.CommandSnbtPrefix;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static java.util.Map.entry;

/** Flat Overworld metadata after the height fix, before the last typed block rename. */
final class FlatWorldgenDataFixOracle {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final Pattern ID = Pattern.compile("(?:[a-z0-9_.-]*:)?[a-z0-9_/.-]+");
    private static final Map<String, String> BIOMES_2838 = Map.ofEntries(
            entry("badlands_plateau", "badlands"), entry("bamboo_jungle_hills", "bamboo_jungle"),
            entry("birch_forest_hills", "birch_forest"), entry("dark_forest_hills", "dark_forest"),
            entry("desert_hills", "desert"), entry("desert_lakes", "desert"),
            entry("giant_spruce_taiga_hills", "old_growth_spruce_taiga"), entry("giant_spruce_taiga", "old_growth_spruce_taiga"),
            entry("giant_tree_taiga_hills", "old_growth_pine_taiga"), entry("giant_tree_taiga", "old_growth_pine_taiga"),
            entry("gravelly_mountains", "windswept_gravelly_hills"), entry("jungle_edge", "sparse_jungle"),
            entry("jungle_hills", "jungle"), entry("modified_badlands_plateau", "badlands"),
            entry("modified_gravelly_mountains", "windswept_gravelly_hills"), entry("modified_jungle_edge", "sparse_jungle"),
            entry("modified_jungle", "jungle"), entry("modified_wooded_badlands_plateau", "wooded_badlands"),
            entry("mountain_edge", "windswept_hills"), entry("mountains", "windswept_hills"),
            entry("mushroom_field_shore", "mushroom_fields"), entry("shattered_savanna", "windswept_savanna"),
            entry("shattered_savanna_plateau", "windswept_savanna"), entry("snowy_mountains", "snowy_plains"),
            entry("snowy_taiga_hills", "snowy_taiga"), entry("snowy_taiga_mountains", "snowy_taiga"),
            entry("snowy_tundra", "snowy_plains"), entry("stone_shore", "stony_shore"),
            entry("swamp_hills", "swamp"), entry("taiga_hills", "taiga"), entry("taiga_mountains", "taiga"),
            entry("tall_birch_forest", "old_growth_birch_forest"), entry("tall_birch_hills", "old_growth_birch_forest"),
            entry("wooded_badlands_plateau", "wooded_badlands"), entry("wooded_hills", "forest"),
            entry("wooded_mountains", "windswept_forest"), entry("lofty_peaks", "jagged_peaks"),
            entry("snowcapped_peaks", "frozen_peaks"));

    private FlatWorldgenDataFixOracle() {}

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs) {
        if (!"world_gen_settings".equals(input.get("type"))) throw outside();
        return run(SavedDataFixOracle.decode(input, blobs));
    }

    static Map<String, Object> run(SavedDataFixOracle.Input decoded) {
        return Map.of("snbt", CommandSnbtPrefix.print(upgrade(decoded.root(), decoded.version())));
    }

    private static CompoundTag upgrade(CompoundTag root, int from) {
        if (from < 2832 || from >= 4541 || !(root.children().get("dimensions") instanceof CompoundTag dims)
                || dims.children().size() != 1) throw outside();
        var dimension = dims.children().entrySet().iterator().next();
        if (!OVERWORLD.equals(qualified(dimension.getKey())) || !(dimension.getValue() instanceof CompoundTag stem)
                || !new StringTag(OVERWORLD).equals(stem.children().get("type"))
                || !(stem.children().get("generator") instanceof CompoundTag generator)
                || !new StringTag("minecraft:flat").equals(generator.children().get("type"))
                || !(generator.children().get("settings") instanceof CompoundTag settings)
                || !(settings.children().get("layers") instanceof ListTag layers)) throw outside();

        var changed = new LinkedHashMap<>(settings.children());
        if (changed.containsKey("biome")) {
            changed.put("biome", new StringTag(renameBiome(id(changed.get("biome")), from)));
        }

        var blocks = new ArrayList<Tag>();
        for (Tag raw : layers.elements()) {
            if (!(raw instanceof CompoundTag layer)) throw outside();
            String block = id(layer.children().get("block"));
            if (from < 3692 && block.equals("minecraft:grass")) block = "minecraft:short_grass";
            if (from < 4541 && block.equals("minecraft:chain")) block = "minecraft:iron_chain";
            blocks.add(with(layer, "block", new StringTag(block)));
        }
        changed.put("layers", new ListTag(layers.elementType(), blocks));
        if (from < 2967 && changed.containsKey("structures")) changed.put("structures", flatten(changed.get("structures")));

        return with(root, "dimensions", new CompoundTag(Map.of(OVERWORLD,
                with(stem, "generator", with(generator, "settings", new CompoundTag(changed))))));
    }

    private static CompoundTag flatten(Tag old) {
        if (!(old instanceof CompoundTag wrapper) || !Set.of("structures", "stronghold").containsAll(wrapper.children().keySet()))
            throw outside();
        var placements = new LinkedHashMap<String, Tag>();
        if (wrapper.children().get("structures") instanceof CompoundTag structures) {
            structures.children().forEach((key, value) -> {
                if (!(value instanceof CompoundTag placement)) throw outside();
                placements.put(key, with(placement, "type", new StringTag("minecraft:random_spread")));
            });
        } else if (wrapper.children().containsKey("structures")) throw outside();
        if (wrapper.children().get("stronghold") instanceof CompoundTag stronghold)
            placements.put("minecraft:stronghold", with(stronghold, "type", new StringTag("minecraft:concentric_rings")));
        else if (wrapper.children().containsKey("stronghold")) throw outside();
        return new CompoundTag(placements);
    }

    private static CompoundTag with(CompoundTag owner, String key, Tag child) {
        var fields = new LinkedHashMap<>(owner.children());
        fields.put(key, child);
        return new CompoundTag(fields);
    }

    private static String id(Tag value) {
        if (!(value instanceof StringTag text) || !ID.matcher(text.value()).matches()) throw outside();
        return qualified(text.value());
    }

    private static String qualified(String name) {
        int separator = name.indexOf(':');
        return separator < 0 ? "minecraft:" + name : separator == 0 ? "minecraft" + name : name;
    }

    static String renameBiome(String biome, int from) {
        if (from < 2838 && biome.startsWith("minecraft:")) {
            String renamed = BIOMES_2838.get(biome.substring("minecraft:".length()));
            if (renamed != null) biome = "minecraft:" + renamed;
        }
        return from < 2843 && biome.equals("minecraft:deep_warm_ocean") ? "minecraft:warm_ocean" : biome;
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the typed historical flat Overworld settings slice");
    }
}
