package calcite.world;

// Typed block-state paths from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.Map;

final class HistoricalStoredStates {
    private HistoricalStoredStates() {}

    static Tag entity(Tag value,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity states exceed depth budget");
        if (!(value instanceof CompoundTag c) || c.children().containsKey("calcite:unread")) return value;
        var m = new LinkedHashMap<>(c.children());
        String id = qualified(m);
        if (!HistoricalFlattenedEntities.known(id,from) && !HistoricalFlattenedEntities.known(id,to)) return value;
        if (m.get("Passengers") instanceof ListTag list) {
            var before = ChunkSidecarNbt.elements(list);
            var after = before.stream().map(v -> entity(v,from,to,depth+1)).toList();
            if (!before.equals(after)) m.put("Passengers",ChunkSidecarNbt.mixedList(after));
        }
        switch (id) {
            case "minecraft:falling_block" -> {
                state(m,"BlockState",from,to);
                if (m.containsKey("TileEntityData")) m.put("TileEntityData",block(m.get("TileEntityData"),from,to));
            }
            case "minecraft:enderman" -> state(m,"carriedBlockState",from,to);
            case "minecraft:arrow","minecraft:spectral_arrow","minecraft:trident" -> state(m,"inBlockState",from,to);
            case "minecraft:block_display","minecraft:tnt" -> state(m,"block_state",from,to);
            default -> { if (id.endsWith("minecart")) state(m,"DisplayState",from,to); }
        }
        if (HistoricalFlattenedEntities.known(id,to)) m.put("id",new StringTag(id));
        return m.equals(c.children()) ? c : new CompoundTag(m);
    }

    static Tag block(Tag value,int from,int to) {
        if (!(value instanceof CompoundTag c) || c.children().containsKey("calcite:unread")) return value;
        var m = new LinkedHashMap<>(c.children());
        String id = qualified(m);
        if (id.equals("minecraft:piston")) state(m,"blockState",from,to);
        if (id.equals("minecraft:jigsaw") && from >= HistoricalBlockState.FIRST_VERSION
                && m.get("final_state") instanceof StringTag text)
            m.put("final_state",new StringTag(HistoricalBlockState.renameFlatBlockStateBetween(text.value(),from*10,to*10)));
        if (HistoricalFlattenedEntities.knownBlock(id,to)) m.put("id",new StringTag(id));
        return m.equals(c.children()) ? c : new CompoundTag(m);
    }

    private static void state(Map<String,Tag> m,String key,int from,int to) {
        int start = Math.max(from,HistoricalBlockState.FIRST_VERSION);
        if (start < to && m.get(key) instanceof CompoundTag old)
            m.put(key,HistoricalBlockState.upgradeBetween(old,start*10,to*10));
    }

    private static String qualified(Map<String,Tag> m) {
        if (!(m.get("id") instanceof StringTag tag)) return "";
        String id = tag.value();
        return id.equals("DUMMY") ? id : id.startsWith(":") ? "minecraft"+id
                : id.indexOf(':') < 0 ? "minecraft:"+id : id;
    }
}
