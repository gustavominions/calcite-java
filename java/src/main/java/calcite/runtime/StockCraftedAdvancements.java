package calcite.runtime;

import calcite.wire.ScalarItemStacks.Stack;
import java.util.*;

/** Selected verified stock RecipeCraftedTrigger declarations and the native distinct-slot walk. */
final class StockCraftedAdvancements {
    private StockCraftedAdvancements(){}
    private static final String TRIGGER="minecraft:recipe_crafted";
    static final String ALL="minecraft:adventure/trim_with_all_exclusive_armor_patterns";
    private static final String ANY="minecraft:adventure/trim_with_any_armor_pattern";
    private static final String POT="minecraft:adventure/craft_decorated_pot_using_only_sherds";
    private static final List<String> EXCLUSIVE=List.of("rib","silence","snout","spire","tide","vex","ward","wayfinder");
    private static final List<String> PATTERNS=List.of("bolt","coast","dune","eye","flow","host","raiser","rib","sentry","shaper","silence","snout","spire","tide","vex","ward","wayfinder","wild");
    private static final Map<String,Object> SHERD=Map.of("items","#minecraft:decorated_pot_sherds");
    private static final Map<String,Object> EXPECT_POT=Map.of("recipes","minecraft:decorated_pot","ingredients",List.of(SHERD,SHERD,SHERD,SHERD));
    private static String recipe(String pattern){return "minecraft:"+pattern+"_armor_trim_smithing_template_smithing_trim";}
    private static String criterion(String pattern){return "armor_trimmed_"+recipe(pattern);}
    record Plan(String recipe,List<?> ingredientPredicates){
        boolean holds(StockAdvancementCatalog catalog,String made,List<Stack> grid){
            if(!recipe.equals(made)||grid==null||grid.size()>9)return false;
            // Native first matching slot is removed before the next predicate.
            // A stack of 64 sherds in one slot is only a single candidate.
            int taken=0;
            for(var wanted:ingredientPredicates){
                int at=0;
                while(at<grid.size()&&((taken&(1<<at))!=0||
                        grid.get(at)==null||grid.get(at).count()<=0||!catalog.item(wanted,grid.get(at))))at++;
                if(at==grid.size())return false;
                taken|=1<<at;
            }
            return true;
        }
    }
    static Plan exact(StockAdvancementCatalog.Listener row){
        var c=row.criterion();var d=row.definition();
        if(!TRIGGER.equals(c.trigger()))return null;
        if(POT.equals(d.id())){
            if(!"pot_crafted_using_only_sherds".equals(c.name())||!EXPECT_POT.equals(c.conditions())||
                    !d.requirements().equals(List.of(List.of(c.name())))||d.experience()!=0||!d.recipes().isEmpty())return null;
            return new Plan("minecraft:decorated_pot",(List<?>)c.conditions().get("ingredients"));
        }
        boolean exclusive=ALL.equals(d.id());
        if(!exclusive&&!ANY.equals(d.id()))return null;
        var patterns=exclusive?EXCLUSIVE:PATTERNS;
        var names=patterns.stream().map(StockCraftedAdvancements::criterion).toList();
        var requirements=exclusive?names.stream().map(List::of).toList():List.of(names);
        if(!requirements.equals(d.requirements())||d.experience()!=(exclusive?150:0)||!d.recipes().isEmpty())return null;
        for(var pattern:patterns){
            String id=recipe(pattern);
            if(criterion(pattern).equals(c.name())&&Map.of("recipes",id).equals(c.conditions()))return new Plan(id,List.of());
        }
        return null;
    }
    /** Native Progress.update uses ObjectOpenHashSet(16,.75), followed by a
     * JavaHashMap of eight criteria; cold saved names are inserted first.
     * Keep this selected multi-criterion order separate from unrelated progress. */
    static List<String> exclusiveOrder(Collection<?> saved){
        var wanted=EXCLUSIVE.stream().map(StockCraftedAdvancements::criterion).toList();
        var table=new String[32];
        for(var name:wanted){
            int hash=name.hashCode()*0x9e3779b9,slot=(hash^(hash>>>16))&31;
            while(table[slot]!=null)slot=(slot+1)&31;
            table[slot]=name;
        }
        var insertion=new LinkedHashSet<String>();
        for(var name:saved){
            if(!(name instanceof String s)||!wanted.contains(s))return List.of();
            insertion.add(s);
        }
        for(int i=table.length-1;i>=0;i--)if(table[i]!=null)insertion.add(table[i]);
        var order=new ArrayList<>(insertion);
        order.sort(Comparator.comparingInt(n->StockAdvancementCatalog.bin(n.hashCode(),15)));
        return List.copyOf(order);
    }
}
