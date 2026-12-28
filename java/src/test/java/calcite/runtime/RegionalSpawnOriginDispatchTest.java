package calcite.runtime;

import calcite.game.AuthoritativeMovement.*;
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

/** Independent regional worker origin cuts, deterministic owner admission; not a production scheduler. */
public final class RegionalSpawnOriginDispatchTest {
    private static final List<ChunkPos> CENTERS=List.of(new ChunkPos(0,0),new ChunkPos(64,0));
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static RegionLayout.Snapshot open(TicketedStockLevel level)throws Exception{
        var restore=new ArrayList<TicketSavedData.Restored>();int entity=0;
        for(var center:CENTERS){
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)restore.add(new TicketSavedData.Restored(new ChunkPos(center.x()+x,z),new Ticket(Type.PREGEN,33)));
            restore.add(new TicketSavedData.Restored(center,new Ticket(Type.ENDER_PEARL,31)));
            var p=new Vec3(center.x()*16+8,-60,8);var zero=new Vec3(0,0,0);
            var spectator=new Profile(Mode.SPECTATOR,new Abilities(true,true,.05f),Posture.ON_FOOT,Body.PLAYER);
            level.enter(++entity,new Snapshot(new Physics(p,zero,false,false,false,false,null,false),new Angles(0,0),spectator,p,p,zero,0,0,0,false,0,true,false));
        }
        level.restoreTickets(restore);
        for(var at:level.fullDemand())TicketedStockReadinessTest.install(level,at);
        level.promoteWaitingBodies();level.settleBetweenTicks();
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        for(var center:CENTERS){eq(level.entitiesTicking(center),true);var w=level.editable(center).orElseThrow().world();
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)w.setBlock(x,-60,z,stone);}
        var place=level.regionPlacement(0);var layout=new RegionLayout();layout.update(place.players(),place.tickets());eq(layout.snapshot().playersApart(0),true);
        return layout.snapshot();
    }
    private static final class Terrain implements LiveItemEntities.World {
        final TicketedStockLevel level;
        Terrain(TicketedStockLevel level){this.level=level;}
        public boolean available(ChunkPos p){return level.available(p);}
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
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(RegionalSpawnOriginDispatchTest::canonical).toList());
        return tag;
    }
    private static String scenario(TicketedStockLevel level,RegionLayout.Snapshot layout,StockSpawnSettings settings,ExecutorService workers,boolean planned,boolean regionalIdentities)throws Exception{
        var world=new Terrain(level);var ids=new AtomicInteger(regionalIdentities?1000:0);var dirty=new HashSet<ChunkPos>();
        var mobs=new LiveResidentMobs(world,()->{if(regionalIdentities)throw new AssertionError("unlent ordinary ID");return ids.incrementAndGet();},
                ()->{if(regionalIdentities)throw new AssertionError("unlent ordinary UUID");return new UUID(1593,ids.get()+1);},dirty);
        var spawn=new LiveNaturalSpawning(world,mobs,settings);
        var randoms=new RegionalSpawnRandoms(0);var base=new WorldgenRandom.Legacy(12345);
        var draws=new RegionalSpawnDraws(0);var seeds=new RegionCounters.Seeds(null,0);
        var seen=new HashSet<Integer>();var denied=new AtomicInteger();
        var sha=MessageDigest.getInstance("SHA-256");var players=List.of(new Vec3(65,-60,0),new Vec3(1089,-60,0));
        if(regionalIdentities)spawn.gate(mob->{
            if(!seen.add(mob.entity())||mob.entity()<=ids.get())throw new AssertionError("duplicate or already reserved regional ID");
            sha.update((mob.entity()+":"+mob.uuid()+":"+mob.position()+"\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            if(mob.entity()%3==0){denied.incrementAndGet();return false;}return true;});
        var ticking=new HashSet<ChunkPos>();for(var c:CENTERS)for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)ticking.add(new ChunkPos(c.x()+x,z));
        int[] local=new int[2];int total=0;
        for(int tick=0;tick<64;tick++){
            randoms.relayout(layout);base.nextInt();var previous=base.snapshot();var loans=new ArrayList<SpawnOriginLoan>();
            var randomLoans=new ArrayList<RegionalSpawnRandoms.Loan>();var pending=new ArrayList<Future<SpawnOriginLoan.Plan>>();
            var barrier=new CountDownLatch(2);var workerThreads=ConcurrentHashMap.<Long>newKeySet();
            draws.relayout(layout);
            var active=CENTERS.stream().map(at->layout.owner(0,at.x(),at.z())).toList();
            try(var batch=regionalIdentities?draws.begin(active,ids.get(),seeds,100000+tick*50L):null){
                for(var at:CENTERS){
                    long region=layout.owner(0,at.x(),at.z());var randomLoan=randoms.lend(region,base);randomLoans.add(randomLoan);
                    if(planned){
                        var loan=SpawnOriginLoan.capture(level,layout,0,region,List.of(at)).orElseThrow();loans.add(loan);
                        var view=loan.view();long raw=randomLoan.initial().seed();
                        pending.add(workers.submit(()->{workerThreads.add(Thread.currentThread().threadId());barrier.countDown();
                            if(!barrier.await(10,TimeUnit.SECONDS))throw new AssertionError("workers did not overlap");
                            return view.plan(at,raw).orElseThrow();}));
                    }
                }
                for(int i=0;i<CENTERS.size();i++){
                    var randomLoan=randomLoans.get(i);var rng=randomLoan.openRandom();int made;
                    var identity=batch==null?null:batch.slot(randomLoan.id());
                    if(planned){
                        var plan=pending.get(i).get();
                        if(batch!=null&&tick==0){
                            long before=rng.rawSeed();
                            try{spawn.attemptPlanned(loans.get(i),layout,plan,"creature",players,ticking,0,1,rng,ignored->{},local,batch.slot(randomLoans.get(1-i).id()));
                                throw new AssertionError("foreign identity slot accepted");}catch(IllegalArgumentException expected){eq(rng.rawSeed(),before);}
                        }
                        made=spawn.attemptPlanned(loans.get(i),layout,plan,"creature",players,ticking,0,1,rng,ignored->{},local,identity).orElseThrow();
                    }else if(identity!=null)made=spawn.attemptRegional(layout,0,CENTERS.get(i),"creature",players,ticking,0,1,rng,ignored->{},local,identity);
                    else made=spawn.attempt(CENTERS.get(i),"creature",players,ticking,0,1,rng,ignored->{},local);
                    if(batch!=null)batch.giveBack(identity.finish());
                    total+=made;randoms.giveBack(randomLoan,rng.snapshot());
                    sha.update((tick+":"+i+":"+made+":"+rng.snapshot()+"\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                }
                eq(base.snapshot(),previous);if(planned)eq(workerThreads.size(),2);
                if(batch!=null){
                    int highest=batch.finish();if(highest<ids.get()||seen.stream().anyMatch(id->id>highest))throw new AssertionError("lost consumed ID");
                    ids.set(highest);
                }
            }finally{for(var loan:loans)loan.close();}
        }
        if(total==0)throw new AssertionError("empty actual spawn population");
        sha.update(Arrays.toString(local).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        for(var at:dirty.stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList())
            for(var row:mobs.save(at))sha.update(NbtCodec.writeNamed(new Named("",canonical(row))));
        if(regionalIdentities){
            if(denied.get()==0||ids.get()<1000+seen.size())throw new AssertionError("rejected construction did not consume ID");
            sha.update((ids.get()+":"+seeds.snapshot()+":"+denied.get()).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
        return total+" mobs "+HexFormat.of().formatHex(sha.digest());
    }
    private static String orderedAdmission(TicketedStockLevel level,RegionLayout.Snapshot layout,StockSpawnSettings settings,
            ExecutorService pool,boolean planned)throws Exception{
        var world=new Terrain(level);var ids=new AtomicInteger();var dirty=new HashSet<ChunkPos>();
        var mobs=new LiveResidentMobs(world,ids::incrementAndGet,()->new UUID(42,ids.get()),dirty);
        var spawn=new LiveNaturalSpawning(world,mobs,settings);
        var jobs=new AtomicInteger();var threads=ConcurrentHashMap.<Long>newKeySet();var overlap=new CyclicBarrier(2);
        var overlapFailure=new java.util.concurrent.atomic.AtomicReference<Exception>();
        if(planned)spawn.publishRegionCut(layout,0,work->pool.execute(()->{
            threads.add(Thread.currentThread().threadId());
            if(jobs.incrementAndGet()<=2)
                try{overlap.await(10,TimeUnit.SECONDS);}catch(Exception fail){overlapFailure.compareAndSet(null,fail);}
            work.run();
        }));
        for(int i=0;i<2;i++){
            var p=new Vec3(CENTERS.get(i).x()*16+65,-60,0);var zero=new Vec3(0,0,0);
            mobs.follow(new UUID(9001,i),900+i,new Snapshot(new Physics(p,zero,false,false,false,false,null,false),
                    new Angles(0,0),Profile.SURVIVAL,p,p,zero,0,0,0,false,0,true,false));
        }
        var candidates=new ArrayList<ChunkPos>();
        for(var center:CENTERS)for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)candidates.add(new ChunkPos(center.x()+x,z));
        var ticking=Set.copyOf(candidates);var sha=MessageDigest.getInstance("SHA-256");
        var random=new WorldgenRandom.Legacy(132545);
        var events=new AtomicInteger();
        spawn.gate(event->{
            events.incrementAndGet();
            sha.update((event.entity()+":"+event.uuid()+":"+event.position()+":"+event.yaw()+"\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            return event.entity()%3!=0;
        });
        for(int i=1;i<=24;i++){
            spawn.tickCandidates(578,candidates,ticking,i*400,1,
                    at->sha.update(("activate:"+at+"\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII)),
                    ignored->0,random);
            sha.update(random.snapshot().toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
        if(events.get()==0||dirty.isEmpty())throw new AssertionError("no real mutable admission");
        if(planned&&(jobs.get()<2||threads.size()!=2||overlapFailure.get()!=null))throw new AssertionError("no simultaneous proposals");
        for(var at:dirty.stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList())
            for(var row:mobs.save(at))sha.update(NbtCodec.writeNamed(new Named("",canonical(row))));
        return events.get()+" events "+HexFormat.of().formatHex(sha.digest());
    }
    public static void main(String[] args)throws Exception{
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(bundle==null){calcite.test.StandaloneSkip.missing("stock server bundle");return;}
        var settings=StockSpawnSettings.load(Path.of(bundle));
        try(var level=TicketedStockReadinessTest.level();var workers=Executors.newFixedThreadPool(2)){
            var layout=open(level);var serial=scenario(level,layout,settings,workers,false,false);var planned=scenario(level,layout,settings,workers,true,false);
            eq(serial,planned);eq(serial,"317 mobs 49d5d13867b8ae02169e510b46a46e7719e73d1dbec16442b67314c334f9254e");System.out.println("64 paired regional cuts with independent workers and owner mob admission: "+planned);
            if(Runtime.getRuntime().availableProcessors()>=2){
                var directAdmission=orderedAdmission(level,layout,settings,workers,false);
                var proposedAdmission=orderedAdmission(level,layout,settings,workers,true);
                eq(directAdmission,proposedAdmission);
                eq(directAdmission,"31 events 30f8079321c83c69c46d523339fceceb8b14e6a3b43640cdb628215db15fa878");
                System.out.println("ok: ordered production spawn candidate stage and live activation "+proposedAdmission);
            }
            var directDraws=scenario(level,layout,settings,workers,false,true);var plannedDraws=scenario(level,layout,settings,workers,true,true);
            eq(directDraws,plannedDraws);eq(directDraws,"229 mobs 452f266423244dfd84cbfc42e41adebb95fc0400b0b6716f47e77fe4d6937123");System.out.println("64 paired cuts with native entity seeds, stride IDs and rejected constructors: "+plannedDraws);
        }
    }
}
