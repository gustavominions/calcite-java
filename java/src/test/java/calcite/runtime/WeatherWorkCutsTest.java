package calcite.runtime;

import calcite.game.AuthoritativeMovement.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class WeatherWorkCutsTest {
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static RegionLayout.Player p(int id,int dim,int x,int z,int r){return new RegionLayout.Player(id,dim,x,z,r,0);}
    static void emit(StringBuilder out,WeatherWorkCuts cuts,String label){
        out.append(label).append(": ").append(cuts.cuts().size()).append('\n');
        for(var c:cuts.cuts()){
            out.append("cut ").append(c.region()).append(' ').append(c.dim()).append(' ').append(c.cells().size()).append('\n');
            for(var cell:c.cells()){
                out.append("cell ").append(cell.id()).append(' ').append(cell.grid().x()).append(' ').append(cell.grid().z()).append(' ').append(cell.rects().size()).append('\n');
                for(var r:cell.rects())out.append("rect ").append(r.x0()).append(' ').append(r.z0()).append(' ').append(r.x1()).append(' ').append(r.z1()).append('\n');
            }
        }
    }
    static String nativeRows(){
        var players=new ArrayList<>(List.of(p(1,0,13,13,2),p(2,0,18,13,2),p(3,0,13,18,2),p(4,0,18,18,2),p(5,0,1000,0,2),
                p(6,1,-16,-16,5),p(7,1,32,32,2)));
        var tickets=List.of(new RegionLayout.Ticket(0,15,15,3),new RegionLayout.Ticket(1,-13,-13,4));
        var l=new RegionLayout();l.update(players,tickets);var layout=l.snapshot();
        long crowd=layout.regionOfPlayer(1),negative=layout.regionOfPlayer(6);
        var cuts=new WeatherWorkCuts(100,50);var out=new StringBuilder();
        cuts.weigh(layout,Map.of(crowd,100L,negative,101L));cuts.cut(layout);emit(out,cuts,"threshold");
        cuts.weigh(layout,Map.of(crowd,101L,negative,50L));var work=cuts.cut(layout);emit(out,cuts,"heat");
        eq(cuts.cut(layout),work);
        // The cell ID is a weather route only. Entity ownership is unchanged.
        eq(layout.owner(0,15,15),crowd);eq(work.owner(0,15,15),WeatherWorkCuts.FIRST_CELL_ID+4);
        eq(work.owner(0,9,9),RegionLayout.GLOBAL);
        for(int d=0;d<2;d++){
            // Independent exact point and rectangle membership of every cell.
            for(int x=-22;x<=38;x++)for(int z=-22;z<=38;z++){
                var point=work.owner(d,x,z);
                for(var c:cuts.cuts())if(c.dim()==d){
                    long expected=layout.owner(d,x,z);
                    if(expected!=c.region())continue;
                    long id=0;int seen=0;
                    for(var cell:c.cells())for(var r:cell.rects())if(x>=r.x0()&&x<=r.x1()&&z>=r.z0()&&z<=r.z1()){id=cell.id();seen++;}
                    eq(seen,1);eq(point,id);
                }
                for(long id:work.splitWorkRegions(d)){
                    boolean all=true;
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)all&=work.owner(d,x+dx,z+dz)==id;
                    eq(work.ownsChunkBox(d,id,x-1,z-1,x+1,z+1),all);
                }
            }
        }
        players.set(3,p(4,0,30,18,2));l.update(players,tickets);layout=l.snapshot();cuts.cut(layout);emit(out,cuts,"walk");
        players.set(5,p(6,1,-31,-16,5));l.update(players,tickets);layout=l.snapshot();
        cuts.barrier(layout,20,()->Map.of(crowd,49L,negative,49L));emit(out,cuts,"cool");
        cuts.barrier(layout,40,()->Map.of(crowd,101L,negative,101L));emit(out,cuts,"reheat");
        players.remove(4);l.update(players,tickets);layout=l.snapshot();cuts.cut(layout);emit(out,cuts,"join");
        return out.toString();
    }
    static Snapshot motion(int x,int z){
        var pos=new Vec3(x*16+1,64,z*16+1);var zero=new Vec3(0,0,0);
        var prof=new Profile(Mode.SPECTATOR,new Abilities(true,true,.05f),Posture.ON_FOOT,Body.PLAYER);
        return new Snapshot(new Physics(pos,zero,false,false,false,false,null,false),new Angles(0,0),prof,pos,pos,zero,0,0,0,false,0,true,false);
    }
    static void turn(TicketedStockSimulation s,long tick)throws java.io.IOException{
        var t=s.prepareBeforeTickets(true,tick);s.drainScheduled(t);s.advanceChunkPhase(t,0);s.runNaturalSpawn(t,r->{});
        s.runWeather(t);s.runOwnerBodies(t,()->{});s.runBlockEntities(t);s.finishTurn(t);
    }
    static LiveItemEntities residents(TicketedStockLevel level,ItemEntityAnvil store,AtomicInteger ids,List<ChunkPos> centers)throws Exception{
        var items=new LiveItemEntities(new LiveItemPhysics(level,calcite.game.MovementShapeCatalog.builtin(),-64,320),
                store,ids::incrementAndGet,()->new UUID(99,ids.get()));
        for(var c:centers)items.activate(c);
        return items;
    }
    static void physical(Path root)throws Exception{
        var disk=new WeatherProposalPlanTest.Disk(Files.createDirectory(root.resolve("terrain")));
        var store=new ItemEntityAnvil(Files.createDirectory(root.resolve("entities")));
        var centers=WeatherProposalPlanTest.CENTERS.stream().map(c->new ChunkPos(c.x(),c.z())).toList();
        var props=ChunkProperties.vanilla26_4_1();int plant=java.util.stream.IntStream.range(0,props.stateCount()).filter(props::ticking).findFirst().orElseThrow();
        try(var level=TicketedStockReadinessTest.level(disk)){
            level.enter(1,motion(0,0));level.enter(2,motion(64,0));
            level.restoreTickets(centers.stream().map(c->new TicketSavedData.Restored(c,new Ticket(Type.FORCED,31))).toList());
            var physical=level.fullDemand();
            for(var c:physical){disk.seed(c,plant);TicketedStockReadinessTest.install(level,c);}
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var l=new RegionLayout();var place=level.regionPlacement(0);l.update(place.players(),place.tickets());var layout=l.snapshot();
            var crowd=layout.regionOfPlayer(1);var lone=layout.regionOfPlayer(2);
            eq(layout.splitWorkRegions(0).size(),3);
            var calls=new AtomicInteger();var jobs=new AtomicInteger();var owner=Thread.currentThread();
            var hooks=new TicketedStockSimulation.Hooks(){
                public void block(ScheduledBlockTicks.Owned t){}
                public void fluid(ScheduledBlockTicks.Owned t){}
                public void save(BlockPos.ChunkPos c,SavedChunkTicks.Queues q,long time){}
                public void randomTick(BlockPos at,java.util.random.RandomGenerator r){eq(Thread.currentThread(),owner);calls.incrementAndGet();r.nextInt();}
            };
            var ids=new AtomicInteger(100);var items=residents(level,store,ids,centers);
            var stone=new Stack(StockItemData.id("minecraft:stone"),1,List.of());
            var zero=new Vec3(0,0,0);
            for(int i=0;i<3;i++)items.drop(null,stone,new Vec3(i+1,64,1),zero,10).orElseThrow();
            items.flush(1,()->{});
            var saved=store.read(new ChunkPos(0,0));eq(saved.entities().size(),3);
            try(var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),hooks)){
                sim.bindRandomTicks(()->3,new StockLevelRandom(42));
                turn(sim,1);eq(new HashSet<>(sim.lastWeatherColumns()),new HashSet<>(WeatherProposalPlanTest.CENTERS));
                var loads=new HashMap<Long,Long>();WeatherWorkCuts.collectLoads(layout,0,level,sim,items,loads);
                eq(loads.get(crowd),8L);eq(loads.get(lone),4L);eq(loads.values().stream().mapToLong(x->x).sum(),14L);
                var cuts=new WeatherWorkCuts(7,5);var number=new AtomicInteger();var weights=new AtomicInteger();
                var current=new RegionLayout.WeatherOwnership[1];var completed=new ArrayList<Integer>();
                var whole=new WholeRegions<>(level,new WholeRegions.Work<TicketedStockLevel>(){
                    public boolean packets(TicketedStockLevel lv,long now){number.incrementAndGet();return true;}
                    public void global(TicketedStockLevel lv,long now){}
                    public void world(TicketedStockLevel lv,long now)throws java.io.IOException{
                        jobs.set(0);turn(sim,number.get()+1);completed.add(jobs.get());
                    }
                    public RegionScheduler.Placement barrier(TicketedStockLevel lv){return lv.regionPlacement(0);}
                    public void published(TicketedStockLevel lv,RegionLayout.Snapshot cut){
                        sim.publishWeatherRegionCut(cut,0,r->{jobs.incrementAndGet();r.run();});
                    }
                    public void completedLayout(TicketedStockLevel lv,RegionLayout.Snapshot cut){
                        current[0]=cuts.barrier(cut,number.get(),()->{
                            weights.incrementAndGet();var measured=new HashMap<Long,Long>();
                            WeatherWorkCuts.collectLoads(cut,0,lv,sim,items,measured);eq(measured,loads);return measured;
                        });
                        sim.publishWeatherWorkCut(current[0]);
                    }
                });
                for(int i=1;i<=21;i++){
                    eq(whole.tick(i),true);eq(weights.get(),i<20?0:1);
                    if(i<20)eq(cuts.cuts().isEmpty(),true);
                }
                var work=current[0];
                eq(cuts.cuts().size(),1);eq(cuts.cuts().getFirst().cells().size(),4);
                var admitted=WeatherProposalPlan.capture(work,0,sim.lastWeatherColumns(),level);
                eq(admitted.admitted(),9);eq(admitted.dispatch(),true);
                int lanes=(int)admitted.ordered().stream().map(WeatherProposalPlan.Admission::slot).distinct().count();
                eq(lanes,5);
                eq(completed.get(19),Math.min(3,Runtime.getRuntime().availableProcessors()));
                eq(completed.get(20),Math.min(lanes,Runtime.getRuntime().availableProcessors()));
                eq(calls.get()>0,true);
                var cold=residents(level,store,new AtomicInteger(200),centers);
                var reopened=new HashMap<Long,Long>();WeatherWorkCuts.collectLoads(layout,0,level,sim,cold,reopened);
                eq(reopened,loads);eq(store.read(new ChunkPos(0,0)).digest(),saved.digest());

                // A real opaque sidecar root cannot be guessed into the census.
                var at=new ChunkPos(64,0);var before=store.read(at);
                var opaque=new CompoundTag(Map.of("id",new StringTag("minecraft:armor_stand"),
                        "UUID",new IntArrayTag(new int[]{1,2,3,4})));
                store.write(Map.of(at,before),Map.of(at,List.of(opaque)),2,()->{});
                var unknown=residents(level,store,new AtomicInteger(300),centers);
                var unproved=new HashMap<Long,Long>();WeatherWorkCuts.collectLoads(layout,0,level,sim,unknown,unproved);
                eq(unproved.isEmpty(),true);cuts.weigh(layout,unproved);eq(cuts.cut(layout),layout);
                eq(cuts.cuts().isEmpty(),true);eq(store.read(at).entities(),List.of(opaque));
            }
        }
        System.out.println("physical held/cold native-load census 8/4/2, 9 admitted centers, stationary twentieth barrier four-cell cut, 3→5 proposal lanes and opaque-sidecar refusal");
    }
    public static void main(String[] args)throws Exception{
        var rows=nativeRows();
        if(args.length==1&&args[0].equals("--witness")){System.out.print(rows);return;}
        eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(rows.getBytes(StandardCharsets.UTF_8))),
                "80abcafb5f0c1d1de9fb883d94b11941dc925a140e3d026e31969fc3f3bf03b2");
        var root=Files.createTempDirectory("weather-work-cuts");
        try{physical(root);}finally{try(var stream=Files.walk(root)){for(var at:stream.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(at);}}
        System.out.println("108 exact native HotCuts rows");
    }
}
