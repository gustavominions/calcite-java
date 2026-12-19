package calcite.world;

// Selected entity field fixes from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Entity field stages after componentization. Item stacks remain a separate typed operation. */
public final class HistoricalEntityFormatStages {
    private HistoricalEntityFormatStages() {}
    private static final Set<String> WOODS = Set.of("spruce","birch","jungle","acacia","cherry","dark_oak","mangrove");
    private static final Set<String> PATROLLERS = Set.of("minecraft:witch","minecraft:ravager","minecraft:pillager",
            "minecraft:illusioner","minecraft:evoker","minecraft:vindicator");
    private static final Set<String> TRADERS = Set.of("minecraft:villager","minecraft:wandering_trader","minecraft:zombie_villager");

    public static Tag entity(Tag raw,int from,int to) {
        if (from < 3825 || to < from || to > 4769) throw new IllegalArgumentException("outside entity format stages");
        return tree(raw,from,to,0);
    }

    private static boolean crosses(int from,int to,int version) { return from < version && to >= version; }
    private static String string(Tag raw) { return raw instanceof StringTag s ? s.value() : ""; }
    private static String qualified(String s) {
        return s.startsWith(":") ? "minecraft" + s : s.indexOf(':') < 0 ? "minecraft:" + s : s;
    }
    private static void rename(Map<String,Tag> m,String old,String next) {
        Tag value = m.remove(old);
        if (value != null) m.put(next,value);
    }

    private static Tag tree(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (!(raw instanceof CompoundTag entity) || !(entity.children().get("id") instanceof StringTag id)) return raw;
        String kind = qualified(id.value());
        if (!HistoricalEntityIds.ALL.contains(kind) && !Set.of("minecraft:boat","minecraft:chest_boat","minecraft:potion").contains(kind))
            return raw;
        var m = new LinkedHashMap<>(fields(entity,kind,from,to).children());
        if (m.get("Passengers") instanceof ListTag list) {
            var out = new ArrayList<Tag>();
            for (Tag passenger : ChunkSidecarNbt.elements(list)) out.add(tree(passenger,from,to,depth + 1));
            m.put("Passengers",ChunkSidecarNbt.mixedList(out));
        }
        if (kind.equals("minecraft:spawner_minecart")) {
            if (m.get("SpawnData") instanceof CompoundTag spawn) m.put("SpawnData",spawn(spawn,from,to,depth));
            if (m.get("SpawnPotentials") instanceof ListTag list) {
                var out = new ArrayList<Tag>();
                for (Tag entry : ChunkSidecarNbt.elements(list)) {
                    if (entry instanceof CompoundTag c && c.children().get("data") instanceof CompoundTag data) {
                        var e = new LinkedHashMap<>(c.children());
                        e.put("data",spawn(data,from,to,depth)); out.add(new CompoundTag(e));
                    } else out.add(entry);
                }
                m.put("SpawnPotentials",ChunkSidecarNbt.mixedList(out));
            }
        }
        return new CompoundTag(m);
    }

    private static CompoundTag spawn(CompoundTag raw,int from,int to,int depth) {
        var s = new LinkedHashMap<>(raw.children());
        if (s.containsKey("entity")) s.put("entity",tree(s.get("entity"),from,to,depth + 1));
        return new CompoundTag(s);
    }

