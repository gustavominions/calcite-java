package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import java.util.List;
import java.util.Set;

/** Exact stock heat station row admitted by the managed block-entity owner.
 * No loot, locks, components, dropped remainders or noncanonical aliases. */
public final class ManagedHeatStation {
    private static final Set<String> KINDS=Set.of("minecraft:furnace","minecraft:blast_furnace","minecraft:smoker");
    private static final Set<String> FIELDS=Set.of("id","x","y","z","Items","lit_time_remaining","lit_total_time",
            "cooking_time_spent","cooking_total_time","speed_multiplier","RecipesUsed");
    private ManagedHeatStation(){}
    public static boolean kind(String id){return KINDS.contains(id);}
    public static boolean stationKind(String id){return kind(id)||ManagedBrewStation.kind(id);}
    public static boolean canonicalStation(CompoundTag row){return canonical(row)||ManagedBrewStation.canonical(row);}
    /** Shared strict canonical storage codec for stock station slots. */
    static ScalarItemStacks.Stack canonicalStack(CompoundTag stack,boolean potion){
        var fields=stack.children();
        if(!(fields.get("Slot") instanceof ByteTag)||!(fields.get("id") instanceof StringTag name)||!name.value().startsWith("minecraft:")||
                !(fields.get("count") instanceof IntTag count)||count.value()<1)return null;
        boolean plain=fields.keySet().equals(Set.of("Slot","id","count"));
        if(!plain&&(!potion||!fields.keySet().equals(Set.of("Slot","id","count","components"))||
                !(fields.get("components") instanceof CompoundTag components)||!components.children().keySet().equals(Set.of("minecraft:potion_contents"))||
                !(components.children().get("minecraft:potion_contents") instanceof CompoundTag content)||!content.children().keySet().equals(Set.of("potion"))))return null;
        var read=StockItemData.fromSavedPlay(stack);var value=read.stack();
        if(read.status()!=StockItemData.Read.DecodedStatus.OK||value==null||value.count()!=count.value()||!StockItemData.name(value.item()).equals(name.value())||
                !(ScalarItemStacks.builtin().effective(value,ScalarItemStacks.Component.MAX_STACK_SIZE) instanceof ScalarItemStacks.NumberValue max)||count.value()>max.value()||
                (plain?!value.patch().isEmpty():!ManagedBrewStation.plainPotion(value)))return null;
        return value;
    }
    public static boolean canonical(CompoundTag row){
        var fields=row.children();
        if(!fields.keySet().equals(FIELDS)||!(fields.get("id") instanceof StringTag id)||!kind(id.value())||
                !(fields.get("x") instanceof IntTag)||!(fields.get("y") instanceof IntTag)||!(fields.get("z") instanceof IntTag)||
                !(fields.get("speed_multiplier") instanceof FloatTag speed)||!(speed.value()==1f||speed.value()==2f)||
                !(fields.get("RecipesUsed") instanceof CompoundTag used)||used.children().size()>256||
                !(fields.get("Items") instanceof ListTag list)||list.elements().size()>3||
                list.elementType()!=(list.elements().isEmpty()?0:10))return false;
        for(String key:List.of("lit_time_remaining","lit_total_time","cooking_time_spent","cooking_total_time"))
            if(!(fields.get(key) instanceof IntTag value)||value.value()<0||value.value()>1_000_000)return false;
        if(((IntTag)fields.get("lit_time_remaining")).value()>((IntTag)fields.get("lit_total_time")).value()||
                ((IntTag)fields.get("cooking_time_spent")).value()>((IntTag)fields.get("cooking_total_time")).value())return false;
        for(var entry:used.children().entrySet())if(!entry.getKey().matches("minecraft:[a-z0-9_./-]+")||
                !(entry.getValue() instanceof IntTag n)||n.value()<1||n.value()>1_000_000)return false;
        int last=-1;
        for(var raw:list.elements()){
            if(!(raw instanceof CompoundTag stack)||!(stack.children().get("Slot") instanceof ByteTag slot)||slot.value()<=last||slot.value()>=3)return false;
            last=slot.value();var decoded=canonicalStack(stack,false);if(decoded==null)return false;
            if(slot.value()==1&&Set.of("minecraft:lava_bucket","minecraft:water_bucket","minecraft:milk_bucket","minecraft:honey_bottle").contains(StockItemData.name(decoded.item())))return false;
        }
        return true;
    }
}
