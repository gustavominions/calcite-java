package calcite.world;

// LevelFlatGeneratorInfoFix and LevelDataGeneratorOptionsFix from Calcite's
// datafix/flattening.calx (MIT). See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Converts the old textual flat generator options to their compound form. */
public final class LegacyFlatOptions {
    private static final String DEFAULT = "minecraft:bedrock,2*minecraft:dirt,minecraft:grass_block;1;village";
    private LegacyFlatOptions() {}

    public static final class MalformedOptions extends IllegalArgumentException {
        private MalformedOptions() { super("java.lang.IndexOutOfBoundsException: Index 1 out of bounds for length 1"); }
    }

    private static Integer integer(String text) {
        try { return Integer.valueOf(text); }
        catch (NumberFormatException ignored) { return null; }
    }

    private static String flatten(String input) {
        if (input.isEmpty()) return DEFAULT;
        String[] parts = input.split(";", 5);
        int version = 0, start = 1;
        String layers = parts[0];
        if (parts.length > 1) {
            Integer parsed = integer(parts[0]);
            version = parsed == null ? 0 : parsed;
            layers = parts[1];
            start = 2;
        }
        if (version < 0 || version > 3) return DEFAULT;
        var output = new ArrayList<String>();
        for (String layer : layers.split(",", -1)) {
            String[] amount = layer.split(version < 3 ? "x" : "\\*", 2);
            Integer parsed = amount.length == 2 ? integer(amount[0]) : Integer.valueOf(1);
            int height = parsed == null ? 0 : parsed;
            String[] block = amount[amount.length - 1].split(":", 3);
            int nameIndex = block[0].equals("minecraft") ? 1 : 0;
            if (nameIndex >= block.length)
                throw new MalformedOptions();
            int id;
            if (version == 3) id = HistoricalLegacyItemFormat.legacyBlockIndex("minecraft:" + block[nameIndex]) >> 4;
            else {
                Integer number = integer(block[nameIndex]);
                id = number == null ? 0 : number;
            }
            Integer data = block.length > nameIndex + 1 ? integer(block[nameIndex + 1]) : null;
            int index = (id << 4) | (data == null ? 0 : data);
            var state = HistoricalChunkPalette.legacyState(index).children().get("Name");
            String name = state instanceof StringTag s ? s.value() : "minecraft:air";
            output.add(height == 1 ? name : height + "*" + name);
        }
        String result = String.join(",", output);
        for (int i = start; i < parts.length; i++) result += ";" + parts[i];
        return result;
    }

    /** from is the data version before the 1506 options conversion. */
    public static CompoundTag decode(String input, int from) {
        if (from < 1343 || from >= 1506) throw new IllegalArgumentException("outside textual flat options");
        String text = from <= 1451 ? flatten(input) : input;
        var layers = new ArrayList<Tag>();
        String biome = "minecraft:plains";
        var structures = new LinkedHashMap<String, Tag>();
        if (text.isEmpty()) {
            layers.add(layer(1, "minecraft:bedrock"));
            layers.add(layer(2, "minecraft:dirt"));
            layers.add(layer(1, "minecraft:grass_block"));
            structures.put("village", new CompoundTag(Map.of()));
        } else {
            String[] parts = text.split(";", -1);
            var parsed = new ArrayList<Tag>();
            for (String row : parts[0].split(",", 0)) {
                String[] amount = row.split("\\*", 2);
                Integer height = amount.length == 2 ? integer(amount[0]) : Integer.valueOf(1);
                if (height == null) { parsed.clear(); break; }
                parsed.add(layer(height, amount[amount.length - 1]));
            }
            layers.addAll(parsed);
            if (!layers.isEmpty()) {
                if (parts.length > 1) biome = LegacyFlatBiomes.NAMES.getOrDefault(parts[1], biome);
                if (parts.length > 2) {
                    for (String entry : parts[2].toLowerCase(java.util.Locale.ROOT).split(",", 0)) {
                        String[] name = entry.split("\\(", 2);
                        if (name[0].isEmpty()) continue;
                        var settings = new LinkedHashMap<String, Tag>();
                        if (name.length > 1 && name[1].endsWith(")") && name[1].length() > 1) {
                            String inner = name[1].substring(0, name[1].length() - 1);
                            for (String option : inner.split(" ", 0)) {
                                String[] pair = option.split("=", 2);
                                if (pair.length == 2) settings.put(pair[0], new StringTag(pair[1]));
                            }
                        }
                        structures.put(name[0], new CompoundTag(settings));
                    }
                } else structures.put("village", new CompoundTag(Map.of()));
            }
        }
        return new CompoundTag(Map.of("layers", ChunkSidecarNbt.mixedList(layers),
                "biome", new StringTag(biome), "structures", new CompoundTag(structures)));
    }

    private static CompoundTag layer(int height, String block) {
        return new CompoundTag(Map.of("height", new IntTag(height), "block", new StringTag(block)));
    }
}
