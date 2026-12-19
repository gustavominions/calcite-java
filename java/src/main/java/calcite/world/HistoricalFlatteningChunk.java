package calcite.world;

// Selected chunk stages from pinned Calcite datafix/chunk_flattening.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Detached chunk layout stages from 1451.1 through 1496. Nested typed data is separate. */
public final class HistoricalFlatteningChunk {
    private HistoricalFlatteningChunk() {}
    private static boolean crosses(int from,int to,int v) { return from < v && to >= v; }
    private static int number(Tag t) { Number n = ChunkSidecarNbt.number(t); return n == null ? 0 : n.intValue(); }
    private static boolean bool(Tag t) { return number(t) != 0; }
    private static String text(Tag t) { return t instanceof StringTag s ? s.value() : ""; }

    private static void protochunk(Map<String,Tag> level) {
        boolean populated = bool(level.get("TerrainPopulated"));
        boolean lit = ChunkSidecarNbt.number(level.get("LightPopulated")) == null || bool(level.get("LightPopulated"));
        Tag biomes = level.get("Biomes");
        if (biomes instanceof ByteArrayTag || biomes instanceof IntArrayTag || biomes instanceof LongArrayTag || biomes instanceof ListTag) {
            List<Tag> old = ChunkSidecarNbt.elements(biomes);
            if (old != null && old.stream().allMatch(v -> ChunkSidecarNbt.number(v) != null)) {
                int[] values = new int[256];
                for (int i = 0; i < Math.min(256,old.size()); i++) values[i] = number(old.get(i)) & 255;
                level.put("Biomes",new IntArrayTag(values));
            }
        }
        if (level.get("TileTicks") instanceof ListTag ticks) {
            var sections = new ArrayList<List<Tag>>(); for (int i = 0; i < 16; i++) sections.add(new ArrayList<>());
            for (Tag raw : ChunkSidecarNbt.elements(ticks)) {
                Map<String,Tag> tick = raw instanceof CompoundTag c ? c.children() : Map.of();
                int x = number(tick.get("x")), y = number(tick.get("y")), z = number(tick.get("z"));
                if ((y >> 4) < 0 || (y >> 4) > 15) throw new HistoricalChunkLoadFailure("legacy tick outside chunk height");
                sections.get(y >> 4).add(new ShortTag((short)((x & 15) | ((y & 15) << 4) | ((z & 15) << 8))));
            }
            var lists = new ArrayList<Tag>();
            for (List<Tag> ticksInSection : sections) lists.add(ChunkSidecarNbt.mixedList(ticksInSection));
            level.remove("TileTicks"); level.put("ToBeTicked",ChunkSidecarNbt.mixedList(lists));
        }
        level.put("Status",new StringTag(populated ? lit ? "mobs_spawned" : "decorated" : "carved"));
        level.put("hasLegacyStructureData",new ByteTag((byte)1));
    }
    private static void heightmaps(Map<String,Tag> level) {
        if (!(level.get("Heightmaps") instanceof CompoundTag c)) return;
        var h = new LinkedHashMap<>(c.children());
        for (String[] rename : new String[][]{{"LIQUID","WORLD_SURFACE_WG"},{"SOLID","OCEAN_FLOOR_WG","OCEAN_FLOOR"},
                {"LIGHT","LIGHT_BLOCKING"},{"RAIN","MOTION_BLOCKING","MOTION_BLOCKING_NO_LEAVES"}}) {
            Tag v = h.remove(rename[0]); if (v != null) for (int i = 1; i < rename.length; i++) h.put(rename[i],v);
        }
        level.put("Heightmaps",new CompoundTag(h));
    }
    private static Map<String,String> templates(String structure) {
        var names = new LinkedHashMap<String,String>();
        if (structure.equals("EndCity")) {
            names.put("second_floor","second_floor_1"); names.put("third_floor","third_floor_1"); names.put("third_floor_c","third_floor_2");
        } else if (structure.equals("Mansion")) {
            for (String n : List.of("carpet_south","carpet_west","indoors_door","indoors_wall")) names.put(n,n + "_1");
        } else if (structure.equals("Igloo")) {
            for (String n : List.of("bottom","middle","top")) names.put("minecraft:igloo/igloo_" + n,"minecraft:igloo/" + n);
        } else if (structure.equals("Ocean_Ruin")) {
            for (String k : List.of("brick","cracked","mossy")) {
                for (int n : new int[]{1,2,3,8}) names.put("minecraft:ruin/big_ruin" + n + "_" + k,"minecraft:underwater_ruin/big_" + k + "_" + n);
                for (int n = 1; n < 9; n++) names.put("minecraft:ruin/ruin" + n + "_" + k,"minecraft:underwater_ruin/" + k + "_" + n);
                for (int n : new int[]{1,2,3,8}) names.put("minecraft:ruin/big_" + k + "_" + n,"minecraft:underwater_ruin/big_" + k + "_" + n);
            }
            for (int n = 4; n < 8; n++) {
                names.put("minecraft:ruin/big_ruin_warm" + n,"minecraft:underwater_ruin/big_warm_" + n);
                names.put("minecraft:ruin/big_warm_" + n,"minecraft:underwater_ruin/big_warm_" + n);
            }
            for (int n = 1; n < 9; n++) names.put("minecraft:ruin/ruin_warm" + n,"minecraft:underwater_ruin/warm_" + n);
        }
        return names;
    }
    private static String piece(String structure) {
        return switch (structure) { case "EndCity" -> "ECP"; case "Mansion" -> "WMP"; case "Igloo" -> "Iglu"; case "Ocean_Ruin" -> "ORP"; default -> ""; };
    }
    private static boolean igloo(Tag value) {
        return value instanceof CompoundTag c && text(c.children().get("id")).equals("Iglu");
    }
    private static Tag start(Tag raw,boolean removeIgloo) {
        if (!(raw instanceof CompoundTag c) || !c.children().containsKey("Children")) return raw;
        var out = new LinkedHashMap<>(c.children());
        if (removeIgloo && !(out.get("Children") instanceof ListTag)) return raw;
        List<Tag> children = out.get("Children") instanceof ListTag list ? ChunkSidecarNbt.elements(list) : List.of();
        if (removeIgloo && children.stream().allMatch(HistoricalFlatteningChunk::igloo)) {
            out.put("id",new StringTag("Igloo")); out.remove("Children"); return new CompoundTag(out);
        }
        String structure = text(out.get("id")), piece = piece(structure);
        Map<String,String> renames = templates(structure);
        var kept = new ArrayList<Tag>();
        for (Tag child : children) {
            if (removeIgloo && igloo(child)) continue;
            if (!removeIgloo && !piece.isEmpty() && child instanceof CompoundTag p && text(p.children().get("id")).equals(piece)) {
                var fields = new LinkedHashMap<>(p.children()); String template = text(fields.get("Template"));
                fields.put("Template",new StringTag(renames.getOrDefault(template,template))); child = new CompoundTag(fields);
            }
            kept.add(child);
        }
        out.put("Children",ChunkSidecarNbt.mixedList(kept)); return new CompoundTag(out);
    }
    private static void starts(Map<String,Tag> level,boolean removeIgloo) {
        if (!(level.get("Structures") instanceof CompoundTag s) || !(s.children().get("Starts") instanceof CompoundTag starts)) return;
        var all = new LinkedHashMap<>(starts.children()); all.replaceAll((key,value) -> start(value,removeIgloo));
        var structures = new LinkedHashMap<>(s.children()); structures.put("Starts",new CompoundTag(all));
        level.put("Structures",new CompoundTag(structures));
    }
    /** Apply selected chunk fields through 1519 without changing DataVersion. */
    public static CompoundTag upgrade(CompoundTag root,int from,int to) {
        if (from < 1343 || to > 1519 || to < from) throw new IllegalArgumentException("outside chunk flattening stages");
        CompoundTag result = crosses(from,to,1452) ? HistoricalChunkPalette.upgrade(root,from,1452) : root;
        if (!(result.children().get("Level") instanceof CompoundTag level)) return result;
        var fields = new LinkedHashMap<>(level.children());
        if (crosses(from,to,1466)) protochunk(fields);
        if (crosses(from,to,1484)) heightmaps(fields);
        if (crosses(from,to,1488)) starts(fields,true);
        if (crosses(from,to,1492)) starts(fields,false);
        if (crosses(from,to,1496)) HistoricalChunkLeaves.upgrade(fields);
        var out = new LinkedHashMap<>(result.children()); out.put("Level",new CompoundTag(fields));
        return new CompoundTag(out);
    }
}
