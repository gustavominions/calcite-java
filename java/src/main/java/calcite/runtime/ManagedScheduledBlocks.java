package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.*;
import calcite.world.*;
import calcite.world.ManagedRuntimeLease.Due;
import calcite.wire.NbtCodec.StringTag;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

/** Actual native stock callback owner for the exclusive managed FULL lease.
 * Admits closed passive redstone geometry and bounded same-fluid stone
 * chambers, including ordinary mixed-liquid solidification and native block,
 * fluid and neighbor continuations. No new chunk authority, arbitrary blocks
 * or guest effects. */
final class ManagedScheduledBlocks implements TicketedStockSimulation.Hooks {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final int TARGET=id("target"),LAMP=id("redstone_lamp"),OBSERVER=id("observer"),ROD=id("lightning_rod"),STONE=id("stone"),COBBLE=id("cobblestone"),OBSIDIAN=id("obsidian"),WATER=id("water"),LAVA=id("lava");
    private final TicketedStockWorld owner;
    private final TicketedStockLevel level;
    private final ManagedRuntimeLease lease;
    private final LiveSimulationHooks live;
    private record Key(boolean fluid,int kind,BlockPos pos){}
    private sealed interface Plan permits BlockPlan,FluidPlan {Due due();}
    private record Continuation(int kind,int delay){}
    private record BlockPlan(Due due,int before,int after,Map<BlockPos,Continuation> next) implements Plan{}
    private record Basin(Set<BlockPos> cells,Set<BlockPos> boundary){}
    private record FluidPlan(Due due,Basin basin) implements Plan{}
    private Map<Key,Plan> batch=Map.of();
    private Plan active;
    private boolean blockPhase,fluidPhase,observed;
    private final Set<BlockPos> expectedFizz=new HashSet<>();
    ManagedScheduledBlocks(TicketedStockWorld owner,ManagedRuntimeLease lease,StockLevelRandom random,StockGameRules rules)throws IOException{
        this.owner=owner;this.lease=lease;level=owner.level();
        live=new LiveSimulationHooks(owner,true,MovementShapeCatalog.builtin(),lease.generator().stockFluidFacts(),lease.ticks(),
                name->REG.blockStates().decode(new StringTag(name)),kind->kind==1||kind==2?kind:0,
                1,2,false,rules.flag("water_source_conversion"),rules.flag("lava_source_conversion"),random,new LiveFluidWorld.Effects(){
                    private IllegalStateException denied(){return new IllegalStateException("unexpected gameplay effect in private scheduled owner");}
                    public void destroyWithDrops(BlockPos pos,int limit){throw denied();}
                    public boolean displace(BlockPos pos,int next,int limit){return replaceLiquid(pos,next);}
                    public void event(BlockPos pos,int id,int data){fluidEvent(pos,id,data);}
                    public void sound(BlockPos pos,String id){throw denied();}
                    public void blockChanged(BlockPos pos){throw denied();}
                },this::published);
    }
    private static IOException unsupported(){return new IOException("adopted resident turn would execute unsupported due block/fluid work");}
    private int state(BlockPos pos)throws IOException{return level.block(pos).orElseThrow(ManagedScheduledBlocks::unsupported);}
    private boolean ticking(BlockPos pos){return level.blocksTicking(new calcite.world.ChunkPos(pos.x()>>4,pos.z()>>4));}
    private boolean liquid(int state,int fluid){return live.blocks().blockKind(state)==(fluid==1?WATER:LAVA);}
    private boolean liquid(int state){return liquid(state,1)||liquid(state,2);}
    private static boolean wall(int state){return state==STONE||state==COBBLE||state==OBSIDIAN;}
    private Basin basin(BlockPos start)throws IOException{
        if(!ticking(start))throw unsupported();
        var cells=new LinkedHashSet<BlockPos>();var shell=new LinkedHashSet<BlockPos>();var fifo=new ArrayDeque<BlockPos>();fifo.add(start);cells.add(start);
        while(!fifo.isEmpty()){
            var pos=fifo.removeFirst();int s=state(pos);
            if(!ticking(pos)||!pos.chunk().equals(start.chunk())||!live.blocks().isAir(s)&&!liquid(s))throw unsupported();
            for(var dir:Direction.values()){
                var at=dir.move(pos);if(cells.contains(at)||shell.contains(at))continue;
                int there=state(at);
                if(wall(there)){shell.add(at);continue;}
                if(!live.blocks().isAir(there)&&!liquid(there)||cells.size()>=128)throw unsupported();
                cells.add(at);fifo.addLast(at);
            }
        }
        return new Basin(Set.copyOf(cells),Set.copyOf(shell));
    }
    void prepare(List<Due> due)throws IOException{
        if(!batch.isEmpty()||active!=null||blockPhase||fluidPhase)throw new IOException("private scheduled batch still outstanding");
        if(due.isEmpty())return;
        var planned=new LinkedHashMap<Key,Plan>();var occupied=new HashSet<BlockPos>();var basins=new HashMap<BlockPos,Basin>();
        // Verify blocks before fluids, like the actual scheduler phases. The
        // complete footprints must not overlap across different owners.
        for(boolean fluid:List.of(false,true))for(var current:due){
            if(current.fluid()!=fluid)continue;var row=current.row();int kind=row.kind();var pos=row.position();
            if(fluid){
                if(kind!=1&&kind!=2||!ticking(pos))throw unsupported();
                // Native pending water/lava rows can outlive a stone product.
                // The actual stock fluid dispatch on this held inert solid is
                // a no-op, without opening a chamber or inventing a liquid.
                if(wall(state(pos))){
                    if(planned.put(new Key(true,kind,pos),new FluidPlan(current,null))!=null)throw unsupported();continue;
                }
                var chamber=basins.get(pos);
                if(chamber==null){
                    chamber=basin(pos);
                    if(chamber.cells.stream().anyMatch(occupied::contains)||chamber.boundary.stream().anyMatch(occupied::contains))throw unsupported();
                    // Solidification can divide a chamber. Shared inert walls
                    // between two independently closed components are legal.
                    for(var cell:chamber.cells)if(basins.putIfAbsent(cell,chamber)!=null)throw unsupported();
                }
                if(planned.put(new Key(true,kind,pos),new FluidPlan(current,chamber))!=null)throw unsupported();continue;
            }
            if(kind!=TARGET&&kind!=LAMP&&kind!=OBSERVER&&kind!=ROD||!ticking(pos))throw unsupported();
            int before=state(pos),actualKind=live.blocks().blockKind(before);if(actualKind!=kind)throw unsupported();
            boolean target=kind==TARGET,lamp=kind==LAMP,observer=kind==OBSERVER;
            String prop=target?"power":lamp?"lit":"powered";
            int after=live.blocks().with(before,prop,target?"0":observer?Boolean.toString(!"true".equals(live.blocks().prop(before,prop))):"false");
            if(after==before)throw unsupported();
            var peers=new LinkedHashSet<BlockPos>();var next=new LinkedHashMap<BlockPos,Continuation>();
            if(observer&&"false".equals(live.blocks().prop(before,prop)))next.put(pos,new Continuation(OBSERVER,2));
            for(var direction:Direction.values()){
                var at=direction.move(pos);int s=state(at);
                if(live.blocks().isAir(s))continue;
                if(kind==ROD&&direction==live.blocks().facing(before).opposite()&&s==STONE){peers.add(at);continue;}
                if((!target&&!lamp)||live.blocks().blockKind(s)!=(target?LAMP:TARGET)||!ticking(at))throw unsupported();
                if(target?!"true".equals(live.blocks().prop(s,"lit")):!"0".equals(live.blocks().prop(s,"power")))throw unsupported();
                peers.add(at);if(target)next.put(at,new Continuation(LAMP,4));
            }
            var footprint=new LinkedHashSet<BlockPos>();var origins=new ArrayList<>(peers);origins.add(pos);
            for(var origin:origins)for(int x=-2;x<=2;x++)for(int y=-2;y<=2;y++)for(int z=-2;z<=2;z++){
                var at=origin.offset(x,y,z);if(!footprint.add(at))continue;
                if(!at.equals(pos)&&!peers.contains(at)&&!live.blocks().isAir(state(at)))throw unsupported();
            }
            if(footprint.stream().anyMatch(occupied::contains))throw unsupported();occupied.addAll(footprint);
            if(planned.put(new Key(false,kind,pos),new BlockPlan(current,before,after,Map.copyOf(next)))!=null)throw unsupported();
        }
        batch=planned;
    }
    private boolean replaceLiquid(BlockPos pos,int next){
        if(!(active instanceof FluidPlan plan)||plan.basin==null||!plan.basin.cells.contains(pos)||!liquid(next))throw new IllegalStateException("private fluid displacement outside exact chamber");
        try{
            // Only ordinary water/lava blocks (no drops or block
            // entities) may be replaced by the existing stock editor here.
            if(!liquid(state(pos)))throw unsupported();
            return live.world().replace(pos,next).isPresent();
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private void published(LiveChunkEditor.Edit edit){
        if(edit.block()==null)return;
        var at=calcite.world.BlockPos.unpack(edit.block().packedPosition());var pos=new BlockPos(at.x(),at.y(),at.z());int next=edit.block().stateId();
        if(active instanceof BlockPlan block){
            if(observed||!pos.equals(block.due.row().position())||next!=block.after)throw new IllegalStateException("unexpected private scheduled block publication");
            observed=true;return;
        }
        if(active instanceof FluidPlan fluid&&fluid.basin!=null&&fluid.basin.cells.contains(pos)){
            if(liquid(next)||live.blocks().isAir(next))return;
            int before=live.world().previousState();
            // Native FlowingFluid.spreadTo turns water below lava into
            // stone; LiquidBlock.liquidChanged converts source/flowing
            // lava beside water into obsidian/cobblestone respectively.
            boolean down=next==STONE&&fluid.due.row().kind()==2&&pos.equals(Direction.DOWN.move(fluid.due.row().position()))&&liquid(before,1);
            boolean contact=liquid(before,2)&&(next==OBSIDIAN&&"0".equals(live.blocks().prop(before,"level"))||
                    next==COBBLE&&!"0".equals(live.blocks().prop(before,"level")));
            if(contact){
                boolean water=false;try{for(var dir:List.of(Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST))
                    if(liquid(state(dir.move(pos)),1)){water=true;break;}}catch(IOException failure){throw new UncheckedIOException(failure);}
                contact=water;
            }
            if((down||contact)&&expectedFizz.add(pos))return;
        }
        throw new IllegalStateException("unexpected private scheduled terrain publication");
    }
    private void fluidEvent(BlockPos pos,int id,int data){
        // Existing realm is private and has no recipients. Account for the
        // native fizz at the actual committed conversion location, never an
        // arbitrary effect and never discard a real expected conversion.
        if(!(active instanceof FluidPlan)||id!=calcite.game.FlowingFluid.LAVA_FIZZ||data!=0||!expectedFizz.remove(pos))
            throw new IllegalStateException("unexpected private liquid contact event");
    }
    void verifySchedule(boolean fluid,Tick tick){
        long delay=tick.trigger()-owner.gameTime();
        if(tick.priority()!=0)throw new IllegalStateException("private continuation priority differs");
        if(active instanceof BlockPlan block&&!fluid){
            var expected=block.next.get(tick.position());if(expected!=null&&tick.kind()==expected.kind&&delay==expected.delay)return;
        }else if(active instanceof FluidPlan plan&&plan.basin!=null&&fluid&&(tick.kind()==1||tick.kind()==2)&&plan.basin.cells.contains(tick.position())&&
                (tick.kind()==1?delay==5:delay==30||delay==120))return;
        throw new IllegalStateException("unadmitted private scheduled continuation");
    }
    void acceptSchedule(boolean fluid,Tick tick,boolean loaded,boolean duplicate){
        if(!loaded)throw new IllegalStateException("private scheduled continuation lost its actual queue owner");
        if(!duplicate)try{lease.acceptedAdoptedSchedule(fluid,tick,owner.gameTime());}catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private void callback(boolean fluid,Owned owned){
        var tick=owned.tick();var key=new Key(fluid,tick.kind(),tick.position());var plan=batch.get(key);
        if(plan==null||active!=null||tick.trigger()!=owner.gameTime()||tick.priority()!=plan.due().row().priority())throw new IllegalStateException("unadmitted private scheduled callback");
        try{
            if(fluid?!fluidPhase:!blockPhase){lease.beginAdoptedPhase(fluid,owner.gameTime());if(fluid)fluidPhase=true;else blockPhase=true;}
            active=plan;observed=false;if(!expectedFizz.isEmpty())throw new IOException("previous native fluid conversion still outstanding");lease.beginAdoptedCallback(plan.due(),owner.gameTime());
            if(plan instanceof BlockPlan block){
                if(state(tick.position())!=block.before)throw unsupported();
                live.block(owned);
                if(!observed||state(tick.position())!=block.after)throw new IOException("native scheduled block did not publish expected state");
                for(var next:block.next.entrySet())if(!owner.simulation().hasBlockTick(next.getValue().kind,next.getKey()))throw new IOException("native block continuation absent");
            }else {live.fluid(owned);if(!expectedFizz.isEmpty())throw new IOException("native liquid conversion event missing");}
            lease.completedAdoptedCallback(plan.due(),owner.gameTime());batch.remove(key);
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        finally{active=null;}
    }
    @Override public void block(Owned owned){callback(false,owned);}
    @Override public void fluid(Owned owned){callback(true,owned);}
    void completedTurn()throws IOException{
        if(!batch.isEmpty()||active!=null||!expectedFizz.isEmpty())throw new IOException("private managed scheduled batch did not fully execute");
        blockPhase=false;fluidPhase=false;
    }
    @Override public void beginTick()throws IOException{live.beginTick();}
    @Override public void beforeUnpack(BlockPos.ChunkPos at){
        try{lease.adoptedUnpack(at,owner.gameTime());}catch(IOException failure){lease.fence();throw new UncheckedIOException(failure);}
    }
    @Override public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long time)throws IOException{
        live.world().flush();lease.stageAdoptedQueues(at,queues,time);
    }
    @Override public void unavailable(calcite.world.ChunkPos at,IOException failure){throw new UncheckedIOException(failure);}
}
