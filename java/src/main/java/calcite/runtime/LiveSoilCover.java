package calcite.runtime;

import calcite.world.VanillaWorldRegistries;
import java.util.BitSet;

/** Stock FarmlandBlock and PathBlock overhead survival. */
final class LiveSoilCover {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int DIRT=R.blockStates().decode(new calcite.wire.NbtCodec.StringTag("minecraft:dirt"));
    private static final int FARMLAND=R.blockTypeId("minecraft:farmland"),
            PATH=R.blockTypeId("minecraft:dirt_path");
    private static final BitSet GATES=types("acacia_fence_gate","birch_fence_gate","dark_oak_fence_gate",
            "pale_oak_fence_gate","jungle_fence_gate","oak_fence_gate","spruce_fence_gate","crimson_fence_gate",
            "warped_fence_gate","mangrove_fence_gate","bamboo_fence_gate","cherry_fence_gate","poplar_fence_gate");
    private static final BitSet MAINTAINS_FARMLAND=types("pumpkin_stem","attached_pumpkin_stem","melon_stem",
            "attached_melon_stem","beetroots","carrots","potatoes","torchflower_crop","torchflower","pitcher_crop",
            "wheat","moving_piston");
    static {MAINTAINS_FARMLAND.or(GATES);}

    @FunctionalInterface interface DirtVibrations{void changed(calcite.game.BlockPos pos,int before,int after);}
    static boolean validDirtConversion(int before,int after){return before>=0&&before<R.blockStates().size()&&handles(before)&&after==DIRT;}
    private LiveSoilCover(){}
    private static BitSet types(String... names){
        var result=new BitSet();
        for(String name:names)result.set(R.blockTypeId("minecraft:"+name));
        return result;
    }
    static boolean handles(int state){
        int block=R.blockType(state);
        return block==FARMLAND||block==PATH;
    }
    static boolean path(int state){return R.blockType(state)==PATH;}
    static boolean survives(int state,int above,LiveFluidWorld fluids){
        int block=R.blockType(above);
        return !fluids.solid(above)||(path(state)?GATES:MAINTAINS_FARMLAND).get(block);
    }
}
