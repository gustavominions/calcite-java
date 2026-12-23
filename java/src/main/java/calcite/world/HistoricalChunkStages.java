package calcite.world;

// Partial chunk rules from pinned Calcite datafix/chunk.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Selected chunk-level stages for modern saved chunks. Entity, block-entity and item
 * fixes are separate. The original DataVersion is retained.
 */
public final class HistoricalChunkStages {
    private static final Set<String> EARLY = Set.of("minecraft:empty", "minecraft:structure_starts",
            "minecraft:structure_references", "minecraft:noise_biomes", "minecraft:biomes");
    private static final List<String> STATUS = List.of("minecraft:empty", "minecraft:structure_starts",
            "minecraft:structure_references", "minecraft:noise_biomes", "minecraft:biomes", "minecraft:terrain",
            "minecraft:features", "minecraft:initialize_light", "minecraft:light", "minecraft:spawn", "minecraft:full");
    private HistoricalChunkStages() {}

    /** Applies selected chunk-layout stages. Nested typed data and version stamping remain separate. */
    public static CompoundTag upgrade(CompoundTag root, int from, int to, String dimension) {
        return upgrade(root,from,to,dimension,null);
    }

    /** The generator is the saved world's generator name, or null when unavailable. */
    public static CompoundTag upgrade(CompoundTag root, int from, int to, String dimension, String generator) {
        if (to < from) throw new IllegalArgumentException("reversed chunk versions");
        if (to == from) return root;
        HistoricalChunkBudget.before(root,from,to);
        return upgradeChecked(root,from,to,dimension,generator);
    }

    private static CompoundTag upgradeChecked(CompoundTag root, int from, int to, String dimension, String generator) {
        if (to == from) return root;
        if (from < 1343) {
            CompoundTag before = crosses(Math.max(99,from),to,1125) ? injectBeds(root) : root;
            return to <= 1343 ? before : upgradeChecked(before,1343,to,dimension,generator);
        }
        if (from >= 1343 && from < 2832 && to >= 2832) {
            CompoundTag before = from < 2831 ? upgradeChecked(root,from,2831,dimension,generator) : root;
            HistoricalChunkBudget.beforeHeight(before);
            CompoundTag height = HistoricalChunkHeight.upgrade(before,dimension,generator);
            return to == 2832 ? height : upgradeChecked(height,2832,to,dimension,generator);
        }
        if (from >= 1343 && from < 1519 && to < 2832) {
            if (to <= 1519) return HistoricalFlatteningChunk.upgrade(root,from,to);
            CompoundTag flattened = HistoricalFlatteningChunk.upgrade(root,from,1519);
            return HistoricalLegacyChunkLevels.upgrade(flattened,1519,to);
        }
        if (from >= 1519 && from < 2832 && to < 2832)
            return HistoricalLegacyChunkLevels.upgrade(root,from,to);
        if (from >= 2832 && from < 4996) {
            CompoundTag layout = from < 2843
                    ? HistoricalLegacyChunkLevels.upgradeLayout(root,from,Math.min(to,2843)) : root;
            if (to <= 2843) return layout;
            CompoundTag post = HistoricalChunkPostLayout.upgrade(layout,Math.max(from,2843),Math.min(to,4996),dimension);
            return to <= 4996 ? post : upgradeChecked(post,4996,to,dimension,generator);
        }
        if (from < 4996) throw new IllegalArgumentException("chunk predates the modern chunk-stage slice");
        var fields = new LinkedHashMap<>(root.children());
        blockPalettes(fields,"sections",false,from,to);
        if (crosses(from,to,5009) && fields.get("blending_data") instanceof CompoundTag blending) {
            var b = new LinkedHashMap<>(blending.children());
            if (b.containsKey("heights")) {
                Tag raw = b.remove("heights");
                var out = new ArrayList<Tag>();
                if (raw instanceof ListTag heights) for (Tag value : ChunkSidecarNbt.elements(heights)) {
                    Number n = ChunkSidecarNbt.number(value);
                    double d = n == null ? Double.MAX_VALUE : n.doubleValue();
                    out.add(new FloatTag(d == Double.MAX_VALUE ? Float.MAX_VALUE : (float)d));
                }
                b.put("heights",ChunkSidecarNbt.mixedList(out));
            }
            fields.put("blending_data",new CompoundTag(b));
        }
        if (crosses(from,to,5013)) mergeTerrain(fields);
        if (crosses(from,to,5116)) moveNoiseBiomes(fields);
        if (crosses(from,to,5122)) blending(fields,dimension);
        if (crosses(from,to,5123)) {
            ticks(fields,"block_ticks",false);
            ticks(fields,"fluid_ticks",true);
            if (fields.get("UpgradeData") instanceof CompoundTag data) {
                var u = new LinkedHashMap<>(data.children());
                ticks(u,"neighbor_block_ticks",false); ticks(u,"neighbor_fluid_ticks",true);
                fields.put("UpgradeData",new CompoundTag(u));
            }
            sections(fields, section -> normalizeBiomes(section,true));
        }
        if (crosses(from,to,5138) && fields.get("Heightmaps") instanceof CompoundTag heights) {
            var h = new LinkedHashMap<>(heights.children());
            for (String key : List.of("WORLD_SURFACE","OCEAN_FLOOR","MOTION_BLOCKING","MOTION_BLOCKING_NO_LEAVES")) h.remove(key);
            fields.put("Heightmaps",new CompoundTag(h));
        }
        return fields.equals(root.children()) ? root : new CompoundTag(fields);
    }

