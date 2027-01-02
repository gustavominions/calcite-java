package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.Map;

/** RedStoneOreBlock.randomTick, for both stock ore types; no random draw. */
final class LiveRedstoneOreTick {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int ORE=state("redstone_ore",false),LIT=state("redstone_ore",true),
            DEEP=state("deepslate_redstone_ore",false),DEEP_LIT=state("deepslate_redstone_ore",true);
    private LiveRedstoneOreTick(){}
    private static int state(String name,boolean lit){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
            "properties",new CompoundTag(Map.of("lit",new StringTag(Boolean.toString(lit)))))));}
    static int lit(int before){return before==ORE?LIT:before==DEEP?DEEP_LIT:before;}
    static int unlit(int before){return before==LIT?ORE:before==DEEP_LIT?DEEP:before;}
    static boolean handles(int state){return state==ORE||state==LIT||state==DEEP||state==DEEP_LIT;}
    static boolean tick(int state,BlockPos at,LivePlayWorld world)throws IOException{
        if(!handles(state))return false;
        int next=unlit(state);if(next!=state)world.replace(at,next,3);
        return true;
    }
}
