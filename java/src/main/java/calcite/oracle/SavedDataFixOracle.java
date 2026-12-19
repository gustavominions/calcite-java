package calcite.oracle;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.world.CommandSnbtPrefix;
import calcite.world.LegacyLevelMetadataPacking;
import calcite.world.PoiChunkData;
import calcite.world.SavedDataMigration;
import calcite.world.SavedStructureIndexMigration;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Replays detached level and saved-data migrations without reading or writing world files. */
final class SavedDataFixOracle {
    private static final String PREFIX = "saved_data_";
    private static final Set<String> KINDS = Set.of("raids", "forced_chunks", "random_sequences", "world_border", "map_index");
    private static final Set<String> INPUT = Set.of("type", "snbt", "version");
    record Input(CompoundTag root, int version) {}

    private SavedDataFixOracle() {}

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs) {
        if (!(input.get("type") instanceof String type))
            throw new UnsupportedOperationException("outside the SNBT saved-data migration slice");
        if (type.equals("level")) {
            var decoded = decode(input, blobs);
            var fixed = LegacyLevelMetadataPacking.upgradeLevelTail(decoded.root(), decoded.version());
            return Map.of("snbt", CommandSnbtPrefix.print(fixed));
        }
        if (type.equals("poi_chunk")) {
            var decoded = decode(input, blobs);
            var fixed = PoiChunkData.upgrade(decoded.root(), decoded.version());
            var stampOnly = new HashMap<>(decoded.root().children());
            stampOnly.put("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION));
            if (fixed == decoded.root() || fixed.children().equals(stampOnly))
                throw new UnsupportedOperationException("no historical POI section or record migration");
            return Map.of("snbt", CommandSnbtPrefix.print(fixed));
        }
        if (type.equals("saved_data_custom_boss_events")) {
            var decoded = decode(input, blobs);
            return Map.of("snbt", CommandSnbtPrefix.print(bossLabels(decoded)));
        }
        if (type.equals("saved_data_structure_feature_indices")) {
            var decoded = decode(input, blobs);
            var fixed = SavedStructureIndexMigration.upgrade(decoded.root(), decoded.version(), MinecraftProtocol.DATA_VERSION);
            if (fixed.equals(decoded.root()))
                throw new UnsupportedOperationException("no structure index migration in this slice");
            return Map.of("snbt", CommandSnbtPrefix.print(fixed));
        }
        if (!type.startsWith(PREFIX) || !KINDS.contains(type.substring(PREFIX.length())))
            throw new UnsupportedOperationException("outside the SNBT saved-data migration slice");
        var decoded = decode(input, blobs);
        var fixed = SavedDataMigration.upgrade(type.substring(PREFIX.length()), decoded.root(), decoded.version(), MinecraftProtocol.DATA_VERSION);
        return Map.of("snbt", CommandSnbtPrefix.print(fixed.data()));
    }

    private static CompoundTag bossLabels(Input input) {
        // The detached literal label slice covers JSON unflattening and the next two
        // text-component migrations, but not typed items in hover events.
        int from = input.version();
        if (from < 4289 || from >= 4292 || !(input.root().children().get("data") instanceof CompoundTag data))
            throw new UnsupportedOperationException("outside the historical boss-event label slice");
        var events = new LinkedHashMap<>(data.children());
        events.replaceAll((name, record) -> {
            if (!(record instanceof CompoundTag event) || !event.children().containsKey("Name")) return record;
            var fields = new LinkedHashMap<>(event.children());
            fields.computeIfPresent("Name", (key, label) -> ScoreboardLabelFix.upgrade(label, from, false));
            return new CompoundTag(fields);
        });
        if (events.equals(data.children()))
            throw new UnsupportedOperationException("no historical boss-event label migration");
        var root = new LinkedHashMap<>(input.root().children());
        root.put("data", new CompoundTag(events));
        return new CompoundTag(root);
    }

    static Input decode(Map<String, Object> input, List<byte[]> blobs) {
        if (!INPUT.containsAll(input.keySet()) || !input.containsKey("snbt"))
            throw new UnsupportedOperationException("outside the SNBT saved-data migration slice");
        if (!blobs.isEmpty()) throw new IllegalArgumentException("saved-data SNBT takes no blobs");
        if (!(input.get("snbt") instanceof String text)) throw new IllegalArgumentException("`snbt` must be a string");
        if (text.length() > 65_536) throw new IllegalArgumentException("saved-data SNBT exceeds slice bounds");

        var parsed = CommandSnbtPrefix.read(text, 0)
                .orElseThrow(() -> new IllegalArgumentException("`snbt` doesn't parse"));
        if (parsed.value() == null || !text.substring(parsed.end()).isBlank())
            throw new IllegalArgumentException("`snbt` doesn't parse");
        if (!(parsed.value() instanceof CompoundTag root))
            throw new IllegalArgumentException("`snbt` must be a compound");

        int version = "poi_chunk".equals(input.get("type")) ? PoiChunkData.storedVersion(root) : SavedDataMigration.version(root);
        if (input.containsKey("version")) {
            if (!(input.get("version") instanceof String value)) throw new IllegalArgumentException("`version` must be a string");
            try {
                if (!value.matches("[+-]?[0-9]+")) throw new NumberFormatException();
                version = (int) Long.parseLong(value);
            } catch (NumberFormatException invalid) {
                throw new IllegalArgumentException("`version` must be a decimal 64-bit integer");
            }
        }
        return new Input(root, version);
    }
}
