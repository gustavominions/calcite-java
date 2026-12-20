package calcite.world;

// Typed paths from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/** Entity, block-entity and item paths from 3819 through 4769. */
public final class HistoricalTypedTrees {
    private HistoricalTypedTrees() {}
    private static final Set<String> INVENTORIES = Set.of("minecraft:villager","minecraft:wandering_trader",
            "minecraft:pillager","minecraft:piglin","minecraft:allay");
    private static final Set<String> CARRIED = Set.of("minecraft:chest_minecart","minecraft:hopper_minecart",
            "minecraft:llama","minecraft:trader_llama","minecraft:donkey","minecraft:mule","minecraft:chest_boat");
    private static final Set<String> SINGLE = Set.of("minecraft:item","minecraft:item_frame","minecraft:glow_item_frame",
            "minecraft:potion","minecraft:splash_potion","minecraft:lingering_potion","minecraft:snowball",
            "minecraft:egg","minecraft:ender_pearl","minecraft:experience_bottle","minecraft:eye_of_ender",
            "minecraft:fireball","minecraft:small_fireball","minecraft:ice_ball");
    private static final Set<String> CONTAINERS = Set.of("minecraft:furnace","minecraft:chest","minecraft:trapped_chest",
            "minecraft:dispenser","minecraft:dropper","minecraft:brewing_stand","minecraft:hopper","minecraft:shulker_box",
            "minecraft:barrel","minecraft:smoker","minecraft:blast_furnace","minecraft:campfire",
            "minecraft:chiseled_bookshelf","minecraft:crafter","minecraft:shelf");
    private static final Set<String> NAMEABLE = Set.of("minecraft:beacon","minecraft:banner","minecraft:brewing_stand",
            "minecraft:chest","minecraft:trapped_chest","minecraft:dispenser","minecraft:dropper","minecraft:enchanting_table",
            "minecraft:furnace","minecraft:hopper","minecraft:shulker_box","minecraft:barrel","minecraft:smoker",
            "minecraft:blast_furnace","minecraft:campfire","minecraft:crafter");
    static boolean nameableBlock(String kind) { return NAMEABLE.contains(kind); }
    private static final Set<String> TRADERS = Set.of("minecraft:villager","minecraft:wandering_trader","minecraft:zombie_villager");
    private static final String[] SLOTS = {"mainhand","offhand","feet","legs","chest","head","body","saddle"};

    public static Tag entity(Tag raw,int from,int to) { range(from,to); return entity(raw,from,to,0); }
    public static Tag block(Tag raw,int from,int to) { range(from,to); return block(raw,from,to,0); }
    private static void range(int from,int to) {
        if (from < 3819 || to < from || to > 4769) throw new IllegalArgumentException("outside typed tree stages");
    }
    private static String string(Tag t) { return t instanceof StringTag s ? s.value() : ""; }
    private static String qualified(String s) {
        return s.startsWith(":") ? "minecraft" + s : s.indexOf(':') < 0 ? "minecraft:" + s : s;
    }
    private static String id(Map<String,Tag> m) { return qualified(string(m.get("id"))); }
    static boolean readsEntity(Tag raw) {
        if (!(raw instanceof CompoundTag c) || !(c.children().get("id") instanceof StringTag)
                || c.children().containsKey("calcite:unread")) return false;
        String kind = id(c.children());
        return HistoricalEntityIds.ALL.contains(kind) || Set.of("minecraft:boat","minecraft:chest_boat","minecraft:potion").contains(kind);
    }
    private static boolean crosses(int from,int to,int v) { return from < v && to >= v; }
    private static int number(Tag t) { Number n = ChunkSidecarNbt.number(t); return n == null ? 0 : n.intValue(); }
    private static void field(Map<String,Tag> m,String key,UnaryOperator<Tag> fn) {
        if (m.containsKey(key)) m.put(key,fn.apply(m.get(key)));
    }
    private static Tag compound(Tag t,UnaryOperator<Map<String,Tag>> fn) {
        return t instanceof CompoundTag c ? new CompoundTag(fn.apply(new LinkedHashMap<>(c.children()))) : t;
    }
    private static Tag list(Tag t,UnaryOperator<Tag> fn) {
        if (!(t instanceof ListTag l)) return t;
        var out = new ArrayList<Tag>();
        for (Tag e : ChunkSidecarNbt.elements(l)) out.add(fn.apply(e));
        return ChunkSidecarNbt.mixedList(out);
    }
    private static Tag item(Tag t,int from,int to) {
        return t instanceof CompoundTag c ? HistoricalComponentItems.selectedStages(c,from,to) : t;
    }
    private static void rename(Map<String,Tag> m,String a,String b) {
        Tag v = m.remove(a); if (v != null) m.put(b,v);
    }

