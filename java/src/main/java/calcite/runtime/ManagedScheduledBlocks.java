package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.*;
import calcite.world.*;
import calcite.wire.NbtCodec.StringTag;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

/** Actual stock scheduled callback owner for the exclusive managed FULL lease.
 * Only closed, inert air-isolated target/lamp circuits are admitted. Every
 * callback runs the ordinary stock code including neighbors, shape and light;
 * other pending work is refused before the private timeline advances. */
final class ManagedScheduledBlocks implements TicketedStockSimulation.Hooks {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final int TARGET=id("target"),LAMP=id("redstone_lamp");
    private final TicketedStockWorld owner;
    private final TicketedStockLevel level;
    private final ManagedRuntimeLease lease;
    private final LiveSimulationHooks live;
    private record Key(int kind,BlockPos pos){}
    private record Plan(Saved row,int before,int after,BlockPos receiver,int receiverState){}
    private Map<Key,Plan> batch=Map.of();
    private Plan active;
    private boolean observed;
    ManagedScheduledBlocks(TicketedStockWorld owner,ManagedRuntimeLease lease)throws IOException{
        this.owner=owner;this.lease=lease;level=owner.level();
        live=new LiveSimulationHooks(owner,true,MovementShapeCatalog.builtin(),lease.generator().stockFluidFacts(),lease.ticks(),
                name->REG.blockStates().decode(new StringTag(name)),kind->kind==1||kind==2?kind:0,
                1,2,false,true,false,new Random(0){@Override protected int next(int bits){throw new IllegalStateException("unexpected RNG draw in private scheduled owner");}},new LiveFluidWorld.Effects(){
                    private IllegalStateException denied(){return new IllegalStateException("unexpected gameplay effect in private scheduled owner");}
                    public void destroyWithDrops(BlockPos pos,int limit){throw denied();}
                    public void event(BlockPos pos,int id,int data){throw denied();}
                    public void sound(BlockPos pos,String id){throw denied();}
                    public void blockChanged(BlockPos pos){throw denied();}
                },this::published);
    }
    private static IOException unsupported(){return new IOException("adopted resident turn would execute unsupported due block/fluid work");}
    private int state(BlockPos pos)throws IOException{return level.block(pos).orElseThrow(ManagedScheduledBlocks::unsupported);}
    private boolean ticking(BlockPos pos){return level.blocksTicking(new calcite.world.ChunkPos(pos.x()>>4,pos.z()>>4));}
    void prepare(List<Saved> due)throws IOException{
        if(!batch.isEmpty()||active!=null)throw new IOException("private scheduled block batch still outstanding");
        if(due.isEmpty())return;
        var planned=new LinkedHashMap<Key,Plan>();var occupied=new HashSet<BlockPos>();
        for(var row:due){
            int kind=row.kind();var pos=row.position();if(kind!=TARGET&&kind!=LAMP||!ticking(pos))throw unsupported();
            int before=state(pos),actualKind=live.blocks().blockKind(before);
            if(actualKind!=kind)throw unsupported();
            boolean target=kind==TARGET;
            int after=live.blocks().with(before,target?"power":"lit",target?"0":"false");
            BlockPos receiver=null;int receiverState=-1;
            if(after==before)throw unsupported();
            // At most one actual adjacent receiver. Require its expected
            // native powered/lit phase and its own held block-ticking owner.
            for(var direction:calcite.game.FlowingFluid.Direction.values()){
                var at=direction.move(pos);int s=state(at);
                if(live.blocks().isAir(s))continue;
                if(receiver!=null||live.blocks().blockKind(s)!=(target?LAMP:TARGET)||!ticking(at))throw unsupported();
                if(target?!"true".equals(live.blocks().prop(s,"lit")):!"0".equals(live.blocks().prop(s,"power")))throw unsupported();
                receiver=at;receiverState=s;
            }
            // Close the native neighbor and direct conductor/analog reads
            // across both endpoints; no other dynamic receiver or support.
            var footprint=new LinkedHashSet<BlockPos>();
            for(var origin:receiver==null?List.of(pos):List.of(pos,receiver))
                for(int x=-2;x<=2;x++)for(int y=-2;y<=2;y++)for(int z=-2;z<=2;z++){
                    var at=origin.offset(x,y,z);if(!footprint.add(at))continue;
                    if(!at.equals(pos)&&!at.equals(receiver)&&!live.blocks().isAir(state(at)))throw unsupported();
                }
            if(footprint.stream().anyMatch(occupied::contains))throw unsupported();occupied.addAll(footprint);
            planned.put(new Key(kind,pos),new Plan(row,before,after,target?receiver:null,receiverState));
        }
        batch=planned;
    }
    private void published(LiveChunkEditor.Edit edit){
        if(edit.block()==null)return;
        if(active==null||observed||edit.block().packedPosition()!=active.row.position().pack()||edit.block().stateId()!=active.after)
            throw new IllegalStateException("unexpected private scheduled block publication");
        observed=true;
    }
    @Override public void block(Owned owned){
        var tick=owned.tick();var plan=batch.get(new Key(tick.kind(),tick.position()));
        if(plan==null||active!=null||tick.trigger()!=owner.gameTime()||tick.priority()!=plan.row.priority())throw new IllegalStateException("unadmitted private scheduled block callback");
        try{
            if(state(tick.position())!=plan.before)throw unsupported();
            active=plan;observed=false;
            lease.beginAdoptedBlock(plan.row,owner.gameTime());
            live.block(owned);
            if(!observed||state(tick.position())!=plan.after)throw new IOException("native scheduled block did not publish expected state");
            if(plan.receiver!=null&&(state(plan.receiver)!=plan.receiverState||!owner.simulation().hasBlockTick(LAMP,plan.receiver)))
                throw new IOException("native target did not schedule held lamp receiver");
            lease.completedAdoptedBlock(plan.row,plan.receiver,LAMP,owner.gameTime());
            batch.remove(new Key(tick.kind(),tick.position()));
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        finally{active=null;}
    }
    void completedTurn()throws IOException{if(!batch.isEmpty()||active!=null)throw new IOException("private managed scheduled batch did not fully execute");}
    @Override public void fluid(Owned tick){throw new IllegalStateException("private managed fluid simulation refused");}
    @Override public void beginTick()throws IOException{live.beginTick();}
    @Override public void beforeUnpack(BlockPos.ChunkPos at){
        try{lease.adoptedUnpack(at,owner.gameTime());}catch(IOException failure){lease.fence();throw new UncheckedIOException(failure);}
    }
    @Override public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long time)throws IOException{
        live.world().flush();lease.stageAdoptedQueues(at,queues,time);
    }
    @Override public void unavailable(calcite.world.ChunkPos at,IOException failure){throw new UncheckedIOException(failure);}
}
