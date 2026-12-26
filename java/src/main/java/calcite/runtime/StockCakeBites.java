package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.VanillaWorldRegistries;
import java.util.Map;

/** Pinned ordinary cake bite states and candle cake's first plain bite/loot. */
final class StockCakeBites {
    private static final int[] BITES=states();
    private static int[] states(){
        var r=VanillaWorldRegistries.v26_4_1();var states=new int[7];
        for(int i=0;i<states.length;i++)states[i]=r.blockStates().decode(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:cake"),"properties",new CompoundTag(Map.of("bites",new StringTag(Integer.toString(i)))))));
        return states;
    }
    private StockCakeBites(){}
    static int next(int state){
        for(int i=0;i<BITES.length;i++)if(state==BITES[i])return i+1==BITES.length?0:BITES[i+1];
        return -1;
    }
    static boolean handles(int state){return next(state)>=0;}
    static boolean candleCake(int state){
        var r=VanillaWorldRegistries.v26_4_1();
        if(state<0||state>=r.blockStates().size())return false;
        int kind=r.blockType(state);return kind>=1061&&kind<=1077;
    }
    static int candleCakeNext(int state){return candleCake(state)?BITES[1]:-1;}
    static calcite.wire.ScalarItemStacks.Stack candle(int state){
        if(!candleCake(state))return null;
        var r=VanillaWorldRegistries.v26_4_1();
        return new calcite.wire.ScalarItemStacks.Stack(calcite.world.StockItemData.id(r.blockName(r.blockType(state)-17)),1,java.util.List.of());
    }

}
