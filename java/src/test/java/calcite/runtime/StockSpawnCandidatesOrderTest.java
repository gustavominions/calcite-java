package calcite.runtime;

import calcite.game.AuthoritativeMovement.*;
import calcite.game.ChunkDistanceManager;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** D315 native ordered spawn candidates on actual distance and saved-body owners. */
public final class StockSpawnCandidatesOrderTest {
    private static final String NATIVE_TRACKER="6b0963042611639fade3cc1bda3be5d1c3e25a7ab01d054602ac270fa78268c0";
    private static final String EXPECTED="88cb4237f4b76424b6df7ada2f02eda01a3fd0a026ff1b9278a1b034a325db68";
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void yes(boolean a,String msg){if(!a)throw new AssertionError(msg);}
    private static long key(int x,int z){return new ChunkPos(x,z).pack();}

    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--natural-owner")){naturalOwner();return;}
        if(args.length==1&&args[0].equals("--regional")){regional();return;}
        var out=new StringBuilder();tracker(out);
        eq(digest(out.toString()),NATIVE_TRACKER);
        levels(out);
        if(args.length==1&&args[0].equals("--witness")){System.out.print(out);return;}
        String sha=digest(out.toString());
        eq(sha,EXPECTED);
        regional();
        System.out.println("Native tracker order exact: "+NATIVE_TRACKER+"; actual native Level/sendable lists, shuffle order and post-shuffle RNG exact: "+sha);
    }
    private static void regional()throws Exception{
        if(Runtime.getRuntime().availableProcessors()<2){calcite.test.StandaloneSkip.missing("two logical processors");return;}
        try(var level=level(4,1);var pool=Executors.newFixedThreadPool(2)){
            double first=56,second=264,z=-24;
            level.enter(1,motion(first,z,Mode.SURVIVAL));level.enter(2,motion(second,z,Mode.SURVIVAL));
            level.enter(3,motion(first,z,Mode.SPECTATOR));pump(level);
            var calls=new java.util.concurrent.atomic.AtomicInteger();
            var threads=ConcurrentHashMap.<Long>newKeySet();
            var meeting=new CyclicBarrier(2);
            var overlapFailure=new java.util.concurrent.atomic.AtomicReference<Exception>();
            Executor workers=work->pool.execute(()->{
                threads.add(Thread.currentThread().threadId());calls.incrementAndGet();
                try{meeting.await(5,TimeUnit.SECONDS);}catch(Exception e){overlapFailure.compareAndSet(null,e);}
                work.run();
            });
            var trace=new StringBuilder();
            var scheduler=new WholeRegions<>(level,new WholeRegions.Work<TicketedStockLevel>(){
                public boolean packets(TicketedStockLevel l,long now){return true;}
                public void global(TicketedStockLevel l,long now){}
                public void world(TicketedStockLevel l,long now){
                    var players=new ArrayList<Vec3>();players.add(new Vec3(now>=3?56.25:first,64,z));
                    if(now<8)players.add(new Vec3(now>=6?264.25:second,64,z));
                    if(now>=6)players.set(0,new Vec3(56.5,64,z));
                    var expected=l.spawnCandidates(players);var actual=l.spawnCandidates(workers);
                    eq(actual,expected);yes(actual.ordered().size()>100,"lost native candidates");
                    eq(calls.get(),switch((int)now){case 0->0;case 1,2,3,4,5->2;default->4;});
                    levelRow(trace,"turn"+now,actual);
                }
                public RegionScheduler.Placement barrier(TicketedStockLevel l){return l.regionPlacement(0);}
                public void published(TicketedStockLevel l,RegionLayout.Snapshot layout){l.publishRegionCut(layout,0);}
            });
            scheduler.tick(0);scheduler.tick(1);scheduler.tick(2); // previous barrier only; identical turn reuses footprint
            level.moved(1,motion(56.25,z,Mode.SURVIVAL));scheduler.tick(3);
            // A spectator crosses the chunk boundary and refreshes topology, but
            // contributes no footprint. The next accepted cut must reuse both masks.
            level.moved(3,motion(72,z,Mode.SPECTATOR));scheduler.tick(4);scheduler.tick(5);
            level.moved(1,motion(56.5,z,Mode.SURVIVAL));level.moved(2,motion(264.25,z,Mode.SURVIVAL));
            scheduler.tick(6);scheduler.tick(7);
            level.leave(2);scheduler.tick(8);scheduler.tick(9);eq(threads.size(),2);
            eq(overlapFailure.get(),null);String sha=digest(trace.toString());
            System.out.println("ok: two simultaneous workers, four tasks, ten cuts incl. relayout and single dirty region exact "+sha);
        }
    }

    private static void naturalOwner()throws Exception{
        var path=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(path==null){calcite.test.StandaloneSkip.missing("stock server bundle");return;}
        var settings=StockSpawnSettings.load(java.nio.file.Path.of(path));
        var dir=java.nio.file.Files.createTempDirectory("natural-phase-owner");
        try(var small=level(4,1);var partial=level(4,1)){
            small.enter(1,motion(56,-24,Mode.SURVIVAL));pump(small);
            var nativeBatch=small.spawnCandidates();eq(nativeBatch.tracked(),289);eq(nativeBatch.ordered().size(),121);
            runNaturalOwner(small,settings,dir.resolve("disabled"),false,false,109379827217178L);
            runNaturalOwner(small,settings,dir.resolve("active-fallback"),true,false,new WorldgenRandom.Legacy(1103).rawSeed());
            runNaturalOwner(small,settings,dir.resolve("thunder-fallback"),true,true,new WorldgenRandom.Legacy(1103).rawSeed());
            partial.enter(1,motion(56,-24,Mode.SURVIVAL));partial.settleBetweenTicks();
            var rectangle=new ArrayList<ChunkPos>();
            for(int x=2;x<=5;x++)for(int z=-3;z<=-1;z++)rectangle.add(new ChunkPos(x,z));
            partial.restoreTickets(rectangle.stream().map(at->new TicketSavedData.Restored(at,new Ticket(Type.PREGEN,33))).toList());
            for(var at:rectangle)TicketedStockReadinessTest.install(partial,at);
            partial.promoteWaitingBodies();partial.settleBetweenTicks();
            var ordered=partial.spawnCandidates().ordered();
            yes(ordered.size()>1,"partial candidates");
            yes(ordered.stream().noneMatch(partial.entityListing()::containsKey),"partial fixture has an entity-listed candidate");
            eq(ordered,nativeBatch.ordered().stream().filter(new HashSet<>(ordered)::contains).toList());
            var ref=new WorldgenRandom.Legacy(1103);for(int i=ordered.size();i>1;i--)ref.nextInt(i);
            runNaturalOwner(partial,settings,dir.resolve("no-listed"),true,false,ref.rawSeed());
        }finally{try(var walk=java.nio.file.Files.walk(dir)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())java.nio.file.Files.deleteIfExists(f);}}
        System.out.println("Actual ordered candidate owner, native small shuffle seed, no-listed partial cut, active/thunder fallback, weather and resident/late-hook order exact scoped");
    }
    private static void runNaturalOwner(TicketedStockLevel level,StockSpawnSettings settings,java.nio.file.Path dir,boolean enabled,boolean thunder,long afterShuffle)throws Exception{
        java.nio.file.Files.createDirectories(dir);var store=new ItemEntityAnvil(dir);
        var ids=new java.util.concurrent.atomic.AtomicInteger();
        var items=new LiveItemEntities(new LiveItemPhysics(level,calcite.game.MovementShapeCatalog.builtin(),-64,320),store,ids::incrementAndGet,UUID::randomUUID);
        items.spawnSettings(settings);var calls=new java.util.concurrent.atomic.AtomicInteger();
        items.spawnRules(()->{calls.incrementAndGet();return enabled;},()->true);items.spawnLight("minecraft:overworld",()->thunder);
        final var before=level.entitiesTicking(new ChunkPos(3,-2))?items.drop(null,new calcite.wire.ScalarItemStacks.Stack(StockItemData.id("minecraft:stone"),1,List.of()),new Vec3(56.5,80,-24.5),new Vec3(.2,0,0),20).orElseThrow():null;
        var trace=new ArrayList<String>();var expected=new ArrayList<String>();var random=new StockLevelRandom(1103);
        var hooks=new TicketedStockSimulation.Hooks(){
            public void block(calcite.game.ScheduledBlockTicks.Owned t){}
            public void fluid(calcite.game.ScheduledBlockTicks.Owned t){}
            public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long time){}
            public void precipitate(int x,int z,java.util.random.RandomGenerator r){
                if(before!=null)eq(items.views().getFirst().position(),before.position());
                trace.add("p:"+x+":"+z+":"+r.nextInt());
            }
            public void randomTick(BlockPos at,java.util.random.RandomGenerator r){throw new AssertionError("empty chunk has random block ticks");}
            public void blockEntities(Set<BlockPos.ChunkPos> at){
                if(before!=null)yes(!items.views().getFirst().position().equals(before.position()),"late hook before residents");
                trace.add("be");
            }
        };
        try(var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),hooks)){
            sim.bindRandomTicks(()->3,random);var turn=sim.prepareBeforeTickets(true,1);
            sim.drainScheduled(turn);sim.advanceChunkPhase(turn,0);
            try{sim.runWeather(turn);throw new AssertionError("weather before natural");}catch(IllegalStateException ok){}
            var inhabitants=new ArrayList<ChunkPos>();var batch=level.spawnCandidates();var listed=level.entityListing();
            sim.runNaturalSpawn(turn,r->items.tickOwnedNatural(batch,level.entityTickingColumns(),listed,1,1,r,inhabitants::add));
            eq(inhabitants.size(),batch.ordered().size());eq(new HashSet<>(inhabitants),new HashSet<>(batch.ordered()));
            if(!thunder&&(!enabled||batch.ordered().stream().noneMatch(listed::containsKey))){
                var shuffled=new ArrayList<>(batch.ordered());var r=new WorldgenRandom.Legacy(1103);
                for(int i=shuffled.size();i>1;i--)Collections.swap(shuffled,i-1,r.nextInt(i));
                eq(inhabitants,shuffled);eq(r.rawSeed(),afterShuffle);
            }else if(thunder)eq(inhabitants,batch.ordered());
            eq(random.snapshot().seed(),afterShuffle);eq(calls.get(),1);
            if(before!=null)eq(items.views().getFirst().position(),before.position());
            try{sim.runNaturalSpawn(turn,r->{throw new AssertionError("duplicate action");});throw new AssertionError("duplicate accepted");}catch(IllegalStateException ok){}
            var ref=WorldgenRandom.Legacy.fromRaw(afterShuffle);int br=1103;
            for(var col:level.weatherColumns())for(int n=0;n<3;n++)if(ref.nextInt(48)==0){
                br=br*3+1013904223;int b=br>>2;
                expected.add("p:"+((col.x()<<4)+(b&15))+":"+((col.z()<<4)+((b>>8)&15))+":"+ref.nextInt());
            }
            sim.runWeather(turn);eq(trace,expected);eq(random.snapshot().seed(),ref.rawSeed());
            sim.runOwnerBodies(turn,()->items.tickAfterNatural(level.entityTickingColumns(),level.entityListing(),1,1));eq(calls.get(),1);
            sim.runBlockEntities(turn);sim.finishTurn(turn);expected.add("be");eq(trace,expected);
            if(before!=null){
                items.flush(1,()->{});
                var row=store.read(new ChunkPos(3,-2)).entities().stream()
                        .filter(t->before.uuid().equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow();
                eq(row.children().get("Age"),new ShortTag((short)1));
                eq(row.children().get("PickupDelay"),new ShortTag((short)19));
            }
            try{sim.runNaturalSpawn(turn,r->{});throw new AssertionError("stale natural turn accepted");}catch(IllegalStateException ok){}
        }
    }

    private static String digest(String text)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
    private static void row(StringBuilder out,String label,List<Long> keys,int count){
        out.append(label).append(':').append(count).append(':');
        for(int i=0;i<keys.size();i++){if(i!=0)out.append(',');out.append(keys.get(i));}
        out.append('\n');
    }
    private static void trackerRow(StringBuilder out,ChunkDistanceManager dm,String label){
        int count=dm.spawnCount();var ordered=dm.spawnCandidates();
        eq(count,ordered.size());eq(new HashSet<>(ordered).size(),count);eq(dm.spawnCandidates(),ordered);
        row(out,label,ordered,count);
    }
    private static void tracker(StringBuilder out){
        var dm=new ChunkDistanceManager();
        trackerRow(out,dm,"empty");
        dm.addPlayer(key(0,0),1);trackerRow(out,dm,"origin");
        dm.addPlayer(key(0,0),2);trackerRow(out,dm,"same");
        dm.addPlayer(key(3,-4),3);trackerRow(out,dm,"overlap");
        dm.addPlayer(key(50,50),4);trackerRow(out,dm,"distant");
        dm.removePlayer(key(0,0),1);trackerRow(out,dm,"keep");
        dm.removePlayer(key(0,0),2);dm.nearby(key(0,0));trackerRow(out,dm,"remove");
        dm.removePlayer(key(3,-4),3);dm.addPlayer(key(-31,29),3);trackerRow(out,dm,"move");
        dm.addPlayer(key(-100,-100),5);dm.addPlayer(key(100,-100),6);dm.addPlayer(key(-100,100),7);trackerRow(out,dm,"grow");
        dm.removePlayer(key(50,50),4);dm.removePlayer(key(-31,29),3);dm.removePlayer(key(-100,-100),5);
        dm.removePlayer(key(100,-100),6);dm.removePlayer(key(-100,100),7);trackerRow(out,dm,"shrink");
        dm.addPlayer(key(0,0),8);trackerRow(out,dm,"return");
    }

    private static void levelRow(StringBuilder out,String label,TicketedStockLevel.SpawnCandidates batch){
        var keys=new ArrayList<>(batch.ordered().stream().map(ChunkPos::pack).toList());
        yes(batch.tracked()>=keys.size(),"candidate count");
        eq(new HashSet<>(keys).size(),keys.size());
        row(out,label,keys,batch.tracked());
        var random=new WorldgenRandom.Legacy(1103);
        for(int i=keys.size();i>1;i--)Collections.swap(keys,i-1,random.nextInt(i));
        row(out,label+"-shuffled",keys,batch.tracked());
        out.append(label).append("-rng:").append(random.rawSeed()).append('\n');
    }
    private static Snapshot motion(double x,double z,Mode mode){
        var p=new Vec3(x,64,z);var zero=new Vec3(0,0,0);
        var profile=new Profile(mode,new Abilities(true,true,.05f),Posture.ON_FOOT,Body.PLAYER);
        return new Snapshot(new Physics(p,zero,false,false,false,false,null,false),new Angles(0,0),profile,p,p,zero,
                0,0,0,false,0,true,false);
    }
    private static TicketedStockLevel level(int view,int simulation){
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException{
                var doc=ChunkNbtDocument.createFull(pos,-4);
                var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                doc=ChunkNbtDocument.read(doc.withTag(new CompoundTag(tags)).bytes());
                var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(decoded.packet(),EMPTY,doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                throw new AssertionError("spawn candidates unexpectedly generated terrain");
            }
        };
        var names=new SavedChunkTicks.Names(){
            public String name(int kind){throw new AssertionError();}
            public int id(String name){throw new AssertionError();}
        };
        return new TicketedStockLevel(view,simulation,storage,at->{throw new AssertionError("unexpected generation");},
                new Immediate(),true,new SavedChunkTicks(names,names),()->0L);
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
    private static void pump(TicketedStockLevel level)throws IOException{
        for(int round=0;round<1000;round++){
            level.settleBetweenTicks();
            var before=level.entityListing();
            boolean work=false;
            for(var at:level.fullDemand())if(!level.available(at)){
                level.startWork(at,true);level.startWork(at,false);work=true;
            }
            level.promoteWaitingBodies();level.settleBetweenTicks();
            // Completing a body future can release more dispatcher slots even
            // when every existing FULL demand was already ready. Those slots
            // may add another waiting holder over already-ready columns.
            if(!work&&before.equals(level.entityListing())&&level.fullDemand().stream().allMatch(level::available))return;
        }
        throw new AssertionError("stock full demand did not settle");
    }
    private static void levels(StringBuilder out)throws Exception{
        try(var small=level(4,1)){
            small.enter(1,motion(56,-24,Mode.SURVIVAL));pump(small);
            var batch=small.spawnCandidates();yes(!batch.ordered().isEmpty(),"small nonempty");
            yes(batch.ordered().stream().anyMatch(p->!small.entitiesTicking(p)),"sendable is not entity ticking");
            levelRow(out,"small",batch);
            levelRow(out,"no-near",small.spawnCandidates(List.of()));
            levelRow(out,"far",small.spawnCandidates(List.of(new Vec3(456,64,-24))));
            // Spectators remain in the ticket roster but are not native near
            // players. A temporary tracker-only spawn hold adds count, not a
            // near player. Both can reuse the same real body owner.
            small.enter(2,motion(56,-24,Mode.SPECTATOR));
            eq(small.spawnCandidates(),batch);
            try(var hold=small.holdSpawn(new ChunkPos(200,200))){
                var held=small.spawnCandidates();
                eq(held.tracked(),batch.tracked()+289);eq(new HashSet<>(held.ordered()),new HashSet<>(batch.ordered()));
            }
        }
        try(var wide=level(8,2)){
            wide.enter(1,motion(56,-24,Mode.SURVIVAL));pump(wide);
            var center=wide.spawnCandidates();
            levelRow(out,"wide-center",center);
            yes(!center.ordered().contains(new ChunkPos(11,-2)),"strict 128 boundary");
            wide.moved(1,motion(63.75,-17.25,Mode.SURVIVAL));
            var moved=wide.spawnCandidates();
            eq(moved.tracked(),center.tracked());yes(!moved.ordered().equals(center.ordered()),"same-chunk position must change distance");
            levelRow(out,"wide-inner-move",moved);
            wide.moved(1,motion(48,-24,Mode.SURVIVAL));
            levelRow(out,"wide-boundary",wide.spawnCandidates());
            wide.moved(1,motion(72,-24,Mode.SURVIVAL));pump(wide);
            levelRow(out,"wide-chunk-move",wide.spawnCandidates());
            wide.leave(1);pump(wide);
            levelRow(out,"wide-withdraw",wide.spawnCandidates());
        }
    }
}
