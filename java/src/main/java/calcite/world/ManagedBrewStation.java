package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import java.util.List;
import java.util.Set;

/** Existing canonical stock brewing row. Admits only the stock potion component
 * (no custom colors/names/effects), ordinary ingredients and exact native clocks. */
public final class ManagedBrewStation {
    private static final Set<String> FIELDS=Set.of("id","x","y","z","Items","BrewTime","total_brew_time","Fuel","total_fuel","speed_multiplier");
    private static final Set<String> BOTTLES=Set.of("minecraft:potion","minecraft:splash_potion","minecraft:lingering_potion");
    private ManagedBrewStation(){}
    public static boolean kind(String id){return "minecraft:brewing_stand".equals(id);}
    public static boolean plainPotion(ScalarItemStacks.Stack stack){
        if(stack==null||stack.count()!=1||!BOTTLES.contains(StockItemData.name(stack.item()))||stack.patch().size()!=1)return false;
        var patch=stack.patch().getFirst();
        return patch.component()==ScalarItemStacks.Component.POTION_CONTENTS&&patch.value() instanceof ScalarItemStacks.PotionValue potion&&
                potion.potion()!=null&&potion.potion().startsWith("minecraft:")&&potion.customColor()==null&&potion.customName()==null&&potion.effects().isEmpty();
    }
    public static boolean canonical(CompoundTag row){
        var fields=row.children();
        if(!fields.keySet().equals(FIELDS)||!(fields.get("id") instanceof StringTag id)||!kind(id.value())||
                !(fields.get("x") instanceof IntTag)||!(fields.get("y") instanceof IntTag)||!(fields.get("z") instanceof IntTag)||
                !(fields.get("speed_multiplier") instanceof FloatTag speed)||!(speed.value()==1f||speed.value()==2f)||
                !(fields.get("Items") instanceof ListTag list)||list.elements().size()>5||
                list.elementType()!=(list.elements().isEmpty()?0:10))return false;
        for(String key:List.of("BrewTime","total_brew_time","Fuel","total_fuel"))
            if(!(fields.get(key) instanceof IntTag value)||value.value()<0||value.value()>1_000_000)return false;
        if(((IntTag)fields.get("BrewTime")).value()>((IntTag)fields.get("total_brew_time")).value()||
                ((IntTag)fields.get("Fuel")).value()>((IntTag)fields.get("total_fuel")).value())return false;
        int last=-1;
        for(var raw:list.elements()){
            if(!(raw instanceof CompoundTag stack)||!(stack.children().get("Slot") instanceof ByteTag index)||index.value()<=last||index.value()>=5)return false;
            int slot=last=index.value();var decoded=ManagedHeatStation.canonicalStack(stack,slot<3);if(decoded==null)return false;
            String name=StockItemData.name(decoded.item());
            if(slot<3){
                if(!plainPotion(decoded)&&!(name.equals("minecraft:glass_bottle")&&decoded.count()==1&&decoded.patch().isEmpty()))return false;
            }else if(slot==4&&!name.equals("minecraft:blaze_powder")||slot==3&&Set.of("minecraft:dragon_breath","minecraft:honey_bottle","minecraft:lava_bucket","minecraft:water_bucket","minecraft:milk_bucket").contains(name))return false;
        }
        return true;
    }
}
