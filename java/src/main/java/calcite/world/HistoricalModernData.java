package calcite.world;

// Recent typed data fixes from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/** Composes the 4885 and later item, entity and block-entity fixes on typed records. */
public final class HistoricalModernData {
    private static final List<String> SLOTS=List.of("mainhand","offhand","feet","legs","chest","head","body","saddle");
    private static final Set<String> INVENTORIES=Set.of("minecraft:villager","minecraft:wandering_trader","minecraft:pillager","minecraft:piglin","minecraft:allay");
    private static final Set<String> ITEMS=Set.of("minecraft:chest_minecart","minecraft:hopper_minecart","minecraft:llama","minecraft:trader_llama","minecraft:donkey","minecraft:mule");
    private static final Set<String> SINGLE=Set.of("minecraft:item","minecraft:item_frame","minecraft:glow_item_frame","minecraft:potion","minecraft:splash_potion","minecraft:lingering_potion","minecraft:snowball","minecraft:egg","minecraft:ender_pearl","minecraft:experience_bottle","minecraft:eye_of_ender","minecraft:fireball","minecraft:small_fireball","minecraft:ice_ball");
    private static final Set<String> CONTAINERS=Set.of("minecraft:chest","minecraft:trapped_chest","minecraft:shulker_box","minecraft:barrel","minecraft:furnace","minecraft:smoker","minecraft:blast_furnace","minecraft:hopper","minecraft:dispenser","minecraft:dropper","minecraft:brewing_stand","minecraft:campfire","minecraft:chiseled_bookshelf","minecraft:crafter","minecraft:shelf");
    private static final Map<String,String> MAP_NAMES=Map.ofEntries(
            Map.entry("ocean_explorer_map","ocean_monument_map"),Map.entry("swamp_explorer_map","swamp_hut_map"),
            Map.entry("trial_explorer_map","buried_trial_chambers_map"),Map.entry("woodland_explorer_map","woodland_mansion_map"),
            Map.entry("jungle_explorer_map","jungle_pyramid_map"));
    private static final Map<String,String[]> EXPLORERS=Map.ofEntries(
            Map.entry("mansion",new String[]{"woodland_explorer_map","mansion"}),Map.entry("monument",new String[]{"ocean_explorer_map","monument"}),
            Map.entry("trial_chambers",new String[]{"trial_explorer_map","trial_chambers"}),Map.entry("jungle_temple",new String[]{"jungle_explorer_map","explorer_jungle"}),
            Map.entry("swamp_hut",new String[]{"swamp_explorer_map","explorer_swamp"}),Map.entry("village_desert",new String[]{"desert_village_map","village_desert"}),
            Map.entry("village_plains",new String[]{"plains_village_map","village_plains"}),Map.entry("village_savanna",new String[]{"savanna_village_map","village_savanna"}),
            Map.entry("village_snowy",new String[]{"snowy_village_map","village_snowy"}),Map.entry("village_taiga",new String[]{"taiga_village_map","village_taiga"}),
            Map.entry("red_x",new String[]{"buried_treasure_map","buried_treasure"}));
    private HistoricalModernData() {}

    private static void range(int from,int to) {
        if(from<4769||to> MinecraftProtocol.DATA_VERSION||to<from)
            throw new IllegalArgumentException("outside recent typed data fixes");
    }
    private static boolean crosses(int from,int to,int key){return from<key&&to>=key;}
    private static String name(Tag value){return value instanceof StringTag s?s.value():"";}
    private static String qualified(String s){return s.startsWith(":")?"minecraft"+s:s.indexOf(':')<0?"minecraft:"+s:s;}
    private static Tag list(Tag raw,UnaryOperator<Tag> fn) {
        if(!(raw instanceof ListTag values))return raw;
        return ChunkSidecarNbt.mixedList(ChunkSidecarNbt.elements(values).stream().map(fn).toList());
    }
    private static void field(Map<String,Tag> map,String key,UnaryOperator<Tag> fn) {
        if(map.containsKey(key))map.put(key,fn.apply(map.get(key)));
    }
    private static Tag compound(Tag raw,UnaryOperator<Map<String,Tag>> fn) {
        return raw instanceof CompoundTag c?new CompoundTag(fn.apply(new LinkedHashMap<>(c.children()))):raw;
    }
    private static void rename(Map<String,Tag> m,String a,String b){Tag v=m.remove(a);if(v!=null)m.put(b,v);}

