package calcite.runtime;

import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.PriorityQueue;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * Owner-thread admission of current FULL demands. A completed worker is accepted before
 * new work is admitted. Moving or removing a ticket invalidates its old demand in the
 * chunk frontier, and a withdrawal occupies its worker slot until it has returned.
 */
final class PlayerChunkWorkQueue {
    record Candidate(ChunkPos position,int playerDistance,int loadingLevel,int order) implements Comparable<Candidate> {
        @Override public int compareTo(Candidate other){
            int c=Integer.compare(playerDistance,other.playerDistance);
            if(c==0)c=Integer.compare(loadingLevel,other.loadingLevel);
            return c!=0?c:Integer.compare(order,other.order);
        }
    }

    // Only one owner mutates demand. For few free slots, a linear heap build
    // avoids sorting work which will not be admitted this tick. Ordered
    // input already needs neither a sort nor a heap.
    static boolean ordered(List<Candidate> rows) {
        for(int i=1;i<rows.size();i++)if(rows.get(i-1).compareTo(rows.get(i))>0)return false;
        return true;
    }
    private final TicketedStockLevel level;

    PlayerChunkWorkQueue(TicketedStockLevel level){this.level=level;}

    Set<ChunkPos> advance(int budget,BiConsumer<ChunkPos,IOException> unavailable){
        if(budget<0)throw new IllegalArgumentException("negative chunk work budget");
        List<ChunkPos> demand=level.fullDemand();
        var full=new LinkedHashSet<ChunkPos>();
        var candidates=new ArrayList<Candidate>();
        int order=0;
        for(var at:demand){
            if(level.hasWork(at)){
                try{
                    level.startWork(at,false);
                }catch(IOException failure){unavailable.accept(at,failure);}
                if(level.available(at))full.add(at);
            }else if(budget>0){
                candidates.add(new Candidate(at,level.playerDistance(at),level.loadingLevel(at),order));
            }
            order++;
        }
        int slots=Math.min(budget,Math.max(0,level.flightLimit()-level.inFlight()));
        if(slots==0)return full;
        // Distance is the settled player graph's Chebyshev distance. Ties preserve
        // the holder registration order, and non-player demands retain load priority.
        admit(candidates,slots,candidate->attempt(candidate,unavailable));
        return full;
    }

    static void admit(ArrayList<Candidate> candidates,int slots,Predicate<Candidate> attempt) {
        if(slots==0)return;
        if(!ordered(candidates)) {
            if(slots<candidates.size()/8) {
                // Collection constructor heapifies in linear time. Do not
                // drop failed admissions; keep trying in the same total order.
                var pending=new PriorityQueue<>(candidates);
                while(slots>0&&!pending.isEmpty())
                    if(attempt.test(pending.remove()))slots--;
                return;
            }
            candidates.sort(null);
        }
        for(var candidate:candidates){
            if(slots==0)break;
            if(attempt.test(candidate))slots--;
        }
    }

    private boolean attempt(Candidate candidate,BiConsumer<ChunkPos,IOException> unavailable) {
        var at=candidate.position();
        try {
            return level.startWork(at,true);
        } catch(IOException failure) {
            unavailable.accept(at,failure);
            return false;
        }
    }
}
