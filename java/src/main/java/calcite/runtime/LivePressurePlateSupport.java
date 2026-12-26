package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.Set;
import java.util.HashSet;
import java.util.function.IntSupplier;

/** Stock pressure plate support (RIGID or CENTER) and ordinary powered removal. */
final class LivePressurePlateSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<Integer> TYPES=types();
    private LivePressurePlateSupport(){}
    private static Set<Integer> types(){
        var out=new HashSet<Integer>();for(String name:java.util.List.of("stone","polished_blackstone","oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry","pale_oak","bamboo","crimson","warped","poplar","light_weighted","heavy_weighted"))out.add(R.blockTypeId("minecraft:"+name+"_pressure_plate"));
        if(out.size()!=17||out.contains(-1))throw new IllegalStateException("native pressure plate types");return Set.copyOf(out);
    }
    static boolean handles(int state){return TYPES.contains(R.blockType(state));}
    static int support(boolean rigid,IntSupplier center){return rigid?1:center.getAsInt();}
    static boolean invalid(Direction notified,IntSupplier support){return notified==Direction.DOWN&&support.getAsInt()==0;}
    static boolean poweredRemoval(int old,int next){
        if(!handles(old)||R.blockType(old)==R.blockType(next))return false;
        String text=R.commandText(old);
        return text.contains("powered=true")||text.contains("power=")&&!text.contains("power=0]");
    }
}