    /** Retains the containing document's version and all unrelated fields. */
    public static Tag item(Tag raw,int from,int to){range(from,to);return item(raw,from,to,0);}
    private static Tag item(Tag raw,int from,int to,int depth) {
        if(depth>64)throw new IllegalArgumentException("historical item tree exceeds depth budget");
        return compound(raw,fields->{
            String id=name(fields.get("id"));
            if(!id.isEmpty()) {
                id=qualified(id);
                if(crosses(from,to,5012)&&id.startsWith("minecraft:")) {
                    String next=MAP_NAMES.get(id.substring(10));
                    if(next!=null)id="minecraft:"+next;
                }
                fields.put("id",new StringTag(id));
            }
            if(!(fields.get("components") instanceof CompoundTag components))return fields;
            var c=new LinkedHashMap<>(HistoricalItemAttributes.upgrade(components.children(),from,to));
            if(crosses(from,to,4888)) {
                // The helper also handles the pre-4888 list form of the attribute component.
                c=new LinkedHashMap<>(HistoricalItemAttributes.upgrade(components.children(),from,to));
                if(c.get("minecraft:block_entity_data") instanceof CompoundTag block
                        &&qualified(name(block.children().get("id"))).equals("minecraft:bed"))c.remove("minecraft:block_entity_data");
            }
            if(crosses(from,to,4996)&&c.get("minecraft:pot_decorations") instanceof ListTag old) {
                var values=ChunkSidecarNbt.elements(old);
                var sides=new LinkedHashMap<String,Tag>();
                String[] names={"back","left","right","front"};
                boolean valid=true;
                for(int i=0;i<4;i++) {
                    String item=i<values.size()&&values.get(i) instanceof StringTag s?s.value():"minecraft:brick";
                    if(item.isEmpty()){valid=false;break;}
                    sides.put(names[i],new CompoundTag(Map.of("id",new StringTag(item))));
                }
                if(valid)c.put("minecraft:pot_decorations",new CompoundTag(sides));
            }
            for(String key:List.of("minecraft:bundle_contents","minecraft:charged_projectiles"))
                field(c,key,v->list(v,x->item(x,from,to,depth+1)));
            field(c,"minecraft:container",v->list(v,x->compound(x,m->{field(m,"item",y->item(y,from,to,depth+1));return m;})));
            field(c,"minecraft:use_remainder",v->item(v,from,to,depth+1));
            if(c.get("minecraft:pot_decorations") instanceof CompoundTag pots) {
                var p=new LinkedHashMap<>(pots.children());
                for(String side:List.of("back","left","right","front"))field(p,side,v->item(v,from,to,depth+1));
                c.put("minecraft:pot_decorations",new CompoundTag(p));
            }
            field(c,"minecraft:entity_data",v->entity(v,from,to,depth+1));
            field(c,"minecraft:block_entity_data",v->block(v,from,to,depth+1));
            field(c,"minecraft:bees",v->list(v,x->compound(x,m->{field(m,"entity_data",y->entity(y,from,to,depth+1));return m;})));
            if(crosses(from,to,5007))componentKeys(c,"minecraft:swing_animation",List.of("minecraft:attack_animation","minecraft:interact_animation"));
            if(crosses(from,to,5008))componentKeys(c,"minecraft:map_color",List.of());
            if(crosses(from,to,5014))c.remove("minecraft:block_transformer");
            if(crosses(from,to,5125)) {
                field(c,"minecraft:equippable",v->compound(v,m->{m.putIfAbsent("equip_sound",new StringTag("minecraft:item.armor.equip_generic"));m.putIfAbsent("shearing_sound",new StringTag("minecraft:item.shears.snip"));return m;}));
                field(c,"minecraft:consumable",v->compound(v,m->{m.putIfAbsent("sound",new StringTag("minecraft:entity.generic.eat"));return m;}));
            }
            if(crosses(from,to,5008)&&id.equals("minecraft:filled_map")&&c.get("minecraft:map_decorations") instanceof CompoundTag decorations
                    &&decorations.children().get("+") instanceof CompoundTag plus) {
                String kind=qualified(name(plus.children().get("type")));
                String[] mapping=kind.startsWith("minecraft:")?EXPLORERS.get(kind.substring(10)):null;
                if(mapping!=null) {
                    fields.put("id",new StringTag("minecraft:"+(to>=5012?MAP_NAMES.getOrDefault(mapping[0],mapping[0]):mapping[0])));
                    if(c.get("minecraft:item_name") instanceof CompoundTag text&&text.children().size()==1
                            &&name(text.children().get("translate")).equals("filled_map."+mapping[1]))c.remove("minecraft:item_name");
                }
            }
            if(crosses(from,to,5016)&&id.equals("minecraft:map")&&c.get("minecraft:item_name") instanceof CompoundTag text
                    &&text.children().size()==1&&name(text.children().get("translate")).equals("filled_map.buried_treasure"))
                c.put("minecraft:item_name",new CompoundTag(Map.of("translate",new StringTag("item.minecraft.buried_treasure_map"))));
            fields.put("components",new CompoundTag(c));return fields;
        });
    }