    /** 1125 creates red bed entities after the old tile entities, without deduplicating positions. */
    private static CompoundTag injectBeds(CompoundTag root) {
        if (!(root.children().get("Level") instanceof CompoundTag level)) return root;
        var sections = ChunkSidecarNbt.elements(level.children().get("Sections"));
        if (sections == null) return root;
        int cx = numberOrZero(level.children().get("xPos")), cz = numberOrZero(level.children().get("zPos"));
        var beds = new ArrayList<Tag>();
        for (Tag raw : sections) {
            if (!(raw instanceof CompoundTag section)) continue;
            var blocks = ChunkSidecarNbt.elements(section.children().get("Blocks"));
            if (blocks == null) continue;
            int y = numberOrZero(section.children().get("Y"));
            for (int i = 0; i < blocks.size(); i++) {
                if ((numberOrZero(blocks.get(i)) & 255) != 26) continue;
                beds.add(new CompoundTag(Map.of("id",new StringTag("minecraft:bed"),"color",new ShortTag((short)14),
                        "x",new IntTag((cx << 4) + (i & 15)), "z",new IntTag((cz << 4) + (i >> 4 & 15)),
                        "y",new IntTag((y << 4) + (i >> 8 & 15)))));
            }
        }
        if (beds.isEmpty()) return root;
        var old = ChunkSidecarNbt.elements(level.children().get("TileEntities"));
        if (old != null) beds.addAll(0,old);
        var body = new LinkedHashMap<>(level.children());
        body.put("TileEntities",ChunkSidecarNbt.mixedList(beds));
        var fields = new LinkedHashMap<>(root.children());
        fields.put("Level",new CompoundTag(body));
        return new CompoundTag(fields);
    }

    private static int numberOrZero(Tag tag) {
        Number n = ChunkSidecarNbt.number(tag);
        return n == null ? 0 : n.intValue();
    }

    /** Tick payload order and coordinates stay intact across the block-name fixes. */
    static void renameBlockTicks(Map<String,Tag> root,String key,int from,int to) {
        if (from >= to || !(root.get(key) instanceof ListTag list)) return;
        var before = ChunkSidecarNbt.elements(list);
        var after = before.stream().map(value -> {
            if (!(value instanceof CompoundTag tick) || !(tick.children().get("i") instanceof StringTag name)) return value;
            String id = name.value();
            if (id.startsWith(":")) id = "minecraft"+id;
            else if (id.indexOf(':') < 0) id = "minecraft:"+id;
            String next = HistoricalBlockState.renameBlockBetween(id,from*10,to*10);
            if (next.equals(name.value())) return value;
            var fields = new LinkedHashMap<>(tick.children());
            fields.put("i",new StringTag(next));
            return (Tag)new CompoundTag(fields);
        }).toList();
        if (!after.equals(before)) root.put(key,ChunkSidecarNbt.mixedList(after));
    }

