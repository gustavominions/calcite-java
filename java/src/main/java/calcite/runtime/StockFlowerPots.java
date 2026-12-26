package calcite.runtime;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.ScalarItemStacks;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.util.*;

/** Stock FlowerPotBlock.POTTED_BY_CONTENT projection of the pinned registry. */
final class StockFlowerPots {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int EMPTY=R.blockStates().decode(new StringTag("minecraft:flower_pot"));
    private static final int[] ITEM_TO_POT=new int[ScalarItemStacks.builtin().itemCount()];
    private static final int[] POTS,PLANTS;
    static{
        Arrays.fill(ITEM_TO_POT,-1);
        var byState=new TreeMap<Integer,Integer>();
        for(int kind=0;kind<R.blockTypeCount();kind++){
            String name=R.blockName(kind);
            if(!name.startsWith("minecraft:potted_"))continue;
            String plant=name.substring("minecraft:potted_".length());
            if(plant.equals("azalea_bush")||plant.equals("flowering_azalea_bush"))plant=plant.substring(0,plant.length()-5);
            plant="minecraft:"+plant;
            if(R.blockTypeId(plant)<0)throw new IllegalStateException("unknown stock flower pot plant "+plant);
            int item=StockItemData.id(plant),pot=R.blockStates().decode(new StringTag(name));
            if(ITEM_TO_POT[item]!=-1||byState.put(pot,item)!=null)throw new IllegalStateException("duplicate stock flower pot");
            ITEM_TO_POT[item]=pot;
        }
        if(byState.size()!=39)throw new IllegalStateException("unexpected 26.4.1 stock pot registry");
        POTS=byState.keySet().stream().mapToInt(Integer::intValue).toArray();
        PLANTS=byState.values().stream().mapToInt(Integer::intValue).toArray();
    }
    private StockFlowerPots(){}
    static boolean handles(int state){return state==EMPTY||Arrays.binarySearch(POTS,state)>=0;}
    static int potted(ScalarItemStacks.Stack stack){
        int item=stack==null?-1:stack.item();return item<0||item>=ITEM_TO_POT.length?-1:ITEM_TO_POT[item];
    }
    static ScalarItemStacks.Stack plant(int state){
        int at=Arrays.binarySearch(POTS,state);
        return at<0?null:new ScalarItemStacks.Stack(PLANTS[at],1,List.of());
    }
}
