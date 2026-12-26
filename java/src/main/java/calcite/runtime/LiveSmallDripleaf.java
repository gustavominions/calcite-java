package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.BitSet;
import java.util.function.IntSupplier;

/** Stock SmallDripleafBlock shape: wet own-cell support and opposite halves. */
final class LiveSmallDripleaf {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int PLANT=R.blockTypeId("minecraft:small_dripleaf"),
            CLAY=R.blockTypeId("minecraft:clay"),MOSS=R.blockTypeId("minecraft:moss_block");
    private static final BitSet LOWER=lowerStates();

    private LiveSmallDripleaf(){}
    private static BitSet lowerStates(){
        var lower=new BitSet(R.blockStates().size());
        for(int i=0;i<R.blockStates().size();i++)
            if(R.blockType(i)==PLANT&&R.commandText(i).contains("half=lower"))lower.set(i);
        return lower;
    }
    static boolean handles(int state){return R.blockType(state)==PLANT;}
    static boolean lower(int state){return LOWER.get(state);}
    static boolean supportsLower(int soilType,boolean ownSourceWater){
        // Native supports_small_dripleaf = clay + moss; other vegetation
        // soils are permitted only if the plant's own cell holds source water.
        return soilType==CLAY||soilType==MOSS||ownSourceWater&&LiveVegetationSupport.ordinarySupportType(soilType);
    }
    static boolean invalid(int state,Direction direction,int neighbor,boolean ownSourceWater,IntSupplier belowState){
        boolean lower=lower(state);
        if(direction==(lower?Direction.UP:Direction.DOWN)
                &&(!handles(neighbor)||lower(neighbor)==lower))return true;
        int below=belowState.getAsInt();
        if(below<0)return false;
        return lower?!supportsLower(R.blockType(below),ownSourceWater):!handles(below)||!lower(below);
    }
    static boolean invalid(int state,BlockPos pos,Direction direction,int neighbor,
                           LivePlayWorld world,LiveFluidWorld fluids){
        var liquid=fluids.liquid(state);
        return invalid(state,direction,neighbor,liquid.id()==fluids.waterFluid()&&liquid.source(),
                ()->world.state(pos.offset(0,-1,0)).orElse(-1));
    }
}
