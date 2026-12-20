package calcite.world;

// Versioned world generation settings from pinned Calcite datafix/world_gen.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Typed world generation field fixes before settings moved to saved data. */
public final class HistoricalWorldgenSettings {
    private static final int[] KEYS = {25520,25530,25580,26800,26900,26910,26930,26960,27000,
            27070,27170,28250,28320,28330,28380,28430,28520,29670,34400,36920,45410};
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String HEIGHT = "has_increased_height_already";
    private static final Set<String> GENERATORS = Set.of("minecraft:debug","minecraft:flat","minecraft:noise");
    private HistoricalWorldgenSettings() {}

    public static final class OldCustomWorld extends UnsupportedOperationException {
        private OldCustomWorld() { super("Unable load old custom worlds."); }
    }

    /** The 2551 schema cannot read settings saved at 2550. */
    public static final class UnreadableSettings extends UnsupportedOperationException {
        private UnreadableSettings() { super("Could not read the new object in add types to WorldGenData"); }
    }

    private record Dimensions(Map<String,Tag> typed,Map<String,Tag> unread) {}

    private static Map<String,Tag> merged(Dimensions dims) {
        var out = new HashMap<String,Tag>();
        out.putAll(dims.unread);
        out.putAll(dims.typed);
        return out;
    }

    private static Dimensions readDimensions(Map<String,Tag> raw) {
        var given = new HashMap<String,Tag>();
        raw.forEach(given::put);
        var typed = new LinkedHashMap<String,Tag>();
        var unread = new LinkedHashMap<String,Tag>();
        boolean failed = false;
        for (var row : given.entrySet()) {
            if (reads(row.getValue())) {
                if (!failed) typed.put(qualified(row.getKey()),row.getValue());
            } else {
                failed = true;
                unread.put(row.getKey(),row.getValue());
            }
        }
        return new Dimensions(typed,unread);
    }

