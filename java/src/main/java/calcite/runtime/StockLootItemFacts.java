package calcite.runtime;

import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

/** The stock item holder sets and smelting recipes needed by loot functions, compiled once. */
final class StockLootItemFacts {
    private static final StockEnchantmentRegistry ENCHANTMENTS=StockEnchantmentRegistry.builtin();
    private final int[] maximumLevels;
    private final BitSet[] supported;
    private final Map<String,List<Integer>> enchantmentTags;
    private final Stack[] smelting;

    StockLootItemFacts(Map<String,Object> enchantments,Map<String,Object> recipes,
            Map<String,List<Integer>> itemTags,Map<String,List<Integer>> enchantmentTags)
            throws StockCraftingRecipes.Unsupported {
        this.enchantmentTags=Map.copyOf(enchantmentTags);
        maximumLevels=new int[ENCHANTMENTS.size()];
        supported=new BitSet[maximumLevels.length];
        for(int i=0;i<maximumLevels.length;i++){
            var raw=enchantments.get(ENCHANTMENTS.name(i));
            if(!(raw instanceof Map<?,?> fields))throw new IllegalArgumentException("missing enchantment loot facts");
            int most=StockCraftingRecipes.integer(fields.get("max_level"));
            if(most<1||most>255)throw new IllegalArgumentException("enchantment max level");
            maximumLevels[i]=most;
            var membership=new BitSet(ScalarItemStacks.builtin().itemCount());
            collectItems(fields.get("supported_items"),itemTags,membership);
            supported[i]=membership;
        }
        if(enchantments.size()!=maximumLevels.length)throw new IllegalArgumentException("stock loot enchantment count");

        // SmeltItemFunction finds only smelting recipes, not blasting, smoking or campfire cooking.
        // The stock ingredient is an item holder set. Resolve once to direct item-ID indexing.
        smelting=new Stack[ScalarItemStacks.builtin().itemCount()];
        if(recipes.size()!=73)throw new IllegalArgumentException("stock loot smelting recipe count");
        for(String key:recipes.keySet().stream().sorted().toList()){
            var fields=(Map<?,?>)recipes.get(key);
            var members=new BitSet(smelting.length);
            collectItems(fields.get("ingredient"),itemTags,members);
            Stack output=StockCraftingRecipes.result(fields.get("result"));
            if(output.item()==0||output.count()<1)throw new IllegalArgumentException("empty stock smelting result");
            for(int item=members.nextSetBit(0);item>=0;item=members.nextSetBit(item+1)){
                var prior=smelting[item];
                if(prior!=null&&!prior.equals(output))throw new IllegalArgumentException("ambiguous stock smelting recipe");
                smelting[item]=output;
            }
        }
    }

    private static void collectItems(Object raw,Map<String,List<Integer>> tags,BitSet out){
        if(raw instanceof List<?> list){for(var member:list)collectItems(member,tags,out);return;}
        if(!(raw instanceof String name))throw new IllegalArgumentException("invalid stock item holder set");
        if(name.startsWith("#")){
            var members=tags.get(whole(name.substring(1)));
            if(members==null)throw new IllegalArgumentException("missing stock item holder tag "+name);
            for(int item:members){
                if(item<=0||item>=ScalarItemStacks.builtin().itemCount())
                    throw new IllegalArgumentException("invalid stock item holder id");
                out.set(item);
            }
        }else{
            int item=StockItemData.id(whole(name));
            if(item==0)throw new IllegalArgumentException("empty stock item holder");
            out.set(item);
        }
    }

    int[] options(Object raw){
        if(raw==null)return java.util.stream.IntStream.range(0,maximumLevels.length).toArray();
        var out=new ArrayList<Integer>();
        collect(raw,out);
        return out.stream().mapToInt(Integer::intValue).toArray();
    }
    private void collect(Object raw,List<Integer> out){
        if(raw instanceof List<?> list){for(var entry:list)collect(entry,out);return;}
        if(!(raw instanceof String name))throw new StockBlockLoot.UnsupportedLoot("invalid enchantment holder set");
        if(name.startsWith("#")){
            var values=enchantmentTags.get(whole(name.substring(1)));
            if(values==null)throw new StockBlockLoot.UnsupportedLoot("unknown enchantment tag "+name);
            out.addAll(values);
        }else{
            int index=ENCHANTMENTS.index(whole(name));
            if(index<0)throw new StockBlockLoot.UnsupportedLoot("unknown enchantment "+name);
            out.add(index);
        }
    }
    private static String whole(String name){return name.indexOf(':')<0?"minecraft:"+name:name;}
    int maxLevel(int id){return maximumLevels[id];}
    boolean supports(int id,int item){return supported[id].get(item);}
    Stack smelting(int item){return smelting[item];}
}
