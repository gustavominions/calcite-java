package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec.StringTag;
import java.util.Map;
import java.util.HashMap;
import java.util.function.ToIntFunction;

/** Native ConcretePowderBlock wet-contact hardening only, not falling entities. */
final class LiveConcreteContact {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Map<Integer,Integer> HARDENED=colors();
    private LiveConcreteContact(){}
    private static Map<Integer,Integer> colors(){
        var out=new HashMap<Integer,Integer>();for(String name:java.util.List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray","light_gray","cyan","purple","blue","brown","green","red","black")){
            int powder=R.blockStates().decode(new StringTag("minecraft:"+name+"_concrete_powder"));
            int solid=R.blockStates().decode(new StringTag("minecraft:"+name+"_concrete"));out.put(powder,solid);
        }
        if(out.size()!=16)throw new IllegalStateException("stock powder colors");return Map.copyOf(out);
    }
    static boolean handles(int state){return HARDENED.containsKey(state);}
    static int concrete(int powder){return HARDENED.get(powder);}
    /** Native scan excludes down and stops at the first proven exposed water face. */
    static boolean touchesWater(ToIntFunction<Direction> exposed){
        for(int i=1;i<6;i++)if(exposed.applyAsInt(Direction.values()[i])==1)return true;
        return false;
    }
}
