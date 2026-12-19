package calcite.world;

// Selected typed stages from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.function.UnaryOperator;

/**
 * Selected 3322–3568 effect, sign and block-entity field fixes.
 * Item stacks nested in records remain the caller's responsibility.
 */
public final class HistoricalEffectsFix {
    private HistoricalEffectsFix() {}
    private static final List<String> EFFECTS = List.of("speed","slowness","haste","mining_fatigue","strength",
            "instant_health","instant_damage","jump_boost","nausea","regeneration","resistance","fire_resistance",
            "water_breathing","invisibility","blindness","night_vision","hunger","weakness","poison","wither",
            "health_boost","absorption","saturation","glowing","levitation","luck","unluck","slow_falling",
            "conduit_power","dolphins_grace","bad_omen","hero_of_the_village","darkness");
    private static final Set<String> POTIONS = Set.of("minecraft:potion","minecraft:splash_potion",
            "minecraft:lingering_potion","minecraft:tipped_arrow");
    private static final StringTag EMPTY_TEXT = new StringTag("{\"text\":\"\"}");

    private static void range(int from,int to) {
        if (from < 3209 || to > 3568 || to < from)
            throw new IllegalArgumentException("outside the selected effects and signs stages");
    }
    // Fix keys have a subversion digit. A target version includes keys through target * 10.
    private static boolean crosses(int from,int to,int key) { return from * 10 < key && to * 10 >= key; }
    private static String qualified(String name) {
        return name.startsWith(":") ? "minecraft" + name : name.indexOf(':') < 0 ? "minecraft:" + name : name;
    }
    private static String string(Tag raw) { return raw instanceof StringTag s ? s.value() : ""; }
    private static void rename(Map<String,Tag> m,String a,String b) {
        Tag value = m.remove(a);
        if (value != null) m.put(b,value);
    }
    private static void field(Map<String,Tag> m,String key,UnaryOperator<Tag> fix) {
        if (m.containsKey(key)) m.put(key,fix.apply(m.get(key)));
    }
    private static Tag list(Tag raw,UnaryOperator<Tag> fix) {
        var values = ChunkSidecarNbt.elements(raw);
        return values == null ? raw : ChunkSidecarNbt.mixedList(values.stream().map(fix).toList());
    }
    private static int integer(Tag raw,int fallback) {
        Number n = ChunkSidecarNbt.number(raw);
        return n == null ? fallback : n.intValue();
    }
    private static void effectId(Map<String,Tag> m,String old,String name) {
        if (!m.containsKey(old)) return;
        int n = integer(m.remove(old),0);
        if (n >= 1 && n <= EFFECTS.size()) m.put(name,new StringTag("minecraft:" + EFFECTS.get(n - 1)));
    }
    private static Tag duration(Tag raw) {
        if (!(raw instanceof CompoundTag effect)) return raw;
        var e = new LinkedHashMap<>(effect.children());
        if (e.get("FactorCalculationData") instanceof CompoundTag data) {
            var d = new LinkedHashMap<>(data.children());
            int time = integer(d.remove("effect_changed_timestamp"),-1);
            d.put("ticks_active",new IntTag(time - integer(e.get("Duration"),-1)));
            e.put("FactorCalculationData",new CompoundTag(d));
        }
        return new CompoundTag(e);
    }
    private static void durations(Map<String,Tag> m,String key) {
        if (!m.containsKey(key)) return;
        var values = ChunkSidecarNbt.elements(m.get(key));
        m.put(key,ChunkSidecarNbt.mixedList(values == null ? List.of() : values.stream().map(HistoricalEffectsFix::duration).toList()));
    }
    private static Tag effect(Tag raw,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical effect tree exceeds depth budget");
        if (!(raw instanceof CompoundTag value)) return raw;
        var e = new LinkedHashMap<>(value.children());
        effectId(e,"Id","id");
        rename(e,"Ambient","ambient"); rename(e,"Amplifier","amplifier"); rename(e,"Duration","duration");
        rename(e,"ShowParticles","show_particles"); rename(e,"ShowIcon","show_icon");
        if (e.containsKey("HiddenEffect")) e.put("hidden_effect",effect(e.remove("HiddenEffect"),depth + 1));
        return new CompoundTag(e);
    }
    private static void effects(Map<String,Tag> m,String old,String name) {
        if (!m.containsKey(old)) return;
        var values = ChunkSidecarNbt.elements(m.remove(old));
        if (values != null) m.put(name,ChunkSidecarNbt.mixedList(values.stream().map(v -> effect(v,0)).toList()));
    }
    private static void living(Map<String,Tag> m,String kind,int from,int to,boolean player) {
        if (crosses(from,to,33220))
            for (String key : List.of("Effects","ActiveEffects","CustomPotionEffects")) durations(m,key);
        if (!crosses(from,to,35680)) return;
        if (!player && kind.equals("minecraft:mooshroom")) {
            var stew = new LinkedHashMap<String,Tag>();
            if (m.containsKey("EffectId")) {
                var holder = new LinkedHashMap<String,Tag>();
                holder.put("EffectId",m.remove("EffectId")); effectId(holder,"EffectId","id"); stew.putAll(holder);
            }
            if (m.containsKey("EffectDuration")) stew.put("duration",m.remove("EffectDuration"));
            if (!stew.isEmpty()) m.put("stew_effects",ChunkSidecarNbt.mixedList(List.of(new CompoundTag(stew))));
        } else if (!player && kind.equals("minecraft:arrow")) effects(m,"CustomPotionEffects","custom_potion_effects");
        else if (!player && kind.equals("minecraft:area_effect_cloud")) effects(m,"Effects","effects");
        effects(m,"ActiveEffects","active_effects");
    }

