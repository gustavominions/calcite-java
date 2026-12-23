package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.PlayAttributePackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemAttributes;
import calcite.wire.StockItemAttributes.Modifier;
import calcite.wire.StockItemAttributes.Operation;
import calcite.wire.StockItemAttributes.Slot;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class StockEquipmentHotPathTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();

    public static void main(String[] args)throws Exception {
        var equipment = new EnumMap<Equipment,Stack>(Equipment.class);
        var names=PlayAttributePackets.pinnedNames();
        int checks=0;
        for(int item=0;item<ITEMS.itemCount();item++) for(var slot:Equipment.values()){
            equipment.clear();
            equipment.put(slot,new Stack(item,1,List.of()));
            for(String type:names){
                check(equipment,type,0.125,false);
                checks++;
            }
        }
        // Include overlapping IDs across slots, all operation orders and explicit removal.
        var random=new Random(1594);
        int armor=StockItemAttributes.typeId("minecraft:armor"), speed=StockItemAttributes.typeId("minecraft:attack_speed");
        for(int sample=0;sample<300;sample++){
            equipment.clear();
            for(var slot:Equipment.values()){
                var modifiers=new ArrayList<Modifier>();
                int size=random.nextInt(StockItemAttributes.LIMIT+1);
                for(int i=0;i<size;i++)modifiers.add(new Modifier(random.nextBoolean()?armor:speed,"minecraft:custom_"+random.nextInt(45),
                        (random.nextDouble()-.5)*3,Operation.values()[random.nextInt(3)],
                        Slot.values()[random.nextInt(Slot.values().length)],StockItemAttributes.Display.DEFAULT,null));
                equipment.put(slot,new Stack(StockItemData.id("minecraft:iron_chestplate"),1,
                        List.of(new ScalarItemStacks.Change(Component.ATTRIBUTE_MODIFIERS,random.nextInt(10)==0?null:
                                new StockItemAttributes.Modifiers(modifiers)))));
            }
            for(String type:List.of("minecraft:armor","minecraft:attack_speed","minecraft:armor_toughness","minecraft:no_such_attribute")){
                check(equipment,type,random.nextDouble()*15,true);
                checks++;
            }
        }
        equipment.clear();
        // Every equipped stack reaches the modifier limit. Several names collide across
        // consecutive slots after the fast small-list path has moved to the hash index.
        for(var slot:Equipment.values()){
            var many=new ArrayList<Modifier>();
            for(int i=0;i<StockItemAttributes.LIMIT;i++)many.add(new Modifier(armor,
                    "minecraft:large_"+(slot.ordinal()*24+i),i*.01,Operation.values()[i%3],Slot.ANY,
                    StockItemAttributes.Display.DEFAULT,null));
            equipment.put(slot,new Stack(StockItemData.id("minecraft:diamond_helmet"),1,
                    List.of(new ScalarItemStacks.Change(Component.ATTRIBUTE_MODIFIERS,new StockItemAttributes.Modifiers(many)))));
        }
        check(equipment,"minecraft:armor",0.5,true);
        checks++;
        // Actual live inventory armor path still wears first, and a last-use piece is absent
        // from the attributes used for the hit. Preview must not mutate inventory.
        var owner=new StockPlayInventoryOwner(null,0,()->true);
        int chest=StockItemData.id("minecraft:diamond_chestplate");
        int max=ITEMS.item(chest).maximumDamage();
        var last=new Stack(chest,1,List.of(new ScalarItemStacks.Change(Component.DAMAGE,new ScalarItemStacks.NumberValue(max-1))));
        owner.inventory().setWorn(Equipment.CHEST,last);
        if(owner.armorDamage(10,false)!=10||!owner.inventory().worn(Equipment.CHEST).equals(last))
            throw new AssertionError("preview mutated or counted broken armor");
        if(owner.armorDamage(10,true)!=10||owner.inventory().worn(Equipment.CHEST)!=null)
            throw new AssertionError("actual hit kept a broken piece");
        var fresh=new Stack(chest,1,List.of());
        owner.inventory().setWorn(Equipment.CHEST,fresh);
        float want=calcite.game.CombatRules.afterArmor(10,8,2);
        if(Float.floatToRawIntBits(owner.armorDamage(10,true))!=Float.floatToRawIntBits(want)
                ||!ITEMS.effective(owner.inventory().worn(Equipment.CHEST),Component.DAMAGE).equals(new ScalarItemStacks.NumberValue(2)))
            throw new AssertionError("armor value or wear order changed");
        System.out.println("equipment attributes: "+checks+" ordered numeric/list comparisons, exact packet bytes and actual wear-before-hit");
    }

    private static void check(Map<Equipment,Stack> equipment,String type,double base,boolean bytes)throws Exception {
        var entries=reference(equipment,type);
        double added=base;
        for(var m:entries)if(m.operation()==PlayAttributePackets.Operation.ADD_VALUE)added+=m.amount();
        double value=added;
        for(var m:entries)if(m.operation()==PlayAttributePackets.Operation.ADD_MULTIPLIED_BASE)value+=added*m.amount();
        for(var m:entries)if(m.operation()==PlayAttributePackets.Operation.ADD_MULTIPLIED_TOTAL)value*=1+m.amount();
        double actual=StockEquipmentSlots.attribute(equipment,type,base);
        var actualEntries=StockEquipmentSlots.packetModifiers(equipment,type);
        if(Double.doubleToRawLongBits(value)!=Double.doubleToRawLongBits(actual)||!entries.equals(actualEntries))
            throw new AssertionError(type+" "+equipment+" "+value+" "+actual);
        int attr=StockItemAttributes.typeId(type);
        if(bytes&&attr>=0){
            var expected=PlayAttributePackets.write(new PlayAttributePackets.Update(71,List.of(new PlayAttributePackets.Attribute(attr,base,entries))));
            var got=PlayAttributePackets.write(new PlayAttributePackets.Update(71,List.of(new PlayAttributePackets.Attribute(attr,base,actualEntries))));
            if(!Arrays.equals(expected,got))throw new AssertionError("wire order changed");
        }
    }

    private static List<PlayAttributePackets.Modifier> reference(Map<Equipment,Stack> equipment,String type){
        var named=new LinkedHashMap<String,PlayAttributePackets.Modifier>();
        int id=StockItemAttributes.typeId(type);
        if(id<0)return List.of();
        for(var slot:Equipment.values()){
            Stack stack=equipment.get(slot);
            if(stack==null||!(ITEMS.effective(stack,Component.ATTRIBUTE_MODIFIERS) instanceof StockItemAttributes.Modifiers entries))continue;
            for(var m:entries.entries()){
                String group=StockItemAttributes.saved(m.slot());
                if(m.attribute()!=id||!(group.equals("any")||group.equals(slot.saveKey())
                        ||group.equals("hand")&&(slot==Equipment.MAINHAND||slot==Equipment.OFFHAND)
                        ||group.equals("armor")&&(slot==Equipment.HEAD||slot==Equipment.CHEST||slot==Equipment.LEGS||slot==Equipment.FEET)))continue;
                named.putIfAbsent(m.id(),new PlayAttributePackets.Modifier(m.id(),m.amount(),PlayAttributePackets.Operation.valueOf(m.operation().name())));
            }
        }
        return List.copyOf(named.values());
    }
}
