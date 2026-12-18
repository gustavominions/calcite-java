package calcite.oracle;

// Scoped stock mappings from pinned Calcite datafix/flattening.calx and legacy_tables.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** The ordinary v2 numeric and v3 named flat text carried by pre-flattening worlds. */
final class LegacyTextFlatOptions {
    private static final Pattern NUMERIC = Pattern.compile("(?:([0-9]+)x)?([0-9]+)(?::([0-9]+))?");
    private static final Pattern NAMED = Pattern.compile("(?:([0-9]+)\\*)?(?:minecraft:)?([a-z_]+)(?::([0-9]+))?");
    private static final Pattern STRUCTURE = Pattern.compile("(village|stronghold)(?:\\(([^()]*)\\))?");
    private static final Map<String, String> BIOMES = Map.of(
            "1", "plains", "2", "desert", "4", "forest", "5", "taiga", "6", "swamp",
            "12", "snowy_tundra", "13", "snowy_mountains", "14", "mushroom_fields", "35", "savanna", "37", "badlands");
    private record Block(String name, List<String> states) {}
    private static final Map<String, Block> BLOCKS = Map.of(
            "0", block("air", "air"), "1", block("stone", "stone", "granite", "polished_granite", "diorite",
                    "polished_diorite", "andesite", "polished_andesite"),
            "2", block("grass", "grass_block"), "3", block("dirt", "dirt", "coarse_dirt", "podzol"),
            "4", block("cobblestone", "cobblestone"), "5", block("planks", "oak_planks", "spruce_planks", "birch_planks",
                    "jungle_planks", "acacia_planks", "dark_oak_planks"),
            "7", block("bedrock", "bedrock"), "12", block("sand", "sand", "red_sand"),
            "13", block("gravel", "gravel"), "24", block("sandstone", "sandstone", "chiseled_sandstone", "cut_sandstone"));

    private LegacyTextFlatOptions() {}

    static CompoundTag decode(String text) {
        String source = text.isEmpty() ? "3;minecraft:bedrock,2*minecraft:dirt,minecraft:grass;1;village" : text;
        String[] sections = source.split(";", -1);
        if (sections.length < 2 || sections.length > 4 || !(sections[0].equals("2") || sections[0].equals("3"))) throw outside();
        boolean numeric = sections[0].equals("2");
        var layers = new ArrayList<Tag>();
        String[] rows = sections[1].split(",", -1);
        if (rows.length > 256) throw outside();
        for (String row : rows) {
            var match = (numeric ? NUMERIC : NAMED).matcher(row);
            if (!match.matches()) throw outside();
            int height = integer(match.group(1), 1);
            int variant = integer(match.group(3), 0);
            if (height < 1 || height > 256) throw outside();
            String key = match.group(2);
            var block = numeric ? BLOCKS.get(Integer.toString(integer(key, -1)))
                    : BLOCKS.values().stream().filter(value -> value.name().equals(key)).findFirst().orElse(null);
            if (block == null || variant >= block.states().size()) throw outside();
            layers.add(new CompoundTag(Map.of("height", new IntTag(height),
                    "block", new StringTag("minecraft:" + block.states().get(variant)))));
        }
        String biome = BIOMES.get(sections.length > 2 ? sections[2] : "1");
        if (biome == null) throw outside();
        return new CompoundTag(Map.of("layers", new ListTag(10, layers),
                "biome", new StringTag(FlatWorldgenDataFixOracle.renameBiome("minecraft:" + biome, 2551)),
                "structures", structures(sections.length > 3 ? sections[3] : "village")));
    }

    private static CompoundTag structures(String choices) {
        var out = new LinkedHashMap<String, Tag>();
        if (choices.isEmpty()) return new CompoundTag(out);
        for (String choice : choices.split(",", -1)) {
            var match = STRUCTURE.matcher(choice);
            if (!match.matches()) throw outside();
            String name = match.group(1), text = match.group(2);
            var fields = new LinkedHashMap<String, Tag>();
            if (text != null && !text.isEmpty()) {
                var names = name.equals("village") ? Set.of("distance") : Set.of("distance", "spread", "count");
                for (String field : text.split(" ", -1)) {
                    String[] part = field.split("=", -1);
                    if (part.length != 2 || !names.contains(part[0]) || !part[1].matches("[+-]?[0-9]+")
                            || fields.put(part[0], new StringTag(part[1])) != null) throw outside();
                }
            }
            if (out.put(name, new CompoundTag(fields)) != null) throw outside();
        }
        return new CompoundTag(out);
    }

    private static Block block(String name, String... states) { return new Block(name, List.of(states)); }

    private static int integer(String text, int fallback) {
        if (text == null) return fallback;
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException unusable) {
            throw outside();
        }
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the stock legacy flat text slice");
    }
}
