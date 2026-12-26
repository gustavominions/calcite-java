package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.Set;
import java.util.HashSet;
import java.util.function.IntSupplier;

/** Stock ordinary lever and button FULL attachment and powered removal. */
final class LiveFaceSwitchSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<Integer> TYPES=types();
    private LiveFaceSwitchSupport(){}
    private static Set<Integer> types(){
        var out=new HashSet<Integer>();out.add(R.blockTypeId("minecraft:lever"));
        for(String name:java.util.List.of("stone","polished_blackstone","oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry","pale_oak","bamboo","crimson","warped","poplar"))out.add(R.blockTypeId("minecraft:"+name+"_button"));
        if(out.size()!=16||out.contains(-1))throw new IllegalStateException("native switch types");return Set.copyOf(out);
    }
    static boolean handles(int state){return TYPES.contains(R.blockType(state));}
    static boolean invalid(Direction toward,Direction notified,IntSupplier support){return toward==notified&&support.getAsInt()==0;}
    static boolean poweredRemoval(int old,int next){return handles(old)&&R.blockType(old)!=R.blockType(next)&&R.commandText(old).contains("powered=true");}
}
