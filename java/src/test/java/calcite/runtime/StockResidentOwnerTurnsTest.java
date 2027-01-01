package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockOrbLavaOwnerTest.*;

/** Native owner head positions and actual ticking/listing/physical root state.
 * The coordinator merges queue heads without changing the established order. */
public final class StockResidentOwnerTurnsTest {
    private static final List<ChunkPos> DATA=List.of(new ChunkPos(-10,-1),new ChunkPos(10,-1),
            new ChunkPos(-10,0),new ChunkPos(10,0));
    private static CompoundTag row(int i,int y)throws IOException{
        var col=DATA.get(i);
        var f=new LinkedHashMap<String,Tag>();
        int id=i*3+y+1;
        f.put("id",new StringTag(y==2?"minecraft:cow":"minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(1866,id)));
        f.put("Pos",vec(new Vec3(col.x()*16+.5+(y==2?5:0),y==2?92:y==0?-16.5:64.5,col.z()==0?8.5:-8.5)));
        f.put("Motion",vec(new Vec3(y==2?0:y==0?.125:.25,0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));
        f.put("PortalCooldown",new IntTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("fall_distance",new DoubleTag(0));f.put("NoGravity",new ByteTag((byte)1));
        if(y==2){
            f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));
            f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)5));f.put("AbsorptionAmount",new FloatTag(0));
            f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
            f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));f.put("NoAI",new ByteTag((byte)1));
            f.put("Silent",new ByteTag((byte)1));return new CompoundTag(f);
        }
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)20));f.put("PickupDelay",new ShortTag((short)8));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
        return new CompoundTag(f);
    }
    private static String bit(double n){return Long.toUnsignedString(Double.doubleToRawLongBits(n));}
    private static <T> List<T> drain(Iterable<T> plan){
        var result=new ArrayList<T>();plan.forEach(result::add);return List.copyOf(result);
    }
    private record Body(int id,ChunkPos column){}
    private static void plans(RegionLayout.Snapshot published){
        var store=new ResidentOwnerStore<Integer,Body>(Body::id,Body::column,b->true);
        store.barrier(published,0);
        var rows=new ArrayList<Body>();for(int i=0;i<8;i++){var b=new Body(i+1,DATA.get(i/2));rows.add(b);store.put(b.id(),b);}
        List<Body> source=List.copyOf(rows);
        var plan=store.phaseTurns(source);
        check(plan instanceof ResidentOwnerTurns<?> p&&p.queues()==2,"two actual region heads");
        eq(drain(plan),source);check(store.phaseTurns(source)==plan,"unchanged cut reuses queue index");
        var relisted=new ArrayList<>(rows);relisted.add(relisted.remove(1));
        var newOrder=List.copyOf(relisted);eq(drain(store.phaseTurns(newOrder)),newOrder);
        check(store.phaseTurns(newOrder)!=plan,"relist rebuilds heads");
        var gone=rows.remove(2);check(store.remove(gone.id(),gone),"retire current resident");
        var after=List.copyOf(rows);eq(drain(store.phaseTurns(after)),after);
        eq(drain(plan),source); // prior immutable membership is not retargeted
        // Dense coordinator queues: exhaustive small interleavings against the
        // source order, including empty/single-owner and some opaque bodies.
        for(int bits=0;bits<729;bits++){
            int at=bits;var tags=new ArrayList<Long>();
            for(int i=0;i<6;i++){tags.add((long)(at%3-1));at/=3;}
            var input=List.of(0,1,2,3,4,5);var cut=new ResidentOwnerTurns<>(input,i->tags.get(i));
            eq(cut.queues(),new HashSet<>(tags).size());eq(drain(cut),input);eq(drain(cut),input);
        }
    }
    private static void nativeQueueOrder(RegionLayout.Snapshot published,List<String[]> expected){
        record Actor(int id,ChunkPos column,int section){UUID uuid(){return new UUID(1866,id);}}
        for(boolean living:new boolean[]{false,true}){
            var store=new ResidentOwnerStore<UUID,Actor>(Actor::uuid,Actor::column,a->true);
            var turns=new ResidentTurns<Actor>();store.barrier(published,0);
            for(int i=0;i<DATA.size();i++)for(int n=0;n<3;n++)if((n==2)==living){
                var a=new Actor(i*3+n+1,DATA.get(i),ResidentTurns.section(n==0?-16.5:n==1?64.5:92));
                store.put(a.uuid(),a);
            }
            for(int phase=1;phase<=4;phase++){
                var relist=switch(phase){case 1->DATA;case 2->List.of(DATA.get(0),DATA.get(3));case 4->List.of(DATA.get(1),DATA.get(2));default->List.<ChunkPos>of();};
                var source=turns.snapshot(store.tickView(),relist,Actor::column,Actor::section);
                var scheduled=store.phaseTurns(source);
                var order=new HashMap<Long,List<Integer>>();
                for(var a:scheduled)order.computeIfAbsent(store.owner(a.uuid()),k->new ArrayList<>()).add(a.id());
                for(long owner:published.regionsIn(0)){
                    var ids=new ArrayList<Integer>();
                    for(var ref:expected){
                        int id=Integer.parseInt(ref[2]);
                        if(Integer.parseInt(ref[0])==phase&&Long.parseLong(ref[1])==owner&&(id%3==0)==living)ids.add(id);
                    }
                    eq(order.get(owner),ids);
                }
            }
        }
    }
    public static void main(String[] args)throws Exception{
        List<String[]> expected;
        try(var in=Objects.requireNonNull(StockResidentOwnerTurnsTest.class.getResourceAsStream("stock-resident-owner-turns.tsv"))){
            expected=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        var root=Files.createTempDirectory("resident-owner-turns");var clock=new AtomicLong();
        try{
            var terrain=new StockResidentForeignCutTest.DryColumns(root.resolve("region"));var disk=new ItemEntityAnvil(root.resolve("entities"));
            for(int i=0;i<DATA.size();i++)disk.initializeIfAbsent(DATA.get(i),List.of(row(i,0),row(i,1),row(i,2)),0,()->{});
            var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
            try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,clock::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned tick){bref[0].tick(tick.tick().kind(),tick.tick().position());}
                    public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError("fluid");}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                },clock::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(DATA.get(2),new Ticket(Type.FORCED,31)),new TicketSavedData.Restored(DATA.get(3),new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var placement=level.regionPlacement(0);var layout=new RegionLayout();layout.update(placement.players(),placement.tickets());
                var published=layout.snapshot();eq(published.regionsIn(0).size(),2);plans(published);nativeQueueOrder(published,expected);
                var play=new LivePlayWorld(level,false,e->{});wref[0]=play;play.bind(sim);var shapes=MovementShapeCatalog.builtin();
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drop");}
                    public void event(BlockPos p,int i,int n){throw new AssertionError("event");}
                    public void sound(BlockPos p,String s){throw new AssertionError("sound");}
                    public void blockChanged(BlockPos p){throw new AssertionError("terrain changed");}
                },new Random(0),1,2,false,false,false);
                bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                var items=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                items.bindBodySeeds(new RegionCounters.Seeds(1866L,0),clock::get);
                items.publishSpawnRegionCut(published,0);
                for(var p:DATA)items.activate(p);
                for(var p:level.fullDemand())if(level.entityAccessibleFull(p))items.activate(p);
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                var holders=items.loadedColumns();var demand=Set.copyOf(level.fullDemand());
                var listing=new LinkedHashMap<ChunkPos,Long>();for(var p:DATA)listing.put(p,1L);
                int checked=0;
                for(int phase=1;phase<=4;phase++){
                    if(phase==2){listing.put(DATA.get(0),2L);listing.put(DATA.get(3),2L);}
                    if(phase==4){listing.put(DATA.get(1),3L);listing.put(DATA.get(2),3L);}
                    clock.set(phase);sim.tickAt(false,phase,0);
                    items.tick(phase==2?DATA.subList(2,4):DATA,listing,phase,2);
                    items.residentHomeBarrier(published,0);items.flush(phase,()->{});
                    eq(items.loadedColumns(),holders);eq(Set.copyOf(level.fullDemand()),demand);
                    var views=items.views();
                    var physical=new HashMap<UUID,CompoundTag>();
                    for(var at:DATA)for(var row:disk.read(at).entities())physical.put(LiveItemEntities.uuid(row.children().get("UUID")),row);
                    eq(physical.size(),12);eq(views.size(),8);eq(items.mobViews().size(),4);
                    for(var ref:expected)if(Integer.parseInt(ref[0])==phase){
                        int owner=Integer.parseInt(ref[1]),id=Integer.parseInt(ref[2]),count=Integer.parseInt(ref[3]);
                        var view=items.entityState(id).orElseThrow();
                        eq(view.uuid(),new UUID(1866,id));
                        eq(published.owner(0,DATA.get((id-1)/3).x(),DATA.get((id-1)/3).z()),(long)owner);
                        var pos=view.position();eq(bit(pos.x()),ref[4]);eq(bit(pos.y()),ref[5]);eq(bit(pos.z()),ref[6]);
                        var saved=physical.get(view.uuid());
                        if(id%3!=0)eq(saved.children().get("Age"),new ShortTag((short)(20+count)));
                        else {eq(saved.children().get("Health"),new FloatTag(10));eq(saved.children().get("HurtTime"),new ShortTag(Short.parseShort(ref[7])));}
                        eq(saved.children().get("Pos"),vec(pos));checked++;
                    }
                }
                eq(checked,expected.size());var before=items.views().stream().map(LiveItemEntities.View::position).toList();
                var beforeMobs=items.mobViews().stream().map(LiveResidentMobs.View::position).toList();
                for(var at:holders)items.unload(at);
                var cold=new LiveItemEntities(physics,new ItemEntityAnvil(root.resolve("entities")),new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                cold.publishSpawnRegionCut(published,0);for(var at:DATA)cold.activate(at);
                eq(cold.views().stream().map(LiveItemEntities.View::position).toList(),before);
                eq(cold.mobViews().stream().map(LiveResidentMobs.View::position).toList(),beforeMobs);
                System.out.println(checked+" exact native per-owner head states, three actual relists, one partial-active turn, twelve physical cold rows; 16 exact owner/family queues and 729 stable three-queue interleavings");
            }
        }finally{try(var all=Files.walk(root)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
