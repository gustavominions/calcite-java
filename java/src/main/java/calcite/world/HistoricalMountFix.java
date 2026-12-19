package calcite.world;

// Selected typed stages from pinned Calcite datafix/{fixes,util}.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/** Selected 3683–3814 entity, position, equipment and legacy item-tag stages. */
public final class HistoricalMountFix {
    private HistoricalMountFix() {}
    private static final Set<String> CHEST_MOUNTS = Set.of("minecraft:llama","minecraft:trader_llama","minecraft:donkey","minecraft:mule");
    private static final Set<String> PATROL = Set.of("minecraft:witch","minecraft:ravager","minecraft:pillager",
            "minecraft:illusioner","minecraft:evoker","minecraft:vindicator");
    private static void range(int from,int to) {
        if (from < 3568 || to > 3814 || to < from)
            throw new IllegalArgumentException("outside the selected mount and position stages");
    }
    private static boolean crosses(int from,int to,int key) { return from * 10 < key && to * 10 >= key; }
    private static String string(Tag raw,String fallback) { return raw instanceof StringTag s ? s.value() : fallback; }
    private static String qualified(String name) {
        return name.startsWith(":") ? "minecraft" + name : name.indexOf(':') < 0 ? "minecraft:" + name : name;
    }
    private static Number number(Tag value) { return ChunkSidecarNbt.number(value); }
    private static void field(Map<String,Tag> m,String key,UnaryOperator<Tag> fix) {
        if (m.containsKey(key)) m.put(key,fix.apply(m.get(key)));
    }
    private static Tag list(Tag raw,UnaryOperator<Tag> fix) {
        if (!(raw instanceof ListTag values)) return raw;
        return ChunkSidecarNbt.mixedList(ChunkSidecarNbt.elements(values).stream().map(fix).toList());
    }
    /** Convert a legacy XYZ compound to an int array when all three numbers exist. */
    static Tag position(Tag raw) {
        if (!(raw instanceof CompoundTag c)) return raw;
        Number x = number(c.children().get("X")), y = number(c.children().get("Y")), z = number(c.children().get("Z"));
        return x == null || y == null || z == null ? raw : new IntArrayTag(new int[]{x.intValue(),y.intValue(),z.intValue()});
    }
    private static void position(Map<String,Tag> m,String old,String name) {
        Tag v = m.remove(old);
        if (v != null) m.put(name,position(v));
    }
    private static String jump(String name) {
        return qualified(name).equals("minecraft:horse.jump_strength") ? "minecraft:generic.jump_strength" : name;
    }
    private static Tag named(Tag raw,String key,UnaryOperator<String> fix) {
        if (!(raw instanceof CompoundTag c) || !(c.children().get(key) instanceof StringTag name)) return raw;
        var m = new LinkedHashMap<>(c.children());
        m.put(key,new StringTag(fix.apply(name.value()))); return new CompoundTag(m);
    }
    private static void jumpAttributes(Map<String,Tag> m) {
        field(m,"Attributes",v -> list(v,x -> named(x,"Name",HistoricalMountFix::jump)));
    }

