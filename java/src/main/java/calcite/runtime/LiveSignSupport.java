package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.Set;
import java.util.HashSet;
import java.util.function.IntSupplier;

/** Stock standing, wall and ceiling hanging sign support shape; no wall hanging signs. */
final class LiveSignSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<Integer> STANDING=types("_sign"),WALL=types("_wall_sign"),CEILING=types("_hanging_sign");
    private LiveSignSupport(){}
    private static Set<Integer> types(String suffix){
        var out=new HashSet<Integer>();for(String wood:java.util.List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry","pale_oak","bamboo","crimson","warped","poplar"))out.add(R.blockTypeId("minecraft:"+wood+suffix));
        if(out.size()!=13||out.contains(-1))throw new IllegalStateException("native sign types");return Set.copyOf(out);
    }
    static boolean ceiling(int state){return CEILING.contains(R.blockType(state));}
    static boolean handles(int state){int type=R.blockType(state);return STANDING.contains(type)||WALL.contains(type)||CEILING.contains(type);}
    static Direction toward(int state,Direction facing){return ceiling(state)?Direction.UP:STANDING.contains(R.blockType(state))?Direction.DOWN:facing.opposite();}
    static boolean invalid(Direction toward,Direction notified,IntSupplier support){return toward==notified&&support.getAsInt()==0;}
}
