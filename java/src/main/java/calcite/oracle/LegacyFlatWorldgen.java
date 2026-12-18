package calcite.oracle;

// Typed flat options from pinned Calcite datafix/world_gen.calx and chunk.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.HistoricalBlockState;
import calcite.world.LegacyWorldgenSettings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static calcite.oracle.FlatWorldgenDataFixOracle.id;
import static calcite.oracle.FlatWorldgenDataFixOracle.with;

/** Rebuilds typed stock flat presets without the old string options parser. */
final class LegacyFlatWorldgen {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final Set<String> OPTIONS = Set.of("layers", "biome", "structures");
    private static final Map<String, String> OLD_BIOMES = Map.of(
            "minecraft:ice_flats", "minecraft:snowy_tundra", "minecraft:ice_mountains", "minecraft:snowy_mountains",
            "minecraft:forest_hills", "minecraft:wooded_hills", "minecraft:extreme_hills", "minecraft:mountains",
            "minecraft:swampland", "minecraft:swamp", "minecraft:taiga_cold", "minecraft:snowy_taiga",
            "minecraft:mushroom_island", "minecraft:mushroom_fields", "minecraft:beaches", "minecraft:beach",
            "minecraft:cold_beach", "minecraft:snowy_beach", "minecraft:stone_beach", "minecraft:stone_shore");
    private static final Set<String> BIOMES = Set.of("minecraft:plains", "minecraft:desert", "minecraft:forest",
            "minecraft:taiga", "minecraft:swamp", "minecraft:snowy_tundra", "minecraft:snowy_plains",
            "minecraft:savanna", "minecraft:badlands", "minecraft:mushroom_fields");

    private LegacyFlatWorldgen() {}

    static CompoundTag upgrade(CompoundTag input, int from) {
        var raw = input.children().get("generatorOptions");
        if (raw != null && (!(raw instanceof CompoundTag c) || !OPTIONS.containsAll(c.children().keySet())))
            throw outside();
        var options = raw instanceof CompoundTag c ? c.children() : Map.<String, Tag>of();
        var settings = new CompoundTag(Map.of(
                "biome", biome(options.get("biome")),
                "layers", layers(options.get("layers")),
                "structures", structures(options.get("structures"), raw == null)));
        var base = LegacyWorldgenSettings.upgrade(with(input, "generatorName", new StringTag("default")), from);
        var dimensions = (CompoundTag)base.children().get("dimensions");
        var overworld = (CompoundTag)dimensions.children().get(OVERWORLD);
        var generator = new CompoundTag(Map.of("type", new StringTag("minecraft:flat"), "settings", settings));
        return with(base, "dimensions", with(dimensions, OVERWORLD, with(overworld, "generator", generator)));
    }

    private static StringTag biome(Tag raw) {
        if (raw == null) return new StringTag("minecraft:plains");
        String name = id(raw);
        if (!(BIOMES.contains(name) || OLD_BIOMES.containsKey(name))) throw outside();
        return new StringTag(FlatWorldgenDataFixOracle.renameBiome(OLD_BIOMES.getOrDefault(name, name), 2551));
    }

    private static ListTag layers(Tag raw) {
        var layers = new ArrayList<Tag>();
        layers.add(layer("minecraft:air", 64));
        if (raw == null) {
            layers.add(layer("minecraft:bedrock", 1));
            layers.add(layer("minecraft:dirt", 2));
            layers.add(layer("minecraft:grass_block", 1));
        } else {
            if (!(raw instanceof ListTag given) || given.elements().size() > 256) throw outside();
            for (Tag tag : given.elements()) {
                if (!(tag instanceof CompoundTag row) || !row.children().keySet().equals(Set.of("block", "height"))
                        || !(row.children().get("height") instanceof IntTag height) || height.value() < 1) throw outside();
                String block = id(row.children().get("block"));
                if (!block.startsWith("minecraft:")) throw outside();
                layers.add(layer(HistoricalBlockState.renameBlock(block, 2551), height.value()));
            }
        }
        return new ListTag(10, layers);
    }

    private static CompoundTag layer(String block, int height) {
        return new CompoundTag(Map.of("block", new StringTag(block), "height", new IntTag(height)));
    }

    private static CompoundTag structures(Tag raw, boolean defaults) {
        if (raw != null && !(raw instanceof CompoundTag)) throw outside();
        var choices = raw instanceof CompoundTag c ? c.children() : Map.<String, Tag>of();
        if (!Set.of("village", "stronghold").containsAll(choices.keySet())) throw outside();
        var village = options(choices.get("village"), Set.of("distance"));
        var stronghold = options(choices.get("stronghold"), Set.of("distance", "spread", "count"));
        var wrapper = new LinkedHashMap<String, Tag>();
        if (defaults || village.containsKey("distance")) {
            var placement = new CompoundTag(Map.of("spacing", number(village, "distance", 32, 9),
                    "separation", new IntTag(8), "salt", new IntTag(10387312)));
            wrapper.put("structures", new CompoundTag(Map.of("minecraft:village", placement)));
        } else wrapper.put("structures", new CompoundTag(Map.of()));
        if (defaults || !stronghold.isEmpty())
            wrapper.put("stronghold", new CompoundTag(Map.of(
                    "distance", number(stronghold, "distance", 32, 1),
                    "spread", number(stronghold, "spread", 3, 1),
                    "count", number(stronghold, "count", 128, 1))));
        return FlatWorldgenDataFixOracle.flatten(new CompoundTag(wrapper));
    }

    private static Map<String, Tag> options(Tag raw, Set<String> names) {
        if (raw == null) return Map.of();
        if (!(raw instanceof CompoundTag options) || !names.containsAll(options.children().keySet())
                || options.children().values().stream().anyMatch(value -> !(value instanceof StringTag))) throw outside();
        return options.children();
    }

    private static IntTag number(Map<String, Tag> options, String name, int fallback, int low) {
        if (options.get(name) instanceof StringTag text) {
            try {
                return new IntTag(Math.max(low, Integer.parseInt(text.value())));
            } catch (NumberFormatException ignored) { }
        }
        return new IntTag(fallback);
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the typed legacy flat world options slice");
    }
}
