package calcite.world;

// DecoratedPotFieldRenameFix and PotDecorationsComponentUnflatteningFix, Calcite fixes.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The pot's item names become four item stacks at 4996. */
final class HistoricalDecoratedPotFix {
    private static final List<String> SIDES = List.of("back","left","right","front");
    private HistoricalDecoratedPotFix() { }

    /** Convert a list of item names to the four sides, retaining non-list values. */
    static Tag unpack(Tag raw) {
        if (!(raw instanceof ListTag list)) return raw;
        var names = ChunkSidecarNbt.elements(list);
        var sides = new LinkedHashMap<String,Tag>();
        for (int i = 0; i < SIDES.size(); i++) {
            String id = i < names.size() && names.get(i) instanceof StringTag s ? s.value() : "minecraft:brick";
            if (id.isEmpty()) return raw;
            sides.put(SIDES.get(i),new CompoundTag(Map.of("id",new StringTag(id))));
        }
        return new CompoundTag(sides);
    }

    /** Visit the typed item-name list before the field rename at 3448. */
    static void legacyNames(Map<String,Tag> fields,int from,int to) {
        String key = from < 3448 ? "shards" : "sherds";
        if (fields.get(key) instanceof ListTag list) {
            var names = new ArrayList<Tag>();
            for (Tag name : ChunkSidecarNbt.elements(list)) {
                if (name instanceof StringTag id) {
                    var stack = new CompoundTag(Map.of("id",id,"Count",new ByteTag((byte)1)));
                    names.add(HistoricalLegacyItemFormat.upgrade(stack,from,to).children().get("id"));
                } else names.add(name);
            }
            fields.put(key,ChunkSidecarNbt.mixedList(names));
        }
    }

    static void rename(Map<String,Tag> fields,int from,int to) {
        if (from < 3448 && to >= 3448) {
            Tag shards = fields.remove("shards");
            if (shards != null) fields.put("sherds",shards);
        }
    }
}
