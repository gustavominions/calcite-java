package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class SpawnOriginLoanTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final TicketSavedData.Restored PEARL=new TicketSavedData.Restored(CENTER,new Ticket(Type.ENDER_PEARL,31));
    private static final List<Vec3> PLAYERS=List.of(new Vec3(50,-60,0),new Vec3(-65,-60,0));
    private static final Set<ChunkPos> TICKING=Set.of(CENTER,new ChunkPos(-1,0),new ChunkPos(1,0),new ChunkPos(0,-1),new ChunkPos(0,1),
            new ChunkPos(-1,-1),new ChunkPos(-1,1),new ChunkPos(1,-1),new ChunkPos(1,1));
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static int id(String s){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+s));}
    private static RegionLayout.Snapshot layout(int second){
        var r=new RegionLayout();r.update(List.of(new RegionLayout.Player(1,0,0,0,4,0),
            new RegionLayout.Player(2,0,second,0,4,1)),List.of(new RegionLayout.Ticket(0,80,0,1)));return r.snapshot();
    }
    private static SpawnOriginLoan capture(TicketedStockLevel level,RegionLayout.Snapshot layout)throws Exception{
        return SpawnOriginLoan.capture(level,layout,0,layout.regionOfPlayer(1),List.of(CENTER)).orElseThrow();
    }
    private static void open(TicketedStockLevel level)throws Exception{
        var tickets=new ArrayList<TicketSavedData.Restored>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.PREGEN,33)));
        tickets.add(PEARL);level.restoreTickets(tickets);
        for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
        level.promoteWaitingBodies();level.settleBetweenTicks();eq(level.entitiesTicking(CENTER),true);
        var w=level.editable(CENTER).orElseThrow().world();int stone=id("stone");
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)w.setBlock(x,-60,z,stone);
        w.setBlock(2,-59,3,id("chest"));
    }
    private static void originChecks(TicketedStockLevel level,RegionLayout.Snapshot layout,ExecutorService workers)throws Exception{
        var world=level.editable(CENTER).orElseThrow().world();var read=world.spawnTerrain();
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            eq(read.surface(x,z),world.height(WorldChunk.Heightmap.WORLD_SURFACE,x,z));
            for(int y=-65;y<-47;y++)eq(read.knownConductor(x,y,z),world.knownConductor(x,y,z));
        }
        try(var loan=capture(level,layout)){
            var view=loan.view();var tasks=new ArrayList<Callable<SpawnOriginLoan.Plan>>();
            for(int seed=0;seed<4096;seed++){
                long raw=new WorldgenRandom.Legacy(seed*29173L).rawSeed();
                tasks.add(()->view.plan(CENTER,raw).orElseThrow());
            }
            var plans=workers.invokeAll(tasks);int unknown=0,known=0;
            for(int seed=0;seed<plans.size();seed++){
                var plan=plans.get(seed).get();var random=new Random(seed*29173L);
                int x=random.nextInt(16),z=random.nextInt(16),y=-64+random.nextInt(world.height(WorldChunk.Heightmap.WORLD_SURFACE,x,z)+65);
                eq(plan.position(),new BlockPos(x,y,z));eq(plan.conductor(),world.knownConductor(x,y,z));
                if(plan.conductor()==-1)unknown++;else known++;
                var actual=new WorldgenRandom.Legacy(seed*29173L);eq(loan.accept(layout,plan,actual).orElseThrow(),plan.position());
                eq(actual.rawSeed(),plan.nextSeed());eq(actual.nextInt(),random.nextInt());
                eq(loan.accept(layout,plan,actual).isEmpty(),true);
            }
            if(unknown==0||known==0)throw new AssertionError("mixed/static coverage");
            var actual=new WorldgenRandom.Legacy(99);var expected=new WorldgenRandom.Legacy(99);
            eq(actual.nextGaussian(),expected.nextGaussian());long seed=actual.rawSeed();
            var plan=workers.submit(()->view.plan(CENTER,seed).orElseThrow()).get();
            int x=expected.nextInt(16),z=expected.nextInt(16);
            expected.nextInt(world.height(WorldChunk.Heightmap.WORLD_SURFACE,x,z)+65);
            eq(loan.accept(layout,plan,actual).orElseThrow(),plan.position());eq(actual.nextGaussian(),expected.nextGaussian());
            eq(actual.rawSeed(),expected.rawSeed());
            System.out.println("4096 worker origins, "+known+" static hints, "+unknown+" mixed fallbacks; next RNG and Gaussian exact");
        }
    }
    private static void rejection(TicketedStockLevel level,RegionLayout.Snapshot layout,ExecutorService workers)throws Exception{
        eq(SpawnOriginLoan.capture(level,layout,0,layout.regionOfPlayer(1),List.of(new ChunkPos(80,0))).isEmpty(),true);
        eq(SpawnOriginLoan.capture(level,layout,0,layout.regionOfPlayer(1),Collections.nCopies(513,CENTER)).isEmpty(),true);
        var single=layout(5);eq(SpawnOriginLoan.capture(level,single,0,single.regionOfPlayer(1),List.of(CENTER)).isEmpty(),true);
        try(var loan=capture(level,layout);var other=capture(level,layout)){
            var raw=new WorldgenRandom.Legacy(1351);long before=raw.rawSeed();
            var view=loan.view();var plan=workers.submit(()->view.plan(CENTER,before).orElseThrow()).get();
            var p=plan.position();eq(other.accept(layout,plan,raw).isEmpty(),true);eq(raw.rawSeed(),before);
            eq(loan.accept(layout(100),plan,raw).isEmpty(),true);eq(raw.rawSeed(),before);
            eq(workers.submit(()->{try{loan.accept(layout,plan,new WorldgenRandom.Legacy(1351));return false;}catch(IllegalStateException expected){return true;}}).get(),true);
            var world=level.editable(CENTER).orElseThrow().world();world.setBlock(p.x(),-40,p.z(),id("stone"));
            eq(loan.accept(layout,plan,raw).isEmpty(),true);eq(raw.rawSeed(),before);
            eq(workers.submit(()->view.plan(CENTER,before).orElseThrow().position()).get(),p);
            world.setBlock(p.x(),-40,p.z(),0);
            // Edit a sampled air cell below the existing surface: stale hint alone must reject.
            boolean changedHint=false;
            for(int n=0;n<100;n++){
                var r=new WorldgenRandom.Legacy(n+81);long seed=r.rawSeed();
                var hinted=view.plan(CENTER,seed).orElseThrow();var a=hinted.position();
                if(a.y()>=-60||hinted.conductor()!=0)continue;
                int height=world.height(WorldChunk.Heightmap.WORLD_SURFACE,a.x(),a.z());
                world.setBlock(a.x(),a.y(),a.z(),id("stone"));
                eq(world.height(WorldChunk.Heightmap.WORLD_SURFACE,a.x(),a.z()),height);
                eq(loan.accept(layout,hinted,r).isEmpty(),true);eq(r.rawSeed(),seed);
                world.setBlock(a.x(),a.y(),a.z(),0);changedHint=true;break;
            }
            eq(changedHint,true);
            for(int i=0;i<=Type.ENDER_PEARL.timeout;i++)level.ageTickets(true);
            eq(level.fullResident(CENTER),true);eq(level.entitiesTicking(CENTER),false);
            eq(loan.accept(layout,plan,raw).isEmpty(),true);eq(raw.rawSeed(),before);
            eq(SpawnOriginLoan.capture(level,layout,0,layout.regionOfPlayer(1),List.of(CENTER)).isEmpty(),true);
            level.restoreTickets(List.of(PEARL));level.promoteWaitingBodies();level.settleBetweenTicks();eq(level.entitiesTicking(CENTER),true);
            eq(loan.accept(layout,plan,raw).isEmpty(),true);eq(raw.rawSeed(),before);
            try(var refreshed=capture(level,layout)){
                var newView=refreshed.view();var newPlan=workers.submit(()->newView.plan(CENTER,before).orElseThrow()).get();
                eq(refreshed.accept(layout,newPlan,raw).isPresent(),true);
            }
        }
    }
    private static final class Terrain implements LiveItemEntities.World {
        final TicketedStockLevel level;
        Terrain(TicketedStockLevel level){this.level=level;}
        public boolean available(ChunkPos at){return level.available(at);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public OptionalInt surface(int x,int z){return level.surface(x,z);}
        public Optional<String> biome(BlockPos at){return Optional.of("minecraft:savanna");}
        public boolean spawnOriginOpen(BlockPos at){return level.spawnOriginOpen(at,state->ResidentSpawnPosition.conductor(state,0));}
        public boolean spawnPosition(String type,BlockPos at){return true;}
        public boolean canStand(BlockPos at,double width,double height){return true;}
        public boolean grassBelow(BlockPos at){return true;}
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){var map=new TreeMap<String,Tag>();c.children().forEach((k,v)->map.put(k,canonical(v)));return new CompoundTag(map);}
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(SpawnOriginLoanTest::canonical).toList());
        return tag;
    }
    private static String continuation(TicketedStockLevel level,RegionLayout.Snapshot layout,ExecutorService workers,StockSpawnSettings settings,boolean planned)throws Exception{
        var world=new Terrain(level);var ids=new AtomicInteger();var dirty=new HashSet<ChunkPos>();
        var mobs=new LiveResidentMobs(world,ids::incrementAndGet,()->new UUID(1654,ids.get()+1),dirty);
        var spawn=new LiveNaturalSpawning(world,mobs,settings);int[] local=new int[PLAYERS.size()];int total=0;
        var sha=MessageDigest.getInstance("SHA-256");
        try(var loan=capture(level,layout)){
            var view=loan.view();
            for(int i=0;i<128;i++){
                var random=new WorldgenRandom.Legacy(i*62119L+64);int made;
                if(planned){long seed=random.rawSeed();var plan=workers.submit(()->view.plan(CENTER,seed).orElseThrow()).get();
                    made=spawn.attemptPlanned(loan,layout,plan,"creature",PLAYERS,TICKING,0,1,random,ignored->{},local).orElseThrow();}
                else made=spawn.attempt(CENTER,"creature",PLAYERS,TICKING,0,1,random,ignored->{},local);
                total+=made;sha.update((made+":"+random.rawSeed()+"\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            }
        }
        if(total==0)throw new AssertionError("no actual mobs");
        sha.update(Arrays.toString(local).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        for(var pos:dirty.stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList())
            for(var row:mobs.save(pos))sha.update(NbtCodec.writeNamed(new Named("",canonical(row))));
        return total+" mobs "+HexFormat.of().formatHex(sha.digest());
    }
    public static void main(String[] args)throws Exception{
        try(var level=TicketedStockReadinessTest.level();var workers=Executors.newFixedThreadPool(4)){
            var layout=layout(64);open(level);originChecks(level,layout,workers);rejection(level,layout,workers);
            String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
            if(bundle!=null){var settings=StockSpawnSettings.load(Path.of(bundle));
                String direct=continuation(level,layout,workers,settings,false),planned=continuation(level,layout,workers,settings,true);
                eq(direct,planned);eq(direct,"335 mobs a493086223b2aa3d3fcade62f79ab57c9bf7a9625feafbf1c93445c09d692a08");System.out.println("128 real owner spawn attempts and exact post-worker continuation: "+planned);
            }else System.out.println("Optional stock bundle missing: origin proof passed, spawn continuation skipped");
        }
    }
}