    /** Player-owned effects only. */
    public static CompoundTag player(CompoundTag root,int from,int to) {
        range(from,to);
        var m = new LinkedHashMap<>(root.children());
        living(m,"minecraft:player",from,to,true);
        return new CompoundTag(m);
    }
    /** Entity effects, passengers and spawner entities. */
    public static Tag entity(Tag raw,int from,int to) {
        range(from,to);
        return entity(raw,from,to,0);
    }
    private static Tag entity(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (!(raw instanceof CompoundTag value) || !(value.children().get("id") instanceof StringTag name)) return raw;
        String kind = qualified(name.value());
        if (!HistoricalEntityIds.ALL.contains(kind)) return raw;
        var m = new LinkedHashMap<>(value.children());
        living(m,kind,from,to,false);
        field(m,"Passengers",v -> list(v,x -> entity(x,from,to,depth + 1)));
        if (kind.equals("minecraft:spawner_minecart")) spawner(m,from,to,depth + 1);
        return new CompoundTag(m);
    }
    private static void spawner(Map<String,Tag> m,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical spawner tree exceeds depth budget");
        field(m,"SpawnData",v -> spawnData(v,from,to,depth));
        field(m,"SpawnPotentials",v -> list(v,x -> {
            if (!(x instanceof CompoundTag e)) return x;
            var p = new LinkedHashMap<>(e.children());
            field(p,"data",d -> spawnData(d,from,to,depth));
            return new CompoundTag(p);
        }));
    }
    private static Tag spawnData(Tag raw,int from,int to,int depth) {
        if (!(raw instanceof CompoundTag c)) return raw;
        var d = new LinkedHashMap<>(c.children());
        field(d,"entity",v -> entity(v,from,to,depth + 1));
        return new CompoundTag(d);
    }

