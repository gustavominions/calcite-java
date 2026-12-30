package calcite.runtime;

import calcite.data.JsonReader.NumberToken;
import calcite.game.BlockPos;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.*;
import java.util.random.RandomGenerator;

/** The single authored stock ominous trial dispenser table. Its typed
 * stack/count pairs stay inside the held trial owner; no supplied table,
 * modifier, potion or item is admitted. */
final class StockTrialDispensing {
    static final String KEY="spawners/trial_chamber/items_to_drop_when_ominous";
    static final String TABLE="minecraft:"+KEY;
    private static final List<String> POTIONS=List.of("wind_charged","oozing","weaving","infested","strength","swiftness","slow_falling");
    private static final List<String> ARROWS=Arrays.asList(null,"poison","strong_slowness");
    record Weighted(Stack stack,int weight) {
        Weighted {if(stack.count()!=1||weight<1)throw new IllegalArgumentException("trial weighted stock item");}
    }
    private static NumberToken n(int value){return new NumberToken(Integer.toString(value));}
    private static Map<String,Object> count(Object value){return Map.of("type","minecraft:set_count","count",value);}
    private static Map<String,Object> entry(String item,String potion,boolean uniform){
        var set=count(uniform?Map.of("type","minecraft:uniform","min",n(1),"max",n(3)):n(1));
        Object modifier=potion==null?set:List.of(set,Map.of("type","minecraft:set_potion","id","minecraft:"+potion));
        return Map.of("type","minecraft:item","name","minecraft:"+item,"modifier",modifier);
    }
    static boolean verified(Map<String,Object> documents){
        var first=POTIONS.stream().map(p->entry("lingering_potion",p,false)).toList();
        var second=new ArrayList<Map<String,Object>>();
        for(String potion:ARROWS)second.add(entry("arrow",potion,false));
        second.add(entry("fire_charge",null,true));second.add(entry("wind_charge",null,true));
        return Map.of("type","minecraft:chest","random_sequence",TABLE,
                "pools",List.of(Map.of("rolls",n(1),"entries",first),Map.of("rolls",n(1),"entries",second))).equals(documents.get(KEY));
    }
    /** Native lowResolutionPosition: round to f32 before division and
     * floor, then native signed BlockPos packing and wrapping seed sum. */
    static long seed(long dimensionSeed,BlockPos pos){
        var low=new BlockPos((int)Math.floor((float)pos.x()/30F),(int)Math.floor((float)pos.y()/20F),
                (int)Math.floor((float)pos.z()/30F));
        return dimensionSeed+low.pack();
    }
    private static Stack stack(String item,String potion){
        return new Stack(StockItemData.id("minecraft:"+item),1,potion==null?List.of():
                List.of(new Change(Component.POTION_CONTENTS,new PotionValue("minecraft:"+potion,null,List.of(),null))));
    }
    static List<Weighted> roll(RandomGenerator rng){
        var first=new Weighted(stack("lingering_potion",POTIONS.get(rng.nextInt(7))),1);
        int selected=rng.nextInt(5);
        var second=selected<3?new Weighted(stack("arrow",ARROWS.get(selected)),1):
                new Weighted(stack(selected==3?"fire_charge":"wind_charge",null),1+rng.nextInt(3));
        return List.of(first,second);
    }
    static Stack draw(List<Weighted> choices,RandomGenerator level){
        int total=0;for(var entry:choices)total+=entry.weight();
        if(total<=0)return null;
        int selected=level.nextInt(total);
        for(var entry:choices)if((selected-=entry.weight())<0)return entry.stack();
        throw new AssertionError("stock trial selection");
    }
    private StockTrialDispensing(){}
}
