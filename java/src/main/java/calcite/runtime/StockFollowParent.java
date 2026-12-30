package calcite.runtime;

import calcite.world.WorldgenRandom;
import java.util.UUID;

/** Native FollowParent owns no MOVE/LOOK controls. The lower Stroll
 * selector and both actual path requests share one Navigation lifetime. */
record StockFollowParent(StockPigStroll.State stroll,UUID parent,int recalc,long requests) {
    static StockFollowParent initial(WorldgenRandom.Legacy.State random){
        return new StockFollowParent(StockPigStroll.State.initial(random),null,0,0);
    }
}
