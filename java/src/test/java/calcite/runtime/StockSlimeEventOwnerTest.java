package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.ChunkTickets;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.*;

public final class StockSlimeEventOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos LID=new BlockPos(10,64,15),SHRIEKER=new BlockPos(13,64,15);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    private static int sensor(String phase,int power){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"properties",
                new CompoundTag(Map.of("sculk_sensor_phase",new StringTag(phase),"power",new StringTag(""+power),"waterlogged",new StringTag("false"))))));
    }
    private static int shrieker(){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_shrieker"),"properties",
                new CompoundTag(Map.of("shrieking",new StringTag("false"),"can_summon",new StringTag("false"),"waterlogged",new StringTag("false"))))));
    }
    private static CompoundTag shriekerRow(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_shrieker"),"x",new IntTag(13),"y",new IntTag(64),
                "z",new IntTag(15),"listener",EMPTY,"warning_level",new IntTag(3)));
    }
    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final boolean pair;Store(Path dir,boolean pair)throws IOException{this.dir=Files.createDirectories(dir);this.pair=pair;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var region=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(region,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,-4);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                int stone=REG.blockStates().decode(new StringTag("minecraft:stone"));
                for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,stone);
                doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),REG.blockStates(),floor));
                f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL)){
                    var lid=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    lid.set(10,0,15,sensor("inactive",0));if(pair)lid.set(13,0,15,shrieker());
                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(lid.kind(),REG.blockStates(),lid));
                    f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                    var rows=new ArrayList<Tag>();rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
                            "x",new IntTag(10),"y",new IntTag(64),"z",new IntTag(15),"listener",EMPTY,"last_vibration_frequency",new IntTag(0))));
                    if(pair)rows.add(shriekerRow());f.put("block_entities",new ListTag(10,rows));
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permitted)throws IOException{
            if(!permitted.get()||!Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()))throw new AssertionError("stale physical terrain");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){
            throw new AssertionError("unrequested generation");
        }
    }
    private static final class Immediate extends java.util.concurrent.AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}public boolean awaitTermination(long t,java.util.concurrent.TimeUnit u){return false;}
    }
    private static long bits(double d){return Double.doubleToRawLongBits(d);}
    private static List<Long> slots(TicketedStockLevel level){return level.residentReadSlots();}
    private static List<Long> nativeSlots(String row){return Arrays.stream(row.split(" ")).skip(1).map(x->Long.parseLong(x.split(":")[0])).toList();}
    private static CompoundTag listener(LivePlayWorld play){return (CompoundTag)play.blockEntity(LID).orElseThrow().children().get("listener");}
    private static void run(boolean pair)throws Exception{
        var root=Files.createTempDirectory("stock-slime-events");
        var age=new AtomicLong();var posts=new ArrayList<String>();var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            var input=new LinkedHashMap<>(row(4,true,false).children());
            input.remove("NoAI");input.put("Motion",vec(ZERO));input.put("wasOnGround",new ByteTag((byte)1));
            disk.initializeIfAbsent(COL,List.of(new CompoundTag(input)),0,()->{});
            var store=new Store(root.resolve("region"),pair);
            try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){ref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                    },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var shapes=MovementShapeCatalog.builtin();
                var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)ref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int n){if(p.equals(SHRIEKER))throw new AssertionError("no responsible player for shriek");}
                    public void sound(BlockPos p,String key){}
                    public void blockChanged(BlockPos p){}
                },new Random(0),1,2,false,true,true);
                var blocks=new LiveBlockUpdates(play,n->REG.blockStates().decode(new StringTag(n)),fluids,512);ref[0]=blocks;
                var vibrations=new LiveSavedVibrations(level,play,blocks);var particles=new AtomicInteger();
                vibrations.feedback((from,sensor,ticks)->{particles.incrementAndGet();eq(sensor,LID);return true;});
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                physics.nativeSlimeReceiver(vibrations::stockSlimeReceiver);
                List<String> nativeRows;
                try(var in=Objects.requireNonNull(StockSlimeEventOwnerTest.class.getResourceAsStream("stock-slime-event-source.tsv"))){
                    nativeRows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
                }
                var eventSlots=nativeSlots(nativeRows.get(2));eq(nativeSlots(nativeRows.get(3)),eventSlots);
                var origins=new ArrayList<Vec3>();
                physics.nativeGroundPosts(event->{
                    eq(event.source(),StockSavedSlimeOwnerTest.ID);eq(slots(level),eventSlots);
                    posts.add(event.event());origins.add(event.feet());
                    var before=slots(level);vibrations.postBodyGround(event);eq(slots(level),before);
                });
                var entities=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(155L,0),0));
                entities.bindResidentIdleAmbient(sounds::add);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                if(pair)vibrations.productionArrowSources(entities,Set.of());
                eq(entities.mobViews().size(),1);sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)eq(level.blocksTicking(new ChunkPos(x,z)),true);
                var nativeBody=new ArrayList<String[]>();
                try(var inputRows=new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(Objects.requireNonNull(
                    StockSlimeEventOwnerTest.class.getResourceAsStream("stock-slime-flat-source.tsv.gz")))))){
                    inputRows.lines().map(r->r.split(" ")).filter(r->r[0].equals("4")&&r[1].equals("155")).forEach(nativeBody::add);
                }
                for(int tick=1;tick<=12;tick++){
                    level.clearResidentReadSlots();
                    entities.tick(List.of(COL),tick,2);
                    if(entities.mobViews().isEmpty())throw new AssertionError("slime retired at "+tick+" posts "+posts+" sensor lane "+vibrations.stockSlimeReceiver(POS));var nativeRow=nativeBody.get(tick-1);var live=entities.mobViews().getFirst();
                    double[] values={live.position().x(),live.position().y(),live.position().z(),live.velocity().x(),live.velocity().y(),live.velocity().z()};
                    for(int i=0;i<values.length;i++)eq(bits(values[i]),Long.parseUnsignedLong(nativeRow[i+3]));
                    eq(entities.bodyRandomState(StockSavedSlimeOwnerTest.ID).orElseThrow().seed(),Long.parseLong(nativeRow[12]));
                    if(tick<12)eq(posts,List.of());
                }
                eq(posts,List.of("minecraft:step","minecraft:hit_ground"));eq(origins.getFirst(),origins.getLast());
                eq(sounds.stream().filter(a->a.kind().name().equals("minecraft:block.stone.step")).count(),1L);
                entities.flush(12,()->{});
                var c=(CompoundTag)listener(play).children().get("selector");var event=(CompoundTag)c.children().get("event");
                eq(event.children().get("game_event"),new StringTag("minecraft:hit_ground")); // frequency2 replaces step1 at equal distance
                eq(event.children().get("source"),LiveItemEntities.uuidTag(StockSavedSlimeOwnerTest.ID));
                eq(event.children().get("pos"),vec(origins.getLast()));
                var saved=store.read(COL).orElseThrow().tag().children().get("block_entities");
                eq(((CompoundTag)((ListTag)saved).elements().getFirst()).children().get("listener"),listener(play));
                var nativeResult=nativeRows.get(4).split(" ");
                eq(Float.floatToRawIntBits(((FloatTag)event.children().get("distance")).value()),Integer.parseUnsignedInt(nativeResult[0]));
                int travel=(int)((FloatTag)event.children().get("distance")).value();
                for(int t=1;t<=travel;t++){age.set(t);vibrations.tick(Set.of(LID.chunk()));}
                eq(play.state(LID).orElseThrow(),sensor("active",Integer.parseInt(nativeResult[1])));
                eq(listener(play),EMPTY);eq(play.blockEntity(LID).orElseThrow().children().get("last_vibration_frequency"),new IntTag(2));
                if(pair){
                    eq(play.state(SHRIEKER).orElseThrow(),shrieker());eq(play.blockEntity(SHRIEKER).orElseThrow(),shriekerRow());
                    eq(((ListTag)store.read(COL).orElseThrow().tag().children().get("block_entities")).elements().get(1),shriekerRow());
                }
                if(particles.get()==0)throw new AssertionError("missing physical receiver feedback");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        run(false);run(true);System.out.println("two actual active slime movement routes: 24 native body/RNG turns, STEP then HIT_GROUND and only sensor activates in complete headless pair");
    }
}
