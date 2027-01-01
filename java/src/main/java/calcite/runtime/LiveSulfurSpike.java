package calcite.runtime;

import calcite.game.BlockPos;
import java.util.function.IntUnaryOperator;
import java.util.random.RandomGenerator;

/** Existing dry sulfur lane; shared native dry shape receipts with pointed dripstone. */
final class LiveSulfurSpike {
    static boolean handles(int state){return LiveDrySpeleothemGrowth.Profile.SULFUR.handles(state);}
    private final LiveDrySpeleothemGrowth growth;
    LiveSulfurSpike(LivePlayWorld world,LiveFluidWorld fluids,IntUnaryOperator kind){
        growth=new LiveDrySpeleothemGrowth(LiveDrySpeleothemGrowth.Profile.SULFUR,world,fluids,kind);
    }
    boolean tick(int state,BlockPos at,RandomGenerator random){return growth.tick(state,at,random);}
}
