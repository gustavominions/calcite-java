package calcite.world;

// Chunk Level stages from pinned Calcite datafix/{chunk,chunk_flattening}.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Selected root-level fixes before ChunkHeightAndBiomeFix. Nested typed data is separate. */
final class HistoricalLegacyChunkLevels {
    private HistoricalLegacyChunkLevels() {}

    static CompoundTag upgrade(CompoundTag root,int from,int to) {
        if (from < 1519 || to < from || to >= 2832)
            throw new IllegalArgumentException("outside the legacy chunk Level slice");
        if (!(root.children().get("Level") instanceof CompoundTag level)) return root;
        var fields = new LinkedHashMap<>(level.children());
        if (crosses(from,to,1624)) HistoricalTrappedChests.upgrade(fields);
        if (crosses(from,to,1905) && new StringTag("postprocessed").equals(fields.get("Status")))
            fields.put("Status",new StringTag("fullchunk"));
        if (crosses(from,to,1911)) {
            String status = fields.get("Status") instanceof StringTag s ? s.value() : "empty";
            String next = switch (status) {
                case "base" -> "surface"; case "carved" -> "carvers"; case "liquid_carved" -> "liquid_carvers";
                case "decorated" -> "features"; case "lighted" -> "light"; case "mobs_spawned" -> "spawn";
                case "finalized" -> "heightmaps"; case "fullchunk" -> "full";
                default -> "empty";
            };
            if (!next.equals(status)) fields.put("Status",new StringTag(next));
        }
        if (crosses(from,to,1920)) village(fields);
        if (crosses(from,to,1961)) fields.remove("isLightOn");
        if (crosses(from,to,2202) && fields.containsKey("Biomes")) {
            List<Tag> old = ChunkSidecarNbt.elements(fields.get("Biomes"));
            if (old != null && old.size() == 256 && old.stream().allMatch(t -> ChunkSidecarNbt.number(t) != null)) {
                int[] biomes = new int[1024];
                for (int i = 0; i < biomes.length; i++) {
                    int z = (i % 16) >> 2, x = (i % 16) & 3;
                    biomes[i] = ChunkSidecarNbt.number(old.get((((z << 2) + 2) << 4) | ((x << 2) + 2))).intValue();
                }
                fields.put("Biomes",new IntArrayTag(biomes));
            }
        }
        if (crosses(from,to,2211)) starts(fields,start -> {
            if (!start.containsKey("references")) return;
            Number n = ChunkSidecarNbt.number(start.get("references"));
            start.put("references",new IntTag(n == null || n.intValue() <= 0 ? 1 : n.intValue()));
        });
        if (crosses(from,to,2527)) align(fields);
        var out = new LinkedHashMap<>(root.children());
        out.put("Level",new CompoundTag(fields));
        return new CompoundTag(out);
    }

    private static boolean crosses(int from,int to,int version) { return from < version && to >= version; }

    /** Apply the 1.18 biome, proto-tick and layout stages before collecting neighboring ticks. */
    static CompoundTag upgradeLayout(CompoundTag root,int from,int to) {
        if (from < 2832 || to < from || to > 2843)
            throw new IllegalArgumentException("outside the chunk layout slice");
        var out = new LinkedHashMap<>(root.children());
        if (out.get("Level") instanceof CompoundTag level && (crosses(from,to,2838) || crosses(from,to,2841))) {
            var l = new LinkedHashMap<>(level.children());
            if (crosses(from,to,2838)) HistoricalChunkBiomes.upgrade(l,"Sections",2838);
            if (crosses(from,to,2841)) HistoricalChunkProtoTicks.upgrade(l);
            out.put("Level",new CompoundTag(l));
        }
        if (crosses(from,to,2842) && out.get("Level") instanceof CompoundTag level) {
            out.remove("Level");
            level.children().forEach((key,value) -> {
                String name = switch (key) {
                    case "TileEntities" -> "block_entities"; case "TileTicks" -> "block_ticks";
                    case "Entities" -> "entities"; case "Sections" -> "sections";
                    case "Structures" -> "structures"; default -> key;
                };
                boolean typed = !name.equals(key);
                if (name.equals("structures")) {
                    if (value instanceof CompoundTag structures) {
                        var s = new LinkedHashMap<>(structures.children());
                        Tag starts = s.remove("Starts");
                        if (starts instanceof CompoundTag) s.put("starts",starts);
                        out.put(name,new CompoundTag(s));
                    }
                } else if (!typed || reads(key,value)) out.put(name,value);
            });
        }
        if (crosses(from,to,2843)) {
            HistoricalChunkBiomes.upgrade(out,"sections",2843);
            int x = integer(out.get("xPos")), z = integer(out.get("zPos"));
            neighborTicks(out,"block_ticks","neighbor_block_ticks",x,z);
            neighborTicks(out,"fluid_ticks","neighbor_fluid_ticks",x,z);
        }
        return new CompoundTag(out);
    }

    private static boolean reads(String key,Tag value) {
        if (value instanceof ListTag list) {
            for (Tag item : ChunkSidecarNbt.elements(list)) {
                if (item instanceof CompoundTag c) {
                    if (key.equals("Entities") && (c.children().containsKey("calcite:unread")
                            || !(c.children().get("id") instanceof StringTag))) return false;
                } else if (key.equals("Sections") || key.equals("Entities")) return false;
            }
            return true;
        }
        return !key.equals("Sections") && (value instanceof ByteArrayTag
                || value instanceof IntArrayTag || value instanceof LongArrayTag);
    }