    /** Section coordinates and packed indices stay untouched; only entries of a real palette are typed. */
    static void blockPalettes(Map<String,Tag> root,String key,boolean beforeHeight,int from,int to) {
        if (from >= HistoricalBlockState.LOWERCASE_FIELDS || !(root.get(key) instanceof ListTag sections)) return;
        int after = from * 10, upto = Math.min(to,HistoricalBlockState.LOWERCASE_FIELDS) * 10;
        var next = new ArrayList<Tag>();
        boolean changed = false;
        for (Tag raw : ChunkSidecarNbt.elements(sections)) {
            Tag result = raw;
            if (raw instanceof CompoundTag section) {
                if (beforeHeight) result = fixPalette(section,"Palette",after,upto);
                else if (section.children().get("block_states") instanceof CompoundTag blocks) {
                    CompoundTag fixed = fixPalette(blocks,"palette",after,upto);
                    if (fixed != blocks) {
                        var fields = new LinkedHashMap<>(section.children());
                        fields.put("block_states",fixed);
                        result = new CompoundTag(fields);
                    }
                }
            }
            changed |= result != raw;
            next.add(result);
        }
        if (changed) root.put(key,ChunkSidecarNbt.mixedList(next));
    }

    private static CompoundTag fixPalette(CompoundTag owner,String key,int after,int upto) {
        if (!(owner.children().get(key) instanceof ListTag palette)) return owner;
        var next = new ArrayList<Tag>();
        boolean changed = false;
        for (Tag raw : ChunkSidecarNbt.elements(palette)) {
            Tag fixed = raw instanceof CompoundTag state ? HistoricalBlockState.upgradeBetween(state,after,upto) : raw;
            changed |= !fixed.equals(raw);
            next.add(fixed);
        }
        if (!changed) return owner;
        var fields = new LinkedHashMap<>(owner.children());
        fields.put(key,ChunkSidecarNbt.mixedList(next));
        return new CompoundTag(fields);
    }

    private static boolean crosses(int from,int to,int step) { return from < step && to >= step; }

    private static void mergeTerrain(Map<String,Tag> root) {
        String old = status(root.get("Status"));
        root.put("Status",new StringTag(merged(old)));
        String target = null;
        if (root.get("below_zero_retrogen") instanceof CompoundTag retrogen) {
            var r = new LinkedHashMap<>(retrogen.children());
            target = status(r.get("target_status"));
            r.put("target_status",new StringTag(merged(target)));
            root.put("below_zero_retrogen",new CompoundTag(r));
        }
        boolean statusBetween = between(old), targetBetween = target != null && between(target);
        if (!statusBetween && !targetBetween) return;
        boolean onlyBelow = target != null && !targetBetween;
        root.remove("Heightmaps"); root.remove("blending_data");
        sections(root, section -> {
            var s = new LinkedHashMap<>(section.children());
            Number y = ChunkSidecarNbt.number(s.get("Y"));
            if (!(onlyBelow && y != null && y.byteValue() >= 0)) s.remove("block_states");
            return new CompoundTag(s);
        });
    }

    private static boolean between(String s) { return s.equals("minecraft:noise") || s.equals("minecraft:surface"); }
    private static String merged(String s) {
        if (between(s)) return "minecraft:biomes";
        return s.equals("minecraft:carvers") ? "minecraft:terrain" : s;
    }

    private static void moveNoiseBiomes(Map<String,Tag> root) {
        sections(root, section -> {
            var s = new LinkedHashMap<>(normalizeBiomes(section,false).children());
            if (s.containsKey("biomes")) {
                Tag biomes = s.remove("biomes");
                if (validBiomes(biomes)) s.put("noise_biomes",biomes);
            }
            return new CompoundTag(s);
        });
        if (root.containsKey("Status")) {
            Tag old = root.remove("Status");
            root.put("status",old instanceof StringTag s && status(old).equals("minecraft:biomes")
                    ? new StringTag("minecraft:noise_biomes") : old);
        }
        rename(root,"below_zero_retrogen","retrogen");
        String status = status(root.get("status"));
        boolean needs = !EARLY.contains(status);
        if (root.containsKey("retrogen")) {
            if (needs) root.put("status",new StringTag("minecraft:noise_biomes"));
            if (root.get("retrogen") instanceof CompoundTag retrogen) {
                var r = new LinkedHashMap<>(retrogen.children());
                String target = status(r.get("target_status"));
                r.put("statuses_to_rerun",rerun(status,target,needs));
                r.put("has_below_zero_retrogen",new ByteTag((byte)1));
                root.put("retrogen",new CompoundTag(r));
            }
        } else if (needs) {
            root.put("status",new StringTag("minecraft:noise_biomes"));
            root.put("retrogen",new CompoundTag(Map.of("statuses_to_rerun",new ListTag(8,List.of(new StringTag("minecraft:biomes"))),
                    "target_status",new StringTag(status))));
        }
    }

