package calcite.world;

// Entity flattening from pinned Calcite datafix/flattening.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Selected entity fields in the 1.13 flattening, including typed passengers. */
public final class HistoricalFlattenedEntities {
    private static final Set<String> CARTS = Set.of("minecraft:commandblock_minecart","minecraft:minecart","minecraft:chest_minecart",
            "minecraft:furnace_minecart","minecraft:tnt_minecart","minecraft:hopper_minecart","minecraft:spawner_minecart");
    private static final class Tables {
        final Map<String,Integer> blocks = new HashMap<>();
        final Map<String,String> motives = new HashMap<>();
        final Map<String,List<Integer>> spans = new HashMap<>();
        final Map<String,List<Integer>> blockSpans = new HashMap<>();
        final Map<Integer,Map<String,String>> renames = new java.util.TreeMap<>();
        Tables() {
            try (var stream = HistoricalFlattenedEntities.class.getResourceAsStream("legacy-entity-1418.tsv")) {
                if (stream == null) throw new IOException("missing legacy entity table");
                try (var in = new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        if (line.startsWith("#")) continue;
                        String[] fields = line.split("\t",-1);
                        if (fields[0].equals("B")) blocks.put(fields[1],Integer.parseInt(fields[2]));
                        else if (fields[0].equals("M")) motives.put(fields[1],fields[2]);
                        else if (fields[0].equals("E") || fields[0].equals("T")) {
                            var span = new ArrayList<Integer>();
                            for (String n : fields[2].split(",")) span.add(Integer.parseInt(n.trim()));
                            (fields[0].equals("E") ? spans : blockSpans).put(fields[1],span);
                        } else if (fields[0].equals("R"))
                            renames.computeIfAbsent(Integer.parseInt(fields[1]),k -> new HashMap<>()).put(fields[2],fields[3]);
                    }
                }
            } catch (IOException | RuntimeException bad) { throw new ExceptionInInitializerError(bad); }
        }
    }
    private static final class Holder { static final Tables TABLES = new Tables(); }
    private HistoricalFlattenedEntities() {}
    private static boolean crosses(int from,int to,int version) { return from < version && to >= version; }
    private static String text(Tag raw) { return raw instanceof StringTag s ? s.value() : ""; }
    private static int number(Tag raw) { Number n = ChunkSidecarNbt.number(raw); return n == null ? 0 : n.intValue(); }
    private static String qualified(String s) { return s.startsWith(":") ? "minecraft" + s : s.indexOf(':') < 0 ? "minecraft:" + s : s; }
    static boolean registered(String id) { return Holder.TABLES.spans.containsKey(id); }
    static boolean known(String id,int from) {
        return knownAt(Holder.TABLES.spans.get(id),from);
    }
    static boolean knownBlock(String id,int from) {
        return knownAt(Holder.TABLES.blockSpans.get(id),from);
    }
    private static boolean knownAt(List<Integer> span,int from) {
        if (span == null) return false;
        for (int i = 0; i < span.size(); i += 2)
            if (span.get(i) <= from * 10 && (i + 1 == span.size() || from * 10 < span.get(i + 1))) return true;
        return false;
    }
    static String textJson(String value) {
        var out = new StringBuilder("{\"text\":\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\""); case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b"); case '\f' -> out.append("\\f"); case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r"); case '\t' -> out.append("\\t");
                default -> { if (c < 32 || c == '\u2028' || c == '\u2029') out.append(String.format("\\u%04x",(int)c)); else out.append(c); }
            }
        }
        return out.append("\"}").toString();
    }
    private static void blockState(Map<String,Tag> c,String old,String data,String target) {
        int d = number(c.remove(data)) & 15; Tag raw = c.get(old);
        if (raw == null) return;
        Integer block = raw instanceof IntTag n ? n.value() : raw instanceof StringTag s
                ? Holder.TABLES.blocks.getOrDefault(qualified(s.value()),0) : null;
        if (block != null) c.put(target,HistoricalChunkPalette.legacyState((block << 4) | d));
    }
    private static Tag entity(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (!(raw instanceof CompoundTag c) || !(c.children().get("id") instanceof StringTag id)) return raw;
        String kind = qualified(id.value());
        if (c.children().containsKey("calcite:unread") || !known(kind,from)) return raw;
        var out = new LinkedHashMap<>(c.children());
        if (crosses(from,to,1452)) {
            if (kind.equals("minecraft:falling_block")) {
                Tag block = out.get("Block"); int index;
                if (block instanceof IntTag n) index = n.value();
                else if (block instanceof StringTag s) index = Holder.TABLES.blocks.getOrDefault(qualified(s.value()),0);
                else if (ChunkSidecarNbt.number(out.get("TileID")) != null) index = number(out.get("TileID"));
                else index = number(out.get("Tile")) & 255;
                out.put("BlockState",HistoricalChunkPalette.legacyState((index << 4) | (number(out.get("Data")) & 15)));
                out.remove("Data"); out.remove("TileID"); out.remove("Tile");
                Tag be = out.get("TileEntityData");
                if (be instanceof CompoundTag b && Set.of("minecraft:noteblock","minecraft:flower_pot").contains(qualified(text(b.children().get("id")))))
                    out.remove("TileEntityData");
            } else if (kind.equals("minecraft:enderman")) blockState(out,"carried","carriedData","carriedBlockState");
            else if (kind.equals("minecraft:arrow") || kind.equals("minecraft:spectral_arrow")) blockState(out,"inTile","inData","inBlockState");
            else if (CARTS.contains(kind)) blockState(out,"DisplayTile","DisplayData","DisplayState");
            if (kind.equals("minecraft:wolf") && out.containsKey("CollarColor"))
                out.put("CollarColor",new ByteTag((byte)(15 - number(out.get("CollarColor")))));
        }
        if (crosses(from,to,1456) && kind.equals("minecraft:item_frame")) {
            int facing = number(out.get("Facing")) & 255;
            out.put("Facing",new ByteTag((byte)(facing == 0 ? 3 : facing == 1 ? 4 : facing == 3 ? 5 : 2)));
        }
        if (crosses(from,to,1458) && out.get("CustomName") instanceof StringTag name) {
            if (name.value().isEmpty()) out.remove("CustomName");
            else if (!kind.equals("minecraft:commandblock_minecart")) out.put("CustomName",new StringTag(textJson(name.value())));
        }
        if (crosses(from,to,1460) && kind.equals("minecraft:painting") && out.get("Motive") instanceof StringTag motive) {
            String lower = motive.value().toLowerCase(Locale.ROOT);
            out.put("Motive",new StringTag(qualified(Holder.TABLES.motives.getOrDefault(lower,lower))));
        }
        if (crosses(from,to,1474) && kind.equals("minecraft:shulker") && number(out.get("Color")) == 10)
            out.put("Color",new ByteTag((byte)16));
        if (crosses(from,to,1488) && kind.equals("minecraft:commandblock_minecart") && out.get("CustomName") instanceof StringTag name)
            out.put("CustomName",new StringTag(textJson(name.value())));
        for (var rename : Holder.TABLES.renames.entrySet()) if (from * 10 < rename.getKey() && to * 10 >= rename.getKey()) {
            String replacement = rename.getValue().get(kind);
            if (replacement != null) { kind = replacement; out.put("id",new StringTag(kind)); }
        }
        if (out.get("Passengers") instanceof ListTag passengers) {
            var list = new ArrayList<Tag>();
            for (Tag p : ChunkSidecarNbt.elements(passengers)) list.add(entity(p,from,to,depth + 1));
            out.put("Passengers",ChunkSidecarNbt.mixedList(list));
        }
        return new CompoundTag(out);
    }
    /** Apply selected 1343–1519 entity fields without changing the enclosing save version. */
    public static Tag upgrade(Tag input,int from,int to) {
        if (from < 1343 || to > 1519 || to < from) throw new IllegalArgumentException("outside entity flattening stages");
        return from == to ? input : entity(input,from,to,0);
    }
}
