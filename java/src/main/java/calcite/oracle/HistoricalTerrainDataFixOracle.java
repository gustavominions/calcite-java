package calcite.oracle;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import calcite.world.HistoricalChunkLoadFailure;
import calcite.world.HistoricalEraPipeline;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Detached historical terrain and entity-sidecar data fixes. */
final class HistoricalTerrainDataFixOracle {
    // Terrain sections pack thousands of numeric tags; keep the expanded budget terrain-only.
    private static final int MAX_CHUNK_SNBT = 512 * 1024;
    private static final Set<String> INTERACTIVE = Set.of("clickEvent","hoverEvent","click_event","hover_event");
    private HistoricalTerrainDataFixOracle() {}

    static Map<String,Object> run(Map<String,Object> input,List<byte[]> blobs,boolean terrain) {
        var decodedInput = new LinkedHashMap<>(input);
        Object dimension = decodedInput.remove("dimension");
        Object generator = decodedInput.remove("generator");
        if (dimension != null && !(dimension instanceof String) || generator != null && !(generator instanceof String))
            throw outside();
        if (!terrain && (dimension != null || generator != null)) throw outside();
        try {
            var decoded = terrain ? SavedDataFixOracle.decode(decodedInput,blobs,MAX_CHUNK_SNBT)
                    : SavedDataFixOracle.decode(decodedInput,blobs);
            int version = !input.containsKey("version") && !decoded.root().children().containsKey("DataVersion")
                    ? -1 : decoded.version();
            int to = MinecraftProtocol.DATA_VERSION;
            CompoundTag original = decoded.root();
            if (!terrain && version >= to) return Map.of("snbt",CommandSnbtPrefix.print(original));
            if ((!terrain && version < 1343) || terrain && version >= to) throw outside();
            if (interactive(original)) throw outside();
            CompoundTag updated;
            if (terrain) {
                Map<String,Tag> owner = original.children();
                if (version < 2842) {
                    if (!(owner.get("Level") instanceof CompoundTag level)) throw outside();
                    owner = level.children();
                }
                // Old Level entities are read or discarded as an entire list at the layout boundary.
                if (version >= 2842 && !supportedEntityList(owner.get("entities"),version)) throw outside();
                String realm = dimension == null ? "minecraft:overworld" : (String)dimension;
                updated = HistoricalEraPipeline.chunkWithItems(original,version,to,realm,(String)generator).data();
            } else {
                updated = HistoricalEraPipeline.entityChunkWithItems(original,version,to).data();
            }
            if (terrain && updated.equals(original)) throw outside();
            var fields = new LinkedHashMap<>(updated.children());
            fields.put("DataVersion",new IntTag(to));
            return Map.of("snbt",CommandSnbtPrefix.print(new CompoundTag(fields)));
        } catch (HistoricalChunkLoadFailure rejected) {
            if (terrain) return Map.of("loads",false);
            throw outside();
        } catch (IllegalArgumentException invalid) {
            throw outside();
        }
    }

    private static boolean supportedEntityList(Tag raw,int version) {
        if (raw == null) return true;
        if (!(raw instanceof ListTag list)) return false;
        for (Tag item : list.elements()) if (!supportedEntity(item,version)) return false;
        return true;
    }

    static boolean supportedEntity(Tag item,int version) {
        if (!HistoricalEraPipeline.readsEntity(item,version) || !(item instanceof CompoundTag entity)) return false;
        var fields = entity.children();
        // Legacy remainder rereads keep some of these original stacks; don't report partial conversions.
        if (version < 3819 && (legacyEquipment(fields.get("ArmorItems")) || legacyEquipment(fields.get("HandItems"))))
            return false;
        if (fields.containsKey("Riding")) return false;
        if (version < 3685 && fields.get("id") instanceof StringTag id
                && (id.value().endsWith(":trident") || id.value().equals("trident") || id.value().endsWith(":arrow")
                || id.value().equals("arrow")) && (fields.containsKey("Potion") || fields.containsKey("Trident")))
            return false;
        return supportedEntityList(fields.get("Passengers"),version);
    }

    private static boolean legacyEquipment(Tag t) {
        if (t == null) return false;
        if (!(t instanceof ListTag l)) return true;
        return l.elements().stream().anyMatch(v -> !(v instanceof CompoundTag c) || !c.children().isEmpty());
    }

    static boolean interactive(Tag value) {
        return switch (value) {
            case CompoundTag c -> c.children().keySet().stream().anyMatch(INTERACTIVE::contains)
                    || c.children().values().stream().anyMatch(HistoricalTerrainDataFixOracle::interactive);
            case ListTag l -> l.elements().stream().anyMatch(HistoricalTerrainDataFixOracle::interactive);
            case StringTag s -> INTERACTIVE.stream().anyMatch(name -> s.value().contains("\"" + name + "\""));
            default -> false;
        };
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside historical chunk and entity field migration");
    }
}
