package calcite.runtime;

import calcite.world.VanillaWorldRegistries;
import calcite.game.FlowingFluid.Direction;
import java.util.Set;
import java.util.function.IntSupplier;

/** Native AbstractCrystalClusterBlock and ShelfMushroomBlock support shape. */
final class LiveCrystalSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int SHELF=R.blockTypeId("minecraft:shelf_mushroom");
    private static final Set<Integer> CLUSTERS=Set.of(R.blockTypeId("minecraft:small_amethyst_bud"),
            R.blockTypeId("minecraft:medium_amethyst_bud"),R.blockTypeId("minecraft:large_amethyst_bud"),
            R.blockTypeId("minecraft:amethyst_cluster"),R.blockTypeId("minecraft:ice_crystal"));
    private LiveCrystalSupport(){}
    static boolean cluster(int state){return CLUSTERS.contains(R.blockType(state));}
    static boolean handles(int state){return cluster(state)||R.blockType(state)==SHELF;}
    static boolean invalid(Direction facing,Direction notified,IntSupplier sturdy){
        return notified==facing.opposite()&&sturdy.getAsInt()==0;
    }
}
