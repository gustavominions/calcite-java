package calcite.oracle;

// Selected historical player rules from pinned MIT Calcite storage/players.calx, datafix/fixes.calx,
// datafix/older.calx and datafix/util.calx. Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import calcite.world.HistoricalEntityUuids;
import calcite.world.HistoricalEquipmentFix;
import calcite.world.HistoricalPlayerMigration;
import calcite.world.HistoricalAttributeFix;
import calcite.world.HistoricalVillageEraFix;
import calcite.world.HistoricalItemAttributes;
import calcite.world.HistoricalItemText;
import calcite.world.HistoricalItemTooltips;
import calcite.world.HistoricalModernData;
import calcite.world.HistoricalEraPipeline;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bound to detached save migration, not an engine login or schema rewrite service. */
final class WorldFolderPlayers {
    record Upgrade(CompoundTag data,List<String> warnings,String logged,String thrown) {}
    private static final Set<String> TYPED=Set.of("RootVehicle","ender_pearls","Inventory","EnderItems",
            "ShoulderEntityLeft","ShoulderEntityRight","recipeBook","equipment");
    private static final List<String> SLOTS=List.of("mainhand","offhand","feet","legs","chest","head","body","saddle");
    private static final List<String> INVENTORY=List.of("Inventory","EnderItems","equipment");
    private static final Set<String> FILEFIX_COMPONENTS=Set.of("minecraft:entity_data","minecraft:block_entity_data",
            "minecraft:bees","minecraft:custom_name","minecraft:item_name","minecraft:lore","minecraft:written_book_content");
    private static final Set<String> PLAIN_ENTITIES=Set.of("minecraft:chicken","minecraft:parrot","minecraft:turtle","minecraft:zombie",
            "minecraft:pig","minecraft:cow","minecraft:bee","minecraft:donkey","minecraft:mule","minecraft:horse",
            "minecraft:skeleton_horse","minecraft:zombie_horse","minecraft:ender_pearl","minecraft:frog",
            "minecraft:skeleton","minecraft:item","minecraft:chest_minecart","minecraft:hopper_minecart");
    private static final Set<String> UNPORTABLE_PLAYER=Set.of("ActiveEffects","CustomPotionEffects","Effects",
            "recipeBook","SleepingX","SleepingY","SleepingZ","enteredNetherPosition","SpawnAngle");
    private static final Set<String> UNPORTABLE_ENTITY=Set.of("AttributesModifiers",
            "Riding","ActiveEffects","CustomPotionEffects","Effects","Armor","Trident","BoundingBox");
    private static final Set<String> REFRESH_SADDLE_REMAINDER=Set.of("minecraft:pig","minecraft:strider",
            "minecraft:horse","minecraft:skeleton_horse","minecraft:zombie_horse","minecraft:donkey","minecraft:mule",
            "minecraft:camel","minecraft:llama","minecraft:trader_llama");

    private final int version, target;
    private final List<String> warnings=new ArrayList<>();
    private WorldFolderPlayers(int version,int target) { this.version=version; this.target=target; }

    static Upgrade upgrade(CompoundTag data) {
        return upgrade(data,MinecraftProtocol.DATA_VERSION);
    }

    static Upgrade upgrade(CompoundTag data,int target) {
        if(data==null) return unchanged(null);
        var fields=data.children();
        int version=WorldFolderOracle.rawInt(fields.get("DataVersion"),-1);
        if(version>=target) return unchanged(data);
        if(version>=5023 && fields.keySet().stream().noneMatch(TYPED::contains) && !fields.containsKey("abilities"))
            return unchanged(data);
        var converter=new WorldFolderPlayers(Math.max(version,99),target);
        try {
            return new Upgrade(converter.player(data),List.copyOf(converter.warnings),null,null);
        } catch(OriginalFailure failure) {
            return new Upgrade(null,List.copyOf(converter.warnings),null,failure.getMessage());
        }
    }

