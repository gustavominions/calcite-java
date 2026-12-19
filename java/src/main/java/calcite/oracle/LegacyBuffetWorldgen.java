package calcite.oracle;

// Stock buffet settings from pinned Calcite datafix/flattening.calx and world_gen.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.*;
import calcite.world.LegacyWorldgenSettings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static calcite.oracle.FlatWorldgenDataFixOracle.with;

/** Typed buffet settings after the legacy options have been read. */
final class LegacyBuffetWorldgen {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String FIXED = "minecraft:fixed";
    private static final String LAYERED = "minecraft:vanilla_layered";
    private static final String OCEAN = "minecraft:ocean";
    private static final Map<String, String> OLD_BIOMES = Map.of("minecraft:hell", "minecraft:nether_wastes",
            "minecraft:nether", "minecraft:nether_wastes", "minecraft:ice_flats", "minecraft:snowy_tundra",
            "minecraft:mesa", "minecraft:badlands", "minecraft:extreme_hills", "minecraft:mountains");
    private static final Set<String> BIOMES = Set.of(OCEAN, "minecraft:desert", "minecraft:plains", "minecraft:forest",
            "minecraft:swamp", "minecraft:taiga", "minecraft:snowy_tundra", "minecraft:snowy_plains",
            "minecraft:nether_wastes", "minecraft:the_end", "minecraft:badlands", "minecraft:mountains");

    private LegacyBuffetWorldgen() {}

    static CompoundTag level(CompoundTag input, int from) {
        if (from < 1506) {
            if (!(input.children().get("generatorOptions") instanceof StringTag text) || text.value().length() > 16_384)
                throw outside();
            try {
                var value = jsonTag(JsonReader.parseTree(text.value()));
                if (!(value instanceof CompoundTag)) throw outside();
                input = with(input, "generatorOptions", value);
            } catch (IllegalArgumentException malformed) {
                throw outside();
            }
        }
        return upgrade(input, Math.max(from, 1519));
    }

    static CompoundTag upgrade(CompoundTag input, int from) {
        if (input.children().containsKey("legacy_custom_options")) throw outside();
        var options = fields(input.children().get("generatorOptions"), Set.of("chunk_generator", "biome_source"));
        var generator = fields(options.get("chunk_generator"), Set.of("type"));
        String kind = generator.isEmpty() ? "minecraft:surface" : text(generator.get("type"));
        String settings = switch (kind) {
            case "minecraft:surface" -> OVERWORLD;
            case "minecraft:caves", "minecraft:floating_islands" -> kind;
            default -> throw outside();
        };
        var base = LegacyWorldgenSettings.upgrade(with(input, "generatorName", string("default")), from);
        var source = fields(options.get("biome_source"), Set.of("type", "options"));
        String type = options.containsKey("biome_source") ? text(source.get("type")) : FIXED;
        CompoundTag biomes;
        if (type.equals(LAYERED) && !source.containsKey("options"))
            biomes = new CompoundTag(Map.of("type", string("minecraft:multi_noise"), "preset", string(OVERWORLD)));
        else if (type.equals(FIXED)) {
            String name = OCEAN;
            if (source.get("options") instanceof CompoundTag opts && opts.children().get("biomes") instanceof ListTag list
                    && !list.elements().isEmpty() && list.elements().getFirst() instanceof StringTag first) name = biome(first);
            biomes = new CompoundTag(Map.of("type", string(FIXED), "biome", string(name)));
        } else if (type.equals("minecraft:checkerboard")) {
            // The older options are the remainder beside the newer checkerboard fields.
            biomes = new CompoundTag(source);
        } else throw outside();
        var noise = new CompoundTag(Map.of("type", string("minecraft:noise"), "settings", string(settings),
                "seed", base.children().get("seed"), "biome_source", biomes));
        String dimension = kind.equals("minecraft:caves") ? "minecraft:overworld_caves" : OVERWORLD;
        var stem = new CompoundTag(Map.of("type", string(dimension), "generator", noise));
        return with(base, "dimensions", with((CompoundTag)base.children().get("dimensions"), OVERWORLD, stem));
    }

    private static String biome(Tag tag) {
        String name = FlatWorldgenDataFixOracle.id(tag);
        if (!(BIOMES.contains(name) || OLD_BIOMES.containsKey(name))) throw outside();
        return FlatWorldgenDataFixOracle.renameBiome(OLD_BIOMES.getOrDefault(name, name), 2551);
    }

    private static Map<String, Tag> fields(Tag tag, Set<String> names) {
        if (tag == null) return Map.of();
        if (!(tag instanceof CompoundTag compound) || !names.containsAll(compound.children().keySet())) throw outside();
        return compound.children();
    }

    private static String text(Tag tag) {
        if (tag instanceof StringTag text) return text.value();
        throw outside();
    }

    private static StringTag string(String text) { return new StringTag(text); }

    private static Tag jsonTag(Object value) {
        if (value instanceof String text) return string(text);
        if (value instanceof Map<?, ?> map) {
            var out = new LinkedHashMap<String, Tag>();
            map.forEach((key, child) -> out.put((String)key, jsonTag(child)));
            return new CompoundTag(out);
        }
        if (value instanceof List<?> list) {
            var out = new ArrayList<Tag>();
            for (Object item : list) {
                if (!(item instanceof String text)) throw outside();
                out.add(string(text));
            }
            return new ListTag(out.isEmpty() ? 0 : 8, out);
        }
        throw outside();
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the stock legacy buffet world settings slice");
    }
}
