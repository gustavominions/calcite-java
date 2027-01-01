package calcite.runtime;

import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.*;

/** Authored MushroomCow shear loot and the ordinary adult conversion save projection. */
final class StockMooshroomShear {
    static final String PATH="shearing/mooshroom",SEQUENCE="minecraft:"+PATH;
    static final int DROPS=5;
    private StockMooshroomShear(){}
    static boolean matches(Map<String,Object> docs){
        var children=new ArrayList<Map<String,Object>>(2);
        for(String variant:List.of("red","brown")){
            String path=PATH+"/"+variant;
            children.add(Map.of("type","minecraft:loot_table","value","minecraft:"+path,
                    "condition",Map.of("type","minecraft:entity_properties","entity","this","predicate",
                            Map.of("minecraft:components",Map.of("minecraft:mooshroom/variant",variant)))));
            if(!Map.of("type","minecraft:shearing","random_sequence","minecraft:"+path,"pools",List.of(Map.of(
                    "rolls",new NumberToken("5"),"entries",List.of(Map.of("type","minecraft:item","name","minecraft:"+variant+"_mushroom")))))
                    .equals(docs.get(path)))return false;
        }
        return Map.of("type","minecraft:shearing","random_sequence",SEQUENCE,"pools",List.of(Map.of(
                "rolls",new NumberToken("1"),"entries",List.of(Map.of("type","minecraft:alternatives","children",children)))))
                .equals(docs.get(PATH));
    }
    static Stack mushroom(int variant){
        if(variant<0||variant>1)throw new IllegalArgumentException("stock mooshroom variant");
        return new Stack(StockItemData.id(variant==0?"minecraft:red_mushroom":"minecraft:brown_mushroom"),1,List.of());
    }
    static boolean ordinary(Map<String,Tag> f){
        // The current supported resident is a dry ordinary adult body.
        // Exclude owners that would need effects, riding/leash, frozen, or an
        // authored custom entity attribute/body-size conversion.
        var type=f.get("Type");
        if(type!=null&&(!(type instanceof StringTag v)||!Set.of("red","brown").contains(v.value())))return false;
        if(f.containsKey("active_effects")||f.containsKey("Passengers")||f.containsKey("Vehicle")||f.containsKey("leash")
                ||f.containsKey("Leash")||f.containsKey("sleeping_pos")||f.containsKey("TicksFrozen")||f.containsKey("HasVisualFire")
                ||f.containsKey("current_explosion_impact_pos")||f.containsKey("last_hurt_by_mob")||f.containsKey("last_hurt_by_player"))return false;
        if(f.get("Fire")!=null&&(!(f.get("Fire") instanceof ShortTag fire)||fire.value()>0))return false;
        if(f.get("attributes")!=null){
            if(!(f.get("attributes") instanceof ListTag rows))return false;
            for(var entry:rows.elements()){
                if(!(entry instanceof CompoundTag a)||!(a.children().get("id") instanceof StringTag key))return false;
                if(key.value().equals("minecraft:scale")||key.value().equals("scale"))return false;
            }
        }
        if(f.get("AbsorptionAmount")!=null&&!new FloatTag(0).equals(f.get("AbsorptionAmount")))return false;
        if(f.get("FallFlying")!=null&&!new ByteTag((byte)0).equals(f.get("FallFlying")))return false;
        return true;
    }
    static CompoundTag cow(CompoundTag source,UUID id){
        var old=source.children();var out=new LinkedHashMap<String,Tag>();
        // Mob.made, not finalize_spawn: conversion resets health, normal
        // attributes, equipment, love, age lock and air to the fresh cow.
        out.put("id",new StringTag("minecraft:cow"));out.put("UUID",LiveItemEntities.uuidTag(id));
        for(String key:List.of("Pos","Motion","Rotation","fall_distance","OnGround","HurtTime","Age","ForcedAge",
                "LeftHanded","NoAI","PersistenceRequired","Invulnerable","invulnerable_time","PortalCooldown","NoGravity",
                "CustomName","CustomNameVisible","Silent","Tags","data")){
            if(old.containsKey(key))out.put(key,old.get(key));
        }
        out.put("Health",new FloatTag(10));out.put("Air",new ShortTag((short)300));out.put("Fire",new ShortTag((short)0));
        out.put("DeathTime",new ShortTag((short)0));out.put("AbsorptionAmount",new FloatTag(0));
        out.put("FallFlying",new ByteTag((byte)0));out.put("CanPickUpLoot",new ByteTag((byte)0));
        out.put("Brain",new CompoundTag(Map.of("memories",new CompoundTag(Map.of()))));
        out.put("attributes",new ListTag(0,List.of()));
        out.put("AgeLocked",new ByteTag((byte)0));out.put("InLove",new IntTag(0));
        out.put("variant",new StringTag("minecraft:temperate"));out.put("sound_variant",new StringTag("minecraft:classic"));
        for(String k:List.of("LeftHanded","OnGround","Invulnerable","PersistenceRequired"))out.putIfAbsent(k,new ByteTag((byte)0));
        out.putIfAbsent("PortalCooldown",new IntTag(0));out.putIfAbsent("HurtTime",new ShortTag((short)0));
        return new CompoundTag(out);
    }
}
