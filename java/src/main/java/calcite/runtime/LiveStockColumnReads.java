package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.ChunkPos;
import calcite.world.ChunkProperties;
import java.io.IOException;
import java.util.random.RandomGenerator;

/** Complete already-held selected column-plant source prefix. Native
 * spawn_state's FULL(true) reads share the level cache. Vertically
 * outside the actual dimension there is void air but never an acquired
 * chunk or a writable block. */
final class LiveStockColumnReads {
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final BlockPos source;
    private final int before;
    private final long stamp;
    final int min,max;
    private final NativeResidentChunkReads.Plan plan;
    private boolean complete=true,settled,accepted;
    static LiveStockColumnReads begin(boolean enabled,int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                                     RandomGenerator random)throws IOException{
        if(!enabled||!(random instanceof StockLevelRandom)||!world.stablePassiveSupport()||
                !ChunkProperties.vanilla26_4_1().ticking(state))return null;
        var atChunk=new ChunkPos(at.x()>>4,at.z()>>4);
        long stamp=level.fullResidencyOrder(atChunk);var held=level.editable(atChunk);
        if(stamp==0||held.isEmpty()||world.state(at).orElse(-1)!=state)return null;
        return new LiveStockColumnReads(level,world,at,state,stamp,held.get().world().minY(),held.get().world().maxYExclusive());
    }
    private LiveStockColumnReads(TicketedStockLevel level,LivePlayWorld world,BlockPos source,int before,long stamp,int min,int max){
        this.level=level;this.world=world;this.source=source;this.before=before;this.stamp=stamp;this.min=min;this.max=max;
        plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
    }
    boolean inHeight(int y){return y>=min&&y<max;}
    int note(BlockPos pos,int state){
        if(settled)throw new IllegalStateException("column plant read after source settlement");
        if(!inHeight(pos.y()))return 0;
        if(state<0||pos.x()<-30_000_000||pos.x()>=30_000_000||pos.z()<-30_000_000||pos.z()>=30_000_000){
            complete=false;return state;
        }
        if(complete)plan.load(pos);
        return state;
    }
    boolean finish(){
        if(settled)return accepted;
        settled=true;
        // Nothing should touch the level cache for a draw-only miss.
        // A real source at the ceiling must have its preceding actual
        // held reads, not an empty speculative receipt.
        return accepted=complete&&!plan.empty()&&world.stablePassiveSupport()
                &&level.fullResidencyOrder(new ChunkPos(source.x()>>4,source.z()>>4))==stamp
                &&world.state(source).orElse(-1)==before&&level.acceptResidentReads(plan);
    }
    boolean knownUpperHeightMiss(BlockPos pos){
        return pos.x()==source.x()&&pos.z()==source.z()&&pos.y()==source.y()+1&&pos.y()==max&&finish();
    }
}
