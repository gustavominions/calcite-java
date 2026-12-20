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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Ordinary stock equipment slots for the player inventory menu. */
final class StockEquipmentSlots {
    private StockEquipmentSlots() {}
    private record Modifier(String slot, String type, String operation, double amount, String id) {}
    private record Facts(Map<Integer,Equipment> slots, Map<Integer,List<Modifier>> modifiers) {}
    private static final Facts FACTS = load();

    static Equipment preferred(Stack stack) {
        return stack == null ? Equipment.MAINHAND : FACTS.slots().getOrDefault(stack.item(), Equipment.MAINHAND);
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
        for (var m : modifiers) if (m.operation().equals("add_value")) added += m.amount();
        double value = added;
        for (var m : modifiers) if (m.operation().equals("add_multiplied_base")) value += added * m.amount();
        for (var m : modifiers) if (m.operation().equals("add_multiplied_total")) value *= 1 + m.amount();
        return value;
    }
    private static List<Modifier> modifiers(Map<Equipment,Stack> equipment, String type) {
        var modifiers = new LinkedHashMap<String,Modifier>();
        int attribute=StockItemAttributes.typeId(type);
        if(attribute<0)return List.of();
        for (var slot : Equipment.values()) {
            Stack stack = equipment.get(slot);
            if (stack == null) continue;
            var value=ScalarItemStacks.builtin().effective(stack,Component.ATTRIBUTE_MODIFIERS);
            if(!(value instanceof StockItemAttributes.Modifiers entries))continue;
            for(var m:entries.entries()) {
                String group=StockItemAttributes.saved(m.slot());
                if(m.attribute()!=attribute||!matches(group,slot))continue;
                var modifier=new Modifier(group,type,StockItemAttributes.saved(m.operation()),m.amount(),m.id());
                modifiers.putIfAbsent(modifier.id(),modifier);
            }
        }
        return List.copyOf(modifiers.values());
    }
    static List<PlayAttributePackets.Modifier> packetModifiers(Map<Equipment,Stack> equipment, String type) {
        return modifiers(equipment,type).stream().map(m -> new PlayAttributePackets.Modifier(m.id(),m.amount(),
                switch(m.operation()) {
                    case "add_value" -> PlayAttributePackets.Operation.ADD_VALUE;
                    case "add_multiplied_base" -> PlayAttributePackets.Operation.ADD_MULTIPLIED_BASE;
                    case "add_multiplied_total" -> PlayAttributePackets.Operation.ADD_MULTIPLIED_TOTAL;
                    default -> throw new IllegalStateException("unknown stock attribute operation");
                })).toList();
    }
    private static boolean matches(String name, Equipment slot) {
        return name.equals("any") || name.equals(slot.saveKey())
                || name.equals("hand") && (slot == Equipment.MAINHAND || slot == Equipment.OFFHAND)
                || name.equals("armor") && (slot == Equipment.HEAD || slot == Equipment.CHEST || slot == Equipment.LEGS || slot == Equipment.FEET);
    }
    private static Facts load() {
        String path = "/calcite/wire/stock-equipment-attributes-26.4.1.tsv";
        var slots = new HashMap<Integer,Equipment>();
        var modifiers = new HashMap<Integer,List<Modifier>>();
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
                    modifiers.computeIfAbsent(item, ignored -> new ArrayList<>()).add(new Modifier(f[2], f[3], f[4], Double.parseDouble(f[5]), f[6]));
                } else throw new IllegalStateException("invalid stock equipment row");
            }
        } catch (java.io.IOException failure) { throw new IllegalStateException("stock equipment defaults", failure); }
        modifiers.replaceAll((id, list) -> List.copyOf(list));
        return new Facts(Map.copyOf(slots), Map.copyOf(modifiers));
    }
}
