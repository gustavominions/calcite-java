package calcite.runtime;

import calcite.world.VanillaWorldRegistries;
import calcite.game.FlowingFluid.Direction;
import java.util.Set;
import java.util.function.IntSupplier;

/** Stock CocoaBlock survival is a tag check toward facing (not its opposite). */
final class LiveCocoaSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int COCOA=R.blockTypeId("minecraft:cocoa");
    private static final Set<Integer> SUPPORT=Set.of(R.blockTypeId("minecraft:jungle_log"),R.blockTypeId("minecraft:jungle_wood"),
            R.blockTypeId("minecraft:stripped_jungle_log"),R.blockTypeId("minecraft:stripped_jungle_wood"));
    private LiveCocoaSupport(){}
    static boolean handles(int state){return R.blockType(state)==COCOA;}
    static boolean supports(int state){return state>=0&&SUPPORT.contains(R.blockType(state));}
    static boolean invalid(Direction facing,Direction notified,IntSupplier state){
        if(notified!=facing)return false;
        int support=state.getAsInt();return support>=0&&!supports(support);
    }
}
