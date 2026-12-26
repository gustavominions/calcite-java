package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.function.IntSupplier;

/** Stock SporeBlossomBlock and HangingRootsBlock upward shape survival. */
final class LiveCeilingPlants {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int BLOSSOM=R.blockTypeId("minecraft:spore_blossom"),
            ROOTS=R.blockTypeId("minecraft:hanging_roots");
    static final int REMOVE=1,WATER_TICK=2;

    private LiveCeilingPlants(){}
    static boolean handles(int state){
        int type=R.blockType(state);return type==BLOSSOM||type==ROOTS;
    }
    static int sporeSupport(int type,boolean ownWater,IntSupplier center){
        // Native supports_center refuses the unstable_bottom_center tag
        // before consulting the DOWN center face; stock tag = fence_gates.
        if(LiveBlockUpdates.fenceGateItem(R.blockName(type)))return 0;
        int face=center.getAsInt();
        return face>0&&ownWater?0:face;
    }
    static int decision(boolean roots,Direction direction,boolean wet,IntSupplier support){
        // Hanging roots tick_water only when the upward invalid branch did
        // not return air. A lateral notification does not query the ceiling.
        if(direction==Direction.UP&&support.getAsInt()==0)return REMOVE;
        return roots&&wet?WATER_TICK:0;
    }
    static int shape(int state,Direction direction,boolean wet,IntSupplier support){
        return decision(R.blockType(state)==ROOTS,direction,wet,support);
    }
    static int support(int state,BlockPos pos,LivePlayWorld world,LiveFluidWorld fluids){
        var above=pos.offset(0,1,0);
        int ceiling=world.state(above).orElse(-1);
        if(ceiling<0)return -1;
        if(R.blockType(state)==ROOTS)return fluids.growingPlantSupport(above,ceiling,Direction.DOWN);
        return sporeSupport(R.blockType(ceiling),fluids.liquid(state).id()==fluids.waterFluid(),
                ()->fluids.plantCenterSupport(above,ceiling,Direction.DOWN));
    }
}
