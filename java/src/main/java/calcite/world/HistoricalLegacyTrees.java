package calcite.world;

// Typed paths from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/** Legacy item paths inside entities and block entities, composed with their field fixes. */
final class HistoricalLegacyTrees {
    private HistoricalLegacyTrees() {}
    private static final Set<String> SINGLE = Set.of("minecraft:item","minecraft:item_frame",
            "minecraft:glow_item_frame","minecraft:potion","minecraft:splash_potion","minecraft:lingering_potion",
            "minecraft:snowball","minecraft:egg","minecraft:ender_pearl","minecraft:experience_bottle",
            "minecraft:eye_of_ender","minecraft:fireball","minecraft:small_fireball","minecraft:ice_ball");
    private static final Set<String> TRADERS = Set.of("minecraft:villager","minecraft:wandering_trader","minecraft:zombie_villager");
    private static final Set<String> INVENTORIES = Set.of("minecraft:villager","minecraft:wandering_trader",
            "minecraft:pillager","minecraft:piglin","minecraft:allay");
    private static final Set<String> CARRIED = Set.of("minecraft:chest_minecart","minecraft:hopper_minecart",
            "minecraft:llama","minecraft:trader_llama","minecraft:donkey","minecraft:mule","minecraft:chest_boat",
            "minecraft:chest_raft");
    private static final Set<String> CONTAINERS = Set.of("minecraft:furnace","minecraft:chest","minecraft:trapped_chest",
            "minecraft:dispenser","minecraft:dropper","minecraft:brewing_stand","minecraft:hopper","minecraft:shulker_box",
            "minecraft:barrel","minecraft:smoker","minecraft:blast_furnace","minecraft:campfire",
            "minecraft:chiseled_bookshelf","minecraft:crafter");
    private static final Set<String> NAMEABLE = Set.of("minecraft:beacon","minecraft:banner","minecraft:brewing_stand",
            "minecraft:chest","minecraft:trapped_chest","minecraft:dispenser","minecraft:dropper","minecraft:enchanting_table",
            "minecraft:furnace","minecraft:hopper","minecraft:shulker_box","minecraft:barrel","minecraft:smoker",
            "minecraft:blast_furnace","minecraft:campfire","minecraft:crafter");

    private static String id(Map<String,Tag> m) {
        if (!(m.get("id") instanceof StringTag s)) return "";
        String v = s.value();
        return v.startsWith(":") ? "minecraft" + v : v.indexOf(':') < 0 ? "minecraft:" + v : v;
    }
    private static void field(Map<String,Tag> m,String key,UnaryOperator<Tag> fix) {
        if (m.containsKey(key)) m.put(key,fix.apply(m.get(key)));
    }
    private static Tag compound(Tag raw,UnaryOperator<Map<String,Tag>> fix) {
        return raw instanceof CompoundTag c ? new CompoundTag(fix.apply(new LinkedHashMap<>(c.children()))) : raw;
    }
    private static Tag list(Tag raw,UnaryOperator<Tag> fix) {
        if (!(raw instanceof ListTag l)) return raw;
        var out = new ArrayList<Tag>();
        for (Tag v : ChunkSidecarNbt.elements(l)) out.add(fix.apply(v));
        return ChunkSidecarNbt.mixedList(out);
    }
    private static Tag item(Tag raw,int from,int to,int depth) {
        return raw instanceof CompoundTag c ? HistoricalComponentItems.selected(c,from,to,depth + 1) : raw;
    }
    private static void budget(int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical typed tree exceeds depth budget");
    }

