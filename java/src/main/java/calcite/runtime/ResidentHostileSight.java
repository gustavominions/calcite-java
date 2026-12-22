package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.IOException;
import java.util.*;

record ResidentHostileSight(double zombie,double blaze){
    static final ResidentHostileSight PLAIN=new ResidentHostileSight(1,1);
    record Masks(Set<String> zombie,Set<String> blaze){
        static Masks read(PinnedVanillaRegistrySnapshot registry)throws IOException{
            var zombies=new HashSet<String>();var blazes=new HashSet<String>();
            var types=StatisticRegistry.VANILLA_26_4_1;
            int z=types.entityTypeId("minecraft:zombie"),b=types.entityTypeId("minecraft:blaze");
            for(var group:ConfigurationPackets.readTags(registry.tagPacket()))if(group.registry().equals("minecraft:entity_type"))
                for(var tag:group.tags()){
                    if(tag.ids().contains(z))zombies.add(tag.name());
                    if(tag.ids().contains(b))blazes.add(tag.name());
                }
            return new Masks(Set.copyOf(zombies),Set.copyOf(blazes));
        }
    }
    static ResidentHostileSight worn(boolean shift,boolean invisible,Map<Equipment,Stack> equipment,Masks masks){
        int armor=0;
        for(var slot:List.of(Equipment.FEET,Equipment.LEGS,Equipment.CHEST,Equipment.HEAD))
            if(equipment.containsKey(slot))armor++;
        double base=shift?.8:1;
        if(invisible)base*=.7*Math.max(.1F,armor/4F);
        double z=base,b=base;var items=ScalarItemStacks.builtin();
        for(var slot:Equipment.values()){
            var stack=equipment.get(slot);if(stack==null)continue;
            if(!(items.effective(stack,Component.MOB_VISIBILITY) instanceof StockItemEquipmentData.Visibility v)
                    ||!(items.effective(stack,Component.EQUIPPABLE) instanceof StockItemEquipmentData.Equippable e)
                    ||!e.slot().name().equals(slot.name()))continue;
            var ref=v.entities();
            if(ref.tag()!=null?masks.zombie().contains(ref.tag()):ref.names().contains("minecraft:zombie"))z*=v.amount();
            if(ref.tag()!=null?masks.blaze().contains(ref.tag()):ref.names().contains("minecraft:blaze"))b*=v.amount();
        }
        return new ResidentHostileSight(Math.clamp(z,0,10),Math.clamp(b,0,10));
    }
    static double follow(CompoundTag row,double fallback){
        if(!(row.children().get("attributes") instanceof ListTag attrs))return fallback;
        for(var entry:attrs.elements()){
            if(!(entry instanceof CompoundTag attr)||!new StringTag("minecraft:follow_range").equals(attr.children().get("id")))continue;
            if(!(attr.children().get("base") instanceof DoubleTag base)||!Double.isFinite(base.value()))return fallback;
            double added=0,scaled=0,total=0;int seen=0;var ids=new HashSet<String>();
            if(attr.children().get("modifiers") instanceof ListTag mods)for(var item:mods.elements()){
                if(!(item instanceof CompoundTag m)||!(m.children().get("operation") instanceof StringTag op)
                        ||!(m.children().get("amount") instanceof DoubleTag amount)||!Double.isFinite(amount.value())
                        ||!(m.children().get("id") instanceof StringTag id)||!ids.add(id.value()))return fallback;
                int bit=switch(op.value()){
                    case "add_value"->{added=amount.value();yield 1;}
                    case "add_multiplied_base"->{scaled=amount.value();yield 2;}
                    case "add_multiplied_total"->{total=amount.value();yield 4;}
                    default->0;
                };
                // Multiple modifiers in one operation need the native attribute-map traversal order.
                if(bit==0||(seen&bit)!=0)return fallback;
                seen|=bit;
            }
            double value=base.value()+added;
            value=(value+value*scaled)*(1+total);
            return Double.isNaN(value)?0:Math.clamp(value,0,2048);
        }
        return fallback;
    }
    double score(boolean isBlaze,Vec3 feet,double eyeY,Vec3 player,double range){
        double dx=player.x()-feet.x(),dy=player.y()-feet.y(),dz=player.z()-feet.z();
        double limit=Math.max(2,range*(isBlaze?blaze:zombie));
        if(dx*dx+dy*dy+dz*dz>limit*limit)return Double.POSITIVE_INFINITY;
        dy=player.y()-eyeY;
        return dx*dx+dy*dy+dz*dz;
    }
}