    static Tag entity(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical typed tree exceeds depth budget");
        if (!readsEntity(raw) || !(raw instanceof CompoundTag c)) return raw;
        String kind = id(c.children());
        // Saddle conversion changes which field is typed at 4300. Visit each schema in order.
        if (from < 4300 && to > 4300)
            return entity(entity(raw,from,4300,depth + 1),4300,to,depth + 1);
        // Read the old hand and armor stacks before the equipment schema moves them.
        if (from < 4301 && to > 4301)
            return entity(entity(raw,from,4301,depth + 1),4301,to,depth + 1);
        if (from < 3938 && to > 3938)
            return entity(entity(raw,from,3938,depth + 1),3938,to,depth + 1);
        var m = new LinkedHashMap<>(c.children());
        if (from < 4300) {
            visitEntityItems(m,kind,from,to,depth);
            m = new LinkedHashMap<>(HistoricalEntityFormatStages.fields(new CompoundTag(m),kind,from,to).children());
        } else {
            m = new LinkedHashMap<>(HistoricalEntityFormatStages.fields(c,kind,from,to).children());
            kind = id(m);
            visitEntityItems(m,kind,from,to,depth);
        }
        HistoricalItemText.entityFields(m,kind,from,to);
        field(m,"Passengers",v -> {
            if (!(v instanceof ListTag passengers) || !ChunkSidecarNbt.elements(passengers).stream().allMatch(HistoricalTypedTrees::readsEntity))
                return v;
            return list(v,e -> entity(e,from,to,depth + 1));
        });
        if (kind.equals("minecraft:falling_block")) field(m,"TileEntityData",v -> block(v,from,to,depth + 1));
        if (kind.equals("minecraft:spawner_minecart")) spawnFields(m,"SpawnData","SpawnPotentials",from,to,depth);
        return new CompoundTag(m);
    }

    private static void visitEntityItems(Map<String,Tag> m,String kind,int from,int to,int depth) {
        if (from >= 4301) {
            field(m,"equipment",v -> compound(v,slots -> {
                for (String slot : SLOTS) field(slots,slot,x -> item(x,from,to));
                return slots;
            }));
        } else {
            for (String key : Set.of("ArmorItems","HandItems")) field(m,key,v -> list(v,x -> item(x,from,to)));
            field(m,"body_armor_item",v -> item(v,from,to));
            field(m,from >= 4300 ? "saddle" : "SaddleItem",v -> item(v,from,to));
        }
        if (SINGLE.contains(kind)) field(m,"Item",v -> item(v,from,to));
        if (Set.of("minecraft:ominous_item_spawner","minecraft:item_display").contains(kind)) field(m,"item",v -> item(v,from,to));
        if (INVENTORIES.contains(kind)) field(m,"Inventory",v -> list(v,x -> item(x,from,to)));
        if (CARRIED.contains(kind) || kind.endsWith("_chest_boat") || kind.endsWith("_chest_raft"))
            field(m,"Items",v -> list(v,x -> item(x,from,to)));
        if (from < 4300 && kind.equals("minecraft:horse")) field(m,"ArmorItem",v -> item(v,from,to));
        if (from < 4300 && (kind.equals("minecraft:llama") || kind.equals("minecraft:trader_llama")))
            field(m,"DecorItem",v -> item(v,from,to));
        if (kind.equals("minecraft:arrow") || kind.equals("minecraft:spectral_arrow") || kind.equals("minecraft:trident"))
            field(m,"item",v -> item(v,from,to));
        if (from >= 3938 && (kind.equals("minecraft:arrow") || kind.equals("minecraft:spectral_arrow")))
            field(m,"weapon",v -> item(v,from,to));
        if (kind.equals("minecraft:firework_rocket")) field(m,"FireworksItem",v -> item(v,from,to));
        if (kind.equals("minecraft:area_effect_cloud")) {
            String particle = to >= 4420 ? "custom_particle" : "Particle";
            field(m,particle,v -> compound(v,p -> { field(p,"item",s -> item(s,from,to)); return p; }));
        }
        if (TRADERS.contains(kind)) field(m,"Offers",v -> compound(v,o -> {
            field(o,"Recipes",r -> list(r,t -> compound(t,trade -> {
                for (String side : Set.of("buy","buyB","sell")) field(trade,side,x -> item(x,from,to));
                return trade;
            })));
            return o;
        }));
    }

