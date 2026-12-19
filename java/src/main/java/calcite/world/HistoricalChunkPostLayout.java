package calcite.world;

// Partial port of pinned Calcite datafix/chunk.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Chunk-root fixes after the Level lift. Nested typed data remains a separate operation. */
final class HistoricalChunkPostLayout {
    private HistoricalChunkPostLayout() {}

    static CompoundTag upgrade(CompoundTag root,int from,int to,String dimension) {
        if (from < 2843 || to < from || to > 4996)
            throw new IllegalArgumentException("outside the post-layout chunk slice");
        var fields = new LinkedHashMap<>(root.children());
        if (crosses(from,to,2970)) configuredStructures(fields);
        if (crosses(from,to,3077)) {
            Number lit = ChunkSidecarNbt.number(fields.get("isLightOn"));
            if (lit == null || lit.byteValue() == 0) deleteLight(fields);
        }
        if (crosses(from,to,3108) && !"minecraft:overworld".equals(dimension))
            fields.remove("blending_data");
        if (crosses(from,to,3450)) {
            remapStatus(fields,"Status");
            if (fields.get("below_zero_retrogen") instanceof CompoundTag retrogen) {
                var r = new LinkedHashMap<>(retrogen.children());
                remapStatus(r,"target_status");
                fields.put("below_zero_retrogen",new CompoundTag(r));
            }
        }
        if (crosses(from,to,3451) || crosses(from,to,4537)) {
            fields.remove("isLightOn");
            deleteLight(fields);
        }
        if (crosses(from,to,4885) && fields.get("block_entities") instanceof ListTag list) {
            var kept = new ArrayList<Tag>();
            for (Tag item : ChunkSidecarNbt.elements(list)) {
                String id = item instanceof CompoundTag c && c.children().get("id") instanceof StringTag s
                        ? qualified(s.value()) : "";
                if (!id.equals("minecraft:bed")) kept.add(item);
            }
            fields.put("block_entities",ChunkSidecarNbt.mixedList(kept));
        }
        return fields.equals(root.children()) ? root : new CompoundTag(fields);
    }

    private static boolean crosses(int from,int to,int version) { return from < version && to >= version; }

    private static void deleteLight(Map<String,Tag> root) {
        if (!(root.get("sections") instanceof ListTag list)) return;
        var out = new ArrayList<Tag>();
        for (Tag section : ChunkSidecarNbt.elements(list)) {
            if (section instanceof CompoundTag c) {
                var s = new LinkedHashMap<>(c.children());
                s.remove("BlockLight"); s.remove("SkyLight");
                out.add(new CompoundTag(s));
            } else out.add(section);
        }
        root.put("sections",ChunkSidecarNbt.mixedList(out));
    }

    private static void remapStatus(Map<String,Tag> root,String key) {
        if (!(root.get(key) instanceof StringTag s)) return;
        String name = qualified(s.value());
        root.put(key,new StringTag(switch (name) {
            case "minecraft:liquid_carvers" -> "minecraft:carvers";
            case "minecraft:heightmaps" -> "minecraft:spawn";
            default -> name;
        }));
    }

    private static String qualified(String name) {
        return name.indexOf(':') < 0 ? "minecraft:" + name : name.startsWith(":") ? "minecraft" + name : name;
    }

    private static void configuredStructures(Map<String,Tag> root) {
        // The source writes and reads entities again at this stage.
        if (root.get("entities") instanceof ListTag entities) {
            var out = new ArrayList<Tag>();
            for (Tag entity : ChunkSidecarNbt.elements(entities)) out.add(forgetEntityReads(entity));
            root.put("entities",ChunkSidecarNbt.mixedList(out));
        }
        if (!(root.get("structures") instanceof CompoundTag structures)) return;
        var s = new LinkedHashMap<>(structures.children());
        if (s.get("starts") instanceof CompoundTag starts) {
            var out = new LinkedHashMap<String,Tag>();
            starts.children().forEach((key,value) -> {
                if (!(value instanceof CompoundTag start) || !(start.children().get("id") instanceof StringTag id)
                        || id.value().equals("INVALID")) return;
                String name = configured(key,root);
                if (name == null || out.containsKey(name)) return;
                var c = new LinkedHashMap<>(start.children());
                c.put("id",new StringTag(name));
                out.put(name,new CompoundTag(c));
            });
            s.put("starts",new CompoundTag(out));
        } else if (s.containsKey("starts")) s.put("starts",new CompoundTag(Map.of()));
        if (s.get("References") instanceof CompoundTag references) {
            var out = new LinkedHashMap<String,Tag>();
            references.children().forEach((key,value) -> {
                long[] refs = longs(value);
                if (refs.length == 0) return;
                String name = configured(key,root);
                if (name == null) return;
                Tag previous = out.get(name);
                if (previous == null) out.put(name,value);
                else {
                    long[] before = longs(previous), merged = java.util.Arrays.copyOf(before,before.length + refs.length);
                    System.arraycopy(refs,0,merged,before.length,refs.length);
                    out.put(name,new LongArrayTag(merged));
                }
            });
            s.put("References",new CompoundTag(out));
        } else if (s.containsKey("References")) s.put("References",new CompoundTag(Map.of()));
        root.put("structures",new CompoundTag(s));
    }

