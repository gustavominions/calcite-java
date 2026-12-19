package calcite.world;

// Flat preset construction from pinned Calcite datafix/world_gen.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds the flat generator and applies its height and structure layout changes. */
final class LegacyFlatSettings {
    private record Placement(int spacing, int separation, int salt) {}
    private LegacyFlatSettings() {}

    private static Placement defaults(String name) {
        return switch (name) {
            case "minecraft:village" -> new Placement(32, 8, 10387312);
            case "minecraft:desert_pyramid" -> new Placement(32, 8, 14357617);
            case "minecraft:igloo" -> new Placement(32, 8, 14357618);
            case "minecraft:jungle_pyramid" -> new Placement(32, 8, 14357619);
            case "minecraft:swamp_hut" -> new Placement(32, 8, 14357620);
            case "minecraft:pillager_outpost" -> new Placement(32, 8, 165745296);
            case "minecraft:monument" -> new Placement(32, 5, 10387313);
            case "minecraft:endcity" -> new Placement(20, 11, 10387313);
            default -> new Placement(80, 20, 10387319);
        };
    }

    private static int number(Tag value, int fallback, int minimum) {
        if (value instanceof StringTag s) {
            try { return Math.max(minimum, Integer.parseInt(s.value())); }
            catch (NumberFormatException ignored) { }
        }
        return Math.max(minimum, fallback);
    }

    private static void spacing(Map<String, Placement> config, String name, Tag value, int minimum) {
        Placement old = config.getOrDefault(name, defaults(name));
        config.put(name, new Placement(number(value, old.spacing(), minimum), old.separation(), old.salt()));
    }

    private static CompoundTag structures(Tag options) {
        boolean stronghold = options == null;
        int distance = 32, spread = 3, count = 128;
        var config = new LinkedHashMap<String, Placement>();
        if (options == null) config.put("minecraft:village", defaults("minecraft:village"));
        if (options instanceof CompoundTag o && o.children().get("structures") instanceof CompoundTag structures) {
            for (var entry : structures.children().entrySet()) {
                String name = entry.getKey();
                if (!(entry.getValue() instanceof CompoundTag values)) continue;
                for (var option : values.children().entrySet()) {
                    String key = option.getKey();
                    Tag value = option.getValue();
                    if (name.equals("stronghold")) {
                        stronghold = true;
                        if (key.equals("distance")) distance = number(value, distance, 1);
                        else if (key.equals("spread")) spread = number(value, spread, 1);
                        else if (key.equals("count")) count = number(value, count, 1);
                    } else if (key.equals("distance")) {
                        switch (name) {
                            case "village" -> spacing(config, "minecraft:village", value, 9);
                            case "biome_1" -> {
                                for (String type : List.of("minecraft:desert_pyramid", "minecraft:igloo",
                                        "minecraft:jungle_pyramid", "minecraft:swamp_hut", "minecraft:pillager_outpost"))
                                    spacing(config, type, value, 9);
                            }
                            case "endcity" -> spacing(config, "minecraft:endcity", value, 1);
                            case "mansion" -> spacing(config, "minecraft:mansion", value, 1);
                        }
                    } else if (name.equals("oceanmonument") && key.equals("spacing")) {
                        spacing(config, "minecraft:monument", value, 1);
                    } else if (name.equals("oceanmonument") && key.equals("separation")) {
                        Placement old = config.getOrDefault("minecraft:monument", defaults("minecraft:monument"));
                        config.put("minecraft:monument", new Placement(number(value, old.separation(), 1), old.separation(), old.salt()));
                    }
                }
            }
        }
        var result = new LinkedHashMap<String, Tag>();
        config.forEach((name, p) -> result.put(name, new CompoundTag(Map.of("type", new StringTag("minecraft:random_spread"),
                "spacing", new IntTag(p.spacing()), "separation", new IntTag(p.separation()), "salt", new IntTag(p.salt())))));
        if (stronghold) result.put("minecraft:stronghold", new CompoundTag(Map.of("type", new StringTag("minecraft:concentric_rings"),
                "distance", new IntTag(distance), "spread", new IntTag(spread), "count", new IntTag(count))));
        return new CompoundTag(result);
    }

    static CompoundTag generator(Tag options) {
        var fields = options instanceof CompoundTag c ? c.children() : Map.<String, Tag>of();
        var layers = new ArrayList<Tag>();
        layers.add(layer("minecraft:air", 64));
        if (fields.containsKey("layers")) {
            if (fields.get("layers") instanceof ListTag list) {
                for (Tag raw : ChunkSidecarNbt.elements(list)) {
                    if (raw instanceof CompoundTag row && row.children().get("block") instanceof StringTag block) {
                        var changed = new LinkedHashMap<>(row.children());
                        changed.put("block", new StringTag(HistoricalBlockState.renameBlock(block.value(), 2551)));
                        layers.add(new CompoundTag(changed));
                    } else layers.add(raw);
                }
            }
        } else {
            layers.add(layer("minecraft:bedrock", 1));
            layers.add(layer("minecraft:dirt", 2));
            layers.add(layer("minecraft:grass_block", 1));
        }
        String biome = fields.get("biome") instanceof StringTag s ? s.value() : "minecraft:plains";
        biome = HistoricalChunkBiomes.rename(biome, 2551, 4769);
        var settings = new CompoundTag(Map.of("layers", ChunkSidecarNbt.mixedList(layers),
                "biome", new StringTag(biome), "structures", structures(options)));
        return new CompoundTag(Map.of("type", new StringTag("minecraft:flat"), "settings", settings));
    }

    private static CompoundTag layer(String block, int height) {
        return new CompoundTag(Map.of("block", new StringTag(block), "height", new IntTag(height)));
    }
}