    private static void spawnFields(Map<String,Tag> m,String data,String potentials,int from,int to,int depth) {
        UnaryOperator<Tag> spawn = v -> compound(v,s -> {
            field(s,"entity",e -> entity(e,from,to,depth + 1)); return s;
        });
        field(m,data,spawn);
        field(m,potentials,v -> list(v,e -> compound(e,p -> { field(p,"data",spawn); return p; })));
    }

    static Tag block(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical typed tree exceeds depth budget");
        if (!(raw instanceof CompoundTag c)) return raw;
        var m = new LinkedHashMap<>(c.children());
        String kind = id(m);
        if (kind.equals("minecraft:trial_spawner") && from < 3825 && to > 3825)
            return block(block(raw,from,3825,depth + 1),3825,to,depth + 1);
        if (crosses(from,to,3820) && kind.equals("minecraft:skull")) HistoricalBlockFormatFix.skullOwner(m);
        if (crosses(from,to,3825) && kind.equals("minecraft:banner") && m.get("CustomName") instanceof StringTag text) {
            try {
                Object parsed = HistoricalLenientText.parseExact(text.value());
                if (parsed instanceof Map<?,?> t && "block.minecraft.ominous_banner".equals(t.get("translate"))) {
                    m.remove("CustomName");
                    m.put("components",new CompoundTag(Map.of("minecraft:item_name",text,
                            "minecraft:hide_additional_tooltip",new CompoundTag(Map.of()))));
                }
            } catch (IllegalArgumentException ignored) { }
        }
        if (crosses(from,to,3833) && kind.equals("minecraft:brushable_block") && m.get("item") instanceof CompoundTag stack
                && (id(stack.children()).equals("minecraft:air") || number(stack.children().get("count")) == 0)) m.remove("item");
        if (crosses(from,to,3945) && kind.equals("minecraft:jukebox")) {
            long since = (long)number(m.get("TickCount")) - number(m.get("RecordStartTick"));
            m.remove("IsPlaying"); m.remove("TickCount"); m.remove("RecordStartTick");
            if (since > 0) m.put("ticks_since_song_started",new LongTag(since));
        }
        if (crosses(from,to,4054) && kind.equals("minecraft:banner") && m.get("components") instanceof CompoundTag components
                && components.children().get("minecraft:item_name") instanceof StringTag name) {
            try {
                Object parsed = HistoricalLenientText.parseExact(name.value());
                if (parsed instanceof Map<?,?> text && "block.minecraft.ominous_banner".equals(text.get("translate"))) {
                    var cpt = new LinkedHashMap<>(components.children());
                    cpt.put("minecraft:item_name",new StringTag("{\"translate\":\"block.minecraft.ominous_banner\"}"));
                    cpt.put("minecraft:rarity",new StringTag("uncommon"));
                    m.put("components",new CompoundTag(cpt));
                }
            } catch (IllegalArgumentException ignored) { }
        }
        if (crosses(from,to,4068) && m.containsKey("Lock")) {
            String lock = string(m.remove("Lock"));
            if (!lock.isEmpty()) {
                String escaped = "\"" + lock.replace("\\","\\\\").replace("\"","\\\"") + "\"";
                m.put("lock",new CompoundTag(Map.of("components",new CompoundTag(Map.of("minecraft:custom_name",new StringTag(escaped))))));
            }
        }
        if (crosses(from,to,4176) && m.get("lock") instanceof CompoundTag lock && lock.children().size() == 1
                && lock.children().get("components") instanceof CompoundTag components && components.children().size() == 1
                && new StringTag("\"\"").equals(components.children().get("minecraft:custom_name"))) m.remove("lock");
        if (crosses(from,to,4181) && Set.of("minecraft:furnace","minecraft:smoker","minecraft:blast_furnace").contains(kind)) {
            rename(m,"CookTime","cooking_time_spent"); rename(m,"CookTimeTotal","cooking_total_time");
            rename(m,"BurnTime","lit_time_remaining");
            if (m.containsKey("lit_time_remaining")) m.put("lit_total_time",m.get("lit_time_remaining"));
        }
        field(m,"components",v -> components(v,from,to,depth + 1));
        HistoricalItemText.blockFields(m,kind,from,to);
        if (CONTAINERS.contains(kind)) field(m,"Items",v -> list(v,x -> item(x,from,to)));
        if (kind.equals("minecraft:jukebox")) field(m,"RecordItem",v -> item(v,from,to));
        if (kind.equals("minecraft:lectern")) field(m,"Book",v -> item(v,from,to));
        if (Set.of("minecraft:brushable_block","minecraft:decorated_pot").contains(kind)) field(m,"item",v -> item(v,from,to));
        if (kind.equals("minecraft:beehive")) field(m,"bees",v -> list(v,b -> compound(b,bee -> {
            field(bee,"entity_data",e -> entity(e,from,to,depth + 1)); return bee;
        })));
        if (kind.equals("minecraft:mob_spawner")) spawnFields(m,"SpawnData","SpawnPotentials",from,to,depth);
        if (kind.equals("minecraft:trial_spawner")) {
            UnaryOperator<Tag> spawn = v -> compound(v,s -> { field(s,"entity",x -> entity(x,from,to,depth + 1)); return s; });
            field(m,"spawn_data",spawn);
            if (from < 3825)
                field(m,"spawn_potentials",v -> list(v,x -> compound(x,p -> { field(p,"data",spawn); return p; })));
            return HistoricalTrialSpawner.upgrade(new CompoundTag(m),from,to);
        }
        if (kind.equals("minecraft:vault")) {
            field(m,"config",v -> compound(v,x -> { field(x,"key_item",s -> item(s,from,to)); return x; }));
            field(m,"shared_data",v -> compound(v,x -> { field(x,"display_item",s -> item(s,from,to)); return x; }));
            field(m,"server_data",v -> compound(v,x -> { field(x,"items_to_eject",s -> list(s,e -> item(e,from,to))); return x; }));
        }
        return HistoricalSignFix.upgrade(new CompoundTag(m),kind,from,to);
    }

