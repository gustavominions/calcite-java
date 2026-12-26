package calcite.runtime;

import calcite.world.VanillaWorldRegistries;

/** Stock FrogspawnBlock shape survival: water below, dry own cell. */
final class LiveFrogspawnSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int FROGSPAWN=R.blockTypeId("minecraft:frogspawn");
    private LiveFrogspawnSupport(){}
    static boolean handles(int state){return R.blockType(state)==FROGSPAWN;}
    static boolean survives(boolean belowWater,boolean ownDry){return belowWater&&ownDry;}
}