    /** Applies only the record's own fields. The caller owns all nested typed records. */
    static CompoundTag fields(CompoundTag root,String kind,int from,int to) {
        kind = qualified(kind);
        var m = new LinkedHashMap<>(HistoricalAttributeFix.upgrade(root,kind,from,to).children());
        if (crosses(from,to,3828) && TRADERS.contains(kind) && m.get("Offers") instanceof CompoundTag offers
                && offers.children().get("Recipes") instanceof ListTag recipes) {
            var o = new LinkedHashMap<>(offers.children());
            var out = new ArrayList<Tag>();
            for (Tag recipe : ChunkSidecarNbt.elements(recipes)) {
                if (recipe instanceof CompoundTag trade) {
                    var t = new LinkedHashMap<>(trade.children());
                    Tag buy = t.get("buyB");
                    if (!(buy instanceof CompoundTag b) || qualified(string(b.children().getOrDefault("id",new StringTag("air")))).equals("minecraft:air")
                            || integer(b.children().get("count")) == 0) t.remove("buyB");
                    out.add(new CompoundTag(t));
                } else out.add(recipe);
            }
            o.put("Recipes",ChunkSidecarNbt.mixedList(out)); m.put("Offers",new CompoundTag(o));
        }
        if (crosses(from,to,4067) && (kind.equals("minecraft:boat") || kind.equals("minecraft:chest_boat"))) {
            String wood = string(m.get("Type"));
            boolean chest = kind.equals("minecraft:chest_boat");
            String id = wood.equals("bamboo") ? (chest ? "minecraft:bamboo_chest_raft" : "minecraft:bamboo_raft")
                    : "minecraft:" + (WOODS.contains(wood) ? wood : "oak") + (chest ? "_chest_boat" : "_boat");
            m.put("id",new StringTag(id));
            kind = id;
        }
        if (crosses(from,to,4081) && kind.equals("minecraft:salmon") && !string(m.get("type")).equals("large"))
            m.put("type",new StringTag("medium"));
        if (crosses(from,to,4173) && kind.equals("minecraft:tnt_minecart")) rename(m,"TNTFuse","fuse");
        if (crosses(from,to,4296) && kind.equals("minecraft:area_effect_cloud"))
            m.put("potion_duration_scale",new FloatTag(0.25f));
        CompoundTag equipped = HistoricalEquipmentFix.entity(new CompoundTag(m),kind,from,to,java.util.function.UnaryOperator.identity());
        m = new LinkedHashMap<>(equipped.children());
        if (crosses(from,to,4303) && m.containsKey("FallDistance")) {
            Number n = ChunkSidecarNbt.number(m.remove("FallDistance"));
            m.put("fall_distance",new DoubleTag(n == null ? 0 : n.floatValue()));
        }
        if (crosses(from,to,4306) && kind.equals("minecraft:potion")) {
            String item = m.get("Item") instanceof CompoundTag c ? qualified(string(c.children().get("id"))) : "";
            m.put("id",new StringTag(item.equals("minecraft:lingering_potion") ? item : "minecraft:splash_potion"));
        }
        if (crosses(from,to,4314)) {
            inline(m,"SleepingX","SleepingY","SleepingZ","sleeping_pos");
            switch (kind) {
                case "minecraft:vex" -> { rename(m,"LifeTicks","life_ticks"); inline(m,"BoundX","BoundY","BoundZ","bound_pos"); }
                case "minecraft:phantom" -> { rename(m,"Size","size"); inline(m,"AX","AY","AZ","anchor_pos"); }
                case "minecraft:turtle" -> {
                    m.remove("TravelPosX"); m.remove("TravelPosY"); m.remove("TravelPosZ");
                    inline(m,"HomePosX","HomePosY","HomePosZ","home_pos"); rename(m,"HasEgg","has_egg");
                }
                case "minecraft:item_frame","minecraft:glow_item_frame","minecraft:painting","minecraft:leash_knot" ->
                        inline(m,"TileX","TileY","TileZ","block_pos");
                default -> { }
            }
        }
        if (crosses(from,to,4420) && kind.equals("minecraft:area_effect_cloud")
                && m.get("Particle") instanceof CompoundTag particle)
            m.put("custom_particle",particle);
        if(kind.equals("minecraft:area_effect_cloud")&&to*10>=38184)
            HistoricalParticleFix.blockState(m,to>=4420?"custom_particle":"Particle",Math.max(from*10,38184),to*10);
        if (crosses(from,to,4424) && m.get("locator_bar_icon") instanceof CompoundTag icon) {
            var i = new LinkedHashMap<>(icon.children()); i.put("style",new StringTag("minecraft:default"));
            m.put("locator_bar_icon",new CompoundTag(i));
        }
        if (crosses(from,to,4535) && kind.equals("minecraft:copper_golem") && m.containsKey("weather_state")) {
            int n = integer(m.remove("weather_state"));
            String[] weather = {"unaffected","exposed","weathered","oxidized"};
            m.put("weather_state",new StringTag(weather[n >= 1 && n <= 3 ? n : 0]));
        }
        if (crosses(from,to,4763) && (kind.equals("minecraft:villager") || kind.equals("minecraft:zombie_villager")))
            m.put("VillagerDataFinalized",new ByteTag((byte)1));
        return new CompoundTag(m);
    }

    private static int integer(Tag raw) {
        Number n = ChunkSidecarNbt.number(raw); return n == null ? 0 : n.intValue();
    }
    private static void inline(Map<String,Tag> m,String x,String y,String z,String key) {
        Number a = ChunkSidecarNbt.number(m.get(x)), b = ChunkSidecarNbt.number(m.get(y)), c = ChunkSidecarNbt.number(m.get(z));
        if (a == null || b == null || c == null) return;
        m.remove(x); m.remove(y); m.remove(z);
        m.put(key,new IntArrayTag(new int[]{a.intValue(),b.intValue(),c.intValue()}));
    }
}
