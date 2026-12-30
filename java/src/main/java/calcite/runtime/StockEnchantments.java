package calcite.runtime;

import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import java.util.Set;
import java.util.BitSet;
import java.util.random.RandomGenerator;
import calcite.world.StockItemData;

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
    // Exact pinned #minecraft:enchantable/armor closure (independent of
    // the equipment slot). Every stock item ID is checked by the native fixture.
    private static final BitSet ARMOR=armorItems();
    private static BitSet armorItems(){
        var bits=new BitSet(ScalarItemStacks.builtin().itemCount());
        for(String material:new String[]{"leather","copper","chainmail","golden","iron","diamond","netherite"})
            for(String piece:new String[]{"boots","leggings","chestplate","helmet"})
                bits.set(StockItemData.id("minecraft:"+material+"_"+piece));
        bits.set(StockItemData.id("minecraft:turtle_helmet"));
        return bits;
    }
    static boolean armorItem(int item){return ARMOR.get(item);}

    /** Native stock Unbreaking RemoveBinomial value effect. The level source
     * owns the actual draws; requirements depend on the item's armor tag. */
    static int wear(Stack stack,int amount,RandomGenerator random) {
        int level=level(stack,"minecraft:unbreaking");
        if(level<=0||amount<=0)return amount;
        float p=armorItem(stack.item())?(2.0F+2.0F*(level-1))/(10.0F+5.0F*(level-1)):
                (1.0F+(level-1))/(2.0F+(level-1));
        float n=(float)amount;
        int drop=0;
        if(n>128.0F&&n*p>=20.0F&&n*(1.0F-p)>=20.0F){
            double mu=Math.floor((double)(n*p));
            double sigma=Math.sqrt((double)(n*p*(1.0F-p)));
            drop=Math.clamp((int)Math.round(mu+random.nextGaussian()*sigma),0,(int)n);
        }else{
            for(int i=0;(float)i<n;i++)if(random.nextFloat()<p)drop++;
        }
        return (int)(n-(float)drop);
    }
}
