package calcite.runtime;

import calcite.data.JsonReader.NumberToken;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.*;
import java.util.random.RandomGenerator;

/** The four actual authored ordinary/ominous trial reward tables. No supplied
 * loot table, arbitrary stack, custom reward, or new entity authority. */
final class StockTrialRewards {
    static final String NORMAL="minecraft:spawners/trial_chamber/", OMEN="minecraft:spawners/ominous/trial_chamber/";
    private record Entry(String item,int min,int max,String potion,int weight){}
    private static final List<Entry> NORMAL_FOOD=List.of(new Entry("cooked_chicken",1,1,null,3),
            new Entry("bread",1,3,null,3),new Entry("baked_potato",1,3,null,2),
            new Entry("potion",1,1,"regeneration",1),new Entry("potion",1,1,"swiftness",1));
    private static final List<Entry> OMEN_FOOD=List.of(new Entry("cooked_beef",1,2,null,3),
            new Entry("baked_potato",2,4,null,3),new Entry("golden_carrot",1,2,null,2),
            new Entry("potion",1,1,"regeneration",1),new Entry("potion",1,1,"strength",1));
    static final Set<String> TABLES=Set.of(NORMAL+"key",NORMAL+"consumables",OMEN+"key",OMEN+"consumables");
    private static NumberToken n(int value){return new NumberToken(Integer.toString(value));}
    private static Map<String,Object> entry(Entry e){
        Object count=e.min==e.max?n(e.min):Map.of("type","minecraft:uniform","min",n(e.min),"max",n(e.max));
        var set=Map.of("type","minecraft:set_count","count",count);
        var out=new HashMap<String,Object>();
        out.put("type","minecraft:item");out.put("name","minecraft:"+e.item);
        out.put("modifier",e.potion==null?set:List.of(set,Map.of("type","minecraft:set_potion","id","minecraft:"+e.potion)));
        if(e.weight!=1)out.put("weight",n(e.weight));
        return Map.copyOf(out);
    }
    private static Map<String,Object> table(String name,List<Map<String,Object>> entries){
        return Map.of("type","minecraft:chest","pools",List.of(Map.of("entries",entries,"rolls",n(1))),"random_sequence",name);
    }
    static boolean verified(Map<String,Object> docs){
        return table(NORMAL+"key",List.of(Map.of("type","minecraft:item","name","minecraft:trial_key"))).equals(docs.get((NORMAL+"key").substring(10)))
                &&table(OMEN+"key",List.of(Map.of("type","minecraft:item","name","minecraft:ominous_trial_key"))).equals(docs.get((OMEN+"key").substring(10)))
                &&table(NORMAL+"consumables",NORMAL_FOOD.stream().map(StockTrialRewards::entry).toList()).equals(docs.get((NORMAL+"consumables").substring(10)))
                &&table(OMEN+"consumables",OMEN_FOOD.stream().map(StockTrialRewards::entry).toList()).equals(docs.get((OMEN+"consumables").substring(10)));
    }
    static Stack roll(String table,RandomGenerator random){
        if(table.equals(NORMAL+"key"))return stack("trial_key",1,null);
        if(table.equals(OMEN+"key"))return stack("ominous_trial_key",1,null);
        var entries=table.equals(NORMAL+"consumables")?NORMAL_FOOD:table.equals(OMEN+"consumables")?OMEN_FOOD:null;
        if(entries==null)throw new IllegalArgumentException("unverified stock trial reward table");
        int pick=random.nextInt(10);
        for(var e:entries)if((pick-=e.weight)<0){
            int count=e.min==e.max?e.min:e.min+random.nextInt(e.max-e.min+1);
            return stack(e.item,count,e.potion);
        }
        throw new AssertionError("stock reward escaped weight");
    }
    private static Stack stack(String item,int count,String potion){
        return new Stack(StockItemData.id("minecraft:"+item),count,potion==null?List.of():
                List.of(new Change(Component.POTION_CONTENTS,new PotionValue("minecraft:"+potion,null,List.of(),null))));
    }
    static boolean authenticStack(Stack stack){
        if(stack==null)return false;
        if(stack.equals(stack("trial_key",1,null))||stack.equals(stack("ominous_trial_key",1,null)))return true;
        for(var group:List.of(NORMAL_FOOD,OMEN_FOOD))for(var row:group)
            if(stack.count()>=row.min&&stack.count()<=row.max&&stack.equals(stack(row.item,stack.count(),row.potion)))return true;
        return false;
    }
    private static final List<String> BODY_FIELDS=List.of("id","Pos","Motion","Rotation","fall_distance",
            "Fire","Air","OnGround","Invulnerable","PortalCooldown","UUID","Health","Age","PickupDelay","Item");
    /** The ordinary newly made body has precisely these fields. Native
     * Body.save_into and ItemEntity.saved insert them into a JavaHashMap;
     * rebuild that same traversal, without rewriting unrelated saved items
     * or any extra fields later acquired by this body's generic owner. */
    static CompoundTag orderedBody(Map<String,Tag> fields){
        if(fields.size()!=BODY_FIELDS.size()||!fields.keySet().containsAll(BODY_FIELDS))
            return new CompoundTag(fields);
        var ordered=new HashMap<String,Tag>();for(var key:BODY_FIELDS)ordered.put(key,fields.get(key));
        return new CompoundTag(ordered);
    }
    record Toss(Vec3 position,Vec3 velocity){}
    static Toss throwUp(BlockPos at,RandomGenerator random){
        // DefaultDispenseItemBehavior.spawnItem UP, accuracy 2: power
        // draw still happens, followed by three exact double triangles.
        random.nextDouble();
        double spread=.0172275*2.0;
        return new Toss(new Vec3(at.x()+.5,at.y()+1.2-.125,at.z()+.5),
                new Vec3(spread*(random.nextDouble()-random.nextDouble()),
                        .2+spread*(random.nextDouble()-random.nextDouble()),
                        spread*(random.nextDouble()-random.nextDouble())));
    }
    private StockTrialRewards(){}
}