    // The field pipeline already visits passengers and spawner entities. Visit their item
    // paths here, then let the field pipeline perform the entity fixes once.
    private static Tag entityItems(Tag raw,int from,int to,int depth) {
        budget(depth);
        if (!(raw instanceof CompoundTag c) || c.children().containsKey("calcite:unread")) return raw;
        String kind = id(c.children());
        if (!HistoricalFlattenedEntities.known(kind,from)) return raw;
        var m = new LinkedHashMap<>(c.children());
        UnaryOperator<Tag> stack = v -> item(v,from,to,depth);
        UnaryOperator<Tag> stacks = v -> list(v,stack);
        for (String key : Set.of("ArmorItems","HandItems")) field(m,key,stacks);
        field(m,"body_armor_item",stack);
        field(m,"SaddleItem",stack);
        if (kind.equals("minecraft:horse")) field(m,"ArmorItem",stack);
        if (kind.equals("minecraft:llama") || kind.equals("minecraft:trader_llama")) field(m,"DecorItem",stack);
        if (kind.equals("minecraft:potion") && from < 2512) {
            Tag original = m.get("Potion");
            field(m,"Potion",stack);
            if (from < 2512 && to >= 2512 && original != null) m.put("Item",m.get("Potion"));
        } else if (SINGLE.contains(kind)) field(m,"Item",stack);
        if (kind.equals("minecraft:ominous_item_spawner") || kind.equals("minecraft:item_display")) field(m,"item",stack);
        if (kind.equals("minecraft:trident") && from < 3685) field(m,"Trident",stack);
        boolean pendingArrowPotion = crosses(from,to,38182) && kind.equals("minecraft:arrow")
                && (m.containsKey("Potion") || m.containsKey("custom_potion_effects") || m.containsKey("Color"));
        if (!pendingArrowPotion && from >= 3685
                && Set.of("minecraft:arrow","minecraft:spectral_arrow","minecraft:trident").contains(kind))
            field(m,"item",stack);
        if (kind.equals("minecraft:firework_rocket") || kind.equals("minecraft:fireworks_rocket"))
            field(m,"FireworksItem",stack);
        if (INVENTORIES.contains(kind)) field(m,"Inventory",stacks);
        if (CARRIED.contains(kind) || kind.endsWith("_chest_boat") || kind.endsWith("_chest_raft")) field(m,"Items",stacks);
        if (TRADERS.contains(kind)) field(m,"Offers",v -> compound(v,o -> {
            field(o,"Recipes",r -> list(r,t -> compound(t,trade -> {
                for (String side : Set.of("buy","buyB","sell")) field(trade,side,oldStack -> {
                    Tag item = stack.apply(oldStack);
                    if (crosses(from,to,14517) && item instanceof CompoundTag pumpkin
                            && new StringTag("minecraft:carved_pumpkin").equals(pumpkin.children().get("id"))) {
                        var fields = new LinkedHashMap<>(pumpkin.children());
                        fields.put("id",new StringTag("minecraft:pumpkin"));
                        return new CompoundTag(fields);
                    }
                    return item;
                });
                return trade;
            })));
            return o;
        }));
        field(m,"Passengers",v -> list(v,e -> entityItems(e,from,to,depth + 1)));
        if (kind.equals("minecraft:falling_block")) field(m,"TileEntityData",v -> block(v,from,to,depth + 1));
        if (kind.equals("minecraft:spawner_minecart")) spawnItems(m,from,to,depth);
        return new CompoundTag(m);
    }
    private static void spawnItems(Map<String,Tag> m,int from,int to,int depth) {
        UnaryOperator<Tag> entity = v -> entityItems(v,from,to,depth + 1);
        if (from < 2831) {
            field(m,"SpawnData",entity);
            field(m,"SpawnPotentials",v -> oldSpawnEntries(v,from,entity));
        } else {
            UnaryOperator<Tag> data = v -> compound(v,d -> { field(d,"entity",entity); return d; });
            field(m,"SpawnData",data);
            field(m,"SpawnPotentials",v -> list(v,e -> compound(e,p -> { field(p,"data",data); return p; })));
        }
    }
    private static Tag oldSpawnEntries(Tag raw,int from,UnaryOperator<Tag> entity) {
        if (!(raw instanceof ListTag entries) || !ChunkSidecarNbt.elements(entries).stream().allMatch(e ->
                e instanceof CompoundTag entry && HistoricalEraPipeline.readsEntity(entry.children().get("Entity"),from))) return raw;
        return list(entries,e -> compound(e,p -> { field(p,"Entity",entity); return p; }));
    }
    private static Tag blockItems(Tag raw,int from,int to,int depth) {
        budget(depth);
        if (!(raw instanceof CompoundTag c) || c.children().containsKey("calcite:unread")) return raw;
        String kind = id(c.children());
        var m = new LinkedHashMap<>(c.children());
        if (kind.equals("minecraft:jukebox")) field(m,"RecordItem",v -> item(v,from,to,depth));
        if (kind.equals("minecraft:lectern")) field(m,"Book",v -> item(v,from,to,depth));
        if (kind.equals("minecraft:decorated_pot")) {
            HistoricalDecoratedPotFix.legacyNames(m,from,to);
            field(m,"item",v -> item(v,from,to,depth));
        }
        if (kind.equals("minecraft:beehive")) {
            String key = from < 3818 ? "Bees" : "bees";
            String data = from < 3818 ? "EntityData" : "entity_data";
            field(m,key,v -> list(v,b -> compound(b,bee -> {
                field(bee,data,e -> entity(e,from,to,depth + 1)); return bee;
            })));
        }
        if (kind.equals("minecraft:mob_spawner")) spawnItems(m,from,to,depth);
        return new CompoundTag(m);
    }
    private static final int[] BOUNDARIES = {1519,2512,2831,3685,3808,3809,3818};
    static Tag entity(Tag raw,int from,int to,int depth) {
        budget(depth);
        Tag result = raw;
        int start = from;
        for (int boundary : BOUNDARIES) if (start < boundary && to > boundary) {
            result = HistoricalEraPipeline.entity(entityItems(result,start,boundary,depth),start,boundary);
            start = boundary;
        }
        return HistoricalEraPipeline.entity(entityItems(result,start,to,depth),start,to);
    }
    static Tag block(Tag raw,int from,int to,int depth) {
        budget(depth);
        if (!(raw instanceof CompoundTag owner)) return raw;
        Tag items = CONTAINERS.contains(id(owner.children())) ? owner.children().get("Items") : null;
        Tag result = raw;
        if (items != null) {
            var fields = new LinkedHashMap<>(owner.children());
            fields.remove("Items");
            result = new CompoundTag(fields);
        }
        int start = from;
        for (int boundary : BOUNDARIES) if (start < boundary && to > boundary) {
            result = blockStage(result,start,boundary,depth);
            start = boundary;
        }
        result = blockStage(result,start,to,depth);
        if (items == null) return result;
        // The legacy item list is read once; unrelated fixes of the block do not reread it.
        if (items instanceof ListTag typed && ChunkSidecarNbt.elements(typed).stream().allMatch(CompoundTag.class::isInstance))
            items = list(typed,v -> item(v,from,to,depth));
        var fields = new LinkedHashMap<>(((CompoundTag)result).children());
        fields.put("Items",items);
        return new CompoundTag(fields);
    }
    private static Tag blockStage(Tag raw,int from,int to,int depth) {
        if (!(blockItems(raw,from,to,depth) instanceof CompoundTag c)) return raw;
        if (from < 1519) {
            if (to > 1519) throw new IllegalArgumentException("legacy block stage crosses flattening");
            return flattenedBlock(c,from,to);
        }
        return HistoricalEraPipeline.block(c,id(c.children()),from,to);
    }
    private static boolean crosses(int from,int to,int key) { return from * 10 < key && to * 10 >= key; }
    private static int number(Tag raw) {
        Number n = ChunkSidecarNbt.number(raw); return n == null ? 0 : n.intValue();
    }
    private static void flip(Map<String,Tag> m,String key) {
        if (m.containsKey(key)) m.put(key,new IntTag(15 - number(m.get(key))));
    }
    private static CompoundTag flattenedBlock(CompoundTag c,int from,int to) {
        var m = new LinkedHashMap<>(c.children());
        HistoricalLenientText.sign(m,from,to);
        String kind = id(m);
        if (crosses(from,to,14512) && kind.equals("minecraft:piston")) {
            int block = number(m.remove("blockId")), data = number(m.remove("blockData")) & 15;
            m.put("blockState",HistoricalChunkPalette.legacyState((block << 4) | data));
        }
        if (crosses(from,to,14515) && kind.equals("minecraft:banner")) {
            flip(m,"Base");
            field(m,"Patterns",v -> list(v,p -> compound(p,pattern -> { flip(pattern,"Color"); return pattern; })));
        }
        if (crosses(from,to,14516) && kind.equals("minecraft:jukebox")) {
            int record = number(m.get("Record"));
            String name = record > 0 ? HistoricalLegacyItemFormat.recordItem(record) : null;
            if (name != null) {
                m.remove("Record");
                m.put("RecordItem",new CompoundTag(Map.of("id",new StringTag(name),"Count",new ByteTag((byte)1))));
            }
        }
        if (crosses(from,to,14580) && (NAMEABLE.contains(kind) || !m.containsKey("id"))
                || crosses(from,to,14880) && kind.equals("minecraft:command_block")) {
            if (m.get("CustomName") instanceof StringTag name && !name.value().isEmpty())
                m.put("CustomName",new StringTag(HistoricalFlattenedEntities.textJson(name.value())));
            else m.remove("CustomName");
        }
        if (crosses(from,to,15000) && c.children().get("id") instanceof StringTag id && id.value().equals("DUMMY"))
            m.put("keepPacked",new ByteTag((byte)1));
        if (kind.equals("minecraft:mob_spawner")) {
            UnaryOperator<Tag> entity = e -> HistoricalEraPipeline.entity(e,from,to);
            field(m,"SpawnData",entity);
            field(m,"SpawnPotentials",v -> oldSpawnEntries(v,from,entity));
        }
        return new CompoundTag(m);
    }
}