    private CompoundTag player(CompoundTag data) {
        var fields=fresh(data.children());
        if(version<3818) WorldFolderLegacyItems.readWarnings(fields,warnings,version,version);
        if(version<105 && target>=105) WorldFolderLegacyItems.readEggAt105(fields,warnings,version);
        if(version<108) WorldFolderLegacyItems.readEntityUuidFields(fields);
        if(version<135 && target>=135) WorldFolderLegacyItems.readWarnings(fields,warnings,135,version);
        if(version<1022 && target>=1022) WorldFolderLegacyItems.readWarnings(fields,warnings,1022,version);
        if(version<1458 && target>=1458) WorldFolderLegacyItems.rereadNamesAt1458(fields,warnings,version);
        for(String key:UNPORTABLE_PLAYER) if(fields.containsKey(key)) throw unported("player field "+key);
        if(version>=1519 && version<2537) {
            fields=fresh(HistoricalVillageEraFix.player(new CompoundTag(fields),version,2537).children());
        } else if(version<2514) {
            fields=fresh(HistoricalEntityUuids.player(new CompoundTag(fields),version,target).children());
        }
        fields=fresh(HistoricalAttributeFix.upgrade(new CompoundTag(fields),null,
                version>=1519&&version<2537?2537:version,target).children());
        if(version<2537 && fields.get("Dimension") instanceof IntTag d) {
            fields.put("Dimension",new StringTag(d.value()==-1?"minecraft:the_nether":d.value()==1?"minecraft:the_end":"minecraft:overworld"));
        }
        if(version<4303 && fields.containsKey("FallDistance")) fields.put("fall_distance",new DoubleTag(flt(fields.remove("FallDistance"))));
        if(version<4312 && fields.containsKey("SelectedItem")) throw unported("legacy player selected item");
        if(version<4314) fields=respawnFields(fields);
        if(version<4424 && fields.containsKey("locator_bar_icon"))
            fields=with(fields,"locator_bar_icon",icon(fields.get("locator_bar_icon")));
        if(version<4548 && fields.get("respawn") instanceof CompoundTag raw) {
            var respawn=fresh(raw.children());
            Tag dimension=respawn.get("dimension");
            respawn=with(respawn,"dimension",dimension instanceof StringTag?dimension:new StringTag("minecraft:overworld"));
            respawn=with(respawn,"yaw",new FloatTag(flt(respawn.get("angle"))));
            respawn=with(respawn,"pitch",new FloatTag(0.0f));
            respawn=with(respawn,"angle",null);
            fields=with(fields,"respawn",new CompoundTag(respawn));
        }
        if(fields.get("RootVehicle") instanceof CompoundTag vehicle && vehicle.children().containsKey("Entity")) {
            var child=fresh(vehicle.children());
            child.put("Entity",entity(child.get("Entity"),0));
            fields.put("RootVehicle",new CompoundTag(child));
        }
        for(String side:List.of("ShoulderEntityLeft","ShoulderEntityRight"))
            if(fields.containsKey(side)) fields.put(side,entity(fields.get(side),0));
        if(fields.containsKey("ender_pearls"))
            fields.put("ender_pearls",mapped(fields.get("ender_pearls"),v -> entity(v,0)));
        if (version >= 3819 && usesLogicalInventory(fields)) {
            var typed = HistoricalPlayerMigration.inventory(new CompoundTag(fields),version,target);
            for (String key:INVENTORY) {
                Tag value = typed.children().get(key);
                if (value instanceof CompoundTag worn && key.equals("equipment") && target > 4312)
                    value = new CompoundTag(typedRecord(worn.children(),SLOTS));
                if (value != null) fields.put(key,value);
            }
        } else {
            for(String slotList:List.of("Inventory","EnderItems"))
                if(HistoricalPlayerMigration.readsInventory(fields.get(slotList)))
                    fields.put(slotList,mapped(fields.get(slotList),v -> item(v,0)));
            if(version<4312) {
                boolean unread = !HistoricalPlayerMigration.readsInventory(fields.get("Inventory"));
                fields=fresh(HistoricalEquipmentFix.player(new CompoundTag(fields),version,target).children());
                // Mixed stacks ignored by the old list can now be typed as individual worn slots.
                if(unread && target>4312 && fields.get("equipment") instanceof CompoundTag worn) {
                    var patched = fresh(worn.children());
                    var later = new WorldFolderPlayers(4312,target);
                    for(String slot:SLOTS) if(patched.containsKey(slot)) patched.put(slot,later.item(patched.get(slot),0));
                    fields.put("equipment",new CompoundTag(typedRecord(patched,SLOTS)));
                }
            }
        }
        if(version<4888 || fields.keySet().stream().anyMatch(TYPED::contains)) fields=copy(fields);
        return new CompoundTag(fields);
    }

