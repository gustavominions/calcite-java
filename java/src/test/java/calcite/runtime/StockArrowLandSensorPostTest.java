package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.BlockRaycast;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** A certified actual first-hit row publishes its source-bearing stock selector. */
public final class StockArrowLandSensorPostTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos SENSOR=new BlockPos(11,6,8);
    private static final UUID P=new UUID(1,2),ARROW=new UUID(7,1);
    private static final Vec3 START=new Vec3(6.5,6.25,8.5),LANDED=new Vec3(8.-(double).05F,6.25,8.5);
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:projectile_land"),
        "source",LiveItemEntities.uuidTag(ARROW),"projectile_owner",LiveItemEntities.uuidTag(P),
        "pos",new ListTag(6,List.of(new DoubleTag(8.5),new DoubleTag(6.5),new DoubleTag(8.5))),"distance",new FloatTag(3)));
    private static CompoundTag flying(){
        var f=new LinkedHashMap<>(StockEmbeddedArrowSourceTest.row(1,P,START,0,0).children());
        f.remove("inBlockState");f.put("inGround",new ByteTag((byte)0));
        f.put("Motion",new ListTag(6,List.of(new DoubleTag(2.),new DoubleTag(0.),new DoubleTag(0.))));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(Float.intBitsToFloat(0x42b3ffff)),new FloatTag(0f))));
        return new CompoundTag(f);
    }
    private static CompoundTag candidate(long at){
        return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("event",EVENT,"tick",new LongTag(at))),"event_delay",new IntTag(0)));
    }
    private static CompoundTag carried(int delay){
        return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event",EVENT,"event_delay",new IntTag(delay)));
    }
    private static CompoundTag sensorRow(CompoundTag listener,int frequency){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(SENSOR.x()),"y",new IntTag(SENSOR.y()),
                "z",new IntTag(SENSOR.z()),"listener",listener,"last_vibration_frequency",new IntTag(frequency)));
    }
    private static int sensor(String phase,int power){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
            "properties",new CompoundTag(Map.of("sculk_sensor_phase",new StringTag(phase),"power",new StringTag(""+power),"waterlogged",new StringTag("false"))))));
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void state(LivePlayWorld world,int block,CompoundTag listener,int frequency){
        eq(world.state(SENSOR).orElseThrow(),block);eq(world.blockEntity(SENSOR).orElseThrow(),sensorRow(listener,frequency));
    }
    private static void run(String mode)throws Exception{
        boolean accepted=mode.equals("good")||mode.equals("refusal"),fail=mode.equals("refusal"),
                stale=mode.equals("stale");
        var dir=Files.createTempDirectory("stock-arrow-land-sensor");
        var terrain=new Columns(dir.resolve("region"),mode.equals("wool"),mode.equals("busy"));
        var store=new ItemEntityAnvil(dir.resolve("entities"));var original=flying();
        store.initializeIfAbsent(COL,List.of(original),0,()->{});
        var age=new AtomicLong();var trace=new ArrayList<String>();var pitch=new ArrayList<Float>();
        try{
            for(int pass=0;pass<(accepted?2:1);pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var vref=new LiveSavedVibrations[1];
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{vref[0].tick(cols);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,edit->{
                        if(edit.block()!=null){trace.add("flags"+wref[0].updateFlags());bref[0].changed(edit,wref[0].updateFlags());}
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            eq(p,SENSOR);trace.add(id.endsWith("_stop")?"stop":"sensor");
                        }
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },new Random(1),1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var v=new LiveSavedVibrations(level,world,blocks);vref[0]=v;
                    v.feedback((from,to,ticks)->{eq(to,SENSOR);trace.add("particle"+ticks);return true;});
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32,null,true,true);
                    physics.ordinaryArrowSound((at,draw)->{eq(at,LANDED);pitch.add(draw);trace.add("hitSound");});
                    physics.ordinaryArrowLand(v::prepareArrowLand,v::commitArrowLand);
                    var owner=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,()->new UUID(8,0));
                    var seeds=new RegionCounters.Seeds(517L,19);var ref=new RegionCounters.Seeds(517L,19);
                    owner.bindBodySeeds(seeds,age::get);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)owner.activate(new ChunkPos(x,z));
                    owner.arrowFlightPlayers(Set.of());
                    if(pass==0){
                        var prior=owner.bodyRandomState(ARROW);
                        var arrow=owner.embeddedArrowViews();
                        age.set(1);sim.tickAt(false,1,0);owner.tick(List.of(COL),1,2);
                        if(!accepted&&!stale){
                            owner.flush(1,()->{});eq(store.read(COL).entities(),List.of(original));eq(trace,List.of());
                            check(!owner.pendingArrowLand(),"no rejected receiver receipt");continue;
                        }
                        eq(arrow.size(),1);check(prior.isPresent(),"physical source");
                        var r=new WorldgenRandom.Legacy(ref.take(arrow.getFirst().entity(),0));r.nextLong();r.nextLong();
                        float expected=1.2F/(r.nextFloat()*.2F+.9F);
                        eq(owner.bodyRandomState(ARROW).orElseThrow(),r.snapshot());
                        eq(trace,List.of());check(owner.pendingArrowLand(),"source pending until physical sidecar");
                        eq(store.read(COL).entities(),List.of(original));state(world,sensor("inactive",0),EMPTY,5);
                        if(stale){
                            check(world.blockEntityField(SENSOR,"last_vibration_frequency",new IntTag(7)),"stale target edit");
                            owner.flush(1,()->{});
                            state(world,sensor("inactive",0),EMPTY,7);
                            eq(trace,List.of("hitSound"));eq(pitch,List.of(expected));
                            check(!owner.pendingArrowLand(),"stale receiver not reconstructed");
                            var physical=store.read(COL).entities().getFirst();
                            eq(physical.children().get("inGround"),new ByteTag((byte)1));
                            continue;
                        }
                        if(fail){
                            terrain.refuse.set(true);
                            try{owner.flush(1,()->{});throw new AssertionError("expected sensor write refusal");}
                            catch(IOException expectedFailure){check(expectedFailure.getMessage().contains("landing selector refusal"),"actual terrain refusal");}
                            check(owner.pendingArrowLand(),"physical source committed; unfinished selector retained");
                            try{owner.unload(COL);throw new AssertionError("pending receipt released");}
                            catch(IllegalStateException held){check(owner.loadedColumns().contains(COL),"holder retained on refused unload");}
                            eq(trace,List.of());eq(world.blockEntity(SENSOR).orElseThrow(),sensorRow(EMPTY,5));
                            var physical=store.read(COL).entities().getFirst();
                            eq(physical.children().get("inGround"),new ByteTag((byte)1));eq(physical.children().get("shake"),new ByteTag((byte)7));
                            terrain.refuse.set(false);
                        }
                        owner.flush(1,()->{});
                        check(!owner.pendingArrowLand(),"receipt committed once");eq(trace,List.of("hitSound"));eq(pitch,List.of(expected));
                        state(world,sensor("inactive",0),candidate(1),5);
                        eq(terrain.read(COL).orElseThrow().tag().children().get("block_entities"),new ListTag(10,List.of(sensorRow(candidate(1),5))));
                        owner.flush(1,()->{});eq(trace,List.of("hitSound"));
                        continue;
                    }
                    // Exact source selector persisted across a physical cold open.
                    state(world,sensor("inactive",0),candidate(1),5);
                    check(owner.embeddedArrowViews().getFirst().position().equals(LANDED),"same physical source");
                    age.set(1);sim.tickAt(true,1,0);eq(trace,List.of("hitSound"));
                    age.set(2);sim.tickAt(true,2,0);state(world,sensor("inactive",0),carried(2),5);
                    age.set(3);sim.tickAt(true,3,0);state(world,sensor("inactive",0),carried(1),5);
                    age.set(4);sim.tickAt(true,4,0);state(world,sensor("active",10),EMPTY,2);
                    eq(trace,List.of("hitSound","particle3","particle3","flags3","sensor"));
                    age.set(34);sim.tickAt(true,34,0);state(world,sensor("cooldown",0),EMPTY,2);
                    age.set(44);sim.tickAt(true,44,0);state(world,sensor("inactive",0),EMPTY,2);
                    eq(trace,List.of("hitSound","particle3","particle3","flags3","sensor","flags3","flags3","stop"));
                }
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        for(var mode:List.of("good","refusal","stale","wool","busy"))run(mode);
        System.out.println("actual ordinary first stone hit → physical source UUID/owner PROJECTILE_LAND selector → frequency2/power10 sensor, cold 3-travel/30/10 turns, durable two-stage selector refusal/retry exactly once, stale-row CAS and wool/busy refusals");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final boolean wool,busy;private final AtomicBoolean refuse=new AtomicBoolean();
        Columns(Path dir,boolean wool,boolean busy)throws IOException{this.dir=Files.createDirectories(dir);this.wool=wool;this.busy=busy;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL)&&y==0){
                        palette.set(8,6,8,R.blockStates().decode(new StringTag("minecraft:stone")));
                        palette.set(SENSOR.x(),SENSOR.y(),SENSOR.z(),sensor("inactive",0));
                        if(wool)palette.set(10,6,8,R.blockStates().decode(new StringTag("minecraft:white_wool")));
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL))tags.put("block_entities",new ListTag(10,List.of(sensorRow(busy?carried(1):EMPTY,5))));
                doc=doc.withTag(new CompoundTag(tags));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare");
            if(p.equals(COL)&&refuse.get()&&after.tag().children().get("block_entities").equals(new ListTag(10,List.of(sensorRow(candidate(1),5)))))
                throw new IOException("landing selector refusal");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
