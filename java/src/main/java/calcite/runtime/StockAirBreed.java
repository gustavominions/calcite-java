package calcite.runtime;

import calcite.world.WorldgenRandom;
import java.util.UUID;

/** Native ordinary cow BreedGoal while its actual no-gravity dry body
 * cannot update ground navigation. Terminal birth is a separate existing
 * stock admission; the newborn's later peer motion is not inferred. */
record StockAirBreed(StockGroundMotion.Voice voice,UUID partner,int loveTime,StockFloatGoal.Look idleLook,
                     long terminalTick,UUID baby) {
    static StockAirBreed initial(WorldgenRandom.Legacy.State random){
        return new StockAirBreed(StockGroundMotion.Voice.initial(random),null,0,null,-1,null);
    }
    StockAirBreed terminal(long time,UUID child){
        return new StockAirBreed(voice,partner,loveTime,idleLook,time,child);
    }
}
