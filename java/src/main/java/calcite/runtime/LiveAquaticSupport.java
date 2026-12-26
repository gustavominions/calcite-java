package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.BitSet;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;

/** Native stock seagrass, tall seagrass and sea pickle support shapes. */
final class LiveAquaticSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int GRASS=type("seagrass"),TALL=type("tall_seagrass"),PICKLE=type("sea_pickle"),MAGMA=type("magma_block");
    private static final BitSet LOWER=lowerStates();

    private LiveAquaticSupport(){}
    private static int type(String name){return R.blockTypeId("minecraft:"+name);}
    private static BitSet lowerStates(){
        var result=new BitSet(R.blockStates().size());
        for(int s=0;s<R.blockStates().size();s++)
            if(R.blockType(s)==TALL&&R.commandText(s).contains("half=lower"))result.set(s);
        return result;
    }
    static boolean handles(int state){
        int t=R.blockType(state);return t==GRASS||t==TALL||t==PICKLE;
    }
    private static boolean tall(int state){return R.blockType(state)==TALL;}
    static int grassSupport(int type,IntSupplier sturdy){
        // cannot_support_seagrass: the exact stock block tag is magma_block.
        int support=sturdy.getAsInt();
        return type==MAGMA?0:support;
    }
    static int pickleSupport(int sturdy,boolean collisionTopAny){
        return sturdy<0?-1:sturdy==1||collisionTopAny?1:0;
    }
    static boolean invalidTall(int state,Direction direction,int neighbor,boolean ownWaterEight,
                               IntSupplier belowState,IntUnaryOperator soilSupport){
        boolean lower=LOWER.get(state);
        // DoublePlantBlock checks the counterpart first only toward the other half.
        if(direction==(lower?Direction.UP:Direction.DOWN)
                &&(!tall(neighbor)||LOWER.get(neighbor)==lower))return true;
        int below=belowState.getAsInt();
        if(below<0)return false;
        return lower?soilSupport.applyAsInt(below)==0||!ownWaterEight:!tall(below)||!LOWER.get(below);
    }
    static boolean waterTick(int state,boolean wet){
        int type=R.blockType(state);
        // Tall seagrass inherits DoublePlantBlock's shape, not the single
        // SeagrassBlock water-ticking branch.
        return type==GRASS||type==PICKLE&&wet;
    }
    static boolean invalid(int state,BlockPos pos,Direction direction,int neighbor,LivePlayWorld world,LiveFluidWorld fluids){
        var below=pos.offset(0,-1,0);
        IntSupplier get=()->world.state(below).orElse(-1);
        IntUnaryOperator grass=soil->grassSupport(R.blockType(soil),()->fluids.growingPlantSupport(below,soil,Direction.UP));
        int type=R.blockType(state);
        if(type==TALL){
            var liquid=fluids.liquid(state);
            return invalidTall(state,direction,neighbor,liquid.id()==fluids.waterFluid()&&liquid.amount()==8,get,grass);
        }
        int soil=get.getAsInt();
        if(soil<0)return false;
        return (type==GRASS?grass.applyAsInt(soil):fluids.seaPickleSupport(below,soil))==0;
    }
}
