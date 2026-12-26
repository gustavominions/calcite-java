package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.HashMap;
import java.util.Map;

/** Native DoublePlantBlock shape of the seven single-fluid-free stock pairs. */
final class LiveDoubleVegetation {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private record Half(int type,boolean lower){}
    private static final Map<Integer,Half> STATES=states();

    private LiveDoubleVegetation(){}
    private static Map<Integer,Half> states(){
        var states=new HashMap<Integer,Half>();
        for(String name:new String[]{"sunflower","lilac","rose_bush","peony","tall_grass","large_fern","pitcher_plant"}){
            int type=R.blockTypeId("minecraft:"+name);
            for(boolean lower:new boolean[]{false,true}){
                int state=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                        "properties",new CompoundTag(Map.of("half",new StringTag(lower?"lower":"upper"))))));
                states.put(state,new Half(type,lower));
            }
        }
        return Map.copyOf(states);
    }
    static boolean handles(int state){return STATES.containsKey(state);}
    static boolean invalid(int state,BlockPos pos,Direction direction,int neighbor,LivePlayWorld world){
        return invalid(state,direction,neighbor,()->world.state(pos.offset(0,-1,0)).orElse(-1));
    }
    static boolean invalid(int state,Direction direction,int neighbor,java.util.function.IntSupplier belowState){
        var here=STATES.get(state);
        var beside=STATES.get(neighbor);
        // Native counterpart shape check precedes ordinary survival and only
        // applies toward the other half, not every lateral notification.
        if(direction==(here.lower?Direction.UP:Direction.DOWN)
                &&(beside==null||beside.type!=here.type||beside.lower==here.lower))return true;
        int below=belowState.getAsInt();
        if(below<0)return false;
        if(here.lower)return !LiveVegetationSupport.ordinarySupportType(R.blockType(below));
        var support=STATES.get(below);
        return support==null||support.type!=here.type||!support.lower;
    }
}
