package calcite.runtime;

import java.util.UUID;
import java.util.Objects;
import java.util.function.Predicate;

/** Native bred -> playing_slot_of -> bred_for's ANIMALS_BRED statistic only.
 * No criteria, plugin events or interaction/command permissions are granted. */
final class StockBreedingStatistics {
    record Parents(UUID own,UUID partner) {
        /** A successful recipient predicate means this verified player is
         * playing and not removed, even if its stat owner is unavailable.
         * Never credit an otherwise less preferred player for that reason. */
        boolean deliver(Predicate<UUID> recipient){
            Objects.requireNonNull(recipient);
            if(own!=null&&recipient.test(own))return true;
            return partner!=null&&!partner.equals(own)&&recipient.test(partner);
        }
    }
    private StockBreedingStatistics(){}
    static boolean awardIfPresent(UUID expected,UUID verified,boolean playing,boolean inLevel,
                                  StockPlayInventoryOwner inventory){
        if(expected==null||!expected.equals(verified)||!playing||!inLevel)return false;
        if(inventory!=null)inventory.countCustom("animals_bred");
        return true;
    }
}
