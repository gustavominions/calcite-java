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
    public static void main(String[] args)throws Exception{
        var out=new StringBuilder();tracker(out);weather(out);String text=out.toString();
        if(args.length==1&&args[0].equals("--witness")){System.out.print(text);return;}
        String sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assert sha.equals("70128cdf4328df4ea64f17d3af8d379b60e36e4ed72d8a6b1d4a6ed24f8310c2"):sha;
        System.out.println("Stock weather range/order witness 335 native rows exact: "+sha);
    }
}
