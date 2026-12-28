package calcite.runtime;
import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

public final class StockWeatherRangeOrderTest {
    private static ChunkPos p(int x,int z){return new ChunkPos(x,z);}
    private static long key(int x,int z){return p(x,z).pack();}
    private static final List<ChunkPos> CENTERS=List.of(p(0,0),p(5,-4),p(-6,3),p(40,40));
    private static final ChunkPos ABSENT=p(40,40),UNLISTED=p(-6,3),CORNER=p(-4,5);
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static void row(StringBuilder out,String label,List<Long> keys){
        out.append(label).append(':').append(keys.size()).append(':');
        for(int i=0;i<keys.size();i++){if(i>0)out.append(',');out.append(keys.get(i));}
        out.append('\n');
    }
    private static void row(StringBuilder out,ChunkDistanceManager dm,String label){
        dm.update();var order=dm.entityTickingRangeOrder();
        assert new HashSet<>(order).size()==order.size();
        assert order.stream().allMatch(k->dm.simulationLevel(k)<=31);
        row(out,label,order);
    }
    private static void tracker(StringBuilder out){
        var dm=new ChunkDistanceManager();dm.simulationDistance(6);row(out,dm,"empty");
        dm.addPlayer(key(0,0),1);row(out,dm,"origin");row(out,dm,"same");
        dm.removePlayer(key(0,0),1);dm.addPlayer(key(1,0),1);row(out,dm,"move");
        dm.addPlayer(key(4,-2),2);row(out,dm,"overlap");dm.simulationDistance(12);row(out,dm,"grow");
        dm.simulationDistance(4);row(out,dm,"shrink");
        dm.addTicket(key(50,-50),new Ticket(Type.FORCED,31));row(out,dm,"forced");
        dm.removeTicket(key(50,-50),Type.FORCED,31);row(out,dm,"unforced");
        dm.addPlayer(key(-100,-100),3);dm.addPlayer(key(100,-100),4);row(out,dm,"distant");
        dm.removePlayer(key(1,0),1);dm.removePlayer(key(4,-2),2);dm.removePlayer(key(-100,-100),3);dm.removePlayer(key(100,-100),4);
        row(out,dm,"withdraw");assert dm.entityTickingRangeOrder().isEmpty();
        dm.addPlayer(key(0,0),5);row(out,dm,"return");
    }
    private static void weather(StringBuilder out)throws Exception{
        int plant=java.util.stream.IntStream.range(0,P.stateCount()).filter(P::ticking).findFirst().orElseThrow();assert plant!=0;
        var source=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException{
                var doc=ChunkNbtDocument.createFull(pos,-4);var tags=new LinkedHashMap<>(doc.tag().children());
                tags.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(tags));
                var pal=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),plant);
                doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),pal));
                doc=ChunkNbtDocument.read(doc.bytes());var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(decoded.packet(),EMPTY,doc));
            }
            public void save(ChunkPos pos,ChunkNbtDocument expected,ChunkNbtDocument updated,AtomicBoolean permitted){
                assert permitted.get();
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permitted){
                throw new AssertionError("weather witness generated terrain");
            }
        };
        var position=TicketedStockSimulation.class.getDeclaredField("blockRandom");position.setAccessible(true);
        try(var level=TicketedStockReadinessTest.level(source)){
            var held=new HashSet<>(CENTERS);held.remove(ABSENT);
            var hooks=new TicketedStockSimulation.Hooks(){
                public void block(ScheduledBlockTicks.Owned t){}
                public void fluid(ScheduledBlockTicks.Owned t){}
                public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long time){}
                public void precipitate(int x,int z,RandomGenerator rand){
                    assert held.contains(p(x>>4,z>>4));
                    out.append("p:").append(x).append(',').append(z).append(':').append(rand.nextInt()).append('\n');
                }
                public void randomTick(BlockPos at,RandomGenerator rand){
                    assert held.contains(p(at.x()>>4,at.z()>>4));assert at.y()>=-64&&at.y()<-48;
                    assert level.block(at).orElseThrow()==plant;
                    out.append("b:").append(at.x()).append(',').append(at.y()).append(',').append(at.z()).append(':').append(rand.nextInt()).append('\n');
                }
            };
            level.restoreTickets(CENTERS.stream().map(at->new TicketSavedData.Restored(at,new Ticket(Type.FORCED,31))).toList());
            for(var at:level.fullDemand())if(!at.equals(ABSENT)&&!at.equals(CORNER))TicketedStockReadinessTest.install(level,at);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            assert level.blocksTicking(p(1,0));assert level.blocksTicking(UNLISTED)&&!level.entitiesTicking(UNLISTED);
            assert !level.available(ABSENT);
            var order=level.weatherColumns();
            assert new HashSet<>(order.stream().map(at->p(at.x(),at.z())).toList()).equals(held):order;
            row(out,"weather-order",order.stream().map(BlockPos.ChunkPos::pack).toList());
            try(var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),hooks)){
                int now=0;
                for(long seed:new long[]{42,-123456789}){
                    var rng=new WorldgenRandom.Legacy(seed);sim.bindRandomTicks(()->17,rng);
                    for(int tick=0;tick<3;tick++){
                        var turn=sim.prepareBeforeTickets(true,++now);sim.drainScheduled(turn);
                        sim.advanceChunkPhase(turn,0);sim.runNaturalSpawn(turn,r->{});sim.runWeather(turn);sim.runOwnerBodies(turn,()->{});
                        sim.runBlockEntities(turn);sim.finishTurn(turn);
                        out.append("then:").append(seed).append(':').append(tick).append(':').append(position.getInt(sim)).append(':').append(rng.rawSeed()).append('\n');
                    }
                }
            }
        }
    }
    private static String regionalWeather(boolean planned)throws Exception{
        int plant=java.util.stream.IntStream.range(0,P.stateCount()).filter(P::ticking).findFirst().orElseThrow();
        var centers=new ArrayList<ChunkPos>();for(int x:new int[]{0,64})for(int z=0;z<4;z++)centers.add(p(x,z));
        var source=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException{
                var doc=ChunkNbtDocument.createFull(pos,-4);
                var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(tags));
                if(centers.contains(pos)){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),plant);
                    doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                doc=ChunkNbtDocument.read(doc.bytes());
                var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(decoded.packet(),EMPTY,doc));
            }
            public void save(ChunkPos pos,ChunkNbtDocument expected,ChunkNbtDocument updated,AtomicBoolean permitted){}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                throw new AssertionError("unexpected generation");
            }
        };
        var out=new StringBuilder();var field=TicketedStockSimulation.class.getDeclaredField("blockRandom");field.setAccessible(true);
        var callbacks=new java.util.concurrent.atomic.AtomicInteger();
        var owner=Thread.currentThread();
        try(var level=TicketedStockReadinessTest.level(source);var workers=java.util.concurrent.Executors.newFixedThreadPool(2)){
            level.restoreTickets(centers.stream().map(at->new TicketSavedData.Restored(at,new Ticket(Type.FORCED,31))).toList());
            for(var at:level.fullDemand())TicketedStockReadinessTest.install(level,at);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var layout=new RegionLayout();
            // Two prior player placements with forced-ticket anchors in the real held regions.
            var playerCut=List.of(new RegionLayout.Player(1,0,0,0,3,0),new RegionLayout.Player(2,0,64,0,3,1));
            layout.update(playerCut,level.regionPlacement(0).tickets());
            assert layout.snapshot().playersApart(0);
            assert level.weatherColumns().size()>=8:level.weatherColumns();
            var hooks=new TicketedStockSimulation.Hooks(){
                public void block(ScheduledBlockTicks.Owned t){}
                public void fluid(ScheduledBlockTicks.Owned t){}
                public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long time){}
                public void precipitate(int x,int z,RandomGenerator random)throws IOException{
                    if(Thread.currentThread()!=owner)throw new AssertionError("foreign precipitation callback");
                    out.append("p:").append(x).append(',').append(z).append(':').append(random.nextInt()).append(';');
                    // Mutate another region before its receipt is accepted.
                    var remote=level.editable(p(64,3)).orElseThrow().world();
                    remote.setBlock(0,-48,0,plant);
                }
                public void randomTick(BlockPos at,RandomGenerator random){
                    if(Thread.currentThread()!=owner)throw new AssertionError("foreign random tick callback");
                    out.append("b:").append(at).append(':').append(random.nextInt()).append(';');
                    int n=callbacks.incrementAndGet();
                    try{
                        var current=level.editable(p(at.x()>>4,at.z()>>4)).orElseThrow().world();
                        if(n%11==1){
                            // Kill the rest of this section's planned hits and make a later
                            // section newly active in the same column.
                            for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=-64;y<-48;y++)current.setBlock(x,y,z,1);
                            current.setBlock(0,-48,0,plant);
                        }else current.setBlock(at.x()&15,at.y(),at.z()&15,1);
                    }catch(IOException e){throw new java.io.UncheckedIOException(e);}
                }
            };
            var jobs=new java.util.concurrent.atomic.AtomicInteger();
            var threads=java.util.concurrent.ConcurrentHashMap.<Long>newKeySet();
            var overlap=new java.util.concurrent.CyclicBarrier(2);
            var overlapFailure=new java.util.concurrent.atomic.AtomicReference<Exception>();
            try(var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),hooks)){
                var rng=new StockLevelRandom(42);sim.bindRandomTicks(()->3,rng);
                if(planned)sim.publishWeatherRegionCut(layout.snapshot(),0,work->workers.execute(()->{
                    threads.add(Thread.currentThread().threadId());
                    if(jobs.incrementAndGet()<=2)try{overlap.await(10,java.util.concurrent.TimeUnit.SECONDS);}catch(Exception e){overlapFailure.compareAndSet(null,e);}
                    work.run();
                }));
                for(int tick=1;tick<=7;tick++){
                    var turn=sim.prepareBeforeTickets(true,tick);sim.drainScheduled(turn);sim.advanceChunkPhase(turn,0);
                    sim.runNaturalSpawn(turn,r->{});sim.runWeather(turn);sim.runOwnerBodies(turn,()->{});sim.runBlockEntities(turn);sim.finishTurn(turn);
                    out.append("end:").append(field.getInt(sim)).append(':').append(rng.snapshot()).append('\n');
                }
            }
            if(planned&&(jobs.get()<2||threads.size()!=2||overlapFailure.get()!=null))throw new AssertionError("no parallel weather workers");
            for(var center:centers){
                var world=level.editable(center).orElseThrow().world();
                for(int y=-64;y<-32;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)out.append(world.block(x,y,z)).append(',');
            }
        }
        if(callbacks.get()==0)throw new AssertionError("empty real weather callback sequence");
        return callbacks.get()+" callbacks "+HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    public static void main(String[] args)throws Exception{
        var out=new StringBuilder();tracker(out);weather(out);String text=out.toString();
        if(args.length==1&&args[0].equals("--witness")){System.out.print(text);return;}
        String sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assert sha.equals("70128cdf4328df4ea64f17d3af8d379b60e36e4ed72d8a6b1d4a6ed24f8310c2"):sha;
        if(Runtime.getRuntime().availableProcessors()>=2){
            var serial=regionalWeather(false);var regional=regionalWeather(true);
            if(!serial.equals(regional)||!serial.equals("70 callbacks dab5264ab189b74ee61b4ff45abba9814cc80cd3d36526592dc42cb40a8c2969"))
                throw new AssertionError(serial+" != "+regional);
            System.out.println("ok: regional weather ordered owner trace "+regional);
        }
        System.out.println("Stock weather range/order witness 335 native rows exact: "+sha);
    }
}