    private static boolean usesLogicalInventory(Map<String,Tag> fields) {
        // Keep the filesystem writer's tagged choices, text diagnostics and list bound.
        for (String key : INVENTORY) {
            Tag value=fields.get(key);
            if (value instanceof ListTag list && list.elements().size()>4096) return false;
            if (value!=null && (requiresFileWriter(value,0) || HistoricalTerrainDataFixOracle.interactive(value)))
                return false;
        }
        return true;
    }

    private static boolean requiresFileWriter(Tag tag,int depth) {
        if (depth>=64) return true;
        if (tag instanceof CompoundTag map)
            return map.children().keySet().stream().anyMatch(FILEFIX_COMPONENTS::contains)
                    || map.children().values().stream().anyMatch(v -> requiresFileWriter(v,depth+1));
        return tag instanceof ListTag list && list.elements().stream().anyMatch(v -> requiresFileWriter(v,depth+1));
    }

    private Tag entity(Tag raw,int depth) {
        if(depth>16) throw unported("entity tree depth");
        if(version>=4769) {
            Tag fixed=HistoricalModernData.entity(raw,version,target);
            return modernEntityRecord(fixed,depth);
        }
        if(!(raw instanceof CompoundTag entity)) return raw;
        var m=fresh(entity.children());
        String id=m.get("id") instanceof StringTag name?name.value():"";
        if(id.equals("EntityHorse") && version<703) {
            int type=WorldFolderOracle.rawInt(m.remove("Type"),0);
            id=switch(type) {
                case 1 -> "minecraft:donkey"; case 2 -> "minecraft:mule";
                case 3 -> "minecraft:zombie_horse"; case 4 -> "minecraft:skeleton_horse";
                default -> "minecraft:horse";
            };
        }
        if (version<705) id=HistoricalEraPipeline.namespacedEarlyEntity(id);
        if(!PLAIN_ENTITIES.contains(id)) throw unported("historical entity "+id);
        for(String key:UNPORTABLE_ENTITY) if(m.containsKey(key)) throw unported("entity field "+key);
        m.put("id",new StringTag(id));
        if(version<=3086 && id.equals("minecraft:frog") && m.containsKey("Variant")) {
            Tag given=m.get("Variant");
            if(given instanceof StringTag) m.put("variant",given);
            else {
                int n=WorldFolderOracle.rawInt(given,-1);
                var names=List.of("temperate","warm","cold");
                if(n<0 || n>=names.size()) throw new OriginalFailure(
                        "java.lang.NullPointerException: Cannot invoke \"String.isEmpty()\" because \"data\" is null");
                m.put("variant",new StringTag("minecraft:"+names.get(n)));
            }
        }
        int remainingVersion=version;
        if(version>=1519 && version<2537) {
            // Passengers are processed by the ordinary typed traversal below.
            Tag passengers=m.remove("Passengers");
            m=fresh(HistoricalVillageEraFix.entity(new CompoundTag(m),version,2537) instanceof CompoundTag fixed
                    ?fixed.children():m);
            if(passengers!=null)m.put("Passengers",passengers);
            if(m.get("id") instanceof StringTag renamed)id=renamed.value();
            remainingVersion=2537;
        } else if(version<2516)
            m=fresh(HistoricalEntityUuids.entity(new CompoundTag(m),id,version,target).children());
        m=fresh(HistoricalAttributeFix.upgrade(new CompoundTag(m),id,remainingVersion,target).children());
        if(version<4290 && m.get("CustomName") instanceof StringTag custom) {
            if (version<1458 && target>=1458 && custom.value().isEmpty()
                    && WorldFolderLegacyItems.holdsNameableBlockEntity(new CompoundTag(m),0))
                throw new OriginalFailure("java.lang.ClassCastException: class com.mojang.datafixers.util.Pair cannot be cast to class com.mojang.serialization.Dynamic (com.mojang.datafixers.util.Pair and com.mojang.serialization.Dynamic are in unnamed module of loader 'app')");
            rejectPrimitiveText(custom);
            if(custom.value().isEmpty()) m.remove("CustomName");
            else m.put("CustomName",text(custom,version<1458));
        }
        if(version<4301) {
            var refreshed = new HashMap<String,Tag>();
            if (version<4300 && target>=4301 && REFRESH_SADDLE_REMAINDER.contains(id)) {
                var atSaddle = new WorldFolderPlayers(version,4300);
                for (String field:List.of("HandItems","ArmorItems"))
                    if (m.containsKey(field)) refreshed.put(field,mapped(m.get(field),v -> atSaddle.item(v,depth+1)));
                if (m.containsKey("body_armor_item")) refreshed.put("body_armor_item",atSaddle.item(m.get("body_armor_item"),depth+1));
            }
            m=fresh(HistoricalEquipmentFix.entity(new CompoundTag(m),id,version,target,
                    value -> item(value,depth+1)).children());
            m.putAll(refreshed);
            if(m.get("equipment") instanceof CompoundTag gear)
                m.put("equipment",new CompoundTag(typedRecord(gear.children(),SLOTS)));
        } else if(m.get("equipment") instanceof CompoundTag gear) {
            var equip=fresh(gear.children());
            for(String slot:SLOTS) if(equip.containsKey(slot)) equip.put(slot,item(equip.get(slot),depth+1));
            m.put("equipment",new CompoundTag(typedRecord(equip,SLOTS)));
        }
        if(version<4314 && id.equals("minecraft:turtle")) {
            for(String k:List.of("TravelPosX","TravelPosY","TravelPosZ")) m.remove(k);
            m=inlinePosition(m,"HomePosX","HomePosY","HomePosZ","home_pos");
            Tag egg=m.remove("HasEgg");
            if(egg!=null) m.put("has_egg",egg);
        }
        if(version<4424 && m.containsKey("locator_bar_icon"))
            m=with(m,"locator_bar_icon",icon(m.get("locator_bar_icon")));
        if(id.equals("minecraft:item") && m.containsKey("Item")) m.put("Item",item(m.get("Item"),depth+1));
        if(Set.of("minecraft:chest_minecart","minecraft:hopper_minecart").contains(id) && m.containsKey("Items"))
            m.put("Items",mapped(m.get("Items"),v -> item(v,depth+1)));
        if(m.containsKey("Passengers")) m.put("Passengers",mapped(m.get("Passengers"),v -> entity(v,depth+1)));
        return new CompoundTag(writtenChoice(m,List.of("CustomName","equipment","Passengers")));
    }

