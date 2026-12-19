package calcite.world;

// Port of pinned Calcite datafix/chunk.calx, ChunkProtoTickListFix (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Converts the two per-section proto tick lists while the chunk still has a Level. */
final class HistoricalChunkProtoTicks {
    private HistoricalChunkProtoTicks() {}
    private static final Set<String> WET = Set.of("minecraft:bubble_column","minecraft:kelp",
            "minecraft:kelp_plant","minecraft:seagrass","minecraft:tall_seagrass");

    static void upgrade(Map<String,Tag> level) {
        if (level.containsKey("LiquidTicks")) level.put("fluid_ticks",level.remove("LiquidTicks"));
        int lowest = 0;
        var sections = new LinkedHashMap<Integer,CompoundTag>();
        if (level.get("Sections") instanceof ListTag list) for (Tag section : ChunkSidecarNbt.elements(list)) {
            if (!(section instanceof CompoundTag c)) continue;
            Number y = ChunkSidecarNbt.number(c.children().get("Y"));
            if (y == null) continue;
            int sy = y.intValue();
            if (c.children().get("biomes") instanceof CompoundTag) lowest = Math.min(lowest,sy);
            if (c.children().get("block_states") instanceof CompoundTag states) sections.put(sy,states);
        }
        int min = (byte)lowest;
        if (level.containsKey("yPos")) level.put("yPos",new ByteTag((byte)min));
        if (level.containsKey("TileTicks") || level.containsKey("fluid_ticks")) return;
        int x = integer(level.get("xPos")), z = integer(level.get("zPos"));
        level.put("fluid_ticks",ticks(level.get("LiquidsToBeTicked"),sections,min,x,z,true));
        level.put("TileTicks",ticks(level.get("ToBeTicked"),sections,min,x,z,false));
        level.remove("ToBeTicked"); level.remove("LiquidsToBeTicked");
    }

    private static ListTag ticks(Tag raw,Map<Integer,CompoundTag> sections,int min,int cx,int cz,boolean liquid) {
        var out = new ArrayList<Tag>();
        if (!(raw instanceof ListTag list)) return new ListTag(0,List.of());
        List<Tag> perSection = ChunkSidecarNbt.elements(list);
        for (int i = 0; i < perSection.size(); i++) {
            int sy = i + min;
            Tag positions = perSection.get(i);
            if (!(positions instanceof ListTag)) continue;
            for (Tag position : ChunkSidecarNbt.elements(positions)) {
                if (!(position instanceof ShortTag p) || p.value() <= 0) continue;
                int pos = p.value(), x = pos & 15, y = (pos >> 4) & 15, z = (pos >> 8) & 15;
                String block = block(sections.get(sy),x,y,z);
                String kind = liquid ? fluid(block) : block == null ? "minecraft:air" : block;
                if (kind == null) kind = "minecraft:empty";
                out.add(new CompoundTag(Map.of("i",new StringTag(kind),"x",new IntTag(cx * 16 + x),
                        "y",new IntTag(sy * 16 + y),"z",new IntTag(cz * 16 + z),
                        "t",new IntTag(0),"p",new IntTag(0))));
            }
        }
        return ChunkSidecarNbt.mixedList(out);
    }

    private static String block(CompoundTag states,int x,int y,int z) {
        if (states == null || !(states.children().get("palette") instanceof ListTag palette)) return null;
        List<Tag> entries = ChunkSidecarNbt.elements(palette);
        int count = entries.size();
        if (count == 0) return null;
        int index = 0;
        if (count > 1) {
            int bits = Math.max(4,32 - Integer.numberOfLeadingZeros(count - 1));
            int perLong = 64 / bits, offset = (y << 8) | (z << 4) | x;
            if (perLong == 0 || !(states.children().get("data") instanceof LongArrayTag data)) return null;
            long[] values = data.value();
            int cell = offset / perLong;
            if (cell >= values.length) return null;
            index = (int)((values[cell] >>> ((offset % perLong) * bits)) & ((1L << bits) - 1));
        }
        if (index >= count || !(entries.get(index) instanceof CompoundTag state)
                || !(state.children().get("Name") instanceof StringTag name)) return null;
        return name.value();
    }

    private static String fluid(String block) {
        if ("minecraft:water".equals(block) || WET.contains(block == null ? "" : block)) return "minecraft:water";
        if ("minecraft:lava".equals(block)) return "minecraft:lava";
        return "minecraft:empty";
    }

    private static int integer(Tag tag) {
        Number n = ChunkSidecarNbt.number(tag);
        return n == null ? 0 : n.intValue();
    }
}
