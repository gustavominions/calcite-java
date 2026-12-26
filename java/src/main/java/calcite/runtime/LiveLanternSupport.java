package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.Set;
import java.util.function.IntSupplier;

/** Stock LanternBlock support-side shape, including copper variants. */
final class LiveLanternSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<Integer> LANTERNS=Set.of("lantern","soul_lantern","copper_lantern","exposed_copper_lantern","weathered_copper_lantern","oxidized_copper_lantern",
            "waxed_copper_lantern","waxed_exposed_copper_lantern","waxed_weathered_copper_lantern","waxed_oxidized_copper_lantern")
            .stream().map(n->R.blockTypeId("minecraft:"+n)).collect(java.util.stream.Collectors.toUnmodifiableSet());
    private LiveLanternSupport(){}
    static boolean handles(int state){return LANTERNS.contains(R.blockType(state));}
    static boolean invalid(boolean hanging,Direction notified,IntSupplier support){
        return notified==(hanging?Direction.UP:Direction.DOWN)&&support.getAsInt()==0;
    }
    static int support(int state,Direction face,IntSupplier center){
        if(state<0)return -1;
        if(face==Direction.DOWN&&LiveBlockUpdates.fenceGateItem(R.blockName(R.blockType(state))))return 0;
        return center.getAsInt();
    }
}
