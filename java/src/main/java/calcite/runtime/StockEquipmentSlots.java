package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.data.JsonReader;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.EnchantmentValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import calcite.wire.StockItemAttributes;
import calcite.wire.StockItemUseData;
import calcite.wire.PlayAttributePackets;
import calcite.world.StockItemData;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Arrays;
import calcite.wire.StockItemAttributes.Modifier;
import static calcite.wire.StockItemAttributes.Operation.*;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Ordinary stock equipment slots for the player inventory menu. */
final class StockEquipmentSlots {
    private StockEquipmentSlots() {}
    private static final Map<Integer,Equipment> SLOTS = load();
    private static final Equipment[] EQUIPMENT = Equipment.values();
    private static final Modifier[] EMPTY = new Modifier[0];

    static Equipment preferred(Stack stack) {
        return stack == null ? Equipment.MAINHAND : SLOTS.getOrDefault(stack.item(), Equipment.MAINHAND);
    }

    static Equipment armorSlot(int menuSlot) {
        return switch (menuSlot) {
            case 5 -> Equipment.HEAD; case 6 -> Equipment.CHEST; case 7 -> Equipment.LEGS; case 8 -> Equipment.FEET;
            default -> null;
        };
    }

    static boolean bindingCurse(Stack stack) {
        if (stack == null) return false;
        int curse = StockEnchantmentRegistry.builtin().index("minecraft:binding_curse");
        var value = ScalarItemStacks.builtin().effective(stack, Component.ENCHANTMENTS);
        return value instanceof EnchantmentValue one && one.index() == curse
                || value instanceof StockItemEnchantments.Levels levels && levels.entries().containsKey(curse);
    }

    static boolean enchanted(Stack stack) {
        if (stack == null) return false;
        var value = ScalarItemStacks.builtin().effective(stack, Component.ENCHANTMENTS);
        return value instanceof EnchantmentValue one && !one.empty()
                || value instanceof StockItemEnchantments.Levels levels && !levels.entries().isEmpty();
    }

    /** Ordinary melee tools have no special attack behavior beyond their attributes. */
    static boolean simpleAttack(Stack stack) {
        if (stack == null) return true;
        String key = StockItemData.name(stack.item());
        if(key.equals("minecraft:mace"))return true;
        if(!(ScalarItemStacks.builtin().effective(stack,Component.WEAPON) instanceof StockItemUseData.Weapon))
            return true;
        return key.endsWith("_sword") || key.endsWith("_axe") || key.endsWith("_pickaxe")
                || key.endsWith("_shovel") || key.endsWith("_hoe");
    }

    static calcite.game.PlayerAttack.Range attackRange(Map<Equipment,Stack> equipment,Stack held,boolean creative) {
        if(held!=null&&ScalarItemStacks.builtin().effective(held,Component.ATTACK_RANGE) instanceof StockItemUseData.Range r)
            return new calcite.game.PlayerAttack.Range(creative?r.minCreative():r.minReach(),
                    creative?r.maxCreative():r.maxReach(),r.margin());
        float reach=(float)Math.clamp(attribute(equipment,"minecraft:entity_interaction_range",3),0,64);
        return new calcite.game.PlayerAttack.Range(0,reach,0);
    }

    static boolean sword(Stack stack) {
        return stack != null && StockItemData.name(stack.item()).endsWith("_sword");
    }

