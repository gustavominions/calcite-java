package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;

/** Ordinary saved mob fall attributes and the stock block's fallOn multiplier. */
final class StockLanding {
    record Attributes(double safe,double multiplier){}
    static Attributes residentAttributes(CompoundTag root){
        var fields=root.children();
        if(fields.containsKey("Passengers")||fields.containsKey("Vehicle")||fields.containsKey("current_explosion_impact_pos"))return null;
        if(fields.get("active_effects") instanceof ListTag effects&&!effects.elements().isEmpty())return null;
        if(fields.get("equipment") instanceof CompoundTag gear)for(var item:gear.children().values()){
            if(item instanceof CompoundTag stack&&stack.children().get("components") instanceof CompoundTag components){
                var tags=components.children();
                if(tags.containsKey("minecraft:enchantments")||tags.containsKey("minecraft:attribute_modifiers"))return null;
            }
        }
        double safe=3,multiplier=1;
        if(fields.get("attributes") instanceof ListTag list)for(var row:list.elements()){
            if(!(row instanceof CompoundTag attr)||!(attr.children().get("id") instanceof StringTag id))continue;
            boolean distance=id.value().equals("minecraft:safe_fall_distance");
            if(!distance&&!id.value().equals("minecraft:fall_damage_multiplier"))continue;
            if(attr.children().get("modifiers") instanceof ListTag mods&&!mods.elements().isEmpty())return null;
            double base=switch(attr.children().get("base")){
                case DoubleTag v->v.value();case FloatTag v->v.value();case LongTag v->v.value();
                case IntTag v->v.value();case ByteTag v->v.value();case ShortTag v->v.value();case null, default->Double.NaN;
            };
            if(!Double.isFinite(base))return null;
            if(distance)safe=Math.clamp(base,-1024,1024);else multiplier=Math.clamp(base,0,100);
        }
        return new Attributes(safe,multiplier);
    }
    static boolean immuneResident(String type){return type.equals("minecraft:chicken")||type.equals("minecraft:blaze");}
    static BlockPos onBlock(TicketedStockLevel level,Vec3 feet,BlockPos support){
        int y=(int)Math.floor(feet.y()-(double).2F);
        if(support==null)return new BlockPos((int)Math.floor(feet.x()),y,(int)Math.floor(feet.z()));
        if(support.y()==y)return support;
        var state=level.block(support);
        if(state.isPresent()){
            String name=blockName(VanillaWorldRegistries.v26_4_1().commandText(state.getAsInt()));
            if(name.endsWith("_fence")||name.endsWith("_wall")||name.endsWith("_fence_gate"))return support;
        }
        return new BlockPos(support.x(),y,support.z());
    }
    private static String blockName(String text){
        int bracket=text.indexOf('[');
        return bracket<0?text:text.substring(0,bracket);
    }
    static int damage(int state,MovementShapeCatalog shapes,double fell,double safe,double multiplier){
        if(!(fell>0))return 0;
        var registry=VanillaWorldRegistries.v26_4_1();
        String text=registry.commandText(state),name=blockName(text);
        float modifier=1F;
        switch(name){
            case "minecraft:hay_block","minecraft:honey_block" -> modifier=.2F;
            case "minecraft:slime_block","minecraft:powder_snow" -> {return 0;}
            case "minecraft:pointed_dripstone","minecraft:icicle" -> {
                if(text.contains("vertical_direction=up")&&(text.contains("thickness=tip,")||text.endsWith("thickness=tip]"))){fell+=2.5;modifier=2F;}
            }
            default -> fell*=1F-shapes.factors(registry.blockType(state)).fallDistanceReduction();
        }
        return Math.max(0,(int)Math.floor((fell+1e-6-safe)*modifier*multiplier));
    }
    private StockLanding(){}
}