    private static String qualified(String s) {
        if (s.equals("DUMMY")) return s;
        return s.indexOf(':') < 0 ? "minecraft:" + s : s.startsWith(":") ? "minecraft" + s : s;
    }
    private static String string(Tag value) { return value instanceof StringTag s ? s.value() : ""; }
    private static boolean truth(Tag value, boolean fallback) {
        Number n = ChunkSidecarNbt.number(value);
        return n == null ? fallback : n.doubleValue() != 0;
    }
    private static CompoundTag put(CompoundTag c, String key, Tag value) {
        var fields = new LinkedHashMap<>(c.children());
        if (value == null) fields.remove(key); else fields.put(key, value);
        return new CompoundTag(fields);
    }
    private static boolean reads(Tag value) {
        return value instanceof CompoundTag c && c.children().get("generator") instanceof CompoundTag g
                && GENERATORS.contains(string(g.children().get("type")));
    }
    private static Tag typedString(Tag value, int key, boolean biome) {
        if (!(value instanceof StringTag s)) return value;
        String name = s.value();
        if (name.equals("DUMMY")) return value;
        if (key == 0) name = qualified(name);
        else if (biome) name = HistoricalChunkBiomes.rename(name, (key - 1) / 10, key / 10);
        else name = HistoricalBlockState.renameBlockBetween(name, key - 1, key);
        return new StringTag(name);
    }
    private static CompoundTag strings(CompoundTag generator, int key, int schema) {
        String kind = string(generator.children().get("type"));
        if (kind.equals("minecraft:flat") && generator.children().get("settings") instanceof CompoundTag s) {
            s = put(s, "biome", typedString(s.children().get("biome"), key, true));
            if (s.children().get("layers") instanceof ListTag layers
                    && ChunkSidecarNbt.elements(layers).stream().allMatch(v -> v instanceof CompoundTag)) {
                var out = new ArrayList<Tag>();
                for (Tag raw : ChunkSidecarNbt.elements(layers)) {
                    var layer = (CompoundTag)raw;
                    out.add(put(layer, "block", typedString(layer.children().get("block"), key, false)));
                }
                s = put(s, "layers", ChunkSidecarNbt.mixedList(out));
            }
            return put(generator, "settings", s);
        }
        if (!kind.equals("minecraft:noise")) return generator;
        if (generator.children().get("settings") instanceof CompoundTag s) {
            s = put(s, "default_block", typedString(s.children().get("default_block"), key, false));
            s = put(s, "default_fluid", typedString(s.children().get("default_fluid"), key, false));
            generator = put(generator, "settings", s);
        }
        if (!(generator.children().get("biome_source") instanceof CompoundTag b) || !sourceReads(b, schema)) return generator;
        String type = string(b.children().get("type"));
        if (type.equals("minecraft:fixed") && b.children().get("biome") instanceof StringTag)
            b = put(b, "biome", typedString(b.children().get("biome"), key, true));
        else if (type.equals("minecraft:checkerboard") && b.children().get("biomes") instanceof ListTag list
                && ChunkSidecarNbt.elements(list).stream().allMatch(v -> v instanceof StringTag)) {
            var names = ChunkSidecarNbt.elements(list).stream().map(v -> typedString(v, key, true)).toList();
            b = put(b, "biomes", ChunkSidecarNbt.mixedList(names));
        } else if (type.equals("minecraft:multi_noise") && b.children().get("preset") instanceof StringTag p) {
            String preset = key == 0 ? qualified(p.value()) : p.value();
            if (key == 34400 && preset.equals("minecraft:overworld_update_1_20")) preset = OVERWORLD;
            b = put(b, "preset", new StringTag(preset));
        }
        return put(generator, "biome_source", b);
    }
    private static Tag typed(CompoundTag dimension, int key, int schema) {
        var g = (CompoundTag)dimension.children().get("generator");
        return put(dimension, "generator", strings(g, key, schema));
    }
    private static Tag withType(Tag value, String type) {
        return value instanceof CompoundTag c ? put(c, "type", new StringTag(type)) : value;
    }
    private static Tag flatten(Tag raw) {
        var wrapper = raw instanceof CompoundTag c ? c.children() : Map.<String,Tag>of();
        Tag inner = wrapper.getOrDefault("structures", new CompoundTag(Map.of()));
        if (!(inner instanceof CompoundTag structures)) return inner;
        var out = new LinkedHashMap<String,Tag>();
        structures.children().forEach((name, value) -> out.put(name, withType(value, "minecraft:random_spread")));
        if (wrapper.containsKey("stronghold"))
            out.put("minecraft:stronghold", withType(wrapper.get("stronghold"), "minecraft:concentric_rings"));
        return new CompoundTag(out);
    }
    private static Tag flattenDimension(Tag raw) {
        if (!(raw instanceof CompoundTag d) || !(d.children().get("generator") instanceof CompoundTag g)
                || !(g.children().get("settings") instanceof CompoundTag s) || !s.children().containsKey("structures")) return raw;
        return put(d, "generator", put(g, "settings", put(s, "structures", flatten(s.children().get("structures")))));
    }
    private static boolean sourceReads(CompoundTag source, int schema) {
        String type = string(source.children().get("type"));
        return switch (type) {
            case "minecraft:fixed" -> source.children().get("biome") instanceof StringTag;
            case "minecraft:checkerboard" -> source.children().get("biomes") instanceof ListTag list
                    && ChunkSidecarNbt.elements(list).stream().allMatch(v -> v instanceof StringTag);
            case "minecraft:multi_noise" -> schema >= 2832 && source.children().get("preset") instanceof StringTag;
            case "minecraft:the_end", "minecraft:vanilla_layered" -> true;
            default -> false;
        };
    }
    private static CompoundTag height(CompoundTag dim, boolean increased, boolean experimentalSnapshot) {
        var g = (CompoundTag)dim.children().get("generator");
        String type = string(g.children().get("type"));
        if (type.equals("minecraft:noise") && g.children().get("biome_source") instanceof CompoundTag b
                && sourceReads(b, 2551)
                && (string(b.children().get("type")).equals("minecraft:vanilla_layered")
                    || experimentalSnapshot && string(b.children().get("type")).equals("minecraft:multi_noise"))) {
            if (truth(b.children().get("large_biomes"), false) && string(g.children().get("settings")).equals(OVERWORLD))
                g = put(g, "settings", new StringTag("minecraft:large_biomes"));
            g = put(g, "biome_source", new CompoundTag(Map.of("type", new StringTag("minecraft:multi_noise"),
                    "preset", new StringTag(OVERWORLD))));
        } else if (type.equals("minecraft:flat") && !increased
                && g.children().get("settings") instanceof CompoundTag s && s.children().containsKey("layers")) {
            var layers = new ArrayList<Tag>();
            layers.add(new CompoundTag(Map.of("height", new IntTag(64), "block", new StringTag("minecraft:air"))));
            if (s.children().get("layers") instanceof ListTag list) layers.addAll(ChunkSidecarNbt.elements(list));
            g = put(g, "settings", put(s, "layers", ChunkSidecarNbt.mixedList(layers)));
        }
        return put(dim, "generator", g);
    }