    private Tag modernEntityRecord(Tag fixed,int depth) {
        if (depth>16) throw new UnsupportedOperationException("historical entity tree depth");
        if (!(fixed instanceof CompoundTag entity) || !HistoricalEraPipeline.readsEntity(entity,target))
            return fixed;
        var fields=fresh(entity.children());
        if (fields.containsKey("Passengers"))
            fields.put("Passengers",mapped(fields.get("Passengers"),p -> modernEntityRecord(p,depth+1)));
        return new CompoundTag(writtenChoice(fields,List.of("CustomName","equipment","Passengers")));
    }

    private Tag item(Tag raw,int depth) {
        if(depth>16) throw unported("item recursion");
        if(version>=4769)return HistoricalModernData.item(raw,version,target);
        if(!(raw instanceof CompoundTag stack) || stack.children().isEmpty()) return raw;
        if(version<3818) return WorldFolderLegacyItems.componentize(stack,version,depth,target,(value,nest,until) ->
                (until==target ? this : new WorldFolderPlayers(version,until)).entity(value,nest));
        var map=fresh(stack.children());
        if(map.get("components") instanceof CompoundTag patches) {
            rejectPrimitiveText(patches.children().get("minecraft:custom_name"));
            rejectPrimitiveText(patches.children().get("minecraft:item_name"));
            var parts=fresh(HistoricalItemTooltips.upgrade(
                    HistoricalItemAttributes.upgrade(patches.children(),version,target),
                    version,target));
            if(parts.containsKey("minecraft:entity_data"))
                parts.put("minecraft:entity_data",entity(parts.get("minecraft:entity_data"),depth+1));
            if(parts.containsKey("minecraft:bees")) parts.put("minecraft:bees",mapped(parts.get("minecraft:bees"),v -> {
                if(!(v instanceof CompoundTag occupant)) return v;
                var fields=fresh(occupant.children());
                if(fields.containsKey("entity_data")) {
                    fields.put("entity_data",entity(fields.get("entity_data"),depth+1));
                    fields=copy(fields);
                }
                return new CompoundTag(fields);
            }));
            if(parts.containsKey("minecraft:block_entity_data"))
                parts.put("minecraft:block_entity_data",block(parts.get("minecraft:block_entity_data"),depth+1));
            map.put("components",new CompoundTag(parts));
        }
        return new CompoundTag(copy(map));
    }

