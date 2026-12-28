package calcite.runtime;

import calcite.world.ChunkPos;
import java.util.*;
import java.util.concurrent.*;

/** Native local-span preparation, separated from the mutable spawn maker. A worker
 * issues membership receipts for its region; an ordered owner still checks readiness,
 * border, current per-player caps and all terrain/constructor/activation decisions.
 * No worker receives world, mob, RNG, or mutable cap arrays. */
final class RegionalSpawnProposals {
    private record Candidate(int ordinal,ChunkPos column){}
    private record Receipt(Candidate candidate,int[] players){}
    private final RegionLayout.Snapshot layout;
    private final int dimension;
    private final SpawnPlayerIndex roster;
    private final Receipt[] receipts;
    private RegionalSpawnProposals(RegionLayout.Snapshot layout,int dimension,SpawnPlayerIndex roster,Receipt[] receipts){
        this.layout=layout;this.dimension=dimension;this.roster=roster;this.receipts=receipts;
    }
    static RegionalSpawnProposals capture(RegionLayout.Snapshot layout,int dim,List<ChunkPos> shuffled,
            SpawnPlayerIndex roster,Executor executor){
        // Don't burden small waves or unbounded allocations; use the ordinary owner.
        if(!layout.playersApart(dim)||Runtime.getRuntime().availableProcessors()<2||
                shuffled.size()<8||shuffled.size()>4096||roster.size()>256)return null;
        var byRegion=new TreeMap<Long,List<Candidate>>();
        for(int i=0;i<shuffled.size();i++){
            var pos=shuffled.get(i);
            long actor=layout.owner(dim,pos.x(),pos.z());
            byRegion.computeIfAbsent(actor,k->new ArrayList<>()).add(new Candidate(i,pos));
        }
        if(byRegion.size()<2)return null;
        int count=Math.min(byRegion.size(),Math.min(8,Runtime.getRuntime().availableProcessors()));
        var lanes=new ArrayList<ArrayList<Candidate>>(count);
        for(int i=0;i<count;i++)lanes.add(new ArrayList<>());
        int n=0;
        // Stable region ID order, including the unclaimed/global region.
        for(var group:byRegion.values())lanes.get(n++%count).addAll(group);
        var jobs=new ArrayList<CompletableFuture<List<Receipt>>>(count);
        for(var lane:lanes){
            var privateCut=List.copyOf(lane);
            jobs.add(CompletableFuture.supplyAsync(()->{
                var out=new ArrayList<Receipt>(privateCut.size());
                for(var c:privateCut)out.add(new Receipt(c,roster.matchingPlayers(c.column)));
                return out;
            },executor));
        }
        CompletableFuture.allOf(jobs.toArray(CompletableFuture[]::new)).join();
        var receipts=new Receipt[shuffled.size()];
        for(var job:jobs)for(var returned:job.join()){
            int ordinal=returned.candidate.ordinal;
            if(receipts[ordinal]!=null||!shuffled.get(ordinal).equals(returned.candidate.column))
                throw new IllegalStateException("foreign/duplicate regional spawn proposal");
            receipts[ordinal]=returned;
        }
        for(var receipt:receipts)if(receipt==null)throw new IllegalStateException("missing regional spawn proposal");
        return new RegionalSpawnProposals(layout,dim,roster,receipts);
    }
    /** A stale cut never admits a candidate using the old roster. The owner may
     * compute its ordinary exact membership instead; local caps are always live. */
    boolean allowed(RegionLayout.Snapshot current,int dim,SpawnPlayerIndex players,int ordinal,
            ChunkPos column,int[] caps,int cap){
        if(current!=layout||dim!=dimension||players!=roster||ordinal<0||ordinal>=receipts.length||
                !receipts[ordinal].candidate.column.equals(column))return players.allowed(column,caps,cap);
        for(int player:receipts[ordinal].players)if(caps[player]<cap)return true;
        return false;
    }
}
