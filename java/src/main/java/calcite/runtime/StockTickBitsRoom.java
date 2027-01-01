package calcite.runtime;

import calcite.game.BlockPos.ChunkPos;
import calcite.world.WorldChunk;
import java.util.*;

/** Native ordinary live-chunk TickBits room. One owner and one weather
 * turn at a time; never a worker loan or coordinate-only cache. */
final class StockTickBitsRoom {
    private static final int GRANTS=64;
    private record Held(WorldChunk body,long publication){}
    private final Map<ChunkPos,Held> held=new HashMap<>();
    private int remaining;

    private static long publication(TicketedStockLevel level,ChunkPos at){
        return level.fullResidencyOrder(new calcite.world.ChunkPos(at.x(),at.z()));
    }
    void begin(TicketedStockLevel level,Iterable<ChunkPos> columns){
        remaining=GRANTS;
        if(held.isEmpty())return;
        var selected=new HashSet<ChunkPos>();for(var column:columns)selected.add(column);
        held.entrySet().removeIf(e->{
            var h=e.getValue();
            if(h.body.holdsStockTickBits()&&selected.contains(e.getKey())&&publication(level,e.getKey())==h.publication)return false;
            h.body.releaseStockTickBits();return true;
        });
    }
    /** Before a scan/resume. The stamp is captured by the current actual
     * weather column, so a callback replacement cannot grant the old body. */
    boolean give(TicketedStockLevel level,ChunkPos column,WorldChunk body,long stamp){
        var prior=held.get(column);
        if(prior!=null&&(prior.body!=body||prior.publication!=stamp||publication(level,column)!=stamp)){
            prior.body.releaseStockTickBits();held.remove(column);prior=null;
        }
        if(stamp==0||publication(level,column)!=stamp||!body.supportsStockTickBits())return false;
        if(remaining>0&&body.wantsStockTickBits()){
            remaining--;body.giveStockTickBits();
        }
        if(body.holdsStockTickBits()){
            if(prior==null)held.put(column,new Held(body,stamp));
            return true;
        }
        held.remove(column);
        return false;
    }
    void clear(){
        for(var h:held.values())h.body.releaseStockTickBits();
        held.clear();remaining=0;
    }
}