    private static CompoundTag stockNoise(long seed, String settings, CompoundTag source) {
        return new CompoundTag(Map.of("type", new StringTag("minecraft:noise"), "seed", new LongTag(seed),
                "settings", new StringTag(settings), "biome_source", source));
    }
    private static CompoundTag stem(String type, CompoundTag generator) {
        return new CompoundTag(Map.of("type", new StringTag(type), "generator", generator));
    }
    private static Map<String,Tag> stockDimensions(long seed) {
        var out = new LinkedHashMap<String,Tag>();
        var layered = new CompoundTag(Map.of("type", new StringTag("minecraft:vanilla_layered"),
                "seed", new LongTag(seed), "large_biomes", new ByteTag((byte)0)));
        out.put(OVERWORLD, stem(OVERWORLD, stockNoise(seed, OVERWORLD, layered)));
        var nether = new CompoundTag(Map.of("type", new StringTag("minecraft:multi_noise"),
                "seed", new LongTag(seed), "preset", new StringTag("minecraft:nether")));
        out.put("minecraft:the_nether", stem("minecraft:the_nether", stockNoise(seed, "minecraft:nether", nether)));
        var end = new CompoundTag(Map.of("type", new StringTag("minecraft:the_end"), "seed", new LongTag(seed)));
        out.put("minecraft:the_end", stem("minecraft:the_end", stockNoise(seed, "minecraft:end", end)));
        return out;
    }

    /** Preserve unread dimensions and apply only the requested version interval. */
    public static CompoundTag upgrade(CompoundTag root, int from, int to) {
        if (to < from || to > 4769) throw new IllegalArgumentException("outside worldgen field stages");
        if (from == to) return root;
        if (from < 2550 && to >= 2550) root = LegacyWorldgenSettings.build(root);
        // The 2550 fix only builds the untyped settings. Reading them starts at 2551.
        if (to < 2551) return root;
        if (!(root.children().get("dimensions") instanceof CompoundTag dimensions)) {
            if (from == 2550 && to >= 2551)
                throw new UnreadableSettings();
            return root;
        }
        boolean active = from < 2551;
        for (int key : KEYS) if (from * 10 < key && key <= to * 10) active = true;
        if (!active) return root;
        Dimensions dims = readDimensions(dimensions.children());
        int schema = from < 2832 ? 2551 : 2832;
        dims.typed.replaceAll((name,value) -> typed((CompoundTag)value,0,schema));
        CompoundTag result = root;
        for (int key : KEYS) {
            if (from * 10 >= key || key > to * 10) continue;
            if ((key == 26930 || key == 27070 || key == 28250) && !result.children().containsKey(HEIGHT))
                result = put(result, HEIGHT, new ByteTag((byte)(key == 27070 ? 1 : 0)));
            if (key == 25580 && dims.typed.isEmpty()) {
                Number seed = ChunkSidecarNbt.number(result.children().get("seed"));
                dims.typed.putAll(stockDimensions(seed == null ? 0 : seed.longValue()));
            }
            if (key == 28330 || key == 28520) {
                for (Tag value : merged(dims).values())
                    if (!(value instanceof CompoundTag c) || !(c.children().get("type") instanceof StringTag))
                        throw new OldCustomWorld();
            }
            if (key == 28320) {
                Tag dim = dims.typed.get(OVERWORLD);
                if (dim instanceof CompoundTag typedDim)
                    dims.typed.put(OVERWORLD,height(typedDim,truth(result.children().get(HEIGHT),true),
                            !result.children().containsKey(HEIGHT)));
                result = put(result,HEIGHT,null);
                dims = readDimensions(merged(dims));
                dims.typed.replaceAll((name,value) -> typed((CompoundTag)value,0,2832));
            } else if (key == 29670) {
                dims.typed.replaceAll((name,value) -> flattenDimension(value));
                dims.unread.replaceAll((name,value) -> flattenDimension(value));
            } else if (key != 25580 && key != 26930 && key != 27070 && key != 28250 && key != 28330 && key != 28520) {
                int now = key < 28320 ? 2551 : 2832;
                dims.typed.replaceAll((name,value) -> typed((CompoundTag)value,key,now));
            }
        }
        return put(result,"dimensions",new CompoundTag(merged(dims)));
    }
}