    private Tag block(Tag raw,int depth) {
        if(depth>16) throw unported("block entity recursion");
        if(!(raw instanceof CompoundTag block)) return raw;
        var fields=fresh(block.children());
        if(!(fields.get("id") instanceof StringTag id)) throw unported("untyped historical item block entity");
        String kind=id.value();
        if(version>=1519 && version<2537)
            fields=fresh(HistoricalVillageEraFix.block(new CompoundTag(fields),kind,version,2537).children());
        if(kind.equals("minecraft:mob_spawner")) {
            if(fields.containsKey("SpawnData")) fields.put("SpawnData",spawn(fields.get("SpawnData"),depth+1));
            if(fields.containsKey("SpawnPotentials")) fields.put("SpawnPotentials",mapped(fields.get("SpawnPotentials"),v -> {
                if(!(v instanceof CompoundTag r)) return v;
                var e=fresh(r.children());
                if(e.containsKey("data")) e.put("data",spawn(e.get("data"),depth+1));
                return new CompoundTag(copy(e));
            }));
        } else if(Set.of("minecraft:chest","minecraft:trapped_chest","minecraft:shulker_box","minecraft:barrel",
                "minecraft:furnace","minecraft:smoker","minecraft:blast_furnace","minecraft:hopper",
                "minecraft:dispenser","minecraft:dropper","minecraft:brewing_stand","minecraft:campfire",
                "minecraft:chiseled_bookshelf","minecraft:crafter","minecraft:shelf").contains(kind)) {
            if(fields.containsKey("Items")) fields.put("Items",mapped(fields.get("Items"),v -> item(v,depth+1)));
        } else if(kind.equals("minecraft:jukebox")) {
            if(fields.containsKey("RecordItem")) fields.put("RecordItem",item(fields.get("RecordItem"),depth+1));
        } else if(!Set.of("minecraft:sign","minecraft:hanging_sign","minecraft:beacon","minecraft:end_gateway",
                "minecraft:brushable_block","minecraft:suspicious_sand").contains(kind))
            throw unported("historical typed item block entity "+kind);
        return HistoricalBlockEntities.upgrade(new CompoundTag(writtenChoice(fields,List.of("components"))),
                kind,version,target);
    }

    private Tag spawn(Tag raw,int depth) {
        if(!(raw instanceof CompoundTag spawn)) return raw;
        var fields=fresh(spawn.children());
        if(fields.containsKey("entity")) fields.put("entity",entity(fields.get("entity"),depth+1));
        return new CompoundTag(copy(fields));
    }

