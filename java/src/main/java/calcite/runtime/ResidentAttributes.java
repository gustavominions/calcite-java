package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.Map;

/** Unmodified saved attributes used by the stock resident simulation. */
final class ResidentAttributes {
    record Fall(double safe,double multiplier){}
    static Fall fall(CompoundTag root){
        var fields=root.children();
        if(fields.containsKey("Passengers")||fields.containsKey("Vehicle")||fields.containsKey("current_explosion_impact_pos"))return null;
        if(fields.get("active_effects") instanceof ListTag effects&&!effects.elements().isEmpty())return null;
        if(fields.get("equipment") instanceof CompoundTag gear)for(var item:gear.children().values()){
            if(item instanceof CompoundTag stack&&stack.children().get("components") instanceof CompoundTag components){
                var tags=components.children();
                if(tags.containsKey("minecraft:enchantments")||tags.containsKey("minecraft:attribute_modifiers"))return null;
            }
        }
        double safe=plainBase(fields,"minecraft:safe_fall_distance",3,-1024,1024);
        double multiplier=plainBase(fields,"minecraft:fall_damage_multiplier",1,0,100);
        return Double.isFinite(safe)&&Double.isFinite(multiplier)?new Fall(safe,multiplier):null;
    }
    static double plainBase(Map<String,Tag> fields,String key,double fallback,double min,double max){
        double value=fallback;
        if(fields.get("attributes") instanceof ListTag list)for(var row:list.elements()){
            if(!(row instanceof CompoundTag attr)||!(attr.children().get("id") instanceof StringTag id)||!key.equals(id.value()))continue;
            if(attr.children().get("modifiers") instanceof ListTag mods&&!mods.elements().isEmpty())return Double.NaN;
            double base=switch(attr.children().get("base")){
                case DoubleTag v->v.value();case FloatTag v->v.value();case LongTag v->v.value();
                case IntTag v->v.value();case ByteTag v->v.value();case ShortTag v->v.value();case null, default->Double.NaN;
            };
            if(!Double.isFinite(base))return Double.NaN;
            value=Math.clamp(base,min,max);
        }
        return value;
    }
    private ResidentAttributes(){}
}
