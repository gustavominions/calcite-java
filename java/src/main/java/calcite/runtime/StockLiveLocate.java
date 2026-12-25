package calcite.runtime;

import calcite.game.BlockPos;
import java.io.IOException;
import java.util.*;

/** The stock cohort's no-disk, non-recording locate command subset and its deferred packet cut. */
final class StockLiveLocate implements AutoCloseable {
    private final StockLocatePhase phase;
    private final ReplayInputTape tape;
    private final int dimension;
    private final Set<String> names;
    static Optional<StockLiveLocate> open(TicketedStockLevel level,int dimension,ReplayInputTape recording)throws IOException{
        if(recording!=null)return Optional.empty();
        var names=level.knownLocateNames();return names.isEmpty()?Optional.empty():Optional.of(new StockLiveLocate(level,dimension,names));
    }
    private StockLiveLocate(TicketedStockLevel level,int dimension,Set<String> names){
        this.dimension=dimension;this.names=Set.copyOf(names);tape=ReplayInputTape.live();
        phase=new StockLocatePhase(tape,Map.of(dimension,level));
    }
    Set<String> names(String dimension){
        return dimension.equals("minecraft:the_nether")?names:Set.of();
    }
    Optional<StockLocateCommand.Located> command(String command,int permission,PreparedCohortService.Player source)throws IOException{
        var requested=StockLocateCommand.requested(command,permission,names(source.dimension()));
        if(requested.isEmpty())return Optional.empty();
        var p=source.motion().position();
        if(!Double.isFinite(p.x())||!Double.isFinite(p.y())||!Double.isFinite(p.z())
                ||Math.abs(p.x())>=29_999_984||Math.abs(p.z())>=29_999_984
                ||p.y()<Integer.MIN_VALUE||p.y()>Integer.MAX_VALUE)return Optional.empty();
        var from=new BlockPos((int)Math.floor(p.x()),(int)Math.floor(p.y()),(int)Math.floor(p.z()));
        var accepted=phase.askCached(dimension,requested.get(),from);
        return accepted.map(a->new StockLocateCommand.Located(from,a.immediate().orElseThrow()));
    }
    /** Called after the actual peer input turns; these second receipts need no chunk read or player. */
    StockLocatePhase.Turn afterPeers()throws IOException{
        var cut=phase.advance((stage,id)->true);
        if(!cut.answered().isEmpty())throw new IllegalStateException("unexpected async live cached locate");
        return cut;
    }
    @Override public void close(){try{phase.close();}finally{tape.close();}}
}