    private static void componentKeys(Map<String,Tag> fields,String old,List<String> names) {
        var result=new LinkedHashMap<String,Tag>();
        fields.forEach((key,value)->{
            if(key.equals(old)||key.equals("!"+old)) {
                for(String name:names)result.put((key.startsWith("!")?"!":"")+name,value);
            }else result.put(key,value);
        });
        fields.clear();fields.putAll(result);
        if(fields.get("minecraft:tooltip_display") instanceof CompoundTag display&&display.children().get("hidden_components") instanceof ListTag hidden) {
            var out=new ArrayList<Tag>();
            for(Tag value:ChunkSidecarNbt.elements(hidden)) {
                if(value instanceof StringTag s&&qualified(s.value()).equals(old))for(String name:names)out.add(new StringTag(name));
                else out.add(value);
            }
            var d=new LinkedHashMap<>(display.children());d.put("hidden_components",ChunkSidecarNbt.mixedList(out));
            fields.put("minecraft:tooltip_display",new CompoundTag(d));
        }
    }

    public static Tag entity(Tag raw,int from,int to){range(from,to);return entity(raw,from,to,0);}
    private static Tag entity(Tag raw,int from,int to,int depth) {
        if(depth>64)throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if(!(raw instanceof CompoundTag entity)||!(entity.children().get("id") instanceof StringTag id))return raw;
        String kind=qualified(id.value());
        if(!HistoricalEntityIds.ALL.contains(kind))return raw;
        var m=new LinkedHashMap<>(HistoricalAttributeFix.upgrade(entity,kind,from,to).children());
        if(crosses(from,to,5016)&&kind.equals("minecraft:area_effect_cloud"))m.remove("calcite:untyped_custom_particle");
        if(kind.equals("minecraft:area_effect_cloud"))
            field(m,"custom_particle",v->compound(v,p->{field(p,"item",x->item(x,from,to,depth+1));return p;}));
        if(m.get("equipment") instanceof CompoundTag gear) {
            var e=new LinkedHashMap<>(gear.children());
            for(String slot:SLOTS)field(e,slot,v->item(v,from,to,depth+1));
            m.put("equipment",new CompoundTag(e));
        }
        field(m,"Passengers",v->list(v,x->entity(x,from,to,depth+1)));
        if(INVENTORIES.contains(kind))field(m,"Inventory",v->list(v,x->item(x,from,to,depth+1)));
        if(ITEMS.contains(kind)||kind.endsWith("_chest_boat")||kind.endsWith("_chest_raft"))field(m,"Items",v->list(v,x->item(x,from,to,depth+1)));
        if(SINGLE.contains(kind))field(m,"Item",v->item(v,from,to,depth+1));
        if(Set.of("minecraft:ominous_item_spawner","minecraft:item_display","minecraft:arrow","minecraft:spectral_arrow","minecraft:trident").contains(kind))field(m,"item",v->item(v,from,to,depth+1));
        if(kind.equals("minecraft:arrow")||kind.equals("minecraft:spectral_arrow"))field(m,"weapon",v->item(v,from,to,depth+1));
        if(kind.equals("minecraft:firework_rocket"))field(m,"FireworksItem",v->item(v,from,to,depth+1));
        if(Set.of("minecraft:villager","minecraft:wandering_trader","minecraft:zombie_villager").contains(kind))
            field(m,"Offers",v->compound(v,o->{field(o,"Recipes",r->list(r,t->compound(t,q->{
                for(String side:List.of("buy","buyB","sell"))field(q,side,x->item(x,from,to,depth+1));return q;
            })));return o;}));
        if(kind.equals("minecraft:falling_block")) {
            if(crosses(from,to,4885)&&m.get("TileEntityData") instanceof CompoundTag b
                    &&qualified(name(b.children().get("id"))).equals("minecraft:bed"))m.remove("TileEntityData");
            else field(m,"TileEntityData",v->block(v,from,to,depth+1));
        }
        if(kind.equals("minecraft:spawner_minecart"))spawner(m,from,to,depth+1);
        return new CompoundTag(m);
    }

