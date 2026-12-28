package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.world.ChunkPos;
import java.util.*;

/** Native CAL-1325: rank the held player-ticket wave separately from physical FULL completion.
 * Every receipt is scoped to the exact holder/demand generation and successful physical body. */
final class StockPlayerWaves {
    private static final int FULL_HOLD=20;
    record Candidate(ChunkPos pos,ChunkDistanceManager.Demand demand,int level,int queue,long physical,boolean confirmed,boolean returning){}
    private record Ranked(ChunkDistanceManager.Demand demand,long rank){}
    private record Told(ChunkDistanceManager.Demand demand,long physical,long publication,int waitingLevel){}
    private record Held(ChunkDistanceManager.Demand demand,long physical,long since){}
    private final Map<ChunkPos,Ranked> ranks=new HashMap<>();
    private final Map<ChunkPos,Told> told=new HashMap<>();
    private final Map<ChunkPos,Held> held=new HashMap<>();
    private long clock;
    private static final Comparator<Candidate> NEARER=Comparator.comparingInt(Candidate::level)
            .thenComparingInt(Candidate::queue).thenComparingInt(c->c.pos.z()).thenComparingInt(c->c.pos.x());
    private void prune(List<Candidate> cut){
        var current=new HashMap<ChunkPos,Candidate>();
        for(var c:cut)current.put(c.pos,c);
        ranks.entrySet().removeIf(e->{var c=current.get(e.getKey());return c==null||!c.demand.equals(e.getValue().demand);});
        held.entrySet().removeIf(e->{var c=current.get(e.getKey());return c==null||!c.demand.equals(e.getValue().demand)||c.physical!=e.getValue().physical;});
        told.entrySet().removeIf(e->{var c=current.get(e.getKey());return c==null||!c.demand.equals(e.getValue().demand)||c.physical!=e.getValue().physical;});
    }
    // CAL-1362: a physically retained FULL returns as already completed. Assign
    // its place on the receipt clock before ordinary wave ranks at the same cut.
    private void rankReturns(List<Candidate> cut){
        var returns=new ArrayList<Candidate>();
        for(var c:cut)if(c.returning&&c.physical!=0&&!told.containsKey(c.pos)&&!ranks.containsKey(c.pos))returns.add(c);
        returns.sort(Comparator.comparingLong(Candidate::physical));
        for(var c:returns)ranks.put(c.pos,new Ranked(c.demand,++clock));
    }
    void rankWave(List<Candidate> cut){
        prune(cut);
        rankReturns(cut);
        var next=new ArrayList<Candidate>();
        for(var c:cut)if(!told.containsKey(c.pos)&&!ranks.containsKey(c.pos))next.add(c);
        next.sort(NEARER);
        for(var c:next)ranks.put(c.pos,new Ranked(c.demand,++clock));
    }
    void publish(List<Candidate> cut,long now){
        prune(cut);
        rankReturns(cut);
        // Native confirms an existing Hidden FULL separately from its physical future.
        // Demotion cancels the earlier confirmation; a promotion requiring the stronger
        // entity future updates it. The original FULL place survives Shown.
        for(var c:cut){
            var before=told.get(c.pos);
            if(before==null||before.waitingLevel==0)continue;
            int waiting=c.confirmed||c.level>before.waitingLevel?0:c.level;
            if(waiting!=before.waitingLevel)told.put(c.pos,new Told(c.demand,c.physical,before.publication,waiting));
        }
        long pending=Long.MAX_VALUE;int lowest=ChunkDistanceManager.FULL_LEVEL+1;
        for(var c:cut)if(c.physical==0){
            var rank=ranks.get(c.pos);
            if(rank!=null)pending=Math.min(pending,rank.rank);
            lowest=Math.min(lowest,c.level);
        }
        var ranked=new ArrayList<Candidate>();var unranked=new ArrayList<Candidate>();
        for(var c:cut){
            if(c.physical==0||told.containsKey(c.pos))continue;
            var rank=ranks.get(c.pos);
            boolean wait=!c.returning&&(rank!=null?rank.rank>pending:c.level>lowest);
            if(wait){
                var since=held.computeIfAbsent(c.pos,k->new Held(c.demand,c.physical,now));
                if(now-since.since<FULL_HOLD)continue;
            }
            held.remove(c.pos);
            (rank!=null?ranked:unranked).add(c);
        }
        ranked.sort(Comparator.comparingLong(c->ranks.get(c.pos).rank));
        unranked.sort(NEARER);
        ranked.addAll(unranked);
        for(var c:ranked){
            var rank=ranks.remove(c.pos);
            // Native full_places keeps its previously assigned wave place, including
            // when the older physical future completes after another timed-out publication.
            int wait=!c.returning&&c.level<=ChunkDistanceManager.BLOCK_LEVEL&&!c.confirmed?c.level:0;
            told.put(c.pos,new Told(c.demand,c.physical,rank==null?++clock:rank.rank,wait));
        }
    }
    long published(ChunkPos at,ChunkDistanceManager.Demand demand,long physical){
        var p=told.get(at);
        return p==null||p.waitingLevel!=0||p.physical!=physical||!p.demand.equals(demand)?0:p.publication;
    }
    int visibility(ChunkPos at){var t=told.get(at);return t==null?0:t.waitingLevel!=0?1:2;}
    long rank(ChunkPos at){var r=ranks.get(at);return r==null?0:r.rank;}
}
