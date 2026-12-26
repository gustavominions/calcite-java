package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/** Stock HangingMossBlock shape and one-tick support recheck. */
final class LiveHangingMoss {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int TIP=state(true),STEM=state(false);

    private LiveHangingMoss(){}
    private static int state(boolean tip){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:pale_hanging_moss"),
                "properties",new CompoundTag(Map.of("tip",new StringTag(Boolean.toString(tip)))))));
    }
    static boolean handles(int state){return state==TIP||state==STEM;}
    static int support(BlockPos pos,LivePlayWorld world,LiveFluidWorld fluids){
        var above=pos.offset(0,1,0);
        int state=world.state(above).orElse(-1);
        if(state<0)return -1;
        if(handles(state))return 1;
        // Keep dynamic/non-held support outside this static owner, then use
        // native attaches_at: sturdy FULL OR a full collision face at DOWN.
        if(fluids.growingPlantSupport(above,state,Direction.DOWN)<0)return -1;
        return fluids.vineFace(state,Direction.DOWN);
    }
    static void shape(int state,BlockPos pos,int flags,LivePlayWorld world,LiveFluidWorld fluids,
                      IntUnaryOperator kind)throws IOException{
        int support=support(pos,world,fluids);
        var below=world.state(pos.offset(0,-1,0));
        if(support<0||below.isEmpty())return;
        if(support==0)world.scheduleBlock(kind.applyAsInt(state),pos,1,0);
        int next=handles(below.getAsInt())?STEM:TIP;
        if(next!=state)world.replace(pos,next,flags&2);
    }
}
