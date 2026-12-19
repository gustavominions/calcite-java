package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.EnchantmentValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import calcite.world.StockItemData;

/** Ordinary stock equipment slots for the player inventory menu. */
final class StockEquipmentSlots {
    private StockEquipmentSlots() {}

    static Equipment preferred(Stack stack) {
        if (stack == null) return Equipment.MAINHAND;
        String name = StockItemData.name(stack.item());
        if (name.endsWith("_helmet") || name.endsWith("_head") || name.endsWith("_skull") || name.equals("minecraft:carved_pumpkin"))
            return Equipment.HEAD;
        if (name.endsWith("_chestplate") || name.equals("minecraft:elytra")) return Equipment.CHEST;
        if (name.endsWith("_leggings")) return Equipment.LEGS;
        if (name.endsWith("_boots")) return Equipment.FEET;
        if (name.equals("minecraft:shield")) return Equipment.OFFHAND;
        return Equipment.MAINHAND;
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
}