    /** Apply the stock modifiers for the actual occupied slots in attribute operation order. */
    static double attribute(Map<Equipment,Stack> equipment, String type, double base) {
        var modifiers = modifiers(equipment, type);
        double added = base;
        for (var m : modifiers) {
            if(m==null)break;
            if(m.operation()==ADD_VALUE)added+=m.amount();
        }
        double value = added;
        for (var m : modifiers) {
            if(m==null)break;
            if(m.operation()==ADD_MULTIPLIED_BASE)value+=added*m.amount();
        }
        for (var m : modifiers) {
            if(m==null)break;
            if(m.operation()==ADD_MULTIPLIED_TOTAL)value*=1+m.amount();
        }
        return value;
    }
    private static Modifier[] modifiers(Map<Equipment,Stack> equipment, String type) {
        int attribute=StockItemAttributes.typeId(type);
        if(attribute<0)return EMPTY;
        var modifiers=EMPTY;
        int size=0;
        HashSet<String> named=null;
        var items=ScalarItemStacks.builtin();
        for (var slot : EQUIPMENT) {
            Stack stack = equipment.get(slot);
            if (stack == null) continue;
            var value=items.effective(stack,Component.ATTRIBUTE_MODIFIERS);
            if(!(value instanceof StockItemAttributes.Modifiers entries))continue;
            var list=entries.entries();
            for(int i=0;i<list.size();i++) {
                var m=list.get(i);
                if(m.attribute()!=attribute||!matches(m.slot(),slot))continue;
                // keep the first named modifier, in equipment order
                if(named!=null){
                    if(!named.add(m.id()))continue;
                }else{
                    int at=0;
                    while(at<size&&!modifiers[at].id().equals(m.id()))at++;
                    if(at!=size)continue;
                    // keep the ordinary tiny list allocation-free except its backing array
                    if(size==16){
                        named=new HashSet<>(64);
                        for(int n=0;n<size;n++)named.add(modifiers[n].id());
                        named.add(m.id());
                    }
                }
                if(size==modifiers.length)modifiers=Arrays.copyOf(modifiers,Math.max(4,size*2));
                modifiers[size++]=m;
            }
        }
        return modifiers;
    }
    static List<PlayAttributePackets.Modifier> packetModifiers(Map<Equipment,Stack> equipment, String type) {
        var found=modifiers(equipment,type);
        if(found.length==0)return List.of();
        var result=new ArrayList<PlayAttributePackets.Modifier>(found.length);
        for(var m:found){
            if(m==null)break;
            result.add(new PlayAttributePackets.Modifier(m.id(),m.amount(),switch(m.operation()) {
                case ADD_VALUE -> PlayAttributePackets.Operation.ADD_VALUE;
                case ADD_MULTIPLIED_BASE -> PlayAttributePackets.Operation.ADD_MULTIPLIED_BASE;
                case ADD_MULTIPLIED_TOTAL -> PlayAttributePackets.Operation.ADD_MULTIPLIED_TOTAL;
            }));
        }
        return List.copyOf(result);
    }
    private static boolean matches(StockItemAttributes.Slot group, Equipment slot) {
        return switch(group){
            case ANY -> true;
            case MAINHAND -> slot==Equipment.MAINHAND;
            case OFFHAND -> slot==Equipment.OFFHAND;
            case HAND -> slot==Equipment.MAINHAND||slot==Equipment.OFFHAND;
            case FEET -> slot==Equipment.FEET;
            case LEGS -> slot==Equipment.LEGS;
            case CHEST -> slot==Equipment.CHEST;
            case HEAD -> slot==Equipment.HEAD;
            case ARMOR -> slot==Equipment.HEAD||slot==Equipment.CHEST||slot==Equipment.LEGS||slot==Equipment.FEET;
            case BODY -> slot==Equipment.BODY;
            case SADDLE -> slot==Equipment.SADDLE;
        };
    }
    private static Map<Integer,Equipment> load() {
        String path = "/calcite/wire/stock-equipment-attributes-26.4.1.tsv";
        var slots = new HashMap<Integer,Equipment>();
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockEquipmentSlots.class.getResourceAsStream(path)), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                String[] f = line.split("\t", -1);
                int item = Integer.parseInt(f[1]);
                if (f[0].equals("E") && f.length == 4) {
                    Object allowed = JsonReader.parseTree(f[3]);
                    if (!(allowed.equals("-") || allowed.equals("minecraft:player") || allowed instanceof List<?> list && list.contains("minecraft:player"))) continue;
                    try { slots.put(item, Equipment.valueOf(f[2].toUpperCase(Locale.ROOT))); }
                    catch (IllegalArgumentException unsupportedSlot) { /* stock non-player slot */ }
                } else if (f[0].equals("A") && f.length == 7) {
                    Double.parseDouble(f[5]); // attributes come from the typed item defaults
                } else throw new IllegalStateException("invalid stock equipment row");
            }
        } catch (java.io.IOException failure) { throw new IllegalStateException("stock equipment defaults", failure); }
        return Map.copyOf(slots);
    }
}
