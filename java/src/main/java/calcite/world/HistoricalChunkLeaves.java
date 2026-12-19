package calcite.world;

// LeavesFix from pinned Calcite datafix/chunk_flattening.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 1496 leaf distances in the continuous packed-state format. */
final class HistoricalChunkLeaves {
    private static final Set<String> LEAVES = Set.of("minecraft:acacia_leaves","minecraft:birch_leaves","minecraft:dark_oak_leaves",
            "minecraft:jungle_leaves","minecraft:oak_leaves","minecraft:spruce_leaves");
    private static final Set<String> LOGS = Set.of("minecraft:acacia_bark","minecraft:acacia_log","minecraft:birch_bark",
            "minecraft:birch_log","minecraft:dark_oak_bark","minecraft:dark_oak_log","minecraft:jungle_bark","minecraft:jungle_log",
            "minecraft:oak_bark","minecraft:oak_log","minecraft:spruce_bark","minecraft:spruce_log","minecraft:stripped_acacia_log",
            "minecraft:stripped_birch_log","minecraft:stripped_dark_oak_log","minecraft:stripped_jungle_log","minecraft:stripped_oak_log",
            "minecraft:stripped_spruce_log");
    private record Leaf(String name,boolean persistent,int distance) {}
    private static final class Section {
        final CompoundTag source;
        final int y;
        final List<Tag> palette = new ArrayList<>();
        final Map<Leaf,Integer> ids = new HashMap<>();
        int[] blocks;
        boolean active;
        Section(CompoundTag source) {
            this.source = source;
            Number n = ChunkSidecarNbt.number(source.children().get("Y")); y = n == null ? 0 : n.intValue();
            if (source.children().get("Palette") instanceof ListTag p) palette.addAll(ChunkSidecarNbt.elements(p));
            for (int i = 0; i < palette.size(); i++) {
                Tag raw = palette.get(i); String name = name(raw);
                if (LEAVES.contains(name)) {
                    boolean persistent = property(raw,"decayable").equals("false");
                    palette.set(i,leaf(name,persistent,7)); ids.put(new Leaf(name,persistent,7),i); active = true;
                } else if (LOGS.contains(name)) active = true;
            }
            if (!active) return;
            int bits = bits(palette.size());
            List<Tag> words = ChunkSidecarNbt.elements(source.children().get("BlockStates"));
            if (words == null || words.size() != 64 * bits || words.stream().anyMatch(t -> ChunkSidecarNbt.number(t) == null))
                throw new IllegalArgumentException("invalid legacy leaf block states");
            long[] data = new long[words.size()]; for (int i = 0; i < data.length; i++) data[i] = ChunkSidecarNbt.number(words.get(i)).longValue();
            blocks = new int[4096]; for (int i = 0; i < blocks.length; i++) blocks[i] = get(data,bits,i);
        }
        boolean leafAt(int pos) { return blocks[pos] < palette.size() && LEAVES.contains(name(palette.get(blocks[pos]))); }
        boolean logAt(int pos) { return blocks[pos] < palette.size() && LOGS.contains(name(palette.get(blocks[pos]))); }
        void distance(int pos,int distance) {
            Tag old = palette.get(blocks[pos]); String name = name(old);
            boolean persistent = property(old,"persistent").equals("true");
            var key = new Leaf(name,persistent,distance);
            int id = ids.computeIfAbsent(key,k -> { int i = palette.size(); palette.add(leaf(k.name(),k.persistent(),k.distance())); return i; });
            blocks[pos] = id;
        }
        int distanceAt(int pos) {
            try { return Integer.parseInt(property(palette.get(blocks[pos]),"distance")); }
            catch (NumberFormatException bad) { return 0; }
        }
        Tag write() {
            if (!active) return source;
            int bits = bits(palette.size()); long[] data = new long[64 * bits];
            for (int i = 0; i < blocks.length; i++) put(data,bits,i,blocks[i]);
            var out = new java.util.LinkedHashMap<>(source.children());
            out.put("Palette",ChunkSidecarNbt.mixedList(palette)); out.put("BlockStates",new LongArrayTag(data));
            return new CompoundTag(out);
        }
    }
    private HistoricalChunkLeaves() {}
    private static int bits(int size) { return Math.max(4,32 - Integer.numberOfLeadingZeros(Math.max(0,size - 1))); }
    private static int get(long[] words,int bits,int pos) {
        int bit = pos * bits, word = bit >>> 6, shift = bit & 63;
        long value = words[word] >>> shift;
        if (shift + bits > 64) value |= words[word + 1] << (64 - shift);
        return (int)(value & ((1L << bits) - 1));
    }
    private static void put(long[] words,int bits,int pos,int value) {
        int bit = pos * bits, word = bit >>> 6, shift = bit & 63;
        words[word] |= (long)value << shift;
        if (shift + bits > 64) words[word + 1] |= (long)value >>> (64 - shift);
    }
    private static String name(Tag raw) {
        return raw instanceof CompoundTag c && c.children().get("Name") instanceof StringTag n ? n.value() : "";
    }
    private static String property(Tag raw,String key) {
        return raw instanceof CompoundTag c && c.children().get("Properties") instanceof CompoundTag p
                && p.children().get(key) instanceof StringTag s ? s.value() : "";
    }
    private static Tag leaf(String name,boolean persistent,int distance) {
        return new CompoundTag(Map.of("Name",new StringTag(name),"Properties",new CompoundTag(Map.of(
                "persistent",new StringTag(Boolean.toString(persistent)),"distance",new StringTag(Integer.toString(distance))))));
    }
    private static int side(int x,int z) {
        if (z == 0) return x == 15 ? 2 : x == 0 ? 128 : 1;
        if (z == 15) return x == 0 ? 32 : x == 15 ? 8 : 16;
        return x == 15 ? 4 : x == 0 ? 64 : 0;
    }
    static void upgrade(Map<String,Tag> level) {
        if (!(level.get("Sections") instanceof ListTag given)) return;
        List<Tag> raw = ChunkSidecarNbt.elements(given);
        if (raw.stream().anyMatch(t -> !(t instanceof CompoundTag))) return;
        var sections = new ArrayList<Section>(); var byY = new HashMap<Integer,Section>();
        for (Tag t : raw) {
            Section s = new Section((CompoundTag)t);
            if (s.y < 0 || s.y > 15 || byY.put(s.y,s) != null) throw new IllegalArgumentException("invalid legacy leaf section height");
            sections.add(s);
        }
        if (sections.stream().noneMatch(s -> s.active)) return;
        var queue = new ArrayDeque<Integer>(); int sides = 0;
        for (Section s : sections) if (s.active) for (int p = 0; p < 4096; p++) {
            if (s.logAt(p)) queue.add((s.y << 12) | p);
            else if (s.leafAt(p)) sides |= side(p & 15,(p >>> 4) & 15);
        }
        int[][] directions = {{-1,0,0},{1,0,0},{0,-1,0},{0,1,0},{0,0,-1},{0,0,1}};
        for (int distance = 1; distance < 7; distance++) {
            int count = queue.size();
            while (count-- > 0) {
                int pos = queue.remove(), x = pos & 15, y = (pos >>> 8) & 255, z = (pos >>> 4) & 15;
                for (int[] d : directions) {
                    int nx = x + d[0], ny = y + d[1], nz = z + d[2];
                    if (nx < 0 || nx > 15 || ny < 0 || ny > 255 || nz < 0 || nz > 15) continue;
                    Section s = byY.get(ny >> 4); if (s == null || !s.active) continue;
                    int at = ((ny & 15) << 8) | (nz << 4) | nx;
                    if (s.leafAt(at) && s.distanceAt(at) > distance) {
                        s.distance(at,distance); queue.add((ny << 8) | (nz << 4) | nx);
                    }
                }
            }
        }
        var out = new ArrayList<Tag>(); for (Section s : sections) out.add(s.write());
        level.put("Sections",ChunkSidecarNbt.mixedList(out));
        if (sides != 0) {
            Tag old = level.get("UpgradeData");
            if (old == null || old instanceof CompoundTag) {
                var data = old instanceof CompoundTag c ? new java.util.LinkedHashMap<>(c.children()) : new java.util.LinkedHashMap<String,Tag>();
                int prior = (byte)(ChunkSidecarNbt.number(data.get("Sides")) == null ? 0 : ChunkSidecarNbt.number(data.get("Sides")).intValue());
                data.put("Sides",new ByteTag((byte)(prior | sides))); level.put("UpgradeData",new CompoundTag(data));
            }
        }
    }
}
