package calcite.oracle;

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import calcite.world.LegacyLevelMetadataPacking;
import calcite.world.LegacyFlatOptions;
import calcite.world.LegacyBuffetOptions;
import calcite.world.HistoricalWorldgenSettings;
import calcite.world.LegacyWorldgenSettings;
import calcite.world.SplitLevelMetadataFileFix;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Adds the supported boss label and stock worldgen datafixes before the metadata split. */
final class LegacyLevelFileFixOracle {
    private LegacyLevelFileFixOracle() {}

    record Result(SplitLevelMetadataFileFix.Plan plan, List<String> diagnostics) {}

    static Result pack(CompoundTag file) {
        int from = LegacyLevelMetadataPacking.version(file);
        var packed = LegacyLevelMetadataPacking.pack(file);
        var data = new LinkedHashMap<>(((CompoundTag)packed.children().get("Data")).children());
        if (data.get("CustomBossEvents") instanceof CompoundTag events) {
            var fixed = new LinkedHashMap<String, Tag>();
            events.children().forEach((key, event) -> fixed.put(key, boss(event, from)));
            data.put("CustomBossEvents", new CompoundTag(fixed));
        }
        var diagnostics = new ArrayList<String>();
        String settings = data.containsKey("WorldGenSettings") ? "WorldGenSettings" : "world_gen_settings";
        if (from < 4541 && data.containsKey(settings)) {
            var raw = data.get(settings);
            if (from < 2550) {
                if (!(raw instanceof CompoundTag compound)) throw outside();
                var preset = compound.children().get("generatorName");
                if (preset != null && !(preset instanceof StringTag)) throw outside();
                String name = preset instanceof StringTag text ? text.value().toLowerCase(Locale.ROOT) : "default";
                // The 2550 preset is built after level preparation; its generate_features field is not renamed.
                data.remove(settings);
                data.put("world_gen_settings", switch (name) {
                    case "flat" -> flat(compound, from);
                    case "buffet" -> buffet(compound, from);
                    default -> LegacyWorldgenSettings.upgrade(compound, Math.max(1519, from));
                });
            } else if (raw instanceof CompoundTag compound) {
                var errors = dimensionsReadError(compound);
                if (!errors.isEmpty()) diagnostics.add("ERROR "+String.join("; ",errors));
                data.put(settings, HistoricalWorldgenSettings.upgrade(compound, Math.max(2551, from), 4541));
            } else diagnostics.add("ERROR Not a map: " + CommandSnbtPrefix.print(raw));
        }
        return new Result(SplitLevelMetadataFileFix.plan(new CompoundTag(Map.of("Data", new CompoundTag(data))), 0,
                player -> EmbeddedLevelPlayerOracle.extract(player,diagnostics)), List.copyOf(diagnostics));
    }

    private static List<String> dimensionsReadError(CompoundTag settings) {
        if (!(settings.children().get("dimensions") instanceof CompoundTag dimensions)) return List.of();
        var errors = new ArrayList<String>();
        for (Tag dimension : WorldFolderPlayers.fresh(dimensions.children()).values()) {
            String error = dimensionReadError(dimension);
            if (error != null) errors.add(error);
        }
        return errors.reversed();
    }

    private static String dimensionReadError(Tag dimension) {
        if (!(dimension instanceof CompoundTag map)) return "Not a map: "+CommandSnbtPrefix.print(dimension);
        Tag generator = map.children().get("generator");
        if (generator == null) return "No key generator in MapLike["+CommandSnbtPrefix.print(map)+"]";
        if (!(generator instanceof CompoundTag g)) return "Not a map: "+CommandSnbtPrefix.print(generator);
        Tag type = g.children().get("type");
        if (type == null) return "No key type in MapLike["+CommandSnbtPrefix.print(g)+"]";
        if (!(type instanceof StringTag name)) return "Not a string";
        return switch (name.value()) {
            case "minecraft:debug","minecraft:flat","minecraft:noise" -> null;
            default -> "Unsupported key: "+name.value();
        };
    }

    private static CompoundTag flat(CompoundTag input, int from) {
        if (from >= 1519) return LegacyWorldgenSettings.upgrade(input, from);
        var raw = input.children().get("generatorOptions");
        if (from < 1506) {
            if (raw != null && !(raw instanceof StringTag)) throw outside();
            String text = raw instanceof StringTag options ? options.value() : "";
            input = FlatWorldgenDataFixOracle.with(input, "generatorOptions", LegacyFlatOptions.decode(text, from));
        } else if (raw != null && !(raw instanceof CompoundTag)) throw outside();
        return LegacyWorldgenSettings.upgrade(input, 1519);
    }

    private static CompoundTag buffet(CompoundTag input, int from) {
        if (from < 1506 && input.children().get("generatorOptions") instanceof StringTag options) {
            Tag decoded = LegacyBuffetOptions.decode(options.value());
            var fields = new LinkedHashMap<>(input.children());
            if (decoded == null) fields.remove("generatorOptions");
            else fields.put("generatorOptions", decoded);
            input = new CompoundTag(fields);
        }
        return LegacyWorldgenSettings.upgrade(input, Math.max(1519, from));
    }

    private static Tag boss(Tag tag, int from) {
        if (!(tag instanceof CompoundTag boss) || !boss.children().containsKey("Name")) return tag;
        var name = boss.children().get("Name");
        if (!(name instanceof StringTag || from >= 4290 && (name instanceof CompoundTag || name instanceof ListTag)))
            throw new UnsupportedOperationException("outside the legacy literal boss label slice");
        var fields = new LinkedHashMap<>(boss.children());
        fields.put("Name", ScoreboardLabelFix.upgrade(name, from, false));
        return new CompoundTag(fields);
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the stock pre-2550 level preset slice");
    }
}
