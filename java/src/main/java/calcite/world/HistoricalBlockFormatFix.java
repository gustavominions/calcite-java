package calcite.world;

// Selected typed stages from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Selected 3818–3825 field rules for block entities and projectiles.
 * Item componentization and particle conversion remain separate stages.
 */
public final class HistoricalBlockFormatFix {
    private HistoricalBlockFormatFix() {}
    private static final Map<String,String> PATTERNS = Map.ofEntries(
            Map.entry("b","minecraft:base"),
            Map.entry("bl","minecraft:square_bottom_left"),
            Map.entry("br","minecraft:square_bottom_right"),
            Map.entry("tl","minecraft:square_top_left"),
            Map.entry("tr","minecraft:square_top_right"),
            Map.entry("bs","minecraft:stripe_bottom"),
            Map.entry("ts","minecraft:stripe_top"),
            Map.entry("ls","minecraft:stripe_left"),
            Map.entry("rs","minecraft:stripe_right"),
            Map.entry("cs","minecraft:stripe_center"),
            Map.entry("ms","minecraft:stripe_middle"),
            Map.entry("drs","minecraft:stripe_downright"),
            Map.entry("dls","minecraft:stripe_downleft"),
            Map.entry("ss","minecraft:small_stripes"),
            Map.entry("cr","minecraft:cross"),
            Map.entry("sc","minecraft:straight_cross"),
            Map.entry("bt","minecraft:triangle_bottom"),
            Map.entry("tt","minecraft:triangle_top"),
            Map.entry("bts","minecraft:triangles_bottom"),
            Map.entry("tts","minecraft:triangles_top"),
            Map.entry("ld","minecraft:diagonal_left"),
            Map.entry("rd","minecraft:diagonal_up_right"),
            Map.entry("lud","minecraft:diagonal_up_left"),
            Map.entry("rud","minecraft:diagonal_right"),
            Map.entry("mc","minecraft:circle"),
            Map.entry("mr","minecraft:rhombus"),
            Map.entry("vh","minecraft:half_vertical"),
            Map.entry("hh","minecraft:half_horizontal"),
            Map.entry("vhr","minecraft:half_vertical_right"),
            Map.entry("hhb","minecraft:half_horizontal_bottom"),
            Map.entry("bo","minecraft:border"),
            Map.entry("cbo","minecraft:curly_border"),
            Map.entry("gra","minecraft:gradient"),
            Map.entry("gru","minecraft:gradient_up"),
            Map.entry("bri","minecraft:bricks"),
            Map.entry("glb","minecraft:globe"),
            Map.entry("cre","minecraft:creeper"),
            Map.entry("sku","minecraft:skull"),
            Map.entry("flo","minecraft:flower"),
            Map.entry("moj","minecraft:mojang"),
            Map.entry("pig","minecraft:piglin"));
    private static final List<String> COLORS = List.of("white","orange","magenta","light_blue","yellow","lime","pink",
            "gray","light_gray","cyan","purple","blue","brown","green","red","black");
    private static void range(int from,int to) {
        if (from < 3814 || to > 3825 || to < from)
            throw new IllegalArgumentException("outside the selected block format stages");
    }
    private static boolean crosses(int from,int to,int key) { return from * 10 < key && to * 10 >= key; }
    private static String string(Tag t) { return t instanceof StringTag s ? s.value() : ""; }
    private static String qualified(String s) {
        return s.startsWith(":") ? "minecraft" + s : s.indexOf(':') < 0 ? "minecraft:" + s : s;
    }
    private static void rename(Map<String,Tag> m,String a,String b) {
        Tag v = m.remove(a); if (v != null) m.put(b,v);
    }
    private static void field(Map<String,Tag> m,String key,UnaryOperator<Tag> fix) {
        if (m.containsKey(key)) m.put(key,fix.apply(m.get(key)));
    }
    private static Tag list(Tag raw,UnaryOperator<Tag> fix) {
        if (!(raw instanceof ListTag l)) return raw;
        return ChunkSidecarNbt.mixedList(ChunkSidecarNbt.elements(l).stream().map(fix).toList());
    }
    private static Tag bee(Tag raw) {
        if (!(raw instanceof CompoundTag c)) return raw;
        var m = new LinkedHashMap<>(c.children());
        rename(m,"EntityData","entity_data"); rename(m,"TicksInHive","ticks_in_hive");
        rename(m,"MinOccupationTicks","min_ticks_in_hive"); return new CompoundTag(m);
    }
    private static Tag pattern(Tag raw) {
        if (!(raw instanceof CompoundTag c)) return raw;
        var m = new LinkedHashMap<>(c.children());
        if (m.containsKey("Pattern")) {
            Tag p = m.remove("Pattern");
            m.put("pattern",p instanceof StringTag s ? new StringTag(PATTERNS.getOrDefault(s.value(),s.value())) : p);
        }
        Number color = ChunkSidecarNbt.number(m.remove("Color"));
        int n = color == null ? 0 : color.intValue();
        m.put("color",new StringTag(COLORS.get(n >= 0 && n < COLORS.size() ? n : 0)));
        return new CompoundTag(m);
    }
    private static boolean validName(String name) {
        if (name.length() > 16) return false;
        for (int i = 0; i < name.length(); i++) if (name.charAt(i) <= 32 || name.charAt(i) >= 127) return false;
        return true;
    }
    /** Convert a legacy skull owner to a profile. */
    static Tag profile(Tag raw) {
        var out = new LinkedHashMap<String,Tag>();
        if (raw instanceof StringTag s) {
            if (validName(s.value())) out.put("name",s);
        } else if (raw instanceof CompoundTag c) {
            String name = string(c.children().get("Name"));
            if (validName(name)) out.put("name",new StringTag(name));
            if (c.children().containsKey("Id")) out.put("id",c.children().get("Id"));
            if (c.children().get("Properties") instanceof CompoundTag properties && !properties.children().isEmpty()) {
                var values = new ArrayList<Tag>();
                properties.children().forEach((key,value) -> {
                    if (value instanceof ListTag l) for (Tag rawValue : ChunkSidecarNbt.elements(l)) {
                        var p = new LinkedHashMap<String,Tag>();
                        p.put("name",new StringTag(key));
                        p.put("value",new StringTag(rawValue instanceof CompoundTag v ? string(v.children().get("Value")) : ""));
                        if (rawValue instanceof CompoundTag v && v.children().get("Signature") instanceof StringTag sig)
                            p.put("signature",sig);
                        values.add(new CompoundTag(p));
                    }
                });
                out.put("properties",ChunkSidecarNbt.mixedList(values));
            }
        } else out.put("name",new StringTag(""));
        return new CompoundTag(out);
    }
    static void skullOwner(Map<String,Tag> m) {
        Tag owner = m.containsKey("SkullOwner") ? m.get("SkullOwner") : m.get("ExtraType");
        if (owner != null) {
            m.remove("SkullOwner");
            m.remove("ExtraType");
            m.put("profile",profile(owner));
        }
    }

