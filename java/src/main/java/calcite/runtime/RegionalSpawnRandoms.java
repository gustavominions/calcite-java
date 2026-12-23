package calcite.runtime;

import calcite.world.WorldgenRandom.Legacy;
import java.util.*;

/** D2575/D2616 spawn-only streams (the level entity RNG is never migrated).
 * Native EntityRegions.split_spawning/lend_random/return_random keep streams by region ID,
 * lazily forking a new one from the current level raw seed without advancing the level.
 * The parent-fork split_streams path belongs to the separate split-entities test mode. */
final class RegionalSpawnRandoms {
    private final Thread owner=Thread.currentThread();
    private final int dimension;
    private List<Long> ids=List.of();
    private Set<Long> activeIds=Set.of();
    private RegionLayout.Snapshot placed;
    private final Map<Long,Legacy.State> retained=new HashMap<>();
    private final Map<Long,Loan> outstanding=new HashMap<>();

    RegionalSpawnRandoms(int dimension){this.dimension=dimension;}
    /** The exact native spawn slots (global/unclaimed slot first). No slots when ineligible. */
    void relayout(RegionLayout.Snapshot layout){
        check();if(!outstanding.isEmpty())throw new IllegalStateException("regional random loan still outstanding");
        if(placed==layout)return;
        placed=layout;
        if(!layout.playersApart(dimension)){
            ids=List.of();activeIds=Set.of();retained.clear();return;
        }
        var live=new ArrayList<Long>();live.add(RegionLayout.GLOBAL);live.addAll(layout.splitWorkRegions(dimension));
        if(!ids.equals(live)){
            ids=List.copyOf(live);activeIds=Set.copyOf(live);retained.keySet().retainAll(activeIds);
        }
    }
    List<Long> ids(){check();return ids;}

    /** Immutable lease. A worker creates its own RNG from the detached state, not the owner RNG. */
    static final class Loan {
        private final long id;
        private final Legacy.State prior,start;
        private Loan(long id,Legacy.State prior,Legacy.State start){this.id=id;this.prior=prior;this.start=start;}
        long id(){return id;}
        Legacy.State initial(){return start;}
        Legacy openRandom(){return Legacy.fromState(start);}
    }
    Loan lend(long id,Legacy base){
        check();if(!activeIds.contains(id)||outstanding.containsKey(id))throw new IllegalStateException("invalid regional random loan");
        var prior=retained.remove(id);
        var state=prior==null?new Legacy(RegionCounters.mix(base.rawSeed()^(id*RegionCounters.GOLDEN))).snapshot():prior;
        var loan=new Loan(id,prior,state);outstanding.put(id,loan);return loan;
    }
    void giveBack(Loan loan,Legacy.State state){
        check();Objects.requireNonNull(state);active(loan);outstanding.remove(loan.id);retained.put(loan.id,state);
    }
    /** A rejected proposal drew nothing from the authoritative branch. Retry from the same
     * retained state, or lazily refork if this was the first turn for that region. */
    void cancel(Loan loan){
        check();active(loan);outstanding.remove(loan.id);
        if(loan.prior!=null)retained.put(loan.id,loan.prior);
    }
    Optional<Legacy.State> retained(long id){check();return Optional.ofNullable(retained.get(id));}
    private void active(Loan loan){if(outstanding.get(loan.id)!=loan)throw new IllegalStateException("stale regional random loan");}
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("regional random owner scope");}
}
