package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Native SHAPE_CAMPFIRE, dry held ordinary campfire/soul campfire. */
final class LiveCampfireSignal {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int HAY=R.blockTypeId("minecraft:hay_block");
    private static final int[] OFF=new int[R.blockStates().size()],ON=new int[R.blockStates().size()];
    static {
        Arrays.fill(OFF,-1);Arrays.fill(ON,-1);
        for(String block:List.of("campfire","soul_campfire"))
            for(String facing:List.of("north","east","south","west"))
                for(boolean lit:new boolean[]{false,true}){
                    int off=id(block,facing,lit,false),on=id(block,facing,lit,true);
                    OFF[off]=OFF[on]=off;ON[off]=ON[on]=on;
                }
    }
    private LiveCampfireSignal(){}
    private static int id(String block,String facing,boolean lit,boolean signal){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+block),
                "properties",new CompoundTag(Map.of("facing",new StringTag(facing),
                        "lit",new StringTag(Boolean.toString(lit)),"signal_fire",new StringTag(Boolean.toString(signal)),
                        "waterlogged",new StringTag("false"))))));
    }
    static boolean dry(int s){return s>=0&&s<OFF.length&&OFF[s]>=0;}
    static int next(int state,Direction notified,int neighbor){
        if(!dry(state)||neighbor<0||neighbor>=OFF.length)return -1;
        if(notified!=Direction.DOWN)return state;
        return R.blockType(neighbor)==HAY?ON[state]:OFF[state];
    }
}
