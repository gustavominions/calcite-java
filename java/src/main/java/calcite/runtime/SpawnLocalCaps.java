package calcite.runtime;

import calcite.world.ChunkPos;
import java.util.*;

/** Native SpawnState's two currently supported ordinary local categories.
 * Immutable player spans, owner-confined counts and cap generation. No worker
 * borrows this state, and the original global category cut is not expanded. */
final class SpawnLocalCaps {
    static final int MONSTER=0,CREATURE=1;
    private static final int MAX_SPANS=4096,MAX_MEMBERSHIPS=65536;
    private final SpawnPlayerIndex players;
    private final int[][] local;
    private final int[] limits,under=new int[2],playerMasks;
    private int generation,underMask,memberships;
    private final Map<ChunkPos,int[]> chargeSpans=new HashMap<>();

    SpawnLocalCaps(SpawnPlayerIndex players,int[][] local,int[] limits){
        this.players=players;this.local=local;this.limits=limits;
        playerMasks=new int[players.size()];
        for(int category=0;category<2;category++){
            var counts=local[category];
            if(counts==null)continue;
            int cap=limits[category],bit=1<<category;
            if(cap<=0||counts.length!=players.size())throw new IllegalArgumentException("local spawn count cut");
            for(int i=0;i<counts.length;i++){
                if(counts[i]<cap){playerMasks[i]|=bit;under[category]++;}
                else generation++; // established threshold in the initial population
            }
            if(under[category]>0)underMask|=bit;
        }
    }
    int generation(){return generation;}
    int underMask(){return underMask;}

    /** A regional worker's immutable membership replaces geometry only if
     * its roster, ordinal and column are still the actual owner cut. */
    int mask(ChunkPos column,int[] proposal){
        if(underMask==0)return 0;
        var span=chargeSpans.get(column);
        if(span==null&&proposal!=null){span=proposal;remember(column,span);}
        if(span==null)return players.localEligibleMask(column,playerMasks,underMask);
        int mask=0;
        for(int player:span){
            mask|=playerMasks[player];
            if(mask==underMask)return mask;
        }
        return mask;
    }
    private void remember(ChunkPos column,int[] span){
        if(chargeSpans.size()<MAX_SPANS&&span.length<=MAX_MEMBERSHIPS-memberships){
            chargeSpans.put(column,span);memberships+=span.length;
        }
    }
    /** Native add_mob: charge the actual spawned position's column, not its
     * origin candidate. A generation changes once per crossed player cap,
     * so ordinary increments above/below a cap do not invalidate the mask. */
    void charge(int category,ChunkPos column){
        var span=chargeSpans.get(column);
        if(span==null){span=players.matchingPlayers(column);remember(column,span);}
        var counts=local[category];int cap=limits[category],bit=1<<category;
        for(int player:span){
            int next=++counts[player];
            if(next==cap){
                playerMasks[player]&=~bit;under[category]--;generation++;
                if(under[category]==0)underMask&=~bit;
            }
        }
    }
}
