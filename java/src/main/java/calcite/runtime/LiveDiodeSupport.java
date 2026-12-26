package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;

/** Stock comparator/repeater rigid support and ordinary removal. */
final class LiveDiodeSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int REPEATER=R.blockTypeId("minecraft:repeater"),COMPARATOR=R.blockTypeId("minecraft:comparator");
    private LiveDiodeSupport(){}
    static boolean handles(int state){int type=R.blockType(state);return type==REPEATER||type==COMPARATOR;}
    static boolean refreshLock(Direction facing,Direction notified){return notified.ordinal()/2!=facing.ordinal()/2;}
    static boolean removed(int old,int next){return handles(old)&&R.blockType(old)!=R.blockType(next);}
}
