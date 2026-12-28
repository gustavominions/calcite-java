package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.IOException;
import java.util.*;

record ResidentHostileSight(double zombie,double blaze,TemptVisibility tempt,double slime){
    record TemptVisibility(double cow,double mooshroom,double pig,double sheep,double chicken){
        static final TemptVisibility PLAIN=new TemptVisibility(1,1,1,1,1);
        double toward(String species){return switch(species){
            case "minecraft:cow"->cow;case "minecraft:mooshroom"->mooshroom;
            case "minecraft:pig"->pig;case "minecraft:sheep"->sheep;case "minecraft:chicken"->chicken;
            default->1;
        };}
    }
    ResidentHostileSight(double zombie,double blaze){this(zombie,blaze,TemptVisibility.PLAIN,1);}
    ResidentHostileSight(double zombie,double blaze,TemptVisibility tempt){this(zombie,blaze,tempt,1);}
    static final ResidentHostileSight PLAIN=new ResidentHostileSight(1,1);
    private static final List<String> TEMPT_TYPES=List.of("minecraft:slime","minecraft:cow","minecraft:mooshroom","minecraft:pig","minecraft:sheep","minecraft:chicken");
    record Masks(Set<String> zombie,Set<String> blaze,Map<String,Set<String>> ordinary){
        Masks(Set<String> zombie,Set<String> blaze){this(zombie,blaze,Map.of());}
        static Masks read(PinnedVanillaRegistrySnapshot registry)throws IOException{
            var zombies=new HashSet<String>();var blazes=new HashSet<String>();
            var types=StatisticRegistry.VANILLA_26_4_1;
            var ordinary=new HashMap<String,Set<String>>();
            var ids=new HashMap<Integer,Set<String>>();
            for(var species:TEMPT_TYPES){var names=new HashSet<String>();ordinary.put(species,names);ids.put(types.entityTypeId(species),names);}
            int z=types.entityTypeId("minecraft:zombie"),b=types.entityTypeId("minecraft:blaze");
            for(var group:ConfigurationPackets.readTags(registry.tagPacket()))if(group.registry().equals("minecraft:entity_type"))
                for(var tag:group.tags()){
                    if(tag.ids().contains(z))zombies.add(tag.name());
                    if(tag.ids().contains(b))blazes.add(tag.name());
                    for(var entry:ids.entrySet())if(tag.ids().contains(entry.getKey()))entry.getValue().add(tag.name());
                }
            ordinary.replaceAll((key,names)->Set.copyOf(names));
            return new Masks(Set.copyOf(zombies),Set.copyOf(blazes),Map.copyOf(ordinary));
        }
    }
    static ResidentHostileSight worn(boolean shift,boolean invisible,Map<Equipment,Stack> equipment,Masks masks){
        int armor=0;
        for(var slot:List.of(Equipment.FEET,Equipment.LEGS,Equipment.CHEST,Equipment.HEAD))
            if(equipment.containsKey(slot))armor++;
        double base=shift?.8:1;
        if(invisible)base*=.7*Math.max(.1F,armor/4F);
        double z=base,b=base,slime=base,cow=base,mooshroom=base,pig=base,sheep=base,chicken=base;
        var items=ScalarItemStacks.builtin();
        for(var slot:Equipment.values()){
            var stack=equipment.get(slot);if(stack==null)continue;
            if(!(items.effective(stack,Component.MOB_VISIBILITY) instanceof StockItemEquipmentData.Visibility v)
                    ||!(items.effective(stack,Component.EQUIPPABLE) instanceof StockItemEquipmentData.Equippable e)
                    ||!e.slot().name().equals(slot.name()))continue;
            var ref=v.entities();
            if(ref.tag()!=null?masks.zombie().contains(ref.tag()):ref.names().contains("minecraft:zombie"))z*=v.amount();
            if(ref.tag()!=null?masks.blaze().contains(ref.tag()):ref.names().contains("minecraft:blaze"))b*=v.amount();
            if(affects(ref,masks,"minecraft:slime"))slime*=v.amount();
            if(affects(ref,masks,"minecraft:cow"))cow*=v.amount();
            if(affects(ref,masks,"minecraft:mooshroom"))mooshroom*=v.amount();
            if(affects(ref,masks,"minecraft:pig"))pig*=v.amount();
            if(affects(ref,masks,"minecraft:sheep"))sheep*=v.amount();
            if(affects(ref,masks,"minecraft:chicken"))chicken*=v.amount();
        }
        return new ResidentHostileSight(Math.clamp(z,0,10),Math.clamp(b,0,10),
                new TemptVisibility(Math.clamp(cow,0,10),Math.clamp(mooshroom,0,10),
                Math.clamp(pig,0,10),Math.clamp(sheep,0,10),Math.clamp(chicken,0,10)),Math.clamp(slime,0,10));
    }
    private static boolean affects(StockItemUseData.References ref,Masks masks,String species){
        return ref.tag()!=null?masks.ordinary().getOrDefault(species,Set.of()).contains(ref.tag()):ref.names().contains(species);
    }
    double score(boolean isBlaze,Vec3 feet,double eyeY,Vec3 player,double range){
        double dx=player.x()-feet.x(),dy=player.y()-feet.y(),dz=player.z()-feet.z();
        double limit=Math.max(2,range*(isBlaze?blaze:zombie));
        if(dx*dx+dy*dy+dz*dz>limit*limit)return Double.POSITIVE_INFINITY;
        dy=player.y()-eyeY;
        return dx*dx+dy*dy+dz*dz;
    }
}
