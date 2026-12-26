package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.Set;
import java.util.HashSet;
import java.util.function.IntSupplier;

/** Stock BannerBlock/WallBannerBlock material-solid support shape. */
final class LiveBannerSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<Integer> FLOOR=types("_banner"),WALL=types("_wall_banner");
    private LiveBannerSupport(){}
    private static Set<Integer> types(String suffix){
        var out=new HashSet<Integer>();for(String color:java.util.List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray","light_gray","cyan","purple","blue","brown","green","red","black"))out.add(R.blockTypeId("minecraft:"+color+suffix));
        if(out.size()!=16||out.contains(-1))throw new IllegalStateException("native banner types");return Set.copyOf(out);
    }
    static boolean handles(int state){int type=R.blockType(state);return FLOOR.contains(type)||WALL.contains(type);}
    static Direction toward(int state,Direction facing){return FLOOR.contains(R.blockType(state))?Direction.DOWN:facing.opposite();}
    static boolean invalid(Direction toward,Direction notified,IntSupplier solid){return toward==notified&&solid.getAsInt()==0;}
}
