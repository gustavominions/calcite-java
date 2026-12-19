package calcite.oracle;

// Stock typed-noise world settings from pinned Calcite datafix/world_gen.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.DoubleTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.ShortTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.CommandSnbtPrefix;
import calcite.world.HistoricalBlockState;
import calcite.world.HistoricalWorldgenSettings;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static calcite.oracle.FlatWorldgenDataFixOracle.flatten;
import static calcite.oracle.FlatWorldgenDataFixOracle.id;
import static calcite.oracle.FlatWorldgenDataFixOracle.renameBiome;
import static calcite.oracle.FlatWorldgenDataFixOracle.with;

final class NoiseWorldgenDataFixOracle {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String LAYERED = "minecraft:vanilla_layered";
    private static final String MULTI_NOISE = "minecraft:multi_noise";
    private static final String EXPERIMENT = "minecraft:overworld_update_1_20";
    private static final String HEIGHT_FLAG = "has_increased_height_already";
    private static final Set<String> DIMENSIONS = Set.of(OVERWORLD, "minecraft:the_nether", "minecraft:the_end");
    private static final Set<String> PRESETS = Set.of(OVERWORLD, "minecraft:nether", EXPERIMENT);
    private static final Set<String> SETTINGS = Set.of(OVERWORLD, "minecraft:amplified", "minecraft:large_biomes",
            "minecraft:nether", "minecraft:end", "minecraft:caves", "minecraft:floating_islands");
    private static final Set<String> SETTINGS_FIELDS = Set.of("default_block", "default_fluid", "structures");

    private NoiseWorldgenDataFixOracle() {}

    static boolean noiseOnly(CompoundTag root) {
        return root.children().get("dimensions") instanceof CompoundTag dimensions && !dimensions.children().isEmpty()
                && dimensions.children().values().stream().allMatch(dim -> dim instanceof CompoundTag stem
                    && stem.children().get("generator") instanceof CompoundTag gen
                    && new StringTag("minecraft:noise").equals(gen.children().get("type")));
    }

    static Map<String, Object> run(SavedDataFixOracle.Input input) {
        if (input.version() < 2550 || input.version() >= 4541) throw outside();
        CompoundTag changed;
        try {
            changed = HistoricalWorldgenSettings.upgrade(input.root(),input.version(),4541);
        } catch (HistoricalWorldgenSettings.OldCustomWorld unsupported) {
            return Map.of("loads",false);
        }
        if (changed.equals(input.root())) throw outside();
        return Map.of("snbt",CommandSnbtPrefix.print(changed));
    }

    static CompoundTag upgrade(CompoundTag root, int from) {
        if (from < 2558 || from >= 4541 || !noiseOnly(root)) throw outside();
        var dimensions = (CompoundTag)root.children().get("dimensions");
        var known = new LinkedHashMap<String, Tag>();
        for (var dimension : dimensions.children().entrySet()) {
            String name = id(new StringTag(dimension.getKey()));
            var stem = (CompoundTag)dimension.getValue();
            if (!DIMENSIONS.contains(name) || known.containsKey(name) || !new StringTag(name).equals(stem.children().get("type")))
                throw outside();
            var generator = (CompoundTag)stem.children().get("generator");
            if (!(generator.children().get("biome_source") instanceof CompoundTag biomeSource)
                    || !(biomeSource.children().get("type") instanceof StringTag sourceType)) throw outside();
            Tag rawSettings = generator.children().get("settings");
            Tag settings = settings(rawSettings, from);
            CompoundTag source = source(biomeSource, sourceType.value(), from, name);
            if (from < 2832 && name.equals(OVERWORLD) && sourceType.value().equals(LAYERED)
                    && new StringTag(OVERWORLD).equals(rawSettings) && truth(biomeSource.children().get("large_biomes")))
                settings = new StringTag("minecraft:large_biomes");
            generator = with(with(generator, "settings", settings), "biome_source", source);
            known.put(name, with(stem, "generator", generator));
        }
        var fields = new LinkedHashMap<>(root.children());
        if (from < 2832) fields.remove(HEIGHT_FLAG);
        fields.put("dimensions", new CompoundTag(known));
        return new CompoundTag(fields);
    }

    private static CompoundTag source(CompoundTag source, String kind, int from, String dimension) {
        return switch (kind) {
            case LAYERED -> from < 2832 && dimension.equals(OVERWORLD)
                    ? new CompoundTag(Map.of("type", new StringTag(MULTI_NOISE), "preset", new StringTag(OVERWORLD))) : source;
            case "minecraft:the_end" -> source;
            case "minecraft:fixed" -> with(source, "biome", biome(source.children().get("biome"), from));
            case "minecraft:checkerboard" -> {
                if (!(source.children().get("biomes") instanceof ListTag biomes)) throw outside();
                yield with(source, "biomes", new ListTag(biomes.elementType(),
                        biomes.elements().stream().map(b -> (Tag)biome(b, from)).toList()));
            }
            case MULTI_NOISE -> {
                String preset = id(source.children().get("preset"));
                if (!PRESETS.contains(preset) || source.children().containsKey("biomes")) throw outside();
                yield with(source, "preset", new StringTag(from < 3440 && preset.equals(EXPERIMENT) ? OVERWORLD : preset));
            }
            default -> throw outside();
        };
    }

    private static StringTag biome(Tag value, int from) {
        return new StringTag(renameBiome(id(value), from));
    }

    private static Tag settings(Tag value, int from) {
        if (value instanceof StringTag name && SETTINGS.contains(name.value())) return name;
        if (!(value instanceof CompoundTag settings) || !SETTINGS_FIELDS.containsAll(settings.children().keySet())) throw outside();
        var fixed = new LinkedHashMap<>(settings.children());
        for (String key : Set.of("default_block", "default_fluid")) {
            if (fixed.get(key) instanceof StringTag block) fixed.put(key, new StringTag(HistoricalBlockState.renameBlock(id(block), from)));
            else if (fixed.containsKey(key) && !(fixed.get(key) instanceof CompoundTag)) throw outside();
        }
        if (from < 2967 && fixed.containsKey("structures")) fixed.put("structures", flatten(fixed.get("structures")));
        return new CompoundTag(fixed);
    }

    private static boolean truth(Tag value) {
        return switch (value) {
            case ByteTag n -> n.value() != 0;
            case ShortTag n -> n.value() != 0;
            case IntTag n -> n.value() != 0;
            case LongTag n -> n.value() != 0;
            case FloatTag n -> n.value() != 0f;
            case DoubleTag n -> n.value() != 0d;
            case null, default -> false;
        };
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the typed stock noise world settings slice");
    }
}