    public static CompoundTag block(CompoundTag root,String blockId,int from,int to) {
        range(from,to);
        String kind = qualified(blockId);
        var m = new LinkedHashMap<>(root.children());
        if (crosses(from,to,38180) && kind.equals("minecraft:beehive") && m.get("Bees") instanceof ListTag bees) {
            m.remove("Bees"); m.put("bees",list(bees,HistoricalBlockFormatFix::bee));
        }
        if (crosses(from,to,38181) && kind.equals("minecraft:banner") && m.containsKey("Patterns")) {
            Tag old = m.remove("Patterns");
            m.put("patterns",old instanceof ListTag ? list(old,HistoricalBlockFormatFix::pattern) : new ListTag(0,List.of()));
        }
        if (crosses(from,to,38200) && kind.equals("minecraft:skull")) skullOwner(m);
        if (kind.equals("minecraft:trial_spawner"))
            return HistoricalTrialSpawner.upgrade(new CompoundTag(m),from,to);
        return new CompoundTag(m);
    }
    private static Tag arrow(Tag raw,boolean componentize) {
        if (!(raw instanceof CompoundTag c)) return raw;
        var m = new LinkedHashMap<>(c.children());
        if (!m.containsKey("Potion") && !m.containsKey("custom_potion_effects") && !m.containsKey("Color")) return raw;
        Tag potion = m.remove("Potion"), effects = m.remove("custom_potion_effects"), color = m.remove("Color");
        Tag rawItem = m.remove("item");
        if (rawItem instanceof CompoundTag item) {
            var stack = new LinkedHashMap<>(item.children());
            var tag = stack.remove("tag") instanceof CompoundTag t
                    ? new LinkedHashMap<>(t.children()) : new LinkedHashMap<String,Tag>();
            if (potion != null) tag.put("Potion",potion);
            if (effects != null) tag.put("custom_potion_effects",effects);
            if (color != null) tag.put("CustomPotionColor",color);
            stack.put("tag",new CompoundTag(tag));
            var merged = new CompoundTag(stack);
            m.put("item",componentize ? HistoricalComponentItems.selected(merged,3818,3819,0) : merged);
        } else if (rawItem != null) m.put("item",rawItem);
        return new CompoundTag(m);
    }
    public static Tag entity(Tag raw,int from,int to) { range(from,to); return entity(raw,from,to,0); }
    private static Tag entity(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (!(raw instanceof CompoundTag c) || !(c.children().get("id") instanceof StringTag name)) return raw;
        String kind = qualified(name.value());
        if (!HistoricalEntityIds.ALL.contains(kind)) return raw;
        Tag fixed = crosses(from,to,38182) && kind.equals("minecraft:arrow")
                ? arrow(raw,crosses(from,to,38185)) : raw;
        var m = new LinkedHashMap<>(((CompoundTag)fixed).children());
        if (kind.equals("minecraft:area_effect_cloud")) HistoricalParticleFix.upgrade(m,from,to);
        if (crosses(from,to,38186) && kind.equals("minecraft:area_effect_cloud")) {
            Tag color = m.remove("Color"), effects = m.remove("effects"), potion = m.remove("Potion");
            var contents = new LinkedHashMap<String,Tag>();
            if (color != null) contents.put("custom_color",color);
            if (effects != null) contents.put("custom_effects",effects);
            if (potion != null) contents.put("potion",potion);
            if (!contents.isEmpty()) m.put("potion_contents",new CompoundTag(contents));
        }
        field(m,"Passengers",v -> list(v,x -> entity(x,from,to,depth + 1)));
        if (kind.equals("minecraft:spawner_minecart")) {
            UnaryOperator<Tag> spawn = v -> {
                if (!(v instanceof CompoundTag s)) return v;
                var d = new LinkedHashMap<>(s.children());
                field(d,"entity",x -> entity(x,from,to,depth + 1)); return new CompoundTag(d);
            };
            field(m,"SpawnData",spawn);
            field(m,"SpawnPotentials",v -> list(v,x -> {
                if (!(x instanceof CompoundTag p)) return x;
                var d = new LinkedHashMap<>(p.children()); field(d,"data",spawn); return new CompoundTag(d);
            }));
        }
        return new CompoundTag(m);
    }
}
