package calcite.oracle;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.CommandSnbtPrefix;
import calcite.world.HistoricalBlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Detached post-flattening palettes, without block-entity or entity migrations. */
final class StructurePaletteDataFixOracle {
    private StructurePaletteDataFixOracle() {}

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs) {
        if (!"structure".equals(input.get("type"))) throw outside();
        var decoded = SavedDataFixOracle.decode(input, blobs);
        int version = decoded.version();
        if (version < HistoricalBlockState.FIRST_VERSION || version >= HistoricalBlockState.LOWERCASE_FIELDS) throw outside();

        var root = decoded.root().children();
        if (!triple(root.get("size"), true) || !(root.get("blocks") instanceof ListTag blocks)
                || root.containsKey("entities") && (!(root.get("entities") instanceof ListTag entities)
                || !entities.elements().isEmpty())) throw outside();

        var changed = new LinkedHashMap<>(root);
        int maxState = -1;
        for (Tag item : blocks.elements()) {
            if (!(item instanceof CompoundTag entry) || !triple(entry.children().get("pos"), false)
                    || !(entry.children().get("state") instanceof IntTag index) || index.value() < 0
                    || entry.children().containsKey("nbt")) throw outside();
            maxState = Math.max(maxState, index.value());
        }
        if (root.containsKey("palettes")) {
            if (!(root.get("palettes") instanceof ListTag all) || all.elements().isEmpty()) throw outside();
            var palettes = new ArrayList<Tag>();
            for (Tag item : all.elements()) palettes.add(palette(item, version, maxState));
            changed.put("palettes", new ListTag(all.elementType(), palettes));
            if (root.containsKey("palette")) changed.put("palette", palette(root.get("palette"), version, -1));
        } else changed.put("palette", palette(root.get("palette"), version, maxState));

        if (changed.equals(root)) throw outside();
        return Map.of("snbt", CommandSnbtPrefix.print(new CompoundTag(changed)));
    }

    private static ListTag palette(Tag tag, int version, int maxState) {
        if (!(tag instanceof ListTag list) || maxState >= list.elements().size()) throw outside();
        var result = new ArrayList<Tag>();
        for (Tag value : list.elements()) {
            if (!(value instanceof CompoundTag state)) throw outside();
            result.add(HistoricalBlockState.upgrade(state, version));
        }
        return new ListTag(list.elementType(), result);
    }

    private static boolean triple(Tag value, boolean positive) {
        return value instanceof ListTag list && list.elements().size() == 3
                && list.elements().stream().allMatch(x -> x instanceof IntTag n && (!positive || n.value() > 0));
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the historical structure palette migration slice");
    }
}
