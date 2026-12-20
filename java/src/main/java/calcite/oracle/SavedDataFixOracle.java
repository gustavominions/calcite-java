package calcite.oracle;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.PacketReader;
import calcite.world.CommandSnbtPrefix;
import calcite.world.HistoricalPlayerMigration;
import calcite.world.HistoricalScoreboard;
import calcite.world.LegacyLevelMetadataPacking;
import calcite.world.LegacyBuffetOptions;
import calcite.world.LegacyFlatOptions;
import calcite.world.PoiChunkData;
import calcite.world.SavedDataMigration;
import calcite.world.SavedBossEventsMigration;
import calcite.world.SavedStructureIndexMigration;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/** Replays detached level and saved-data migrations without reading or writing world files. */
final class SavedDataFixOracle {
    private static final String PREFIX = "saved_data_";
    private static final Set<String> INPUT = Set.of("type", "snbt", "version");
    record Input(CompoundTag root, int version) {}

    private SavedDataFixOracle() {}

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs) {
        if (!(input.get("type") instanceof String type))
            throw new UnsupportedOperationException("outside the SNBT saved-data migration slice");
        if (type.equals("chunk") || type.equals("entity_chunk"))
            return HistoricalTerrainDataFixOracle.run(input,blobs,type.equals("chunk"));
        if (type.equals("level")) {
            var decoded = decode(input,blobs);
            if (decoded.version() >= 4292) {
                var fixed = LegacyLevelMetadataPacking.upgradeLevelTail(decoded.root(),decoded.version());
                return Map.of("snbt",CommandSnbtPrefix.print(fixed));
            }
            if (HistoricalTerrainDataFixOracle.interactive(decoded.root()))
                throw new UnsupportedOperationException("interactive metadata is outside the logical level migration");
            try {
                var fixed = LegacyLevelMetadataPacking.upgradeLogicalLevelFields(decoded.root(),decoded.version());
                if (fixed.endOptions() || !fixed.data().equals(decoded.root())) return Map.of("snbt",fixed.snbt());
                throw new UnsupportedOperationException("no logical level migration");
            } catch (LegacyBuffetOptions.MalformedOptions | LegacyFlatOptions.MalformedOptions malformed) {
                return Map.of("loads",false);
            }
        }
        if (type.equals("player")) {
            var decoded = decode(input,blobs);
            if (HistoricalTerrainDataFixOracle.interactive(decoded.root()))
                throw new UnsupportedOperationException("interactive metadata is outside the logical player migration");
            int version = input.containsKey("version") || decoded.root().children().containsKey("DataVersion")
                    ? decoded.version() : -1;
            var fields = new java.util.LinkedHashMap<>(decoded.root().children());
            fields.put("DataVersion",new IntTag(version));
            var state = new CompoundTag(fields);
            WorldFolderPlayers.Upgrade upgraded;
            try { upgraded = WorldFolderPlayers.upgrade(state); }
            catch (UnsupportedOperationException outsideFileLayout) {
                var fixed = HistoricalPlayerMigration.upgrade(decoded.root(),version,MinecraftProtocol.DATA_VERSION);
                if (fixed.equals(decoded.root())) throw outsideFileLayout;
                return Map.of("snbt",CommandSnbtPrefix.print(fixed));
            }
            if (upgraded.thrown() != null) return Map.of("loads",false);
            if (upgraded.data() == null || state.equals(upgraded.data()))
                throw new UnsupportedOperationException("no logical player migration");
            fields = new java.util.LinkedHashMap<>(upgraded.data().children());
            var stamp = decoded.root().children().get("DataVersion");
            if (stamp == null) fields.remove("DataVersion");
            else fields.put("DataVersion",stamp);
            return Map.of("snbt",CommandSnbtPrefix.print(new CompoundTag(fields)));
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
        if (!type.startsWith(PREFIX) || !SavedDataMigration.supports(type.substring(PREFIX.length())))
            throw new UnsupportedOperationException("outside the SNBT saved-data migration slice");
        var decoded = decode(input, blobs);
        try {
            var fixed = SavedDataMigration.upgrade(type.substring(PREFIX.length()), decoded.root(), decoded.version(), MinecraftProtocol.DATA_VERSION);
            return Map.of("snbt", CommandSnbtPrefix.print(fixed.data()));
        } catch (HistoricalScoreboard.LoadFailure rejected) { return Map.of("loads",false); }
    }

    private static CompoundTag bossLabels(Input input) {
        var fixed = SavedBossEventsMigration.upgrade(input.root(), input.version(), MinecraftProtocol.DATA_VERSION);
        if (fixed.equals(input.root()))
            throw new UnsupportedOperationException("no historical boss-event label migration");
        return fixed;
    }

    static Input decode(Map<String, Object> input, List<byte[]> blobs) {
        return decode(input,blobs,65_536);
    }

    static Input decode(Map<String, Object> input, List<byte[]> blobs,int maxChars) {
        if (!INPUT.containsAll(input.keySet()))
            throw new UnsupportedOperationException("outside the saved-data migration slice");
        CompoundTag root;
        if (input.containsKey("snbt")) {
            if (!(input.get("snbt") instanceof String text)) throw new IllegalArgumentException("`snbt` must be a string");
            if (text.length() > maxChars) throw new IllegalArgumentException("saved-data SNBT exceeds slice bounds");
            var parsed = CommandSnbtPrefix.read(text, 0)
                    .orElseThrow(() -> new IllegalArgumentException("`snbt` doesn't parse"));
            if (parsed.value() == null || !text.substring(parsed.end()).isBlank())
                throw new IllegalArgumentException("`snbt` doesn't parse");
            if (!(parsed.value() instanceof CompoundTag compound))
                throw new IllegalArgumentException("`snbt` must be a compound");
            root = compound;
        } else {
            if (blobs.size() != 1) throw new IllegalArgumentException("the data is one blob");
            root = readBlob(blobs.getFirst());
        }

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

    private static CompoundTag readBlob(byte[] compressed) {
        var limits = NbtCodec.DEFAULT_LIMITS;
        if (compressed.length > limits.bytes()) throw new UnsupportedOperationException("saved-data blob exceeds slice bounds");
        try (var gzip = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            byte[] page = new byte[8192];
            int used = 0;
            while (true) {
                IOException tail = null;
                while (used < page.length) {
                    int n;
                    try { n = gzip.read(page, used, page.length - used); }
                    catch (IOException invalidTail) { tail = invalidTail; break; }
                    if (n < 0) break;
                    used += n;
                }
                // NbtIo stops after the named root; an unread tail isn't part of that root.
                NbtCodec.Named root = null;
                try { root = NbtCodec.readNamedPrefix(new PacketReader(ByteBuffer.wrap(page,0,used)),limits); }
                catch (IOException incomplete) {
                    if (tail != null) throw tail;
                    if (used < page.length) throw incomplete;
                    if (page.length == limits.bytes())
                        throw new UnsupportedOperationException("saved-data root exceeds slice bounds");
                    page = Arrays.copyOf(page,Math.min(limits.bytes(),page.length * 2));
                }
                if (root != null) {
                    if (!(root.tag() instanceof CompoundTag compound))
                        throw new IOException("Root tag must be a named compound tag");
                    return compound;
                }
            }
        } catch (IOException unreadable) {
            String message = unreadable.getMessage();
            throw new IllegalArgumentException("the blob doesn't read: " + unreadable.getClass().getName()
                    + (message == null ? "" : ": " + message), unreadable);
        }
    }
}