    private static Tag components(Tag raw,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical typed tree exceeds depth budget");
        return compound(raw,m -> {
            HistoricalComponentItems.middle(m,"",from,to);
            for (String key : Set.of("minecraft:bundle_contents","minecraft:charged_projectiles"))
                field(m,key,v -> v instanceof ListTag l && ChunkSidecarNbt.elements(l).stream().allMatch(CompoundTag.class::isInstance)
                        ? list(v,x -> item(x,from,to)) : v);
            field(m,"minecraft:container",v -> {
                if (!(v instanceof ListTag l) || !ChunkSidecarNbt.elements(l).stream().allMatch(x ->
                        x instanceof CompoundTag slot && (!slot.children().containsKey("item")
                                || slot.children().get("item") instanceof CompoundTag))) return v;
                return list(v,x -> compound(x,slot -> {
                    field(slot,"item",s -> item(s,from,to)); return slot;
                }));
            });
            field(m,"minecraft:use_remainder",v -> item(v,from,to));
            field(m,"minecraft:entity_data",v -> entity(v,from,to,depth + 1));
            field(m,"minecraft:block_entity_data",v -> block(v,from,to,depth + 1));
            field(m,"minecraft:bees",v -> list(v,x -> compound(x,bee -> {
                field(bee,"entity_data",e -> entity(e,from,to,depth + 1)); return bee;
            })));
            field(m,"minecraft:food",v -> compound(v,food -> {
                if (to <= 4059) field(food,"using_converts_to",x -> item(x,from,to));
                return food;
            }));
            return m;
        });
    }
}
