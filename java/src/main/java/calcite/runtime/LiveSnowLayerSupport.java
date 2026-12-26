package calcite.runtime;

import calcite.world.VanillaWorldRegistries;
import java.util.function.IntSupplier;
import calcite.wire.NbtCodec.*;
import java.util.Map;

/** Stock SnowLayerBlock survival: exact native tag precedence and full top collision. */
final class LiveSnowLayerSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int SNOW=R.blockTypeId("minecraft:snow");
    private static final int EIGHT=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:snow"),"properties",new CompoundTag(Map.of("layers",new StringTag("8"))))));
    private LiveSnowLayerSupport(){}
    static boolean handles(int state){return R.blockType(state)==SNOW;}
    static int support(int state,IntSupplier fullTop){
        if(state<0)return -1;
        return switch(R.blockName(R.blockType(state))){
            case "minecraft:ice","minecraft:barrier" -> 0;
            case "minecraft:honey_block","minecraft:soul_sand","minecraft:mud" -> 1;
            default -> state==EIGHT?1:fullTop.getAsInt();
        };
    }
}
