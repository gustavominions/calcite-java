package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemOrnaments;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pinned AbstractCauldronBlock and CauldronInteractions receipts (CAL-1278, CAL-1420). */
final class StockCauldronUse {
    private StockCauldronUse(){}
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int EMPTY=state("cauldron",0),LAVA=state("lava_cauldron",0);
    private static final int[] WATER=levels("water_cauldron"),SNOW=levels("powder_snow_cauldron");
    private static final Set<String> DYEABLE=Set.of("leather_helmet","leather_chestplate","leather_leggings",
            "leather_boots","leather_horse_armor","wolf_armor");
    enum Handed { FILLED, UNLIMITED_FILLED, CHANGED, QUIET }
    record Plan(int state,Stack result,Handed handed,String custom,String used,boolean lower,String sound,String event){}
    private static int state(String block,int level){
        return R.blockStates().decode(level==0?new StringTag("minecraft:"+block):
                new CompoundTag(Map.of("id",new StringTag("minecraft:"+block),"properties",
                        new CompoundTag(Map.of("level",new StringTag(Integer.toString(level)))))));
    }
    private static int[] levels(String name){return new int[]{EMPTY,state(name,1),state(name,2),state(name,3)};}
    private static int fill(int[] states,int s){for(int n=1;n<=3;n++)if(states[n]==s)return n;return 0;}
    static boolean handles(int s){return s==EMPTY||s==LAVA||fill(WATER,s)>0||fill(SNOW,s)>0;}
    private static Stack stack(String item){return new Stack(StockItemData.id("minecraft:"+item),1,List.of());}
    private static Stack water(){return new Stack(StockItemData.id("minecraft:potion"),1,
            List.of(new Change(Component.POTION_CONTENTS,new PotionValue("minecraft:water",null,List.of(),null))));}
    private static Plan exchange(int next,Stack result,String custom,String used,boolean lower,String sound,String event){
        return new Plan(next,result,Handed.FILLED,custom,used,lower,sound,event);
    }
    private static Stack replace(Stack held,int id,Component removal,Value replacement,int count){
        var patch=new java.util.ArrayList<Change>();
        for(var c:held.patch())if(c.component()!=removal)patch.add(c);
        if(replacement!=null)patch.add(new Change(removal,replacement));
        return new Stack(id,count,patch);
    }
    private static boolean ordinary(Stack s){
        if(s==null||s.count()<1||StockItemData.encodingError(s)!=null)return false;
        try{
            var saved=StockItemData.toSavedPlay(s);
            var decoded=saved==null?null:StockItemData.fromOwnedStockPlay(saved);
            return decoded!=null&&!decoded.partial()&&saved.equals(StockItemData.toSavedPlay(decoded.stack()));
        }catch(calcite.wire.ProtocolException bad){return false;}
    }
    static Plan plan(int s,boolean overheadWater,Stack held,boolean creative){
        if(!handles(s)||!ordinary(held))return null;
        String qualified=StockItemData.name(held.item());
        if(!qualified.startsWith("minecraft:"))return null;
        String item=qualified.substring(10);
        int water=fill(WATER,s),snow=fill(SNOW,s);
        if(water>0&&DYEABLE.contains(item)){
            if(!(ITEMS.effective(held,Component.DYED_COLOR) instanceof DyedColor))return null;
            return new Plan(WATER[water-1],replace(held,held.item(),Component.DYED_COLOR,null,held.count()),
                    Handed.CHANGED,"clean_armor",null,true,null,null);
        }
        if(item.equals("water_bucket"))return exchange(WATER[3],stack("bucket"),"fill_cauldron",qualified,false,
                "item.bucket.empty","fluid_place");
        if(item.equals("lava_bucket")||item.equals("powder_snow_bucket")){
            if(overheadWater)return new Plan(s,null,Handed.QUIET,null,null,false,null,null);
            boolean lava=item.equals("lava_bucket");
            return exchange(lava?LAVA:SNOW[3],stack("bucket"),"fill_cauldron",qualified,false,
                    lava?"item.bucket.empty_lava":"item.bucket.empty_powder_snow","fluid_place");
        }
        if(item.equals("bucket")){
            if(water==3)return exchange(EMPTY,stack("water_bucket"),"use_cauldron",qualified,false,"item.bucket.fill","fluid_pickup");
            if(s==LAVA)return exchange(EMPTY,stack("lava_bucket"),"use_cauldron",qualified,false,"item.bucket.fill_lava","fluid_pickup");
            if(snow==3)return exchange(EMPTY,stack("powder_snow_bucket"),"use_cauldron",qualified,false,"item.bucket.fill_powder_snow","fluid_pickup");
            return null;
        }
        if(water>0&&item.equals("glass_bottle"))return exchange(WATER[water-1],water(),"use_cauldron",qualified,true,"item.bottle.fill","fluid_pickup");
        if((s==EMPTY||water>0&&water<3)&&item.equals("potion")&&
                ITEMS.effective(held,Component.POTION_CONTENTS) instanceof PotionValue p&&
                "minecraft:water".equals(p.potion())&&p.effects().isEmpty()){
            String stat=water>0&&held.count()==1&&!creative?"minecraft:air":qualified;
            return exchange(WATER[water+1],stack("glass_bottle"),"use_cauldron",stat,false,"item.bottle.empty","fluid_place");
        }
        if(water>0&&item.endsWith("_banner")){
            if(!(ITEMS.effective(held,Component.BANNER_PATTERNS) instanceof StockItemOrnaments.Banner b)||
                    b.layers().isEmpty()||!b.namedLayers())return null;
            var trimmed=b.layers().size()==1?null:new StockItemOrnaments.Banner(b.layers().subList(0,b.layers().size()-1));
            return new Plan(WATER[water-1],replace(held,held.item(),Component.BANNER_PATTERNS,trimmed,1),
                    Handed.UNLIMITED_FILLED,"clean_banner",null,true,null,null);
        }
        if(water>0&&item.endsWith("_shulker_box"))
            return new Plan(WATER[water-1],new Stack(StockItemData.id("minecraft:shulker_box"),1,held.patch()),
                    Handed.UNLIMITED_FILLED,"clean_shulker_box",null,true,null,null);
        return null;
    }
    static boolean resultOwned(Plan plan){return plan.handed==Handed.QUIET||ordinary(plan.result);}
}