    /** Block fields, including sign text migration and brushable block renaming. */
    public static CompoundTag block(CompoundTag root,String blockId,int from,int to) {
        range(from,to);
        String kind = qualified(blockId);
        var m = new LinkedHashMap<>(root.children());
        if (kind.equals("minecraft:mob_spawner")) spawner(m,from,to,0);
        if (crosses(from,to,34380)) {
            if (kind.equals("minecraft:suspicious_sand")) {
                kind = "minecraft:brushable_block"; m.put("id",new StringTag(kind));
            }
            if (kind.equals("minecraft:brushable_block")) {
                rename(m,"loot_table","LootTable"); rename(m,"loot_table_seed","LootTableSeed");
            }
        }
        boolean sign = kind.equals("minecraft:sign"), hanging = kind.equals("minecraft:hanging_sign");
        if (crosses(from,to,34390) && sign || crosses(from,to,34391) && hanging) doubleSided(m);
        if (crosses(from,to,34480) && kind.equals("minecraft:decorated_pot")) {
            if (m.containsKey("shards")) rename(m,"shards","sherds");
            else if (m.containsKey("sherds")) m.put("calcite:untyped",new ByteTag((byte)1));
        }
        if (crosses(from,to,35640) && sign || crosses(from,to,35641) && hanging) {
            Number correct = ChunkSidecarNbt.number(m.get("_filtered_correct"));
            if (correct != null && correct.doubleValue() != 0) m.remove("_filtered_correct");
            else {
                for (String side : List.of("front_text","back_text")) field(m,side,HistoricalEffectsFix::filtered);
                legacySignFields(m);
            }
        }
        if (crosses(from,to,35680) && kind.equals("minecraft:beacon")) {
            effectId(m,"Primary","primary_effect"); effectId(m,"Secondary","secondary_effect");
        }
        return new CompoundTag(m);
    }
    private static void legacySignFields(Map<String,Tag> m) {
        for (int i = 1; i <= 4; i++) { m.remove("Text" + i); m.remove("FilteredText" + i); }
        m.remove("Color"); m.remove("GlowingText");
    }
    private static void doubleSided(Map<String,Tag> m) {
        var lines = new ArrayList<Tag>(); var filtered = new ArrayList<Tag>();
        boolean any = false;
        for (int i = 1; i <= 4; i++) {
            Tag line = m.getOrDefault("Text" + i,EMPTY_TEXT); lines.add(line);
            any |= m.containsKey("FilteredText" + i);
            filtered.add(m.getOrDefault("FilteredText" + i,line));
        }
        var front = new LinkedHashMap<String,Tag>();
        front.put("messages",ChunkSidecarNbt.mixedList(lines));
        front.put("color",m.getOrDefault("Color",new StringTag("black")));
        front.put("has_glowing_text",m.getOrDefault("GlowingText",new ByteTag((byte)0)));
        if (any) front.put("filtered_messages",ChunkSidecarNbt.mixedList(filtered));
        m.put("front_text",new CompoundTag(front));
        m.put("back_text",new CompoundTag(Map.of("messages",ChunkSidecarNbt.mixedList(List.of(EMPTY_TEXT,EMPTY_TEXT,EMPTY_TEXT,EMPTY_TEXT)),
                "color",new StringTag("black"),"has_glowing_text",new ByteTag((byte)0))));
        m.put("is_waxed",new ByteTag((byte)0)); m.put("_filtered_correct",new ByteTag((byte)1));
        legacySignFields(m);
    }
    private static Tag filtered(Tag raw) {
        if (!(raw instanceof CompoundTag c) || !(c.children().get("filtered_messages") instanceof ListTag filtered)) return raw;
        var m = new LinkedHashMap<>(c.children());
        var lines = m.get("messages") instanceof ListTag l ? ChunkSidecarNbt.elements(l) : List.<Tag>of();
        var fixed = new ArrayList<Tag>(); var values = ChunkSidecarNbt.elements(filtered);
        for (int i = 0; i < values.size(); i++)
            fixed.add(EMPTY_TEXT.equals(values.get(i)) ? i < lines.size() ? lines.get(i) : EMPTY_TEXT : values.get(i));
        if (fixed.equals(lines)) m.remove("filtered_messages");
        else m.put("filtered_messages",ChunkSidecarNbt.mixedList(fixed));
        return new CompoundTag(m);
    }
    /** Legacy item stack effects, before componentization. */
    public static CompoundTag item(CompoundTag root,int from,int to) {
        range(from,to);
        String kind = qualified(string(root.children().get("id")));
        if (!(root.children().get("tag") instanceof CompoundTag tag)) return root;
        var t = new LinkedHashMap<>(tag.children());
        if (POTIONS.contains(kind) && crosses(from,to,33220)) durations(t,"CustomPotionEffects");
        if (crosses(from,to,35680)) {
            if (POTIONS.contains(kind)) effects(t,"CustomPotionEffects","custom_potion_effects");
            else if (kind.equals("minecraft:suspicious_stew") && t.containsKey("Effects")) {
                var entries = ChunkSidecarNbt.elements(t.remove("Effects"));
                if (entries != null) t.put("effects",ChunkSidecarNbt.mixedList(entries.stream().map(v -> {
                    if (!(v instanceof CompoundTag c)) return v;
                    var e = new LinkedHashMap<>(c.children());
                    effectId(e,"EffectId","id"); rename(e,"EffectDuration","duration");
                    return (Tag)new CompoundTag(e);
                }).toList()));
            }
        }
        var fields = new LinkedHashMap<>(root.children());
        fields.put("tag",new CompoundTag(t)); return new CompoundTag(fields);
    }
}
