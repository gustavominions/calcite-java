package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import calcite.world.ChunkPos;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockOrbLavaOwnerTest.*;

/** Actual physical held passive/item rows, two static published forced regions,
 * native Entities.read_cut/remote found ordering, and immutable before-images. */
public final class StockResidentForeignCutTest {
    private static final ChunkPos WEST=new ChunkPos(-10,0),EAST=new ChunkPos(10,0);
    private static final List<ChunkPos> DATA=List.of(new ChunkPos(-10,-1),WEST,new ChunkPos(10,-1),EAST);
    private record Spec(int id,String type,Vec3 feet,double vx){UUID uuid(){return new UUID(1866,id);}ChunkPos column(){return ChunkPos.containing(feet.x(),feet.z());}}
    private static final List<Spec> SPECS=List.of(
            new Spec(1,"minecraft:item",new Vec3(-159.5,64.5,-.5),0),
            new Spec(2,"minecraft:item",new Vec3(-159.5,-16.5,.5),0),
            new Spec(3,"minecraft:item",new Vec3(-156.5,64.5,4.5),.25),
            new Spec(4,"minecraft:item",new Vec3(-151.5,64.5,8.5),0),
            new Spec(5,"minecraft:cow",new Vec3(160.5,64.5,-.5),0),
            new Spec(6,"minecraft:item",new Vec3(161.5,-16.5,2.5),0),
            new Spec(7,"minecraft:cow",new Vec3(163.5,64.5,4.5),0),
            new Spec(8,"minecraft:item",new Vec3(166.5,64.5,4.5),0),
            new Spec(9,"minecraft:cow",new Vec3(170.5,64.5,8.5),0));
    static Aabb box(int q){return switch(q){
        case 0->new Aabb(-161,-20,-2,176,67,14);
        case 1->new Aabb(166.625,64,4,168,65,6);
        case 2->new Aabb(166.4,64.4,4.4,166.6,65,4.6);
        case 3->new Aabb(-156.625,64,4.375,-156.375,65,4.625);
        case 4->new Aabb(-156.3,64,4.375,-156.1,65,4.625);
        case 5->new Aabb(-161,-20,-2,176,-14,14);
        default->throw new IllegalArgumentException();};}
    private static final Aabb SCOPE=new Aabb(-162,-24,-4,177,70,16);
    private static CompoundTag row(Spec s)throws IOException{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(s.type));f.put("UUID",LiveItemEntities.uuidTag(s.uuid()));
        f.put("Pos",vec(s.feet));f.put("Motion",vec(new Vec3(s.vx,0,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("fall_distance",new DoubleTag(0));f.put("NoGravity",new ByteTag((byte)1));
        if(s.type.equals("minecraft:item")){
            f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)20));f.put("PickupDelay",new ShortTag((short)8));
            f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
        }else{
            f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));
            f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));f.put("AbsorptionAmount",new FloatTag(0));
            f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
            f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));f.put("NoAI",new ByteTag((byte)1));
            f.put("Silent",new ByteTag((byte)1));
        }
        return new CompoundTag(f);
    }
    static class DryColumns implements TicketedStockChunks.Storage{
        final Columns physical;
        DryColumns(Path root)throws IOException{physical=new Columns(root,null);}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            if(physical.read(p).isEmpty()){
                var doc=ChunkNbtDocument.createFull(p,-4);
                var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));physical.write(doc.withTag(new CompoundTag(tags)));
            }
            return physical.load(p);
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{physical.save(p,before,after,permit);}
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    static LiveItemEntities admit(TicketedStockLevel level,LiveItemPhysics physics,ItemEntityAnvil disk,AtomicLong time,RegionLayout.Snapshot layout,boolean publishFirst)throws IOException{
        var o=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        o.bindBodySeeds(new RegionCounters.Seeds(1866L,0),time::get);
        if(publishFirst)o.publishSpawnRegionCut(layout,0);
        for(var p:DATA){eq(level.entityAccessibleFull(p),true);o.activate(p);}
        for(var pos:level.fullDemand())if(level.entityAccessibleFull(pos))o.activate(pos);
        if(!publishFirst)o.publishSpawnRegionCut(layout,0);return o;
    }
    private static String bit(double n){return Long.toUnsignedString(Double.doubleToRawLongBits(n));}
    static void checkQueries(int phase,LiveItemEntities owner,ResidentForeignSpatialCut cut,long west,long east,List<String> expected,List<String> seen){
        for(int reader=1;reader<=2;reader++)for(int q=0;q<6;q++)for(int kind:new int[]{1,8,9})for(int except:new int[]{-1,3,7}){
            var rows=owner.residentForeignIn(cut,reader==1?west:east,box(q),except,kind).orElseThrow();
            var out=new StringBuilder().append(phase).append(' ').append(reader).append(' ').append(q).append(' ').append(kind).append(' ').append(except).append(' ').append(rows.size());
            for(var row:rows){var v=row.value();eq(v.uuid(),new UUID(1866,v.id()));eq(row.owner(),reader==1?east:west);var p=v.feet();out.append(' ').append(v.id()).append(':').append(bit(p.x())).append(':').append(bit(p.y())).append(':').append(bit(p.z()));}
            var actual=out.toString();eq(actual,expected.get(seen.size()));seen.add(actual);
        }
    }
    static void stale(Runnable task){try{task.run();throw new AssertionError("read retained after close");}catch(IllegalStateException correct){}}
    public static void main(String[] args)throws Exception{
        List<String> expected;
        try(var in=Objects.requireNonNull(StockResidentForeignCutTest.class.getResourceAsStream("stock-resident-foreign-cut.tsv"))){expected=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();}
        eq(expected.size(),325);var seen=new ArrayList<String>();var root=Files.createTempDirectory("stock-resident-foreign-cut");var clock=new AtomicLong();
        try{
            var terrain=new DryColumns(root.resolve("region"));var disk=new ItemEntityAnvil(root.resolve("entities"));
            for(var pos:DATA){var rows=new ArrayList<CompoundTag>();for(var s:SPECS)if(s.column().equals(pos))rows.add(row(s));disk.initializeIfAbsent(pos,rows,0,()->{});}
            var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
            try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,clock::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned tick){bref[0].tick(tick.tick().kind(),tick.tick().position());}
                    public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError("fluid");}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                },clock::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(WEST,new Ticket(Type.FORCED,31)),new TicketSavedData.Restored(EAST,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var placement=level.regionPlacement(0);eq(placement.players().size(),0);eq(placement.tickets().size(),2);
                var layout=new RegionLayout();layout.update(placement.players(),placement.tickets());var published=layout.snapshot();
                long west=published.owner(0,WEST.x(),WEST.z()),east=published.owner(0,EAST.x(),EAST.z());
                check(west!=east&&west!=RegionLayout.GLOBAL&&east!=RegionLayout.GLOBAL,"static actual layout");eq(published.regionsIn(0).size(),2);
                for(var pos:DATA)eq(published.owner(0,pos.x(),pos.z()),pos.x()<0?west:east);
                var play=new LivePlayWorld(level,false,e->{});wref[0]=play;play.bind(sim);var shapes=MovementShapeCatalog.builtin();
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                    public void event(BlockPos p,int i,int n){throw new AssertionError("event");}
                    public void sound(BlockPos p,String s){throw new AssertionError("sound");}
                    public void blockChanged(BlockPos p){throw new AssertionError("terrain changed");}
                },new Random(0),1,2,false,false,false);
                bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                var items=admit(level,physics,disk,clock,published,false);sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                var holders=items.loadedColumns();var demand=Set.copyOf(level.fullDemand());items.flush(0,()->{});
                var cut=items.captureResidentForeignRead(SCOPE).orElseThrow();checkQueries(0,items,cut,west,east,expected,seen);
                eq(items.residentForeignIn(cut,west,new Aabb(-300,-24,-20,300,70,20),-1,9),Optional.empty());
                eq(items.residentForeignIn(cut,west,box(0),-1,16),Optional.empty());
                clock.set(1);sim.tickAt(false,1,0);items.tick(List.of(DATA.get(0),WEST),1,2);items.flush(1,()->{});
                checkQueries(1,items,cut,west,east,expected,seen);
                var moving=items.views().stream().filter(v->v.uuid().equals(new UUID(1866,3))).findFirst().orElseThrow().position();
                String live="live "+bit(moving.x())+" "+bit(moving.y())+" "+bit(moving.z());eq(live,expected.get(seen.size()));seen.add(live);
                items.closeResidentForeignRead(cut);var oldItems=items;stale(()->oldItems.residentForeignIn(cut,east,box(0),-1,9));
                var fresh=items.captureResidentForeignRead(SCOPE).orElseThrow();checkQueries(2,items,fresh,west,east,expected,seen);
                items.closeResidentForeignRead(fresh);eq(seen,expected);eq(items.loadedColumns(),holders);eq(Set.copyOf(level.fullDemand()),demand);
                // Exercise dense-slot retirement: removing a middle row must not
                // strand the item/cow moved into its old bucket slot.
                var remaining=new HashSet<>(DATA);int lookups=0;
                for(var at:DATA){
                    items.unload(at);remaining.remove(at);
                    items.residentHomeBarrier(published,0); // same completed layout, no topology churn
                    for(var s:SPECS){
                        boolean retained=remaining.contains(s.column());
                        eq(items.embeddedArrowOwnerEntity(s.uuid()),retained?s.id():0);
                        var state=items.entityState(s.id());
                        eq(state.map(LiveItemEntities.EntityState::uuid),retained?Optional.of(s.uuid()):Optional.empty());
                        lookups+=2;
                    }
                }
                for(var at:holders)if(!DATA.contains(at))items.unload(at);
                eq(lookups,72);
                disk=new ItemEntityAnvil(root.resolve("entities"));items=admit(level,physics,disk,clock,published,true);
                var cold=items.captureResidentForeignRead(SCOPE).orElseThrow();
                var coldRows=new ArrayList<>(expected.subList(0,217));checkQueries(2,items,cold,west,east,expected,coldRows);eq(coldRows,expected);
                items.closeResidentForeignRead(cold);eq(items.loadedColumns(),holders);eq(Set.copyOf(level.fullDemand()),demand);
                System.out.println("324 exact native foreign queries (frozen/post-turn/fresh), 108 fresh queries after physical cold reopen; 72 live retirement lookups, both admit-before-layout and layout-before-admit; 9 static rows, 2 actual forced regions, unchanged holder set");
            }
        }finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}
