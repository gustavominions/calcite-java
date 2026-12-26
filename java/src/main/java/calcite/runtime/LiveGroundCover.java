package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.stream.Collectors;

/** Native LeafLitterBlock and ordinary CarpetBlock shape survival. */
final class LiveGroundCover {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int LITTER=R.blockTypeId("minecraft:leaf_litter");
    // Exact stock shape/survival CarpetBlock class enumeration; pale moss
    // carpet has a distinct MossyCarpetBlock owner and is not included.
    private static final Set<Integer> CARPETS=Set.of("white_carpet","orange_carpet","magenta_carpet","light_blue_carpet",
            "yellow_carpet","lime_carpet","pink_carpet","gray_carpet","light_gray_carpet","cyan_carpet",
            "purple_carpet","blue_carpet","brown_carpet","green_carpet","red_carpet","black_carpet","moss_carpet")
            .stream().map(n->R.blockTypeId("minecraft:"+n)).collect(Collectors.toUnmodifiableSet());

    private LiveGroundCover(){}
    static boolean handles(int state){
        int type=R.blockType(state);return type==LITTER||CARPETS.contains(type);
    }
    static int support(int state,boolean belowAir,IntSupplier sturdyFull){
        // Native ordinary CarpetBlock needs only a non-air cell; leaf
        // litter instead calls sturdy_at(..., UP), which is FULL.
        return R.blockType(state)==LITTER?sturdyFull.getAsInt():belowAir?0:1;
    }
    static boolean invalid(int state,BlockPos pos,LivePlayWorld world,LiveFluidWorld fluids){
        var below=pos.offset(0,-1,0);
        int soil=world.state(below).orElse(-1);
        if(soil<0)return false;
        return support(state,fluids.air(soil),()->fluids.growingPlantSupport(below,soil,Direction.UP))==0;
    }
}