    private static ListTag rerun(String status,String target,boolean includeBiomes) {
        var result = new ArrayList<Tag>();
        boolean collect = false;
        for (String s : STATUS) {
            if (collect || includeBiomes && s.equals("minecraft:biomes")) result.add(new StringTag(s));
            if (s.equals(target)) break;
            if (s.equals(status)) collect = true;
        }
        return new ListTag(result.isEmpty() ? 0 : 8,result);
    }

    private static CompoundTag normalizeBiomes(CompoundTag section,boolean includeNoise) {
        var s = new LinkedHashMap<>(section.children());
        for (String field : includeNoise ? List.of("biomes","noise_biomes") : List.of("biomes")) {
            if (!(s.get(field) instanceof CompoundTag biomes)) continue;
            var b = new LinkedHashMap<>(biomes.children());
            mapList(b,"palette", value -> value instanceof StringTag ? new StringTag(status(value)) : value);
            s.put(field,new CompoundTag(b));
        }
        return new CompoundTag(s);
    }

    private static boolean validBiomes(Tag value) {
        if (!(value instanceof CompoundTag c)) return false;
        Tag palette = c.children().get("palette");
        return palette == null || palette instanceof ListTag list
                && ChunkSidecarNbt.elements(list).stream().allMatch(StringTag.class::isInstance);
    }

    private static void blending(Map<String,Tag> root,String dimension) {
        root.remove("blending_data");
        if (!"minecraft:overworld".equals(dimension) || !root.containsKey("status")) return;
        if (!EARLY.contains(status(root.get("status")))) root.put("blending_data",range(-4,20));
        else if (root.get("retrogen") instanceof CompoundTag retrogen
                && !EARLY.contains(status(retrogen.children().get("target_status")))) {
            Number below = ChunkSidecarNbt.number(retrogen.children().get("has_below_zero_retrogen"));
            root.put("blending_data",below != null && below.doubleValue() != 0 ? range(0,16) : range(-4,20));
        }
    }

    private static CompoundTag range(int min,int max) {
        return new CompoundTag(Map.of("min_section",new IntTag(min),"max_section",new IntTag(max)));
    }

    private static void ticks(Map<String,Tag> root,String key,boolean fluid) {
        mapList(root,key,value -> {
            if (!(value instanceof CompoundTag tick) || !(tick.children().get("i") instanceof StringTag)) return value;
            var t = new LinkedHashMap<>(tick.children());
            String name = status(t.get("i"));
            if (fluid && name.equals("minecraft:flowing_water")) name = "minecraft:water";
            if (fluid && name.equals("minecraft:flowing_lava")) name = "minecraft:lava";
            t.put("i",new StringTag(name));
            return new CompoundTag(t);
        });
    }

    private static void sections(Map<String,Tag> root, UnaryOperator<CompoundTag> fix) {
        if (!(root.get("sections") instanceof ListTag list)
                || ChunkSidecarNbt.elements(list).stream().anyMatch(t -> !(t instanceof CompoundTag))) return;
        mapList(root,"sections", value -> fix.apply((CompoundTag)value));
    }

    private static void mapList(Map<String,Tag> root,String key,UnaryOperator<Tag> fix) {
        if (root.get(key) instanceof ListTag list)
            root.put(key,ChunkSidecarNbt.mixedList(ChunkSidecarNbt.elements(list).stream().map(fix).toList()));
    }

    private static String status(Tag value) {
        String name = value instanceof StringTag s ? s.value() : "empty";
        if (name.equals("DUMMY")) return name;
        int colon = name.indexOf(':');
        return colon < 0 ? "minecraft:" + name : colon == 0 ? "minecraft" + name : name;
    }

    private static void rename(Map<String,Tag> root,String from,String to) {
        Tag value = root.remove(from);
        if (value != null) root.put(to,value);
    }
}
