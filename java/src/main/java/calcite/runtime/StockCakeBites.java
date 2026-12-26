package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.VanillaWorldRegistries;
import java.util.Map;

/** Seven ordinary stock cake states; the last dry bite leaves air. */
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
}
