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
    private record Rule(BitSet members,Stack output){}
    private final Map<String,Rule> stockRules;
    private final Map<String,List<Integer>> itemTags;
    @FunctionalInterface interface Smelting { Stack get(int item); }


    StockLootItemFacts(Map<String,Object> enchantments,Map<String,Object> recipes,
            Map<String,List<Integer>> itemTags,Map<String,List<Integer>> enchantmentTags)
            throws StockCraftingRecipes.Unsupported {
        this.itemTags=Map.copyOf(itemTags);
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
        var rows=new java.util.HashMap<String,Rule>();
        for(String key:recipes.keySet().stream().sorted().toList()){
            var fields=(Map<?,?>)recipes.get(key);
            var members=new BitSet(smelting.length);
            collectItems(fields.get("ingredient"),itemTags,members);
            Stack output=StockCraftingRecipes.result(fields.get("result"));
            if(output.item()==0||output.count()<1)throw new IllegalArgumentException("empty stock smelting result");
            rows.put("minecraft:"+key,new Rule(members,output));
            for(int item=members.nextSetBit(0);item>=0;item=members.nextSetBit(item+1)){
                var prior=smelting[item];
                if(prior!=null&&!prior.equals(output))throw new IllegalArgumentException("ambiguous stock smelting recipe");
                smelting[item]=output;
            }
        }
        stockRules=Map.copyOf(rows);
    }

    /** Detached SmeltItemFunction only. Native read_reloadables consumes winning resource
     * files in path (including .json), then namespace order. cooking_in skips other heat
     * kinds; smelted picks the first matching row, not the last override by item. */
    java.util.Optional<Smelting> selectedSmelting(calcite.pack.ServerDataPacks packs){
        var keys=packs.selectedCookingRecipeNames();
        if(keys.isEmpty())return java.util.Optional.empty();
        if(keys.get().isEmpty())return java.util.Optional.of(this::smelting);
        var rows=new java.util.TreeMap<calcite.pack.PackResourceStacks.Id,Rule>();
        stockRules.forEach((id,rule)->rows.put(recipeFile(id),rule));
        try{
            for(String name:keys.get()){
                var file=recipeFile(name);
                var raw=packs.resource(file.namespace(),file.path()).orElseThrow();
                if(raw.length>8192)return java.util.Optional.empty();
                String text=java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .decode(java.nio.ByteBuffer.wrap(raw)).toString();
                // Reject duplicate keys instead of depending on the codec's first/last
                // lookup. This narrow result profile contains no component constructors.
                Object parsed=calcite.data.JsonReader.parseFrame(text);
                if(!(parsed instanceof Map<?,?> fields)||!fields.keySet().stream().allMatch(
                    java.util.Set.of("type","ingredient","result","cookingtime","category","group","experience","show_notification")::contains))
                    return java.util.Optional.empty();
                if(fields.containsKey("category")&&(!(fields.get("category") instanceof String cat)||
                        !java.util.Set.of("food","blocks","misc").contains(cat)))return java.util.Optional.empty();
                if(fields.containsKey("group")&&!(fields.get("group") instanceof String)||
                        fields.containsKey("show_notification")&&!(fields.get("show_notification") instanceof Boolean)||
                        fields.containsKey("experience")&&(!(fields.get("experience") instanceof Number n)||
                            !Float.isFinite(n.floatValue())))return java.util.Optional.empty();
                if(!(fields.get("type") instanceof String type)||
                   !java.util.Set.of("minecraft:smelting","minecraft:blasting","minecraft:smoking","minecraft:campfire_cooking").contains(type))
                    return java.util.Optional.empty();
                if(!(fields.get("cookingtime") instanceof Long time)||time<Integer.MIN_VALUE||time>Integer.MAX_VALUE)
                    return java.util.Optional.empty();
                Object ingredient=fields.get("ingredient");
                if(!(ingredient instanceof String)&&(!(ingredient instanceof List<?> ids)||ids.isEmpty()||ids.size()>128||
                    ids.stream().anyMatch(v->!(v instanceof String id)||id.startsWith("#"))))return java.util.Optional.empty();
                var members=new BitSet(smelting.length);
                collectItems(ingredient,itemTags,members);
                Object result=fields.get("result");
                if(!(result instanceof Map<?,?> out)||!(out.get("id") instanceof String id)||
                    !out.keySet().stream().allMatch(java.util.Set.of("id","count")::contains))return java.util.Optional.empty();
                long count=1;
                if(out.containsKey("count")){
                    if(!(out.get("count") instanceof Long n))return java.util.Optional.empty();
                    count=n;
                }
                if(count<1||count>64)return java.util.Optional.empty();
                int item=StockItemData.id(whole(id));if(item==0)return java.util.Optional.empty();
                Stack made=new Stack(item,(int)count,List.of());
                var max=ScalarItemStacks.builtin().effective(made,ScalarItemStacks.Component.MAX_STACK_SIZE);
                if(!(max instanceof ScalarItemStacks.NumberValue n)||made.count()>n.value())return java.util.Optional.empty();
                rows.remove(file);
                if(type.equals("minecraft:smelting")&&!members.isEmpty())rows.put(file,new Rule(members,made));
            }
        }catch(IllegalArgumentException|java.nio.charset.CharacterCodingException refused){
            return java.util.Optional.empty();
        }
        var selected=new Stack[smelting.length];
        for(var rule:rows.values())for(int i=rule.members.nextSetBit(0);i>=0;i=rule.members.nextSetBit(i+1))
            if(selected[i]==null)selected[i]=rule.output;
        return java.util.Optional.of(i->selected[i]);
    }
    private static calcite.pack.PackResourceStacks.Id recipeFile(String name){
        int colon=name.indexOf(':');
        return new calcite.pack.PackResourceStacks.Id(name.substring(0,colon),"recipe/"+name.substring(colon+1)+".json");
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
