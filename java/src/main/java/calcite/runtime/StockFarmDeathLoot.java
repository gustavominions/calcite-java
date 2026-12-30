package calcite.runtime;

import calcite.data.JsonReader.NumberToken;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.*;
import java.util.random.RandomGenerator;

/** Complete authored stock adult passive death table shapes. No supplied
 * table IDs, custom predicates or arbitrary context leave this owner. */
final class StockFarmDeathLoot {
    static final List<String> COLORS=List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
            "light_gray","cyan","purple","blue","brown","green","red","black");
    static final Set<String> SPECIES=Set.of("cow","mooshroom","pig","sheep","chicken");
    private static NumberToken n(String value){return new NumberToken(value);}
    private static Map<String,Object> entity(String who,Map<String,Object> predicate){
        return Map.of("type","minecraft:entity_properties","entity",who,"predicate",predicate);
    }
    private static final Map<String,Object> LOOTING=Map.of("type","minecraft:enchanted_count_increase","count",
            Map.of("type","minecraft:uniform","max",n("1.0"),"min",n("0.0")),"enchantment","minecraft:looting");
    private static final Map<String,Object> SMELT=Map.of("type","minecraft:furnace_smelt","condition",Map.of(
            "type","minecraft:any_of","terms",List.of(entity("this",Map.of("minecraft:flags",Map.of("is_on_fire",true))),
                    entity("direct_attacker",Map.of("minecraft:equipment",Map.of("mainhand",Map.of("predicates",
                            Map.of("minecraft:enchantments",List.of(Map.of("enchantments","#minecraft:smelts_loot"))))))))));
    private static Map<String,Object> item(String name){
        return Map.of("type","minecraft:item","name","minecraft:"+name);
    }
    private static Map<String,Object> count(int from,int to){
        return Map.of("type","minecraft:set_count","count",Map.of("type","minecraft:uniform","min",n(""+from),"max",n(""+to)));
    }
    private static Map<String,Object> pool(String name,List<?> modifiers){
        var item=new HashMap<>(item(name));if(!modifiers.isEmpty())item.put("modifier",modifiers);
        return Map.of("rolls",n("1"),"entries",List.of(item));
    }
    private static Map<String,Object> table(String key,List<?> pools){
        return Map.of("type","minecraft:entity","pools",pools,"random_sequence","minecraft:entities/"+key);
    }
    static Set<String> verified(Map<String,Object> documents){
        var ok=new HashSet<String>();
        for(var name:SPECIES){
            var pools=new ArrayList<Object>();
            switch(name){
                case "cow","mooshroom"->{pools.add(pool("leather",List.of(count(0,2),LOOTING)));
                    pools.add(pool("beef",List.of(count(1,3),SMELT,LOOTING)));}
                case "pig"->pools.add(pool("porkchop",List.of(count(1,3),SMELT,LOOTING)));
                case "chicken"->{pools.add(pool("feather",List.of(count(0,2),LOOTING)));
                    pools.add(pool("chicken",List.of(SMELT,LOOTING)));}
                case "sheep"->{
                    pools.add(pool("mutton",List.of(count(1,2),SMELT,LOOTING)));
                    var alternatives=new ArrayList<Object>();boolean exact=true;
                    for(var color:COLORS){
                        var child="sheep/"+color;
                        if(!table(child,List.of(pool(color+"_wool",List.of()))).equals(documents.get("entities/"+child)))exact=false;
                        alternatives.add(Map.of("type","minecraft:loot_table","value","minecraft:entities/"+child,"condition",
                                entity("this",Map.of("minecraft:components",Map.of("minecraft:sheep/color",color),
                                        "minecraft:type_specific/sheep",Map.of("sheared",false)))));
                    }
                    if(!exact)continue;
                    pools.add(Map.of("rolls",n("1"),"entries",List.of(Map.of("type","minecraft:alternatives","children",alternatives))));
                }
                default->throw new AssertionError(name);
            }
            if(table(name,pools).equals(documents.get("entities/"+name)))ok.add("minecraft:"+name);
        }
        return Set.copyOf(ok);
    }
    static List<Stack> roll(String species,boolean burning,int color,boolean sheared,RandomGenerator rng){
        var stacks=new ArrayList<Stack>(2);
        switch(species){
            case "minecraft:cow","minecraft:mooshroom"->{add(stacks,"leather",rng.nextInt(3));add(stacks,burning?"cooked_beef":"beef",1+rng.nextInt(3));}
            case "minecraft:pig"->add(stacks,burning?"cooked_porkchop":"porkchop",1+rng.nextInt(3));
            case "minecraft:chicken"->{add(stacks,"feather",rng.nextInt(3));add(stacks,burning?"cooked_chicken":"chicken",1);}
            case "minecraft:sheep"->{add(stacks,burning?"cooked_mutton":"mutton",1+rng.nextInt(2));
                if(!sheared)add(stacks,COLORS.get(color)+"_wool",1);}
            default->throw new IllegalArgumentException("unproved stock farm species");
        }
        return List.copyOf(stacks);
    }
    private static void add(List<Stack> stacks,String key,int count){if(count>0)stacks.add(new Stack(StockItemData.id("minecraft:"+key),count,List.of()));}
    private StockFarmDeathLoot(){}
}
