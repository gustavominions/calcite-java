package calcite.runtime;

import calcite.world.VanillaWorldRegistries;
import calcite.game.FlowingFluid.Direction;
import java.util.function.IntSupplier;

/** Stock BaseCoralPlantTypeBlock and BaseCoralWallFanBlock shape. */
final class LiveDeadCoralSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final byte[] TYPES=new byte[R.blockStates().size()];
    static{
        for(var color:new String[]{"tube","brain","bubble","fire","horn"}){
            for(var suffix:new String[]{"","_fan","_wall_fan"}){
                int type=R.blockTypeId("minecraft:dead_"+color+"_coral"+suffix);
                for(int s=0;s<TYPES.length;s++)if(R.blockType(s)==type)
                    TYPES[s]=(byte)(suffix.equals("_wall_fan")?2:1);
            }
        }
    }
    private LiveDeadCoralSupport(){}
    static boolean handles(int s){return s>=0&&s<TYPES.length&&TYPES[s]!=0;}
    static boolean wall(int s){return handles(s)&&TYPES[s]==2;}
    static boolean invalid(Direction support,Direction notified,IntSupplier sturdy){
        return support==notified&&sturdy.getAsInt()==0;
    }
}
