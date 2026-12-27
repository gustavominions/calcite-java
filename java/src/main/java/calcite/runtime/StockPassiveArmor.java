package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.StockItemAttributes;
import calcite.wire.StockItemEnchantments;

/** Exact ordinary stock ARMOR attribute projection, not a general attribute owner. */
final class StockPassiveArmor {
    static final int UNKNOWN=-1;
    private static final int ARMOR=StockItemAttributes.typeId("minecraft:armor");
    private StockPassiveArmor(){}

    // Native player's supplied armor base is zero. Do not invent the
    // effective total for a saved custom base/permanent modifier instance.
    static boolean defaultBase(CompoundTag saved){
        if(saved==null)return true;
        Tag raw=saved.children().get("attributes");
        if(raw==null)return true;
        if(!(raw instanceof ListTag entries))return false;
        boolean seen=false;
        for(Tag t:entries.elements()){
            if(!(t instanceof CompoundTag row)||!(row.children().get("id") instanceof StringTag id))return false;
            if(!id.value().equals("armor")&&!id.value().equals(":armor")&&!id.value().equals("minecraft:armor"))continue;
            if(seen)return false;
            seen=true;
            Tag base=row.children().get("base");
            double value=switch(base){
                case null->0;case ByteTag x->x.value();case ShortTag x->x.value();case IntTag x->x.value();
                case LongTag x->x.value();case FloatTag x->x.value();case DoubleTag x->x.value();default->Double.NaN;
            };
            if(value!=0)return false;
            Tag modifiers=row.children().get("modifiers");
            if(modifiers!=null&&(!(modifiers instanceof ListTag list)||!list.elements().isEmpty()))return false;
        }
        return true;
    }

    // Native broken(): clamp damage to max_damage; unbreakable suppresses
    // the broken guard. Keep actual stock damage/use patches unchanged.
    private static boolean broken(ScalarItemStacks items,Stack stack){
        if(!(items.effective(stack,Component.MAX_DAMAGE) instanceof NumberValue max)
                ||items.effective(stack,Component.UNBREAKABLE)!=null
                ||!(items.effective(stack,Component.DAMAGE) instanceof NumberValue damage))return false;
        int kept=damage.value()<0?0:Math.min(damage.value(),max.value());
        return kept>=max.value();
    }

    /** Canonical stock slot contribution, restricted to unique integer
     * ADD_VALUE armor modifiers. No heap map, sort or floating reduction.
     * Custom IDs/order/enchantment attribute effects are not projected. */
    static int slot(ScalarItemStacks items,Stack stack,Equipment slot){
        if(stack==null)return 0;
        // Player body/saddle gear isn't an admitted ordinary player
        // equipment attribute owner.
        if(slot==Equipment.BODY||slot==Equipment.SADDLE)return UNKNOWN;
        for(var change:stack.patch())if(change.component()==Component.ATTRIBUTE_MODIFIERS)return UNKNOWN;
        Value enchantments=items.effective(stack,Component.ENCHANTMENTS);
        if(enchantments instanceof EnchantmentValue one&&!one.empty()
                ||enchantments instanceof StockItemEnchantments.Levels many&&!many.entries().isEmpty()
                ||enchantments!=null&&!(enchantments instanceof EnchantmentValue||enchantments instanceof StockItemEnchantments.Levels))return UNKNOWN;
        if(broken(items,stack))return 0;
        Value raw=items.effective(stack,Component.ATTRIBUTE_MODIFIERS);
        if(raw==null)return 0;
        if(!(raw instanceof StockItemAttributes.Modifiers modifiers))return UNKNOWN;
        int value=0;boolean found=false;
        for(var modifier:modifiers.entries()){
            if(modifier.attribute()!=ARMOR)continue;
            // Every pinned armor modifier's id and group identify at most
            // one real slot. The integers add exactly in any native map
            // traversal. Reject an unexpected shape rather than assuming.
            String id=switch(modifier.slot()){
                case HEAD->"minecraft:armor.helmet";case CHEST->"minecraft:armor.chestplate";
                case LEGS->"minecraft:armor.leggings";case FEET->"minecraft:armor.boots";
                case BODY->"minecraft:armor.body";default->null;
            };
            if(id==null||!id.equals(modifier.id())||modifier.operation()!=StockItemAttributes.Operation.ADD_VALUE
                    ||modifier.amount()<0||modifier.amount()>30||modifier.amount()!=(int)modifier.amount()||found)return UNKNOWN;
            found=true;
            if(switch(modifier.slot()){
                case HEAD->slot==Equipment.HEAD;case CHEST->slot==Equipment.CHEST;
                case LEGS->slot==Equipment.LEGS;case FEET->slot==Equipment.FEET;
                default->false;
            })value=(int)modifier.amount();
        }
        return value;
    }

    static int sanitize(int value){return Math.clamp(value,0,30);}
}
