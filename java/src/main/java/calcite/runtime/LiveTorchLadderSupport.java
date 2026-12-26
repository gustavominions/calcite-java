package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.Set;
import java.util.function.IntSupplier;

/** Stock base/wall torches (including redstone) and ladder support. */
final class LiveTorchLadderSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<Integer> FLOOR=Set.of("torch","soul_torch","copper_torch","redstone_torch").stream()
            .map(n->R.blockTypeId("minecraft:"+n)).collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final Set<Integer> WALL=Set.of("wall_torch","soul_wall_torch","copper_wall_torch","redstone_wall_torch","ladder").stream()
            .map(n->R.blockTypeId("minecraft:"+n)).collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final int LADDER=R.blockTypeId("minecraft:ladder");
    private LiveTorchLadderSupport(){}
    static boolean floor(int state){return FLOOR.contains(R.blockType(state));}
    static boolean ladder(int state){return R.blockType(state)==LADDER;}
    static boolean handles(int state){return floor(state)||WALL.contains(R.blockType(state));}
    static boolean invalid(Direction toward,Direction notified,IntSupplier support){return toward==notified&&support.getAsInt()==0;}
}
