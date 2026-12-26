package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.VanillaWorldRegistries;
import java.util.BitSet;
import java.util.Set;
import java.util.stream.Collectors;

/** Native MangrovePropaguleBlock shape survival, for all stock age/stage/water states. */
final class LiveMangroveSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int PROPAGULE=R.blockTypeId("minecraft:mangrove_propagule");
    private static final int LEAVES=R.blockTypeId("minecraft:mangrove_leaves");
    // 26.4.1 supports_mangrove_propagule = supports_vegetation + clay.
    private static final Set<Integer> BELOW=Set.of("clay","coarse_dirt","dirt","farmland","grass_block",
            "moss_block","mud","muddy_mangrove_roots","mycelium","pale_moss_block","podzol","rooted_dirt")
            .stream().map(s->R.blockTypeId("minecraft:"+s)).collect(Collectors.toUnmodifiableSet());
    private static final BitSet HANGING=hangingStates();

    private LiveMangroveSupport(){}
    private static BitSet hangingStates(){
        var result=new BitSet(R.blockStates().size());
        for(int state=0;state<R.blockStates().size();state++)
            if(R.blockType(state)==PROPAGULE&&R.commandText(state).contains("hanging=true"))result.set(state);
        return result;
    }
    static boolean handles(int state){return R.blockType(state)==PROPAGULE;}
    static boolean hanging(int state){return HANGING.get(state);}
    static boolean supported(boolean hanging,int supportType){
        return hanging?supportType==LEAVES:BELOW.contains(supportType);
    }
    static boolean invalid(int state,BlockPos pos,LivePlayWorld world){
        boolean hanging=hanging(state);
        var support=world.state(pos.offset(0,hanging?1:-1,0));
        return support.isPresent()&&!supported(hanging,R.blockType(support.getAsInt()));
    }
}
