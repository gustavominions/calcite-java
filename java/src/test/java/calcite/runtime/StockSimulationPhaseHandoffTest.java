package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.random.RandomGenerator;

/** Actual queue/readiness hook, weather and block-entity phase handoff. */
public final class StockSimulationPhaseHandoffTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos A=new BlockPos(1,-64,1),B=new BlockPos(2,-64,2);
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int WHEAT=state("wheat"),STONE=state("stone");
    private static final String EXPECTED="e2860c29097f683f18c415c30ff1506db94cb70e1c2bae69957d18998edd4a99";

    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void yes(boolean a,String detail){if(!a)throw new AssertionError(detail);}
    @FunctionalInterface private interface Checked{void run()throws Exception;}
    private static void rejected(Checked run)throws Exception{
        try{run.run();throw new AssertionError("unexpected turn acceptance");}
        catch(IllegalStateException expected){}
    }

    private static final class Fixture implements AutoCloseable {
        final TicketedStockLevel level;
        final TicketedStockSimulation sim;
        final List<String> trace=new ArrayList<>();
        final AtomicLong now=new AtomicLong();
        final Random rng=new Random(3062);
        WorldChunk held;
        boolean failBlock;
        int selected,blocks,fluids,weather,entities;

        Fixture()throws Exception{
            var source=new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException{
                    var doc=ChunkNbtDocument.createFull(pos,-4);
                    var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                    doc=doc.withTag(new CompoundTag(tags));
                    var queues=new SavedChunkTicks.Queues(List.of(),List.of());
                    if(pos.equals(CENTER)){
                        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),WHEAT);
                        doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                        queues=new SavedChunkTicks.Queues(List.of(new ScheduledBlockTicks.Saved(1,A,1,0)),
                                List.of(new ScheduledBlockTicks.Saved(2,B,1,0)));
                    }
                    doc=ChunkNbtDocument.read(doc.bytes());
                    var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                    return Optional.of(new FreshStockLighting.Full(decoded.packet(),queues,doc));
                }
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                    throw new AssertionError("unexpected generation");
                }
            };
            level=TicketedStockReadinessTest.level(source);
            var hooks=new TicketedStockSimulation.Hooks(){
                public void beginTick(){trace.add("begin:"+now.get());}
                public void beforeUnpack(BlockPos.ChunkPos at){trace.add("unpack:"+at);}
                public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long time){trace.add("save:"+at+":"+time+":"+queues);}
                public void block(ScheduledBlockTicks.Owned owned){
                    blocks++;var t=owned.tick();
                    trace.add("b:"+now.get()+":"+t.kind()+":"+t.trigger());
                    held.setBlock(A.x(),A.y(),A.z(),STONE);
                    if(failBlock)throw new IllegalStateException("authored callback failure");
                    if(t.kind()==1){
                        yes(sim.scheduleFluid(new ScheduledBlockTicks.Tick(3,A,now.get(),0,100)),"scheduled fluid");
                        yes(sim.scheduleBlock(new ScheduledBlockTicks.Tick(4,A,now.get()+1,0,101)),"future block");
                    }
                }
                public void fluid(ScheduledBlockTicks.Owned owned){
                    fluids++;var t=owned.tick();
                    trace.add("f:"+now.get()+":"+t.kind()+":"+t.trigger());
                    if(t.kind()==2)yes(sim.scheduleBlock(new ScheduledBlockTicks.Tick(5,B,now.get(),0,102)),"post-block fluid scheduled block");
                }
                public void blockEntities(Set<BlockPos.ChunkPos> columns){
                    entities++;eq(columns,Set.of(new BlockPos.ChunkPos(0,0)));
                    trace.add("e:"+now.get()+":"+columns);
                    held.setBlock(B.x(),B.y(),B.z(),STONE);
                }
                public void precipitate(int x,int z,RandomGenerator random){
                    weather++;trace.add("p:"+now.get()+":"+x+":"+z+":"+random.nextInt());
                }
                public void randomTick(BlockPos pos,RandomGenerator random){
                    selected++;trace.add("r:"+now.get()+":"+pos+":"+held.block(pos.x(),pos.y(),pos.z())+":"+random.nextInt());
                    if(selected%7==0)held.setBlock(pos.x(),pos.y(),pos.z(),STONE);
                }
            };
            sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),hooks,now::get);
            var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
                tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.PREGEN,33)));
            tickets.add(new TicketSavedData.Restored(CENTER,new Ticket(Type.ENDER_PEARL,32)));
            level.restoreTickets(tickets);
            for(var at:level.fullDemand())TicketedStockReadinessTest.install(level,at);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            held=level.editable(CENTER).orElseThrow().world();
            sim.bindRandomTicks(()->37,rng);
        }
        void direct(boolean normal,long time)throws IOException {now.set(time);sim.tickAt(normal,time,0);}

        void phased(boolean normal,long time)throws Exception{
            now.set(time);
            var turn=sim.prepareTurn(normal,time,0);
            int bc=blocks,fc=fluids,ec=entities,rc=selected,pc=weather;
            // A prepared cut has not executed any of the scheduled, block
            // entity or random/precipitation hooks.
            rejected(()->sim.runWeather(turn));rejected(()->sim.runBlockEntities(turn));
            rejected(()->sim.finishTurn(turn));rejected(()->sim.prepareTurn(normal,time,0));
            rejected(()->sim.bindRandomTicks(()->1,new Random(9)));
            try(var worker=Executors.newSingleThreadExecutor()){
                yes(worker.submit(()->{
                    try{sim.drainScheduled(turn);return false;}
                    catch(IllegalStateException expected){return true;}
                }).get(),"foreign worker drained owner queues");
            }
            sim.drainScheduled(turn);
            rejected(()->sim.drainScheduled(turn));
            eq(entities,ec);eq(selected,rc);eq(weather,pc);
            if(!normal){eq(blocks,bc);eq(fluids,fc);}
            sim.runBlockEntities(turn);rejected(()->sim.runBlockEntities(turn));
            rejected(()->sim.finishTurn(turn));
            if(normal)eq(entities,ec+1);else eq(entities,ec);
            eq(selected,rc);eq(weather,pc);
            sim.runWeather(turn);rejected(()->sim.runWeather(turn));
            if(!normal){eq(selected,rc);eq(weather,pc);}
            sim.finishTurn(turn);rejected(()->sim.finishTurn(turn));rejected(()->sim.drainScheduled(turn));
        }

        @Override public void close()throws IOException {try(sim){ }finally{level.close();}}
    }

    private static String scenario(boolean phased)throws Exception{
        var fixture=new Fixture();
        try(fixture){
            if(phased)fixture.phased(false,1);else fixture.direct(false,1);
            if(phased)fixture.phased(true,2);else fixture.direct(true,2);
            if(phased)fixture.phased(false,3);else fixture.direct(false,3);
            if(phased)fixture.phased(true,4);else fixture.direct(true,4);
            if(phased)fixture.phased(true,5);else fixture.direct(true,5);
            fixture.sim.checkpoint(5);
            eq(fixture.blocks,3);eq(fixture.fluids,2);eq(fixture.entities,3);
            yes(fixture.selected>90&&fixture.weather>0,"weather/hit witness coverage");
            var field=TicketedStockSimulation.class.getDeclaredField("blockRandom");field.setAccessible(true);
            fixture.trace.add("position:"+field.getInt(fixture.sim)+":level-next:"+fixture.rng.nextLong());
            fixture.trace.add("counts:"+fixture.held.counts(0)+":"+fixture.held.randomTickMask(0));
        }
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(String.join("\n",fixture.trace).getBytes(StandardCharsets.UTF_8)));
    }
    private static void failed()throws Exception{
        var fixture=new Fixture();
        try(fixture){
            fixture.direct(false,1);fixture.now.set(2);fixture.failBlock=true;
            var turn=fixture.sim.prepareTurn(true,2,0);
            try{fixture.sim.drainScheduled(turn);throw new AssertionError("expected authored failure");}
            catch(IllegalStateException e){eq(e.getMessage(),"authored callback failure");}
            eq(fixture.blocks,1);eq(fixture.fluids,0);eq(fixture.entities,0);eq(fixture.selected,0);
            rejected(()->fixture.sim.drainScheduled(turn));
            rejected(()->fixture.sim.prepareTurn(true,2,0));
            rejected(()->fixture.sim.tickAt(true,2,0));
            // close is still allowed to release/persist remaining queues.
        }
        yes(fixture.trace.stream().anyMatch(s->s.startsWith("save:")&&s.contains("kind=2")),
                "failed block callback lost undrained fluid queue before close");
    }
    private static void failedOwnerBodies()throws Exception{
        var fixture=new Fixture();
        try(fixture){
            fixture.now.set(1);
            var turn=fixture.sim.prepareBeforeTickets(true,1);
            fixture.sim.drainScheduled(turn);
            fixture.sim.advanceChunkPhase(turn,0);
            fixture.sim.runNaturalSpawn(turn,r->{});
            fixture.sim.runWeather(turn);
            try{
                fixture.sim.runOwnerBodies(turn,()->{throw new IOException("owner body failure");});
                throw new AssertionError("expected owner failure");
            }catch(IOException expected){eq(expected.getMessage(),"owner body failure");}
            eq(fixture.entities,0);
            rejected(()->fixture.sim.runOwnerBodies(turn,()->{}));
            rejected(()->fixture.sim.runBlockEntities(turn));
            rejected(()->fixture.sim.prepareBeforeTickets(true,2));
        }
    }
    private static void failedNaturalOwner()throws Exception{
        var fixture=new Fixture();
        try(fixture){
            fixture.now.set(1);
            var turn=fixture.sim.prepareBeforeTickets(true,1);
            rejected(()->fixture.sim.runNaturalSpawn(turn,r->{}));
            fixture.sim.drainScheduled(turn);fixture.sim.advanceChunkPhase(turn,0);
            rejected(()->fixture.sim.runWeather(turn));
            try{
                fixture.sim.runNaturalSpawn(turn,r->{throw new IOException("natural owner failure");});
                throw new AssertionError("expected natural failure");
            }catch(IOException expected){eq(expected.getMessage(),"natural owner failure");}
            eq(fixture.entities,0);eq(fixture.selected,0);
            rejected(()->fixture.sim.runWeather(turn));
            rejected(()->fixture.sim.runOwnerBodies(turn,()->{}));
            rejected(()->fixture.sim.prepareBeforeTickets(true,2));
        }
    }
    public static void main(String[] args)throws Exception{
        String direct=scenario(false);
        if(args.length==1&&args[0].equals("--direct")){System.out.println(direct);return;}
        String phased=scenario(true);eq(phased,direct);
        eq(direct,EXPECTED);
        failed();
        failedOwnerBodies();
        failedNaturalOwner();
        System.out.println("Actual scheduled/frozen/rechecked/block-entity/weather phases and saved queue receipt exact: "+direct);
    }
}
