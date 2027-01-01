package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import calcite.world.ChunkPos;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static calcite.runtime.StockOrbLavaOwnerTest.*;
/** Native item merge snapshot: actual section order and strict intersecting body boxes. */
public final class StockItemMergeOrderOwnerTest {
    static final Vec3[][] POINTS={
        {new Vec3(16.02,64.1,4),new Vec3(16.2,64.1,4),new Vec3(15.8,64.1,4)},
        {new Vec3(4,64.1,-.02),new Vec3(4,64.1,-.2),new Vec3(4,64.1,.2)},
        {new Vec3(4,-.02,4),new Vec3(4,-.1,4),new Vec3(4,.1,4)},
        {new Vec3(4,16.02,4),new Vec3(4,16.1,4),new Vec3(4,15.9,4)},
        {new Vec3(4,64.1,4),new Vec3(4.1,64.1,4),new Vec3(3.9,64.1,4)},
        {new Vec3(.3,64.1,4),new Vec3(.4,64.1,4),new Vec3(-.44999999999999996,64.1,4)},
        {new Vec3(4,.1,4),new Vec3(4,.35,4),new Vec3(4,.2,4)},
        {new Vec3(4,-.3,4),new Vec3(4,-.049999999999999996,4),new Vec3(4,-.2,4)},
        {new Vec3(15.5,64.1,4),new Vec3(16.01,64.1,4),new Vec3(15.6,64.1,4)},
        {new Vec3(4,16.5,4),new Vec3(4,15.99,4),new Vec3(4,16.6,4)},
        {new Vec3(4,-.5,4),new Vec3(4,.01,4),new Vec3(4,-.6,4)}
    };
    static CompoundTag row(int id,Vec3 at,boolean moving){return row(id,at,new Vec3(moving?-.02:0,0,0));}
    static CompoundTag row(int id,Vec3 at,Vec3 motion){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3053,id)));
        f.put("Pos",vec(at));f.put("Motion",vec(motion));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)((id-1)*100)));f.put("PickupDelay",new ShortTag((short)(id==1?100:20)));
        f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:dirt"),"count",new IntTag(32))));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));f.put("NoGravity",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    static Map<Long,CompoundTag> records(ItemEntityAnvil disk,Collection<ChunkPos> columns)throws Exception{
        var result=new TreeMap<Long,CompoundTag>();for(var p:columns)for(var row:disk.read(p).entities()){
            var id=LiveItemEntities.uuid(row.children().get("UUID"));eq(id.getMostSignificantBits(),3053L);check(result.put(id.getLeastSignificantBits(),row)==null,"duplicate physical item");
        }
        return result;
    }
    static void checkNative(Map<Long,CompoundTag> rows,List<String[]> expected){
        eq(rows.size(),expected.size());check(!rows.containsKey(1L),"initiator retired exactly once");
        int total=0;
        for(var ref:expected){
            long id=Long.parseLong(ref[1]);var row=rows.get(id);check(row!=null,"wrong native survivor UUID "+id);
            var f=row.children();int count=((IntTag)((CompoundTag)f.get("Item")).children().get("count")).value();total+=count;
            eq(count,Integer.parseInt(ref[2]));eq(f.get("Age"),new ShortTag(Short.parseShort(ref[3])));eq(f.get("PickupDelay"),new ShortTag(Short.parseShort(ref[4])));
            var p=LiveItemEntities.savedPosition(f.get("Pos"));eq(bits(p.x()),Long.parseUnsignedLong(ref[5]));eq(bits(p.y()),Long.parseUnsignedLong(ref[6]));eq(bits(p.z()),Long.parseUnsignedLong(ref[7]));
            var motion=LiveItemEntities.strictSavedVector(f.get("Motion"));eq(bits(motion.x()),Long.parseUnsignedLong(ref[8]));eq(bits(motion.y()),Long.parseUnsignedLong(ref[9]));eq(bits(motion.z()),Long.parseUnsignedLong(ref[10]));
            eq(f.get("Health"),new ShortTag((short)5));
        }
        eq(total,96);
    }
    static void run(int scenario,List<String[]> expected)throws Exception{
        var dir=Files.createTempDirectory("stock-item-merge-order");var time=new AtomicLong();
        try{
            var terrain=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);
            var groups=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
            for(int i:scenario==8?new int[]{1,0,2}:new int[]{0,1,2}){
                var at=POINTS[scenario][i];var col=ChunkPos.containing(at.x(),at.z());
                var movement=i!=1?new Vec3(0,0,0):switch(scenario){case 8->new Vec3(-.02,0,0);case 9->new Vec3(0,.02,0);case 10->new Vec3(0,-.02,0);default->new Vec3(0,0,0);};
                groups.computeIfAbsent(col,k->new ArrayList<>()).add(row(i+1,at,movement));
            }
            var disk=new ItemEntityAnvil(dir.resolve("entity"));
            for(var group:groups.entrySet()){
                var p=group.getKey();var doc=ChunkNbtDocument.createFull(p,-4);var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));terrain.write(doc.withTag(new CompoundTag(f)));
                disk.initializeIfAbsent(p,group.getValue(),0,()->{});
            }
            var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
            var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
            try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new StockOrbLavaOwnerTest.Immediate(),false,TICKS,time::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },time::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("unproved event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("unproved sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("unproved fluid");}
                    },new Random(0),1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));items.bindResidentIdleAmbient(sounds::add);
                    var placement=level.regionPlacement(0);var topology=new RegionLayout();
                    topology.update(placement.players(),placement.tickets());var layout=topology.snapshot();
                    eq(layout.regionsIn(0).size(),1);items.publishSpawnRegionCut(layout,0);
                    for(var p:groups.keySet())items.activate(p);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);

                    for(int tick=1;tick<=40;tick++){
                        time.set(tick);sim.tickAt(false,tick,0);items.tick(scenario==8&&tick==1?List.of(ChunkPos.containing(POINTS[8][0].x(),POINTS[8][0].z())):List.copyOf(groups.keySet()),tick,2);
                        items.residentHomeBarrier(layout,0);
                        if(tick<40)eq(items.views().size(),3);
                    }
                    check(items.pendingTransfers(),"real transfer must request durable save");
                    items.flush(40,()->{});eq(items.pendingTransfers(),false);eq(sounds,List.of());
                    checkNative(records(disk,groups.keySet()),expected);
                    // New reader and existing actual held physics; no old in-memory entity index.
                    // Retire the actual old column owner and all section entries
                    // before admitting the physically saved survivors.
                    for(var p:groups.keySet())items.unload(p);eq(items.views().size(),0);
                    var coldDisk=new ItemEntityAnvil(dir.resolve("entity"));
                    var reopened=new LiveItemEntities(physics,coldDisk,new StockEntityIds(),UUID::randomUUID);
                    reopened.publishSpawnRegionCut(layout,0);
                    for(var p:groups.keySet())reopened.activate(p);
                    eq(reopened.views().size(),2);checkNative(records(coldDisk,groups.keySet()),expected);
                    var liveIds=reopened.views().stream().map(v->v.uuid().getLeastSignificantBits()).sorted().toList();
                    eq(liveIds,List.of(2L,3L));
                    time.set(41);sim.tickAt(false,41,0);reopened.tick(List.copyOf(groups.keySet()),41,2);reopened.flush(41,()->{});
                    eq(reopened.views().size(),2);eq(reopened.pendingTransfers(),false);
                    var after=records(new ItemEntityAnvil(dir.resolve("entity")),groups.keySet());
                    for(var ref:expected){var f=after.get(Long.parseLong(ref[1])).children();
                        eq(f.get("Age"),new ShortTag((short)(Integer.parseInt(ref[3])+1)));
                        eq(f.get("PickupDelay"),new ShortTag((short)Math.max(0,Integer.parseInt(ref[4])-1)));
                    }
                }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;try(var in=Objects.requireNonNull(StockItemMergeOrderOwnerTest.class.getResourceAsStream("stock-item-merge-order-source.tsv"))){rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();}
        eq(rows.size(),22);
        for(int scenario=0;scenario<POINTS.length;scenario++){final int k=scenario;var own=rows.stream().filter(r->Integer.parseInt(r[0])==k).toList();eq(own.size(),2);run(k,own);}
        System.out.println("11 actual three-item MCA merge routes, 22 native order/count/age/pickup/pose survivors, signed X and packed unsigned Z/Y, exact AABB arithmetic and X/+Y/-Y section reentry, eleven physical owner withdrawals and cold reopens, unchanged total96");
    }
}
