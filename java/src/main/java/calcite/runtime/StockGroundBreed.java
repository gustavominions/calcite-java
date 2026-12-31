package calcite.runtime;

import calcite.world.WorldgenRandom;
import java.util.UUID;

/** The ordinary grounded cow's BreedGoal and lower-priority goals share
 * the actual body stream and retained native navigation. */
record StockGroundBreed(StockPigStroll.State stroll,UUID partner,int loveTime) {
    static StockGroundBreed initial(WorldgenRandom.Legacy.State random){
        return new StockGroundBreed(StockPigStroll.State.initial(random),null,0);
    }
}
