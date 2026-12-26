package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.function.IntSupplier;

/** Stock CakeBlock and CandleCakeBlock shape support, ordinary material solid fact. */
final class LiveCakeSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int CAKE=R.blockTypeId("minecraft:cake");
    private LiveCakeSupport(){}
    static boolean handles(int state){int type=R.blockType(state);return type==CAKE||type>=1061&&type<=1077;}
    static boolean invalid(Direction notified,IntSupplier solid){return notified==Direction.DOWN&&solid.getAsInt()==0;}
}
