package calcite.runtime;

import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Owner-thread admission of current FULL demands. A completed worker is accepted before
 * new work is admitted. Moving or removing a ticket invalidates its old demand in the
 * chunk frontier, and a withdrawal occupies its worker slot until it has returned.
 */
final class PlayerChunkWorkQueue {
    private record Candidate(ChunkPos position,int playerDistance,int loadingLevel,int order) {}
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
        candidates.sort(Comparator.comparingInt(Candidate::playerDistance)
                .thenComparingInt(Candidate::loadingLevel).thenComparingInt(Candidate::order));
        for(var candidate:candidates){
            if(slots==0)break;
            var at=candidate.position();
            try{
                if(level.startWork(at,true))slots--;
            }catch(IOException failure){unavailable.accept(at,failure);}
        }
        // Level 34 asks for decoration only; it must not use a slot ahead of current FULL demand.
        if(slots>0)for(var at:level.borderDemand()){
            if(slots==0)break;
            try{
                if(level.startWork(at,true))slots--;
            }catch(IOException failure){unavailable.accept(at,failure);}
        }
        return full;
    }
}
