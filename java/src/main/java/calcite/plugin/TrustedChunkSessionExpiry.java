package calcite.plugin;

import calcite.runtime.TicketedStockLevel;
import calcite.world.ChunkPos;
import java.util.*;

/** Trusted local record expiry from exact existing FULL owner receipts.
 * A re-held position at the barrier is still the same logical chunk. */
final class TrustedChunkSessionExpiry implements AutoCloseable {
    private final Map<String,TicketedStockLevel> levels;
    private final Map<String,Set<ChunkPos>> leaving=new HashMap<>();
    private final List<Runnable> listeners=new ArrayList<>();
    TrustedChunkSessionExpiry(Map<String,TicketedStockLevel> levels){
        this.levels=Map.copyOf(levels);
        try {
            this.levels.forEach((name,level)->listeners.add(level.onFullExit(at->
                    leaving.computeIfAbsent(name,ignored->new HashSet<>()).add(at))));
        } catch(RuntimeException failure) {
            close();throw failure;
        }
    }
    void settle(PluginHost host){
        if(leaving.isEmpty())return;
        // A FULL receipt can leave and be republished within one owner turn.
        // Match native Departures.chunks + Finder at the settled cut.
        var ended=new HashMap<String,Set<ChunkPos>>();
        leaving.forEach((name,positions)->{
            var level=levels.get(name);
            for(var at:positions)if(!level.fullResident(at))
                ended.computeIfAbsent(name,ignored->new HashSet<>()).add(at);
        });
        if(!ended.isEmpty())host.forgetChunkSessions(ended);
        leaving.clear();
    }
    @Override public void close(){
        listeners.forEach(Runnable::run);listeners.clear();leaving.clear();
    }
}
