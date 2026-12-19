package calcite.world;

// Item name and flattening tables from pinned Calcite datafix/{legacy,flattening}.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Own item fields before componentization. Nested typed fields are handled separately. */
final class HistoricalLegacyItemFormat {
    private record Rename(int key,String from,String to) {}
    private static final class Tables {
        final List<Rename> renames = new ArrayList<>();
        final List<Rename> blocks = new ArrayList<>();
        final Map<String,String> flat = new HashMap<>(), eggs = new HashMap<>(), ench = new HashMap<>();
        final Map<String,Integer> blockIds = new HashMap<>();
        final Map<Integer,String> ids = new HashMap<>();
        final Set<String> damage = new HashSet<>();
        Tables() {
            try (var stream = HistoricalLegacyItemFormat.class.getResourceAsStream("legacy-items.tsv")) {
                if (stream == null) throw new IOException("missing legacy item table");
                try (var reader = new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("#")) continue;
                        String[] f = line.split("\\t",-1);
                        switch (f[0]) {
                            case "R" -> renames.add(new Rename(Integer.parseInt(f[1]),f[2],f[3]));
                            case "Q" -> blocks.add(new Rename(Integer.parseInt(f[1]),f[2],f[3]));
                            case "B" -> blockIds.put(f[1],Integer.parseInt(f[2]));
                            case "F" -> flat.put(f[1],f[2]);
                            case "E" -> eggs.put(f[1],f[2]);
                            case "N" -> ench.put(f[1],f[2]);
                            case "D" -> damage.add(f[1]);
                            case "I" -> ids.put(Integer.parseInt(f[1]),f[2]);
                        }
                    }
                }
            } catch (IOException | RuntimeException failure) { throw new ExceptionInInitializerError(failure); }
        }
    }
    private static final class Holder { static final Tables DATA = new Tables(); }
    private HistoricalLegacyItemFormat() {}
    private static String str(Tag t) { return t instanceof StringTag s ? s.value() : ""; }
    private static String qualified(String s) { return s.startsWith(":") ? "minecraft" + s : s.indexOf(':') < 0 ? "minecraft:" + s : s; }
    private static int num(Tag t) { Number n = ChunkSidecarNbt.number(t); return n == null ? 0 : n.intValue(); }
    private static boolean crosses(int from,int to,int key) { return from * 10 < key && to * 10 >= key; }
    static String recordItem(int number) {
        String name = Holder.DATA.ids.get(number);
        if (name == null) return null;
        return Holder.DATA.flat.get(name + ".0");
    }
    static String earlyItemName(int number) {
        return Holder.DATA.ids.getOrDefault(number,"minecraft:air");
    }
    static boolean namedLegacyItem(String id) {
        return Holder.DATA.ids.containsValue(id);
    }
    static String flattenedItem(String name, int damage) {
        String exact = Holder.DATA.flat.get(name + "." + damage);
        return exact == null ? Holder.DATA.flat.get(name + ".0") : exact;
    }
    static int legacyBlockIndex(String name) {
        return Holder.DATA.blockIds.getOrDefault(qualified(name), 0);
    }
    /** Apply the ordered legacy block renames from the shared flattening table. */
    static String renameLegacyBlock(String id,int after,int upto) {
        String full=qualified(id),name=full;
        name=renameTable(name,after,upto,Holder.DATA.blocks);
        return name.equals(full)?id:name;
    }
    private static String renameTable(String name,int after,int upto,List<Rename> table) {
        // One rename per fix: an output of a table is not another input to that same fix.
        int applied = after;
        for (Rename rename : table) {
            if (rename.key() > applied && rename.key() <= upto && name.equals(rename.from())) {
                name = rename.to();
                applied = rename.key();
            }
        }
        return name;
    }
    private static String flatBlock(int number) {
        Tag name = HistoricalChunkPalette.legacyState(number).children().get("Name");
        return name instanceof StringTag s ? s.value() : "minecraft:air";
    }
    private static Tag blockName(Tag raw,int from,int to) {
        String name;
        if (raw instanceof StringTag s) {
            name = qualified(s.value());
            if (crosses(from,to,14514)) {
                Integer index = Holder.DATA.blockIds.get(name);
                if (index != null) {
                    String flattened = flatBlock(index);
                    if (!flattened.equals("minecraft:air") || name.equals("minecraft:air")) name = flattened;
                }
            }
        } else if (raw instanceof IntTag n && crosses(from,to,14514)) name = flatBlock(n.value());
        else return raw;
        name = renameTable(name,Math.max(14514,from*10),to*10,Holder.DATA.blocks);
        if (crosses(from,to,27000)) {
            if (name.equals("minecraft:cave_vines_head")) name = "minecraft:cave_vines";
            else if (name.equals("minecraft:cave_vines_body")) name = "minecraft:cave_vines_plant";
        }
        if (crosses(from,to,27170) && name.equals("minecraft:azalea_leaves_flowers")) name = "minecraft:flowering_azalea_leaves";
        if (crosses(from,to,36920) && name.equals("minecraft:grass")) name = "minecraft:short_grass";
        return new StringTag(name);
    }
    private static void tagFields(Map<String,Tag> m,String name,int from,int to) {
        if (!(m.get("tag") instanceof CompoundTag tag)) return;
        var t = new LinkedHashMap<>(tag.children());
        for (String key : List.of("CanDestroy","CanPlaceOn")) if (t.get(key) instanceof ListTag list) {
            var out = new ArrayList<Tag>();
            for (Tag v : ChunkSidecarNbt.elements(list)) out.add(blockName(v,from,to));
            t.put(key,ChunkSidecarNbt.mixedList(out));
        }
        if (t.get("display") instanceof CompoundTag display) {
            var d = new LinkedHashMap<>(display.children());
            if (crosses(from,to,18030) && d.get("Lore") instanceof ListTag lore) {
                var values = ChunkSidecarNbt.elements(lore);
                if (values.stream().allMatch(v -> v instanceof StringTag)) {
                    var out = new ArrayList<Tag>();
                    for (Tag v : values) out.add(new StringTag(HistoricalFlattenedEntities.textJson(((StringTag)v).value())));
                    d.put("Lore",ChunkSidecarNbt.mixedList(out));
                }
            }
            if (crosses(from,to,19480) && name.equals("minecraft:white_banner") && d.get("Name") instanceof StringTag title)
                d.put("Name",new StringTag(title.value().replace("\"translate\":\"block.minecraft.illager_banner\"",
                        "\"translate\":\"block.minecraft.ominous_banner\"")));
            t.put("display",new CompoundTag(d));
        }
        m.put("tag",new CompoundTag(t));
    }

    static CompoundTag upgrade(CompoundTag input,int from,int to) {
        if (from < 1343 || to < from || to > 3819) throw new IllegalArgumentException("outside legacy item fields");
        var m = new LinkedHashMap<>(input.children());
        String id = str(m.get("id"));
        if (id.isEmpty()) return input;
        String name = qualified(id);
        HistoricalLenientText.book(m,name,from,to);
        if (crosses(from,to,14513) && name.equals("minecraft:filled_map"))
            tagNumber(m,"map",num(m.get("Damage")));
        if (crosses(from,to,14514)) {
            int data = num(m.get("Damage"));
            String flat = Holder.DATA.flat.get(name + "." + data);
            if (flat == null) flat = Holder.DATA.flat.get(name + ".0");
            if (flat != null) { name = flat; m.put("id",new StringTag(name)); }
            if (Holder.DATA.damage.contains(qualified(id))) tagNumber(m,"Damage",data);
            m.remove("Damage");
        }
        if (crosses(from,to,14515)) {
            if (name.equals("minecraft:spawn_egg")) {
                String entity = "minecraft:wither";
                if (m.get("tag") instanceof CompoundTag tag && tag.children().get("EntityTag") instanceof CompoundTag e
                        && !e.children().containsKey("calcite:unread") && e.children().get("id") instanceof StringTag n)
                    if (HistoricalFlattenedEntities.known(qualified(n.value()),from)) entity = qualified(n.value());
                name = Holder.DATA.eggs.getOrDefault(entity,"minecraft:pig_spawn_egg");
                m.put("id",new StringTag(name));
            }
            if (m.get("tag") instanceof CompoundTag tag && tag.children().get("BlockEntityTag") instanceof CompoundTag block) {
                String kind = qualified(str(block.children().get("id")));
                String sourceItem = qualified(id);
                if (sourceItem.equals("minecraft:noteblock") || sourceItem.equals("minecraft:flower_pot")) kind = sourceItem;
                if (kind.equals("minecraft:noteblock") || kind.equals("minecraft:flower_pot")) {
                    var t = new LinkedHashMap<>(tag.children()); t.remove("BlockEntityTag"); m.put("tag",new CompoundTag(t));
                }
            }
        }
        if (crosses(from,to,14580) && m.get("tag") instanceof CompoundTag tag
                && tag.children().get("display") instanceof CompoundTag display
                && display.children().get("Name") instanceof StringTag title) {
            var d = new LinkedHashMap<>(display.children());
            d.put("Name",new StringTag(HistoricalFlattenedEntities.textJson(title.value())));
            var t = new LinkedHashMap<>(tag.children()); t.put("display",new CompoundTag(d));
            m.put("tag",new CompoundTag(t));
        }
        if (crosses(from,to,14940) && m.get("tag") instanceof CompoundTag tag) {
            var t = new LinkedHashMap<>(tag.children());
            for (String key : List.of("ench","StoredEnchantments")) {
                if (!(t.get(key) instanceof ListTag list)) continue;
                var out = new ArrayList<Tag>();
                for (Tag value : ChunkSidecarNbt.elements(list)) {
                    if (value instanceof CompoundTag e) {
                        var fields = new LinkedHashMap<>(e.children());
                        fields.put("id",new StringTag(Holder.DATA.ench.getOrDefault(Integer.toString(num(fields.get("id"))),"null")));
                        out.add(new CompoundTag(fields));
                    } else out.add(value);
                }
                if (key.equals("ench")) t.remove(key);
                t.put(key.equals("ench") ? "Enchantments" : key,ChunkSidecarNbt.mixedList(out));
            }
            m.put("tag",new CompoundTag(t));
        }
        String renamed = renameTable(name,from*10,to*10,Holder.DATA.renames);
        if (!renamed.equals(name)) {
            name = renamed;
            m.put("id",new StringTag(name));
        }
        if (crosses(from,to,27170) && name.equals("minecraft:azalea_leaves_flowers")) name = "minecraft:flowering_azalea_leaves";
        if (crosses(from,to,34380)) for (String s : Set.of("archer","prize","arms_up","skull"))
            if (name.equals("minecraft:pottery_shard_" + s)) name = "minecraft:" + s + "_pottery_shard";
        if (crosses(from,to,34470)) for (String s : Set.of("angler","archer","arms_up","blade","brewer","burn",
                "danger","explorer","friend","heart","heartbreak","howl","miner","mourner","plenty","prize",
                "sheaf","shelter","skull","snort"))
            if (name.equals("minecraft:" + s + "_pottery_shard")) name = "minecraft:" + s + "_pottery_sherd";
        if (crosses(from,to,36920) && name.equals("minecraft:grass")) name = "minecraft:short_grass";
        if (crosses(from,to,38000) && name.equals("minecraft:scute")) name = "minecraft:turtle_scute";
        tagFields(m,name,from,to);
        if (!name.equals(qualified(id))) m.put("id",new StringTag(name));
        return new CompoundTag(m);
    }
    private static void tagNumber(Map<String,Tag> m,String key,int number) {
        Tag raw = m.get("tag");
        if (raw != null && !(raw instanceof CompoundTag)) return;
        var tag = raw instanceof CompoundTag c ? new LinkedHashMap<>(c.children()) : new LinkedHashMap<String,Tag>();
        tag.put(key,new IntTag(number)); m.put("tag",new CompoundTag(tag));
    }
}
