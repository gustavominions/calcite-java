package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.StockItemAttributes;
import calcite.world.StockItemData;
import java.util.HashMap;

/** The two attributes read by the stock zombie and blaze's target and melee goals. */
record ResidentCombatAttributes(double follow,double damage) {
    private static final String FOLLOW="minecraft:follow_range",DAMAGE="minecraft:attack_damage";
    private static final int FOLLOW_ID=StockItemAttributes.typeId(FOLLOW),DAMAGE_ID=StockItemAttributes.typeId(DAMAGE);
    private record Modifier(String id,double amount,int op){
        int hash(){
            int split=id.indexOf(':');
            int key=31*id.substring(0,split).hashCode()+id.substring(split+1).hashCode();
            int h=key*0x9e3779b9;return h^(h>>>16);
        }
    }
    // Fastutil's operation maps iterate down the backing table, not in insertion or ID order.
    private static final class Operation {
        Modifier[] rows=new Modifier[32];int size;
        void put(Modifier m){
            int mask=rows.length-1,i=m.hash()&mask;
            while(rows[i]!=null&&!rows[i].id().equals(m.id()))i=(i+1)&mask;
            if(rows[i]!=null){rows[i]=m;return;}
            rows[i]=m;
            if(++size>rows.length*3/4)resize(rows.length*2);
        }
        void resize(int n){
            var old=rows;rows=new Modifier[n];size=0;
            for(int i=old.length-1;i>=0;i--)if(old[i]!=null)put(old[i]);
        }
        void remove(Modifier m){
            int mask=rows.length-1,i=m.hash()&mask;
            while(rows[i]!=null&&!rows[i].id().equals(m.id()))i=(i+1)&mask;
            if(rows[i]==null)return;
            size--;
            for(;;){
                int last=i;i=(i+1)&mask;
                while(rows[i]!=null){
                    int home=rows[i].hash()&mask;
                    if(last<=i?last>=home||home>i:last>=home&&home>i)break;
                    i=(i+1)&mask;
                }
                if(rows[i]==null){rows[last]=null;break;}
                rows[last]=rows[i];
            }
            if(rows.length>32&&size<rows.length*3/16)resize(rows.length/2);
        }
        double apply(double base,int op){
            double value=base;
            for(int i=rows.length-1;i>=0;i--)if(rows[i]!=null){
                double amount=rows[i].amount();
                if(op==0)value+=amount;else if(op==1)value+=base*amount;else value*=1+amount;
            }
            return value;
        }
    }

    private static final class Attribute {
        double base;
        Operation[] ops;
        HashMap<String,Modifier> byId;
        Attribute(double base){this.base=base;}
        void put(Modifier mod,boolean equip){
            if(ops==null){ops=new Operation[3];byId=new HashMap<>();}
            var old=byId.put(mod.id(),mod);
            if(equip&&old!=null)ops[old.op()].remove(old);
            if(ops[mod.op()]==null)ops[mod.op()]=new Operation();
            ops[mod.op()].put(mod);
        }
        double value(){
            double x=base;
            if(ops!=null)for(int i=0;i<3;i++)if(ops[i]!=null)x=ops[i].apply(x,i);
            return Double.isNaN(x)||x<0?0:x>2048?2048:x;
        }
    }

    static ResidentCombatAttributes read(CompoundTag root,boolean blaze){
        var follow=new Attribute(blaze?48:35);var damage=new Attribute(blaze?6:3);
        if(root.children().get("attributes") instanceof ListTag list)for(var entry:list.elements()){
            if(!(entry instanceof CompoundTag row)||!(row.children().get("id") instanceof StringTag id))continue;
            var name=canonical(id.value());Attribute attr=FOLLOW.equals(name)?follow:DAMAGE.equals(name)?damage:null;
            if(attr==null)continue;
            var fields=row.children();var base=SavedPlayerPosition.number(fields.get("base"));
            if(base==null&&fields.containsKey("base"))continue;
            attr.base=base==null?0:base.doubleValue();
            if(fields.get("modifiers") instanceof ListTag mods)for(var obj:mods.elements()){
                if(!(obj instanceof CompoundTag m)||!(m.children().get("id") instanceof StringTag key)
                        ||!(m.children().get("operation") instanceof StringTag op))continue;
                var amount=SavedPlayerPosition.number(m.children().get("amount"));
                String mid=canonical(key.value());if(amount==null||mid.startsWith("..:")||!mid.matches("[a-z0-9_.-]+:[a-z0-9_./-]*"))continue;
                int k=switch(op.value()){case "add_value"->0;case "add_multiplied_base"->1;case "add_multiplied_total"->2;default->-1;};
                if(k>=0)attr.put(new Modifier(mid,amount.doubleValue(),k),false);
            }
        }
        if(root.children().get("equipment") instanceof CompoundTag gear)for(var slot:Equipment.values()){
            if(!(gear.children().get(slot.saveKey()) instanceof CompoundTag item))continue;
            var held=StockItemData.savedMobAttributeItem(item);if(held==null)continue;
            var codec=ScalarItemStacks.builtin();
            if(codec.effective(held,Component.MAX_DAMAGE) instanceof NumberValue max
                    &&codec.effective(held,Component.DAMAGE) instanceof NumberValue wear&&wear.value()>=max.value()
                    &&codec.effective(held,Component.UNBREAKABLE)==null)continue;
            if(codec.effective(held,Component.ATTRIBUTE_MODIFIERS) instanceof StockItemAttributes.Modifiers mods)
                for(var m:mods.entries()){
                    var attr=m.attribute()==FOLLOW_ID?follow:m.attribute()==DAMAGE_ID?damage:null;
                    if(attr!=null&&matches(m.slot(),slot))attr.put(new Modifier(m.id(),m.amount(),m.operation().ordinal()),true);
                }
        }
        return new ResidentCombatAttributes(follow.value(),damage.value());
    }

    private static String canonical(String id){
        if(id.startsWith(":"))return "minecraft"+id;
        return id.indexOf(':')<0?"minecraft:"+id:id;
    }
    private static boolean matches(StockItemAttributes.Slot group,Equipment slot){
        return switch(group){
            case ANY->true;case HAND->slot==Equipment.MAINHAND||slot==Equipment.OFFHAND;
            case ARMOR->slot==Equipment.FEET||slot==Equipment.LEGS||slot==Equipment.CHEST||slot==Equipment.HEAD;
            default->group.name().equals(slot.name());
        };
    }
}
