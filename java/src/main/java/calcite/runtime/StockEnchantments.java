package calcite.runtime;

import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/** Stock enchantment levels on an actual item stack. */
final class StockEnchantments {
    private StockEnchantments() {}
    private static final Set<String> MINING=Set.of("minecraft:efficiency","minecraft:fortune",
            "minecraft:silk_touch","minecraft:unbreaking");
    static int level(Stack stack,String name) {
        if(stack==null)return 0;
        int id=StockEnchantmentRegistry.builtin().index(name);
        var value=ScalarItemStacks.builtin().effective(stack,Component.ENCHANTMENTS);
        if(value instanceof ScalarItemStacks.EnchantmentValue one)return one.index()==id?one.level():0;
        if(value instanceof StockItemEnchantments.Levels levels)return levels.entries().getOrDefault(id,0);
        return 0;
    }
    static boolean mining(Stack stack) {
        if(stack==null)return true;
        var value=ScalarItemStacks.builtin().effective(stack,Component.ENCHANTMENTS);
        if(value instanceof ScalarItemStacks.EnchantmentValue one)
            return one.empty()||MINING.contains(StockEnchantmentRegistry.builtin().name(one.index()));
        if(value instanceof StockItemEnchantments.Levels levels)
            return levels.entries().keySet().stream().allMatch(id->MINING.contains(StockEnchantmentRegistry.builtin().name(id)));
        return true;
    }
    /** Non-armor Unbreaking rolls independently for each point of wear. */
    static int wear(Stack stack,int amount) {
        int level=level(stack,"minecraft:unbreaking");
        if(level<=0)return amount;
        int used=0;
        for(int i=0;i<amount;i++)if(ThreadLocalRandom.current().nextInt(level+1)==0)used++;
        return used;
    }
}