    public static Tag block(Tag raw,int from,int to){range(from,to);return block(raw,from,to,0);}
    private static Tag block(Tag raw,int from,int to,int depth) {
        if(depth>64)throw new IllegalArgumentException("historical block entity tree exceeds depth budget");
        if(!(raw instanceof CompoundTag entity)||!(entity.children().get("id") instanceof StringTag id))return raw;
        String kind=qualified(id.value());
        var m=new LinkedHashMap<>(entity.children());
        if(crosses(from,to,5002)&&(kind.equals("minecraft:sign")||kind.equals("minecraft:hanging_sign")))m.put("allow_op_features",new ByteTag((byte)1));
        if(crosses(from,to,4996)&&kind.equals("minecraft:decorated_pot")) {
            Tag rawSherds=m.get("sherds");
            if(rawSherds instanceof ListTag list) {
                var values=ChunkSidecarNbt.elements(list);var p=new LinkedHashMap<String,Tag>();
                String[] sides={"back","left","right","front"};boolean valid=true;
                for(int i=0;i<4;i++) {
                    String item=i<values.size()&&values.get(i) instanceof StringTag s?s.value():"minecraft:brick";
                    if(item.isEmpty()){valid=false;break;}p.put(sides[i],new CompoundTag(Map.of("id",new StringTag(item))));
                }
                if(valid)m.put("sherds",new CompoundTag(p));
            }
            m.remove("calcite:untyped");
        }
        if(CONTAINERS.contains(kind))field(m,"Items",v->list(v,x->item(x,from,to,depth+1)));
        if(kind.equals("minecraft:jukebox"))field(m,"RecordItem",v->item(v,from,to,depth+1));
        if(kind.equals("minecraft:lectern"))field(m,"Book",v->item(v,from,to,depth+1));
        if(kind.equals("minecraft:brushable_block")||kind.equals("minecraft:decorated_pot"))
            field(m,"item",v->item(v,from,to,depth+1));
        if(kind.equals("minecraft:vault")) {
            field(m,"config",v->compound(v,x->{field(x,"key_item",s->item(s,from,to,depth+1));return x;}));
            field(m,"shared_data",v->compound(v,x->{field(x,"display_item",s->item(s,from,to,depth+1));return x;}));
            field(m,"server_data",v->compound(v,x->{field(x,"items_to_eject",s->list(s,e->item(e,from,to,depth+1)));return x;}));
        }
        field(m,"components",v->compound(v,x->{
            for(String key:List.of("minecraft:bundle_contents","minecraft:charged_projectiles"))
                field(x,key,s->list(s,e->item(e,from,to,depth+1)));
            field(x,"minecraft:container",s->list(s,e->compound(e,slot->{field(slot,"item",q->item(q,from,to,depth+1));return slot;})));
            field(x,"minecraft:use_remainder",s->item(s,from,to,depth+1));
            field(x,"minecraft:entity_data",s->entity(s,from,to,depth+1));
            field(x,"minecraft:block_entity_data",s->block(s,from,to,depth+1));
            field(x,"minecraft:bees",s->list(s,e->compound(e,bee->{field(bee,"entity_data",q->entity(q,from,to,depth+1));return bee;})));
            return x;
        }));
        if(kind.equals("minecraft:beehive"))field(m,"bees",v->list(v,x->compound(x,b->{field(b,"entity_data",y->entity(y,from,to,depth+1));return b;})));
        if(kind.equals("minecraft:mob_spawner"))spawner(m,from,to,depth+1);
        return new CompoundTag(m);
    }
    private static void spawner(Map<String,Tag> m,int from,int to,int depth) {
        UnaryOperator<Tag> spawn=v->compound(v,s->{field(s,"entity",x->entity(x,from,to,depth+1));return s;});
        field(m,"SpawnData",spawn);
        field(m,"SpawnPotentials",v->list(v,x->compound(x,p->{field(p,"data",spawn);return p;})));
    }

