package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.EnchantmentValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import java.util.Map;

/** Stock enchantment values used by live damage and melee calculations. */
final class LiveCombatEnchantments {
    private LiveCombatEnchantments() {}
    enum Source { MELEE, MOB_MELEE, FIREBALL, FIRE, ON_FIRE, FALL, DROWN, CACTUS, MAGIC }
    static int level(Stack stack,String name) {
        if(stack==null)return 0;
        int id=StockEnchantmentRegistry.builtin().index("minecraft:"+name);
        var value=ScalarItemStacks.builtin().effective(stack,Component.ENCHANTMENTS);
        if(value instanceof EnchantmentValue one)return !one.empty()&&one.index()==id?one.level():0;
        if(value instanceof StockItemEnchantments.Levels levels)return levels.entries().getOrDefault(id,0);
        return 0;
    }
    static float protection(Map<Equipment,Stack> equipment,Source source) {
        float total=0;
        for(var slot:new Equipment[]{Equipment.HEAD,Equipment.CHEST,Equipment.LEGS,Equipment.FEET}) {
            var stack=equipment.get(slot);
            total+=level(stack,"protection");
            if(source==Source.FIREBALL||source==Source.FIRE||source==Source.ON_FIRE)
                total+=2*level(stack,"fire_protection");
            if(source==Source.FALL)total+=3*level(stack,"feather_falling");
            if(source==Source.FIREBALL)total+=2*level(stack,"projectile_protection");
        }
        return total;
    }
    static float meleeBonus(Stack stack,String target) {
        int sharp=level(stack,"sharpness"),smite=level(stack,"smite"),bane=level(stack,"bane_of_arthropods");
        float result=sharp>0?0.5F*sharp+0.5F:0;
        if(switch(target) {
            case "minecraft:zombie","minecraft:zombie_villager","minecraft:husk","minecraft:drowned",
                 "minecraft:skeleton","minecraft:stray","minecraft:wither","minecraft:wither_skeleton",
                 "minecraft:phantom","minecraft:zombified_piglin","minecraft:bogged" -> true;
            default -> false;
        })result+=2.5F*smite;
        if(switch(target) {
            case "minecraft:spider","minecraft:cave_spider","minecraft:silverfish","minecraft:endermite",
                 "minecraft:bee" -> true;
            default -> false;
        })result+=2.5F*bane;
        return result;
    }
}
