package calcite.world;

// Port of pinned Calcite's old preset and height/biome rules in datafix/world_gen.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.DoubleTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.ShortTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Rebuilds the three stock dimensions of a pre-2550 world. */
public final class LegacyWorldgenSettings {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";
    private static final String END = "minecraft:the_end";
    private static final String NOISE = "minecraft:noise";
    private static final String MULTI_NOISE = "minecraft:multi_noise";

    private LegacyWorldgenSettings() {}

    public static CompoundTag upgrade(CompoundTag root, int from) {
        var source = root.children();
        if (from < 1519 || from >= 2550 || source.containsKey("dimensions") || source.containsKey("seed")
                || source.containsKey("WorldGenSettings")) throw outside();
        return HistoricalWorldgenSettings.upgrade(root,from,4541);
    }

    // Build the 2550 shape before the typed height, biome and structure owners read it.
    static CompoundTag build(CompoundTag root) {
        var source = root.children();
        String name = source.get("generatorName") instanceof StringTag text ? text.value().toLowerCase(Locale.ROOT) : "";
        Number oldSeed = number(source.get("RandomSeed"));
        var seed = new LongTag(oldSeed == null ? 0L : oldSeed.longValue());
        Number oldGeneratorVersion = number(source.get("generatorVersion"));
        boolean legacyLayer = name.equals("default_1_1") || name.equals("default")
                && (oldGeneratorVersion == null || oldGeneratorVersion.intValue() == 0);
        var layered = new LinkedHashMap<String,Tag>();
        layered.put("type", value("minecraft:vanilla_layered"));
        layered.put("seed", seed);
        layered.put("large_biomes", new ByteTag((byte)(name.equals("largebiomes") ? 1 : 0)));
        if (legacyLayer) layered.put("legacy_biome_init_layer", new ByteTag((byte)1));
        var buffet = name.equals("buffet") ? LegacyBuffetSettings.generator(seed.value(), source.get("generatorOptions")) : null;
        var overworld = buffet != null ? buffet.generator()
                : name.equals("flat") ? LegacyFlatSettings.generator(source.get("generatorOptions"))
                : name.equals("debug_all_block_states") ? compound(Map.of("type", value("minecraft:debug")))
                : noise(seed, name.equals("amplified") ? "minecraft:amplified" : OVERWORLD, compound(layered));
        var nether = noise(seed, "minecraft:nether",
                compound(Map.of("type", value(MULTI_NOISE), "seed", seed, "preset", value("minecraft:nether"))));
        var end = noise(seed, "minecraft:end", compound(Map.of("type", value(END), "seed", seed)));
        var dimensions = compound(Map.of(OVERWORLD, dimension(buffet != null && buffet.caves()
                        ? "minecraft:overworld_caves" : OVERWORLD, overworld),
                NETHER, dimension(NETHER, nether), END, dimension(END, end)));
        var rebuilt = new LinkedHashMap<String, Tag>();
        rebuilt.put("seed", seed);
        rebuilt.put("generate_features", truth(source.get("MapFeatures"), true));
        rebuilt.put("bonus_chest", truth(source.get("BonusChest"), false));
        rebuilt.put("dimensions", dimensions);
        if (source.get("legacy_custom_options") instanceof StringTag custom) rebuilt.put("legacy_custom_options", custom);
        else if (name.equals("customized") && source.get("generatorOptions") instanceof StringTag custom)
            rebuilt.put("legacy_custom_options", custom);
        return new CompoundTag(rebuilt);
    }

    private static CompoundTag noise(LongTag seed, String setting, CompoundTag biomeSource) {
        return compound(Map.of("type", value(NOISE), "seed", seed, "settings", value(setting), "biome_source", biomeSource));
    }

    private static CompoundTag dimension(String type, CompoundTag generator) {
        return compound(Map.of("type", value(type), "generator", generator));
    }

    private static CompoundTag compound(Map<String, Tag> fields) {
        return new CompoundTag(fields);
    }

    private static StringTag value(String value) {
        return new StringTag(value);
    }

    private static ByteTag truth(Tag tag, boolean fallback) {
        Number value = number(tag);
        return new ByteTag((byte)((value == null ? fallback : value.doubleValue() != 0.0) ? 1 : 0));
    }

    private static Number number(Tag tag) {
        return switch (tag) {
            case ByteTag n -> n.value();
            case ShortTag n -> n.value();
            case IntTag n -> n.value();
            case LongTag n -> n.value();
            case FloatTag n -> n.value();
            case DoubleTag n -> n.value();
            case null, default -> null;
        };
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the pre-2550 stock world preset slice");
    }
}