    private static HashMap<String,Tag> respawnFields(HashMap<String,Tag> map) {
        if(!(map.get("SpawnX") instanceof IntTag x) || !(map.get("SpawnY") instanceof IntTag y)
                || !(map.get("SpawnZ") instanceof IntTag z)) return map;
        var point=new HashMap<String,Tag>();
        point.put("pos",new IntArrayTag(new int[]{x.value(),y.value(),z.value()}));
        String[][] translate={{"SpawnAngle","angle"},{"SpawnDimension","dimension"},{"SpawnForced","forced"}};
        for(String[] row:translate) if(map.containsKey(row[0])) point=with(point,row[1],map.get(row[0]));
        for(String key:List.of("SpawnX","SpawnY","SpawnZ","SpawnAngle","SpawnDimension","SpawnForced")) map=with(map,key,null);
        return with(map,"respawn",new CompoundTag(point));
    }

    private static HashMap<String,Tag> inlinePosition(HashMap<String,Tag> map,String x,String y,String z,String name) {
        if(!(map.get(x) instanceof IntTag a) || !(map.get(y) instanceof IntTag b) || !(map.get(z) instanceof IntTag c)) return map;
        map=with(map,x,null);map=with(map,y,null);map=with(map,z,null);
        return with(map,name,new IntArrayTag(new int[]{a.value(),b.value(),c.value()}));
    }

    private void rejectPrimitiveText(Tag raw) {
        if (version>=1458 && HistoricalItemText.rejectedPrimitive(raw,version,target))
            throw new OriginalFailure("net.minecraft.ReportedException: Reading type");
    }

    private static Tag icon(Tag raw) {
        return raw instanceof CompoundTag icon?new CompoundTag(with(fresh(icon.children()),"style",new StringTag("minecraft:default"))):raw;
    }
    private static Tag text(StringTag raw,boolean legacy) {
        if(legacy) return new CompoundTag(Map.of("text",raw));
        return ScoreboardLabelFix.upgrade(raw,1458,false);
    }
    private static float flt(Tag raw) {
        return switch(raw) {
            case FloatTag t -> t.value(); case DoubleTag t -> (float)t.value();
            case IntTag t -> t.value(); case ByteTag t -> t.value(); case ShortTag t -> t.value();
            case LongTag t -> t.value(); case null,default -> 0.0f;
        };
    }
    static HashMap<String,Tag> fresh(Map<String,Tag> fields) {
        var out=new HashMap<String,Tag>();
        for(var e:fields.entrySet()) out.put(e.getKey(),e.getValue());
        return out;
    }
    static HashMap<String,Tag> copy(Map<String,Tag> previous) { return new HashMap<>(previous); }
    static HashMap<String,Tag> with(Map<String,Tag> m,String key,Tag value) {
        var out=copy(m);
        if(value==null) out.remove(key); else out.put(key,value);
        return out;
    }
    private static HashMap<String,Tag> writtenChoice(Map<String,Tag> fields,List<String> keys) {
        var m=fresh(fields);
        return keys.stream().anyMatch(m::containsKey)?copy(m):m;
    }
    private static HashMap<String,Tag> typedRecord(Map<String,Tag> fields,List<String> keys) {
        var out=new HashMap<String,Tag>();
        for(var e:fields.entrySet()) if(!keys.contains(e.getKey())) out.put(e.getKey(),e.getValue());
        if(!out.isEmpty()) out=copy(out);
        for(String key:keys.reversed()) if(fields.containsKey(key)) {
            if(out.isEmpty()) out.put(key,fields.get(key));
            else out=with(out,key,fields.get(key));
        }
        return out;
    }
    private static Tag mapped(Tag raw,java.util.function.UnaryOperator<Tag> transform) {
        if(!(raw instanceof ListTag list)) return raw;
        if(list.elements().size()>4096) throw new UnsupportedOperationException("historical player list bound");
        return new ListTag(list.elementType(),list.elements().stream().map(transform).toList());
    }
    private UnsupportedOperationException unported(String detail) {
        return new UnsupportedOperationException(detail+" from version "+version);
    }
    private static Upgrade unchanged(CompoundTag data) { return new Upgrade(data,List.of(),null,null); }
    static final class OriginalFailure extends RuntimeException {
        private static final long serialVersionUID=1L;
        OriginalFailure(String message) { super(message); }
    }
}
