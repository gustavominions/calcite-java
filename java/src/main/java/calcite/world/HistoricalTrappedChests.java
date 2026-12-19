package calcite.world;

// TrappedChestBlockEntityFix from pinned Calcite datafix/chunk.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** Correct block-entity IDs where the legacy section contains a trapped chest. */
final class HistoricalTrappedChests {
    private HistoricalTrappedChests() {}
    private static int number(Tag t) { Number n = ChunkSidecarNbt.number(t); return n == null ? 0 : n.intValue(); }
    private static int packed(long[] data,int bits,int index) {
        int bit = index * bits, word = bit >>> 6, shift = bit & 63;
        long value = data[word] >>> shift;
        if (shift + bits > 64) value |= data[word + 1] << (64 - shift);
        return (int)(value & ((1L << bits) - 1));
    }
    static void upgrade(java.util.Map<String,Tag> level) {
        if (!(level.get("Sections") instanceof ListTag sections)) return;
        Set<Integer> chests = new HashSet<>();
        for (Tag raw : ChunkSidecarNbt.elements(sections)) {
            if (!(raw instanceof CompoundTag section) || !(section.children().get("Palette") instanceof ListTag p)) continue;
            List<Tag> palette = ChunkSidecarNbt.elements(p); var ids = new HashSet<Integer>();
            for (int i = 0; i < palette.size(); i++)
                if (palette.get(i) instanceof CompoundTag c && new StringTag("minecraft:trapped_chest").equals(c.children().get("Name"))) ids.add(i);
            if (ids.isEmpty()) continue;
            int bits = Math.max(4,32 - Integer.numberOfLeadingZeros(Math.max(0,palette.size() - 1)));
            List<Tag> words = ChunkSidecarNbt.elements(section.children().get("BlockStates"));
            if (words == null || words.size() != 64 * bits || words.stream().anyMatch(v -> ChunkSidecarNbt.number(v) == null))
                throw new IllegalArgumentException("invalid legacy trapped chest block states");
            long[] data = new long[words.size()]; for (int i = 0; i < data.length; i++) data[i] = ChunkSidecarNbt.number(words.get(i)).longValue();
            int y = number(section.children().get("Y"));
            for (int i = 0; i < 4096; i++) if (ids.contains(packed(data,bits,i))) chests.add((y << 12) | i);
        }
        if (!(level.get("TileEntities") instanceof ListTag entities)) return;
        int cx = number(level.get("xPos")) << 4, cz = number(level.get("zPos")) << 4;
        var out = new ArrayList<Tag>();
        for (Tag raw : ChunkSidecarNbt.elements(entities)) {
            if (raw instanceof CompoundTag e && e.children().containsKey("id")) {
                int x = number(e.children().get("x")) - cx, y = number(e.children().get("y")), z = number(e.children().get("z")) - cz;
                if (chests.contains((y << 8) | (z << 4) | x)) {
                    var fields = new LinkedHashMap<>(e.children()); fields.put("id",new StringTag("minecraft:trapped_chest")); raw = new CompoundTag(fields);
                }
            }
            out.add(raw);
        }
        level.put("TileEntities",ChunkSidecarNbt.mixedList(out));
    }
}
