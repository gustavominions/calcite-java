package calcite.runtime;

import java.util.Objects;
import java.util.OptionalLong;

/** One owner-wide source of native constructor seed reservations. The
 * saved-world player's constructor uses exactly the same Seeds object.
 * This does not turn on a resident's unproved seeded AI/drop path. */
final class StockConstructorReservations {
    private final Thread owner=Thread.currentThread();
    private final RegionCounters.Seeds seeds;
    private long now;
    private int last,lastClaimed;
    private boolean precise=true;
    StockConstructorReservations(RegionCounters.Seeds seeds,long initialOwnerMillis){
        this.seeds=Objects.requireNonNull(seeds);this.now=initialOwnerMillis;
    }
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign stock constructor source");}
    void handed(long ownerMillis){check();now=ownerMillis;}
    record Reserved(int id,long seed,boolean precise){}
    Reserved reserve(int id){
        check();if(id<=last)throw new IllegalStateException("duplicate or non-monotonic stock constructor ID");
        long seed; synchronized(seeds){seed=seeds.take(id,now);}
        last=id;return new Reserved(id,seed,precise);
    }
    Reserved previewStockTrial(int id){
        check();if(!precise||id<=last)return null;
        long seed;synchronized(seeds){seed=RegionCounters.Seeds.fromState(seeds.snapshot()).take(id,now);}
        return new Reserved(id,seed,true);
    }
    /** An unresolved saved constructor is not authorization to guess
     * its ID, seed or passengers. Previously initialized private streams
     * remain theirs, but do not begin another exact saved-root lane. */
    void uncertain(){check();precise=false;}
    boolean precise(){check();return precise;}
    OptionalLong selected(Reserved receipt,int id){
        check();if(receipt==null||receipt.id()!=id||id!=last||id<=lastClaimed)
            throw new IllegalStateException("lost or reused stock constructor receipt");
        lastClaimed=id;
        return precise&&receipt.precise()?OptionalLong.of(receipt.seed()):OptionalLong.empty();
    }
}
