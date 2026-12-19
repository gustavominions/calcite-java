package calcite.world;

// ChunkPalettedStorageFix from pinned Calcite datafix/chunk_flattening.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Detached 1451.1 chunk palette stage. Other chunk and nested data stages are separate. */
public final class HistoricalChunkPalette {
    private static final int AIR = 4096;
    private static final List<String> SINGLE = List.of("minecraft:air","minecraft:pumpkin",
            "minecraft:podzol[snowy=true]","minecraft:grass_block[snowy=true]","minecraft:mycelium[snowy=true]",
            "minecraft:sunflower[half=upper]","minecraft:lilac[half=upper]","minecraft:tall_grass[half=upper]",
            "minecraft:large_fern[half=upper]","minecraft:rose_bush[half=upper]","minecraft:peony[half=upper]");
    private static final class Tables {
        final String[] states = new String[4096];
        final int[] identities = new int[4096];
        final Set<Integer> fixes = new HashSet<>(), virtual = new HashSet<>();
        final Map<String,Map<String,Integer>> keys = new HashMap<>();
        final List<String> flats = new ArrayList<>();
        Tables() {
            for (int i = 0; i < SINGLE.size(); i++) flats.add(SINGLE.get(i));
            try (var stream = HistoricalChunkPalette.class.getResourceAsStream("legacy-chunk-1451.tsv")) {
                if (stream == null) throw new IOException("missing legacy chunk table");
                try (var reader = new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("#")) continue;
                        String[] f = line.split("\t",-1);
                        switch (f[0]) {
                            case "S" -> { int i = Integer.parseInt(f[1]); identities[i] = Integer.parseInt(f[2]); states[i] = f[3].equals("-")?"":f[3]; }
                            case "F" -> fixes.add(Integer.parseInt(f[1]));
                            case "V" -> virtual.add(Integer.parseInt(f[1]));
                            default -> {
                                int token = 4096 + flats.size(); flats.add(f[2]);
                                keys.computeIfAbsent(f[0], k -> new HashMap<>()).put(f[1],token);
                            }
                        }
                    }
                }
            } catch (IOException | RuntimeException bad) { throw new ExceptionInInitializerError(bad); }
        }
        int lookup(String group,String key,String fallback) {
            return keys.get(group).getOrDefault(key,keys.get(group).getOrDefault(fallback,AIR));
        }
        String flat(int token) {
            if (token >= 4096) return flats.get(token - 4096);
            String s = states[token]; return s == null || s.isEmpty() ? "minecraft:air" : s;
        }
    }
    private static final class Holder { static final Tables TABLES = new Tables(); }
    private static final class Section {
        Tag source;
        boolean data;
        final int[] blocks = new int[4096], ids = new int[4096];
        final LinkedHashMap<Integer,Integer> palette = new LinkedHashMap<>();
        Section() { Arrays.fill(blocks,AIR); Arrays.fill(ids,-1); }
        void set(int pos,int token) { blocks[pos] = token; palette.computeIfAbsent(token,k -> palette.size()); }
    }
    private HistoricalChunkPalette() {}
    private static int number(Tag t) { Number n = ChunkSidecarNbt.number(t); return n == null ? 0 : n.intValue(); }
    private static String string(Tag t) { return t instanceof StringTag s ? s.value() : ""; }
    private static int nibble(byte[] bytes,int index) {
        return bytes == null ? 0 : ((bytes[index >>> 1] & 255) >>> ((index & 1) * 4)) & 15;
    }
    private static byte[] bytes(Tag raw,int expected,String key) {
        if (raw == null) return null;
        if (raw instanceof ByteArrayTag b) {
            byte[] v = b.value();
            if (expected >= 0 && v.length != expected) throw new IllegalArgumentException("invalid legacy " + key + " length");
            return v;
        }
        List<Tag> values = ChunkSidecarNbt.elements(raw);
        if (!(raw instanceof ListTag || raw instanceof IntArrayTag || raw instanceof LongArrayTag) || values == null
                || values.stream().anyMatch(v -> ChunkSidecarNbt.number(v) == null))
            throw new IllegalArgumentException("invalid legacy " + key);
        if (expected >= 0 && values.size() != expected) throw new IllegalArgumentException("invalid legacy " + key + " length");
        byte[] out = new byte[values.size()];
        for (int i = 0; i < out.length; i++) out[i] = (byte)number(values.get(i));
        return out;
    }
    private static int side(int x,int z) {
        if (z == 0) return x == 15 ? 2 : x == 0 ? 128 : 1;
        if (z == 15) return x == 0 ? 32 : x == 15 ? 8 : 16;
        return x == 15 ? 4 : x == 0 ? 64 : 0;
    }
    private static String name(String flat) { int p = flat.indexOf('['); return p < 0 ? flat : flat.substring(0,p); }
    private static String property(String flat,String key) {
        int start = flat.indexOf('['), end = flat.lastIndexOf(']');
        if (start < 0 || end <= start) return "";
        for (String part : flat.substring(start + 1,end).split(",")) {
            int eq = part.indexOf('=');
            if (eq >= 0 && part.substring(0,eq).equals(key)) return part.substring(eq + 1);
        }
        return "";
    }
    private static int at(Section[] sections,Tables tables,int pos) {
        if (pos < 0 || pos >= 65536 || sections[pos >>> 12] == null) return AIR;
        return sections[pos >>> 12].blocks[pos & 4095];
    }
    private static void set(Section[] sections,int pos,int token) {
        if (pos >= 0 && pos < 65536 && sections[pos >>> 12] != null) sections[pos >>> 12].set(pos & 4095,token);
    }
    private static CompoundTag state(String flat) {
        if (flat.equals("%%FILTER_ME%%")) flat = "minecraft:air";
        var out = new LinkedHashMap<String,Tag>(); out.put("Name",new StringTag(name(flat)));
        int start = flat.indexOf('[');
        if (start >= 0) {
            var props = new LinkedHashMap<String,Tag>();
            for (String part : flat.substring(start + 1,flat.length() - 1).split(",")) {
                int eq = part.indexOf('=');
                if (eq >= 0) props.put(part.substring(0,eq),new StringTag(part.substring(eq + 1)));
            }
            out.put("Properties",new CompoundTag(props));
        }
        return new CompoundTag(out);
    }
    static CompoundTag legacyState(int index) {
        Tables t = Holder.TABLES;
        return state(index >= 0 && index < 4096 ? t.flat(index) : t.flat(0));
    }
    static CompoundTag legacyTemplateState(int index) {
        String value = Holder.TABLES.states[index];
        return value == null || value.isEmpty() || value.equals("%%FILTER_ME%%") ? null : state(value);
    }
    private static boolean flag(Tag tag) { return number(tag) != 0; }
    private static int entityNumber(Tag tag,String key) {
        return tag instanceof CompoundTag c ? number(c.children().get(key)) : 0;
    }
    private static boolean fix(Section[] sections,Tables t,Map<Integer,Tag> entities,int id,int pos,boolean alpha) {
        String here = t.flat(at(sections,t,pos)), name = name(here);
        if (id == 2 || id == 3 || id == 110) {
            String wanted = id == 2 ? "minecraft:grass_block" : id == 3 ? "minecraft:podzol" : "minecraft:mycelium";
            String above = name(t.flat(at(sections,t,pos + 256 < 65536 ? pos + 256 : -1)));
            if (name.equals(wanted) && (above.equals("minecraft:snow") || above.equals("minecraft:snow_layer")))
                set(sections,pos,id == 2 ? AIR + 3 : id == 3 ? AIR + 2 : AIR + 4);
        } else if (id == 25) {
            Tag e = entities.remove(pos);
            if (e != null) {
                boolean powered = e instanceof CompoundTag c && flag(c.children().get("powered"));
                int note = Math.max(0,Math.min(24,entityNumber(e,"note")));
                set(sections,pos,t.lookup("N",Boolean.toString(powered) + note,"false0"));
            }
        } else if (id == 26) {
            Tag e = entities.get(pos);
            if (e != null) {
                int color = entityNumber(e,"color");
                if (color != 14 && color >= 0 && color < 16) {
                    String key = property(here,"facing") + property(here,"occupied") + property(here,"part") + color;
                    int token = t.keys.get("B").getOrDefault(key,-1);
                    if (token >= 0) set(sections,pos,token);
                }
            }
        } else if (id == 64 || id == 71 || id >= 193 && id <= 197) {
            if (name.endsWith("_door") && property(here,"half").equals("lower")) {
                int abovePos = pos + 256 < 65536 ? pos + 256 : -1;
                String upper = t.flat(at(sections,t,abovePos));
                if (name.equals(name(upper))) {
                    String facing = property(here,"facing"), open = property(here,"open");
                    String hinge = alpha ? "left" : property(upper,"hinge");
                    String powered = alpha ? "false" : property(upper,"powered");
                    String suffix = hinge + open + powered;
                    String lowerKey = name + facing + "lower" + suffix, upperKey = name + facing + "upper" + suffix;
                    int lower = t.keys.get("D").getOrDefault(lowerKey,-1), top = t.keys.get("D").getOrDefault(upperKey,-1);
                    if (lower < 0 || top < 0) return false;
                    set(sections,pos,lower); set(sections,abovePos,top);
                }
            }
        } else if (id == 86 && name.equals("minecraft:carved_pumpkin")) {
            String below = name(t.flat(at(sections,t,pos >= 256 ? pos - 256 : -1)));
            if (below.equals("minecraft:grass_block") || below.equals("minecraft:dirt")) set(sections,pos,AIR + 1);
        } else if (id == 140) {
            Tag e = entities.remove(pos);
            if (e != null) {
                String item = e instanceof CompoundTag c ? string(c.children().get("Item")) : "";
                set(sections,pos,t.lookup("P",item + entityNumber(e,"Data"),"minecraft:air0"));
            }
        } else if (id == 144) {
            Tag e = entities.get(pos);
            if (e != null) {
                String facing = property(here,"facing");
                String key = entityNumber(e,"SkullType") + (!facing.equals("up") && !facing.equals("down")
                        ? facing : Integer.toString(entityNumber(e,"Rot")));
                set(sections,pos,t.lookup("K",key,"0north"));
            }
        } else if (id == 175 && property(here,"half").equals("upper")) {
            String below = name(t.flat(at(sections,t,pos >= 256 ? pos - 256 : -1)));
            int upper = switch (below) {
                case "minecraft:sunflower" -> AIR + 5; case "minecraft:lilac" -> AIR + 6;
                case "minecraft:tall_grass" -> AIR + 7; case "minecraft:large_fern" -> AIR + 8;
                case "minecraft:rose_bush" -> AIR + 9; case "minecraft:peony" -> AIR + 10; default -> -1;
            };
            if (upper >= 0) set(sections,pos,upper);
        } else if (id == 176 || id == 177) {
            Tag e = entities.get(pos);
            if (e != null) {
                int color = entityNumber(e,"Base");
                if (color != 15 && color >= 0 && color < 16) {
                    String key = property(here,id == 176 ? "rotation" : "facing") + "_" + color;
                    int token = t.keys.get("A").getOrDefault(key,-1);
                    if (token >= 0) set(sections,pos,token);
                }
            }
        }
        return true;
    }
    private static byte[] layer(CompoundTag section,String key) {
        Tag raw = section.children().get(key);
        if (!(raw instanceof ByteArrayTag || raw instanceof IntArrayTag || raw instanceof LongArrayTag || raw instanceof ListTag)) return null;
        List<Tag> values = ChunkSidecarNbt.elements(raw);
        if (values == null || values.stream().anyMatch(v -> ChunkSidecarNbt.number(v) == null)) return null;
        return bytes(raw,2048,key);
    }
    private static Tag write(Section section,Tables t) {
        if (!section.data || !(section.source instanceof CompoundTag source)) return section.source;
        var out = new LinkedHashMap<>(source.children());
        var palette = new ArrayList<Tag>();
        for (int token : section.palette.keySet()) {
            String flat = t.flat(token);
            palette.add(state(name(flat).equals("%%FILTER_ME%%") ? "minecraft:air" : flat));
        }
        int bits = Math.max(4,32 - Integer.numberOfLeadingZeros(Math.max(0,palette.size() - 1)));
        long[] packed = new long[64 * bits];
        for (int i = 0; i < 4096; i++) {
            int value = section.palette.get(section.blocks[i]);
            int bit = i * bits, word = bit >>> 6, shift = bit & 63;
            packed[word] |= ((long)value) << shift;
            if (shift + bits > 64) packed[word + 1] |= ((long)value) >>> (64 - shift);
        }
        out.put("Palette",ChunkSidecarNbt.mixedList(palette)); out.put("BlockStates",new LongArrayTag(packed));
        out.remove("Blocks"); out.remove("Data"); out.remove("Add");
        return new CompoundTag(out);
    }

    /**
     * Apply only the 1451.1 palette conversion to a detached legacy chunk. The caller owns
     * subsequent layout, entity and item stages and the DataVersion stamp.
     */
    public static CompoundTag upgrade(CompoundTag root,int from,int through) {
        if (from < 1343 || from > 1451 || through != 1452)
            throw new IllegalArgumentException("outside the 1451.1 chunk palette stage");
        if (!(root.children().get("Level") instanceof CompoundTag level)
                || !(level.children().get("Sections") instanceof ListTag rawSections)) return root;
        Tables t = Holder.TABLES;
        var fields = new LinkedHashMap<>(level.children());
        var entities = new LinkedHashMap<Integer,Tag>();
        int cx = number(fields.get("xPos")) << 4, cz = number(fields.get("zPos")) << 4;
        if (fields.get("TileEntities") instanceof ListTag list) for (Tag e : ChunkSidecarNbt.elements(list)) {
            int x = e instanceof CompoundTag c ? number(c.children().get("x")) : 0;
            int y = e instanceof CompoundTag c ? number(c.children().get("y")) : 0;
            int z = e instanceof CompoundTag c ? number(c.children().get("z")) : 0;
            entities.put((y << 8) | (((z - cz) & 15) << 4) | ((x - cx) & 15),e);
        }
        Section[] sections = new Section[16]; int sides = 0;
        for (Tag raw : ChunkSidecarNbt.elements(rawSections)) {
            CompoundTag section = raw instanceof CompoundTag c ? c : new CompoundTag(Map.of());
            int y = number(section.children().get("Y"));
            if (y < 0 || y > 15) throw new IllegalArgumentException("legacy section outside chunk height");
            Section s = new Section(); s.source = raw; s.data = section.children().containsKey("Blocks");
            if (s.data) {
                byte[] blocks = bytes(section.children().get("Blocks"),-1,"Blocks");
                if (blocks == null || blocks.length < 4096) throw new IllegalArgumentException("short legacy Blocks array");
                byte[] data = layer(section,"Data"), add = layer(section,"Add");
                s.set(0,AIR);
                for (int i = 0; i < 4096; i++) {
                    int state = (nibble(add,i) << 12) | ((blocks[i] & 255) << 4) | nibble(data,i);
                    int id = state >>> 4; s.ids[i] = id;
                    s.set(i,state < 4096 ? t.identities[state] : 0);
                    if (t.virtual.contains(id)) sides |= side(i & 15,(i >>> 4) & 15);
                }
            }
            sections[y] = s;
        }
        boolean alpha = flag(fields.get("convertedFromAlphaFormat"));
        for (int y = 0; y < 16; y++) {
            Section s = sections[y]; if (s == null || !s.data) continue;
            var order = new java.util.LinkedHashSet<Integer>();
            for (int id : s.ids) if (t.fixes.contains(id)) order.add(id);
            for (int id : order) for (int i = 0; i < 4096; i++) if (s.ids[i] == id)
                if (!fix(sections,t,entities,id,(y << 12) | i,alpha))
                    throw new IllegalArgumentException("unreadable legacy door state");
        }
        if (entities.isEmpty()) fields.remove("TileEntities");
        else fields.put("TileEntities",ChunkSidecarNbt.mixedList(new ArrayList<>(entities.values())));
        var written = new ArrayList<Tag>(); var indices = new LinkedHashMap<String,Tag>();
        for (int y = 0; y < 16; y++) {
            Section s = sections[y]; if (s == null) continue;
            written.add(write(s,t)); var update = new ArrayList<Integer>();
            for (int i = 0; i < 4096; i++) if (t.virtual.contains(s.ids[i]) && side(i & 15,(i >>> 4) & 15) == 0) update.add(i);
            int[] array = new int[update.size()]; for (int i = 0; i < array.length; i++) array[i] = update.get(i);
            indices.put(Integer.toString(y),new IntArrayTag(array));
        }
        fields.put("Sections",ChunkSidecarNbt.mixedList(written));
        fields.put("UpgradeData",new CompoundTag(Map.of("Sides",new ByteTag((byte)sides),"Indices",new CompoundTag(indices))));
        var out = new LinkedHashMap<>(root.children()); out.put("Level",new CompoundTag(fields));
        return new CompoundTag(out);
    }
}