    private static Tag forgetEntityReads(Tag value) {
        if (!(value instanceof CompoundTag entity)) return value;
        var e = new LinkedHashMap<>(entity.children());
        for (String mark : List.of("calcite:remainder","calcite:particle","calcite:untyped_particle",
                "calcite:untyped_custom_particle")) e.remove(mark);
        if (e.get("Passengers") instanceof ListTag list)
            e.put("Passengers",ChunkSidecarNbt.mixedList(ChunkSidecarNbt.elements(list).stream()
                    .map(HistoricalChunkPostLayout::forgetEntityReads).toList()));
        return new CompoundTag(e);
    }

    private static long[] longs(Tag value) {
        if (value instanceof LongArrayTag a) return a.value();
        var out = new ArrayList<Long>();
        if (value instanceof IntArrayTag a) for (int n : a.value()) out.add((long)n);
        else if (value instanceof ByteArrayTag a) for (byte n : a.value()) out.add((long)n);
        else if (value instanceof ListTag l) {
            for (Tag t : ChunkSidecarNbt.elements(l)) {
                Number n = ChunkSidecarNbt.number(t);
                if (n == null) return new long[0];
                out.add(n.longValue());
            }
        }
        long[] result = new long[out.size()];
        for (int i = 0; i < result.length; i++) result[i] = out.get(i);
        return result;
    }

    private static final Set<String> TRIVIAL = Set.of("pillager_outpost","mansion","jungle_pyramid",
            "desert_pyramid","igloo","swamp_hut","stronghold","monument","fortress","buried_treasure",
            "nether_fossil","bastion_remnant");
    private static final Map<String,Map<String,String>> BIOMES = Map.of(
            "mineshaft", groups(Map.of("mineshaft_mesa","badlands eroded_badlands wooded_badlands")),
            "shipwreck", groups(Map.of("shipwreck_beached","beach snowy_beach")),
            "ocean_ruin", groups(Map.of("ocean_ruin_warm","warm_ocean lukewarm_ocean deep_lukewarm_ocean")),
            "village", groups(Map.of("village_desert","desert","village_savanna","savanna",
                    "village_snowy","snowy_plains","village_taiga","taiga")),
            "ruined_portal", groups(Map.of(
                    "ruined_portal_desert","desert",
                    "ruined_portal_mountain","badlands eroded_badlands wooded_badlands windswept_hills windswept_forest windswept_gravelly_hills savanna_plateau windswept_savanna stony_shore meadow frozen_peaks jagged_peaks stony_peaks snowy_slopes",
                    "ruined_portal_jungle","bamboo_jungle jungle sparse_jungle",
                    "ruined_portal_ocean","deep_frozen_ocean deep_cold_ocean deep_ocean deep_lukewarm_ocean frozen_ocean ocean cold_ocean lukewarm_ocean warm_ocean")));

    private static Map<String,String> groups(Map<String,String> groups) {
        var out = new LinkedHashMap<String,String>();
        groups.forEach((structure,biomes) -> {
            for (String biome : biomes.split(" ")) out.put("minecraft:" + biome,"minecraft:" + structure);
        });
        return Map.copyOf(out);
    }

    private static String configured(String key,Map<String,Tag> root) {
        String name = key.toLowerCase(Locale.ROOT);
        String fallback = switch (name) {
            case "mineshaft","shipwreck","ruined_portal" -> name;
            case "ocean_ruin" -> "ocean_ruin_cold";
            case "village" -> "village_plains";
            case "endcity" -> "end_city";
            default -> TRIVIAL.contains(name) ? name : null;
        };
        if (fallback == null) return null;
        Map<String,String> mapping = BIOMES.get(name);
        if (mapping == null || !(root.get("sections") instanceof ListTag sections)) return "minecraft:" + fallback;
        var counts = new LinkedHashMap<String,Integer>();
        for (Tag section : ChunkSidecarNbt.elements(sections)) {
            if (!(section instanceof CompoundTag c) || !(c.children().get("biomes") instanceof CompoundTag biomes)
                    || !(biomes.children().get("palette") instanceof ListTag palette)) continue;
            for (Tag biome : ChunkSidecarNbt.elements(palette)) {
                String mapped = biome instanceof StringTag b ? mapping.get(b.value()) : null;
                if (mapped != null) counts.merge(mapped,1,Integer::sum);
            }
        }
        String best = "minecraft:" + fallback;
        int count = 0;
        for (var entry : counts.entrySet()) if (entry.getValue() > count) {
            best = entry.getKey(); count = entry.getValue();
        }
        return best;
    }
}
