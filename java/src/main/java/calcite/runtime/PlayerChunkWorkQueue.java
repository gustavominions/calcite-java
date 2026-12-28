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
        boolean audit=level.beginChunkWorkAudit();
        try{
            var full=advance(budget,unavailable,audit);
            if(audit)level.workReceipt(new StockWorkReceipt.End(List.copyOf(full)));
            return full;
        }finally{if(audit)level.endChunkWorkAudit();}
    }
    private Set<ChunkPos> advance(int budget,BiConsumer<ChunkPos,IOException> unavailable,boolean audit){
        List<ChunkPos> demand=level.fullDemand();
        if(audit)level.workReceipt(new StockWorkReceipt.Begin(budget,demand));
        var full=new LinkedHashSet<ChunkPos>();
        var candidates=new ArrayList<Candidate>();
        int order=0;
        for(var at:demand){
            boolean held=level.hasWork(at);
            if(held){
                attempt(StockWorkReceipt.Stage.POLL_FULL,at,unavailable,full,audit);
            }
            // A missing-halo PREGEN owner is still FULL work, so it must
            // compete for a bounded launch slot after its completion poll.
            // The old poll-only path could never reissue that worker.
            if(budget>0&&(!held||level.duePregenHaloRetry(at)))
                candidates.add(new Candidate(at,level.playerDistance(at),level.loadingLevel(at),order));
            order++;
        }
        int limit=level.flightLimit(),inFlight=level.inFlight();
        int slots=Math.min(budget,Math.max(0,limit-inFlight));
        if(audit)level.workReceipt(new StockWorkReceipt.Capacity(limit,inFlight,slots));
        if(slots==0)return full;
        // Distance is the settled player graph's Chebyshev distance. Ties preserve
        // the holder registration order, and non-player demands retain load priority.
        candidates.sort(Comparator.comparingInt(Candidate::playerDistance)
                .thenComparingInt(Candidate::loadingLevel).thenComparingInt(Candidate::order));
        for(var candidate:candidates){
            if(slots==0)break;
            var at=candidate.position();
            if(attempt(StockWorkReceipt.Stage.START_FULL,at,unavailable,full,audit))slots--;
        }
        // Level 34 asks for decoration only; it must not use a slot ahead of current FULL demand.
        if(slots>0)for(var at:level.borderDemand()){
            if(slots==0)break;
            if(attempt(StockWorkReceipt.Stage.START_BORDER,at,unavailable,full,audit))slots--;
        }
        return full;
    }
    /** Native managed-pass prerequisite: poll only actual existing jobs,
     * retaining the ordinary audit cut and never admitting unrelated centers. */
    Set<ChunkPos> pollManaged(BiConsumer<ChunkPos,IOException> unavailable){
        boolean audit=level.beginChunkWorkAudit();
        try{
            var demand=level.fullDemand();var full=new LinkedHashSet<ChunkPos>();
            if(audit)level.workReceipt(new StockWorkReceipt.Begin(0,demand));
            for(var at:demand)if(level.hasWork(at))
                attempt(StockWorkReceipt.Stage.POLL_FULL,at,unavailable,full,audit);
            for(var at:level.borderDemand())if(level.hasBorderWork(at))
                attempt(StockWorkReceipt.Stage.POLL_BORDER,at,unavailable,full,audit);
            if(audit){
                level.workReceipt(new StockWorkReceipt.Capacity(level.flightLimit(),level.inFlight(),0));
                level.workReceipt(new StockWorkReceipt.End(List.copyOf(full)));
            }
            return full;
        }finally{if(audit)level.endChunkWorkAudit();}
    }
    private boolean attempt(StockWorkReceipt.Stage stage,ChunkPos at,BiConsumer<ChunkPos,IOException> unavailable,
                            Set<ChunkPos> full,boolean audit){
        if(audit)level.workAttempt(stage,at);
        boolean started=false,failed=false;
        try{started=level.startWork(at,stage==StockWorkReceipt.Stage.START_FULL||stage==StockWorkReceipt.Stage.START_BORDER);}
        catch(IOException failure){failed=true;unavailable.accept(at,failure);}
        boolean ready=stage==StockWorkReceipt.Stage.POLL_FULL&&level.available(at);
        if(ready)full.add(at);
        if(audit)level.workReceipt(new StockWorkReceipt.Result(stage,at,started,ready,failed));
        return started;
    }
}
