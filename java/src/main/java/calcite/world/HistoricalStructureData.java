package calcite.world;

// Typed paths from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.UnaryOperator;

/** Historical template fields, without admitting a template or changing its source version. */
public final class HistoricalStructureData {
    private HistoricalStructureData() {}

    public static CompoundTag upgrade(CompoundTag root,int from,int to) {
        if (from < HistoricalBlockState.FIRST_VERSION || to < from || to > MinecraftProtocol.DATA_VERSION)
            throw new IllegalArgumentException("outside the historical template schema range");
        if (from == to) return root;
        var m = new LinkedHashMap<>(root.children());
        if (m.get("blocks") instanceof ListTag blocks)
            m.put("blocks",map(blocks,entry -> entry(entry,v -> HistoricalEraPipeline.blockWithItems(v,from,to),from,to,true)));
        if (m.get("entities") instanceof ListTag entities)
            m.put("entities",map(entities,entry -> entry(entry,v -> HistoricalEraPipeline.entityWithItems(v,from,to),from,to,false)));
        if (m.get("palette") instanceof ListTag palette) m.put("palette",palette(palette,from,to));
        if (m.get("palettes") instanceof ListTag palettes)
            m.put("palettes",map(palettes,p -> p instanceof ListTag list ? palette(list,from,to) : p));
        return m.equals(root.children()) ? root : new CompoundTag(m);
    }

    private static Tag entry(Tag raw,UnaryOperator<Tag> fix,int from,int to,boolean block) {
        if (!(raw instanceof CompoundTag entry) || !entry.children().containsKey("nbt")) return raw;
        Tag nbt = entry.children().get("nbt");
        Tag migrated = fix.apply(nbt);
        boolean bed = false;
        if (block && from < 4885 && to >= 4885 && migrated instanceof CompoundTag typed
                && typed.children().get("id") instanceof StringTag id)
            bed = id.value().equals("minecraft:bed") || id.value().equals("bed") || id.value().equals(":bed");
        if (!bed && nbt.equals(migrated)) return raw;
        var m = new LinkedHashMap<>(entry.children());
        if (bed) m.remove("nbt");
        else m.put("nbt",migrated);
        return new CompoundTag(m);
    }

    private static Tag palette(ListTag states,int from,int to) {
        return map(states,v -> v instanceof CompoundTag state
                ? HistoricalBlockState.upgradeBetween(state,from*10,to*10) : v);
    }

    private static Tag map(ListTag list,UnaryOperator<Tag> fix) {
        List<Tag> before = ChunkSidecarNbt.elements(list);
        var after = before.stream().map(fix).toList();
        return before.equals(after) ? list : ChunkSidecarNbt.mixedList(after);
    }
}