    public static Tag entity(Tag raw,int from,int to) {
        range(from,to);
        return entity(raw,from,to,0);
    }
    private static Tag entity(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (!(raw instanceof CompoundTag e) || !(e.children().get("id") instanceof StringTag name)) return raw;
        String kind = qualified(name.value());
        if (!HistoricalEntityIds.ALL.contains(kind)) return raw;
        var m = new LinkedHashMap<>(e.children());
        if (crosses(from,to,36830) && kind.equals("minecraft:tnt")) {
            m.put("block_state",new CompoundTag(Map.of("Name",new StringTag("minecraft:tnt"))));
            if (m.containsKey("Fuse")) m.put("fuse",m.get("Fuse"));
        }
        if (crosses(from,to,36850)) {
            if (kind.equals("minecraft:arrow") || kind.equals("minecraft:spectral_arrow")) {
                String potion = string(m.get("Potion"),"minecraft:empty");
                String item = kind.equals("minecraft:spectral_arrow") ? kind :
                        potion.equals("minecraft:empty") ? kind : "minecraft:tipped_arrow";
                m.put("item",new CompoundTag(Map.of("id",new StringTag(item),"Count",new IntTag(1))));
            } else if (kind.equals("minecraft:trident") && m.containsKey("Trident")) {
                m.put("item",m.remove("Trident"));
            }
        }
        if (crosses(from,to,38080) && kind.equals("minecraft:horse")) armor(m,"ArmorItem",true);
        if (crosses(from,to,38081) && kind.equals("minecraft:llama")) armor(m,"DecorItem",false);
        if (crosses(from,to,38082) && kind.equals("minecraft:trader_llama")) armor(m,"DecorItem",false);
        if (crosses(from,to,38090) && CHEST_MOUNTS.contains(kind))
            field(m,"Items",v -> list(v,x -> {
                if (!(x instanceof CompoundTag c) || !c.children().containsKey("Slot")) return x;
                var s = new LinkedHashMap<>(c.children());
                Number n = number(s.get("Slot"));
                s.put("Slot",new ByteTag((byte)((n == null ? 2 : n.intValue()) - 2)));
                return new CompoundTag(s);
            }));
        if (crosses(from,to,38120) && kind.equals("minecraft:wolf")) wolf(m);
        if (crosses(from,to,38130)) {
            if (kind.equals("minecraft:bee")) { position(m,"HivePos","hive_pos"); position(m,"FlowerPos","flower_pos"); }
            else if (kind.equals("minecraft:end_crystal")) position(m,"BeamTarget","beam_target");
            else if (kind.equals("minecraft:wandering_trader")) position(m,"WanderTarget","wander_target");
            else if (PATROL.contains(kind)) position(m,"PatrolTarget","patrol_target");
            position(m,"Leash","leash");
        }
        if (crosses(from,to,38140)) jumpAttributes(m);
        field(m,"Passengers",v -> list(v,x -> entity(x,from,to,depth + 1)));
        if (kind.equals("minecraft:spawner_minecart")) spawner(m,from,to,depth + 1);
        return new CompoundTag(m);
    }
    private static void armor(Map<String,Tag> m,String key,boolean clear) {
        Tag value = m.remove(key);
        if (value == null) return;
        if (clear) {
            field(m,"ArmorItems",v -> replace(v,2,new CompoundTag(Map.of())));
            field(m,"ArmorDropChances",v -> replace(v,2,new FloatTag(0.085f)));
        }
        m.put("body_armor_item",value); m.put("body_armor_drop_chance",new FloatTag(2));
    }
    private static Tag replace(Tag raw,int index,Tag replacement) {
        if (!(raw instanceof ListTag l)) return raw;
        var values = new ArrayList<>(ChunkSidecarNbt.elements(l));
        if (values.size() > index) values.set(index,replacement);
        return ChunkSidecarNbt.mixedList(values);
    }
    private static void wolf(Map<String,Tag> m) {
        if (!m.containsKey("Attributes")) return;
        boolean[] changed = {false};
        field(m,"Attributes",v -> {
            if (!(v instanceof ListTag l)) return new ListTag(0,List.of());
            return list(l,x -> {
                if (!(x instanceof CompoundTag a)) return x;
                var attr = new LinkedHashMap<>(a.children());
                Number base = number(attr.get("Base"));
                if (qualified(string(attr.get("Name"),"")).equals("minecraft:generic.max_health")
                        && base != null && base.doubleValue() == 20) {
                    attr.put("Base",new DoubleTag(40)); changed[0] = true;
                }
                return new CompoundTag(attr);
            });
        });
        if (changed[0] && m.containsKey("Health")) {
            Number n = number(m.get("Health"));
            m.put("Health",new FloatTag((n == null ? 0 : n.floatValue()) * 2));
        }
    }
    private static void spawner(Map<String,Tag> m,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical spawner tree exceeds depth budget");
        UnaryOperator<Tag> data = v -> {
            if (!(v instanceof CompoundTag c)) return v;
            var d = new LinkedHashMap<>(c.children());
            field(d,"entity",x -> entity(x,from,to,depth + 1)); return new CompoundTag(d);
        };
        field(m,"SpawnData",data);
        field(m,"SpawnPotentials",v -> list(v,x -> {
            if (!(x instanceof CompoundTag c)) return x;
            var p = new LinkedHashMap<>(c.children());
            field(p,"data",data); return new CompoundTag(p);
        }));
    }
    public static CompoundTag block(CompoundTag input,String id,int from,int to) {
        range(from,to);
        var m = new LinkedHashMap<>(input.children());
        String kind = qualified(id);
        if (kind.equals("minecraft:mob_spawner")) spawner(m,from,to,0);
        if (crosses(from,to,38130)) {
            if (kind.equals("minecraft:beehive")) position(m,"FlowerPos","flower_pos");
            if (kind.equals("minecraft:end_gateway")) position(m,"ExitPortal","exit_portal");
        }
        return new CompoundTag(m);
    }
    public static CompoundTag player(CompoundTag input,int from,int to) {
        range(from,to);
        var m = new LinkedHashMap<>(input.children());
        if (crosses(from,to,38140)) jumpAttributes(m);
        return new CompoundTag(m);
    }
    public static CompoundTag item(CompoundTag input,int from,int to) {
        range(from,to);
        if (!(input.children().get("tag") instanceof CompoundTag tag)) return input;
        var t = new LinkedHashMap<>(tag.children());
        if (crosses(from,to,38030)) for (String key : List.of("Enchantments","StoredEnchantments"))
            field(t,key,v -> list(v,x -> named(x,"id",id -> qualified(id).equals("minecraft:sweeping")
                    ? "minecraft:sweeping_edge" : id)));
        if (crosses(from,to,38130) && qualified(string(input.children().get("id"),"")).equals("minecraft:compass"))
            field(t,"LodestonePos",HistoricalMountFix::position);
        if (crosses(from,to,38140))
            field(t,"AttributeModifiers",v -> list(v,x -> named(x,"AttributeName",HistoricalMountFix::jump)));
        var m = new LinkedHashMap<>(input.children());
        m.put("tag",new CompoundTag(t)); return new CompoundTag(m);
    }
}
