package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.VanillaWorldRegistries;
import java.util.Set;
import java.util.function.IntSupplier;

/** Native ordinary CactusFlowerBlock/LilyPadBlock placement-support shape. */
final class LiveSpecialVegetationSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int CACTUS_FLOWER=type("cactus_flower"),LILY_PAD=type("lily_pad");
    private static final Set<Integer> CACTUS_OVERRIDE=Set.of(type("cactus"),type("farmland"));
    private static final Set<Integer> LILY_ICE=Set.of(type("ice"),type("brittle_ice"),type("frosted_ice"));

    private LiveSpecialVegetationSupport(){}
    private static int type(String name){return R.blockTypeId("minecraft:"+name);}
    static boolean handles(int state){
        int t=R.blockType(state);return t==CACTUS_FLOWER||t==LILY_PAD;
    }
    static int cactusSupport(int type,IntSupplier center){
        // Native override is allowed even though cactus/farmland aren't sturdy-center.
        return CACTUS_OVERRIDE.contains(type)?1:center.getAsInt();
    }
    static boolean lilySupport(int type,boolean water,boolean ownDry){
        return (water||LILY_ICE.contains(type))&&ownDry;
    }
    static boolean invalid(int state,BlockPos pos,LivePlayWorld world,LiveFluidWorld fluids){
        var below=pos.offset(0,-1,0);
        int soil=world.state(below).orElse(-1);
        if(soil<0)return false;
        int type=R.blockType(soil);
        if(R.blockType(state)==CACTUS_FLOWER){
            // Same native UP/CENTER query as ordinary stock mushroom attachment;
            // unknown dynamic geometry is not held invalid support.
            return cactusSupport(type,()->fluids.mushroomSupport(below,soil))==0;
        }
        // may_place_on receives the support position, so its above-cell fluid
        // check reads the actual lily cell, not the cell over the lily.
        return !lilySupport(type,fluids.liquid(soil).id()==fluids.waterFluid(),fluids.liquid(state).id()==0);
    }
}