    private static void neighborTicks(Map<String,Tag> root,String key,String name,int cx,int cz) {
        if (!(root.get(key) instanceof ListTag ticks)) return;
        var found = new ArrayList<Tag>();
        for (Tag tick : ChunkSidecarNbt.elements(ticks)) {
            int x = 0, z = 0;
            if (tick instanceof CompoundTag t) {
                x = integer(t.children().get("x")) >> 4;
                z = integer(t.children().get("z")) >> 4;
            }
            int dx = Math.abs(cx - x), dz = Math.abs(cz - z);
            if ((dx != 0 || dz != 0) && dx <= 1 && dz <= 1) found.add(tick);
        }
        if (found.isEmpty() || root.containsKey("UpgradeData") && !(root.get("UpgradeData") instanceof CompoundTag)) return;
        var data = root.get("UpgradeData") instanceof CompoundTag u
                ? new LinkedHashMap<>(u.children()) : new LinkedHashMap<String,Tag>();
        data.put(name,ChunkSidecarNbt.mixedList(found));
        root.put("UpgradeData",new CompoundTag(data));
    }

    private static int integer(Tag value) {
        Number n = ChunkSidecarNbt.number(value);
        return n == null ? 0 : n.intValue();
    }

    private static void village(Map<String,Tag> level) {
        if (level.get("Structures") instanceof CompoundTag structures) {
            var s = new LinkedHashMap<>(structures.children());
            if (s.get("Starts") instanceof CompoundTag starts) {
                var out = new LinkedHashMap<String,Tag>();
                starts.children().forEach((key,value) -> {
                    if (!key.equals("Village")) out.put(key.equals("New_Village") ? "Village" : key,value);
                });
                s.put("Starts",new CompoundTag(out));
            }
            if (s.get("References") instanceof CompoundTag refs) {
                var out = new LinkedHashMap<>(refs.children());
                Tag moved = out.remove("New_Village");
                if (moved != null) out.put("Village",moved);
                out.remove("Village");
                s.put("References",new CompoundTag(out));
            }
            level.put("Structures",new CompoundTag(s));
        }
        starts(level,start -> {
            if (start.get("id") instanceof StringTag id && namespaced(id.value()).equals("minecraft:new_village"))
                start.put("id",new StringTag("minecraft:village"));
        });
    }

    private static void starts(Map<String,Tag> level,java.util.function.Consumer<Map<String,Tag>> fix) {
        if (!(level.get("Structures") instanceof CompoundTag structures)
                || !(structures.children().get("Starts") instanceof CompoundTag starts)) return;
        var all = new LinkedHashMap<>(starts.children());
        all.replaceAll((key,value) -> {
            if (!(value instanceof CompoundTag start)) return value;
            var fields = new LinkedHashMap<>(start.children());
            fix.accept(fields);
            return new CompoundTag(fields);
        });
        var s = new LinkedHashMap<>(structures.children());
        s.put("Starts",new CompoundTag(all));
        level.put("Structures",new CompoundTag(s));
    }

    private static void align(Map<String,Tag> level) {
        if (level.get("Sections") instanceof ListTag sections) {
            var out = new java.util.ArrayList<Tag>();
            for (Tag value : ChunkSidecarNbt.elements(sections)) {
                if (value instanceof CompoundTag section && section.children().get("Palette") instanceof ListTag palette
                        && section.children().containsKey("BlockStates")) {
                    int bits = Math.max(4,32 - Integer.numberOfLeadingZeros(Math.max(0,palette.elements().size() - 1)));
                    if ((bits & (bits - 1)) != 0) {
                        var fields = new LinkedHashMap<>(section.children());
                        fields.put("BlockStates",new LongArrayTag(pad(fields.get("BlockStates"),4096,bits)));
                        value = new CompoundTag(fields);
                    }
                }
                out.add(value);
            }
            level.put("Sections",ChunkSidecarNbt.mixedList(out));
        }
        if (level.get("Heightmaps") instanceof CompoundTag heights) {
            var out = new LinkedHashMap<>(heights.children());
            out.replaceAll((key,value) -> new LongArrayTag(pad(value,256,9)));
            level.put("Heightmaps",new CompoundTag(out));
        }
    }

    /** Convert a continuous bit stream to the word-aligned storage used since 2527. */
    private static long[] pad(Tag raw,int size,int bits) {
        List<Tag> values = ChunkSidecarNbt.elements(raw);
        if (values == null || values.isEmpty() || values.stream().anyMatch(t -> ChunkSidecarNbt.number(t) == null))
            return new long[0];
        long[] source = new long[values.size()];
        for (int i = 0; i < source.length; i++) source[i] = ChunkSidecarNbt.number(values.get(i)).longValue();
        int perWord = 64 / bits;
        long[] out = new long[(size + perWord - 1) / perWord];
        long mask = (1L << bits) - 1;
        for (int i = 0; i < size; i++) {
            int position = i * bits, word = position >>> 6, shift = position & 63;
            long value = word < source.length ? source[word] >>> shift : 0;
            if (shift + bits > 64 && word + 1 < source.length) value |= source[word + 1] << (64 - shift);
            out[i / perWord] |= (value & mask) << ((i % perWord) * bits);
        }
        return out;
    }

    private static String namespaced(String id) {
        if (id.equals("DUMMY")) return id;
        int colon = id.indexOf(':');
        return colon < 0 ? "minecraft:" + id : colon == 0 ? "minecraft" + id : id;
    }
}