    /** Upgrade the typed entity list in an entity sidecar, retaining the caller's version stamp. */
    public static CompoundTag entityChunk(CompoundTag root,int from,int to) {
        range(from,to);
        if(!(root.children().get("Entities") instanceof ListTag entities))return root;
        // ENTITY_TREE is read as a list of typed entities. An invalid member prevents the
        // list from entering the type, so no valid sibling is rewritten in that case.
        for(Tag value:ChunkSidecarNbt.elements(entities))
            if(!(value instanceof CompoundTag e)||!HistoricalEntityIds.ALL.contains(qualified(name(e.children().get("id")))))return root;
        var fields=new LinkedHashMap<>(root.children());
        fields.put("Entities",list(entities,v->entity(v,from,to,0)));
        return new CompoundTag(fields);
    }

    /** Upgrade player-owned typed trees and inventories, leaving the original DataVersion intact. */
    public static CompoundTag player(CompoundTag root,int from,int to) {
        range(from,to);
        var m=new LinkedHashMap<>(HistoricalAttributeFix.upgrade(root,null,from,to).children());
        for(String key:List.of("Inventory","EnderItems"))field(m,key,v->list(v,x->item(x,from,to,0)));
        for(String key:List.of("ShoulderEntityLeft","ShoulderEntityRight"))field(m,key,v->entity(v,from,to,0));
        field(m,"ender_pearls",v->list(v,x->entity(x,from,to,0)));
        field(m,"RootVehicle",v->compound(v,x->{field(x,"Entity",e->entity(e,from,to,0));return x;}));
        if(m.get("equipment") instanceof CompoundTag gear) {
            var e=new LinkedHashMap<>(gear.children());
            for(String slot:SLOTS)field(e,slot,v->item(v,from,to,0));
            m.put("equipment",new CompoundTag(e));
        }
        return new CompoundTag(m);
    }
}
