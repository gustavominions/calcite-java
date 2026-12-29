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

public final class StockAnimalStepOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    // Shared physical sensor/terrain fixture for short corpse landings.
    static final BlockPos LID=new BlockPos(10,64,15),SHRIEKER=new BlockPos(13,64,15);
    private static final UUID ID=new UUID(1785,71);
    static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    static int sensor(String phase,int power){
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
    static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final boolean pair,sensor;
        Store(Path dir,boolean pair)throws IOException{this(dir,pair,true);}
        Store(Path dir,boolean pair,boolean sensor)throws IOException{this.dir=Files.createDirectories(dir);this.pair=pair;this.sensor=sensor;}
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
                if(sensor&&p.equals(COL)){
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
    static final class Immediate extends java.util.concurrent.AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}public boolean awaitTermination(long t,java.util.concurrent.TimeUnit u){return false;}
    }
    private static long bits(double d){return Double.doubleToRawLongBits(d);}
    private static List<Long> slots(TicketedStockLevel level){return level.residentReadSlots();}
    private static List<Long> nativeSlots(String row){return Arrays.stream(row.split(" ")).skip(1).map(x->Long.parseLong(x.split(":")[0])).toList();}
    static CompoundTag listener(LivePlayWorld play){return (CompoundTag)play.blockEntity(LID).orElseThrow().children().get("listener");}
    private static void run(String species,String variant,String stepSound,boolean silent,boolean pair)throws Exception{
        var root=Files.createTempDirectory("stock-animal-steps");
        var age=new AtomicLong();var posts=new ArrayList<String>();var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            var input=new LinkedHashMap<String,Tag>();
            input.put("id",new StringTag("minecraft:"+species));input.put("UUID",LiveItemEntities.uuidTag(ID));
            input.put("Pos",vec(new Vec3(5.5,64,8.5)));input.put("Motion",vec(new Vec3(2.4,-.08,0)));
            input.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
            input.put("OnGround",new ByteTag((byte)1));input.put("Age",new IntTag(0));
            input.put("Health",new FloatTag(species.equals("sheep")?8F:10F));
            if(variant!=null)input.put("sound_variant",new StringTag("minecraft:"+variant));
            if(silent)input.put("Silent",new ByteTag((byte)1));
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
                List<String[]> nativeRows;
                try(var in=Objects.requireNonNull(StockAnimalStepOwnerTest.class.getResourceAsStream("stock-animal-step-source.tsv"))){
                    nativeRows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(r->r.split(" ")).toList();
                }
                var expected=new HashMap<Integer,String[]>();var readRows=new HashMap<Integer,List<Long>>();
                var results=new HashMap<Integer,String[]>();
                for(var r:nativeRows){if(r[0].equals("t"))expected.put(Integer.parseInt(r[1]),r);
                    else if(r[0].equals("v"))results.put(Integer.parseInt(r[1]),r);
                    else readRows.put(Integer.parseInt(r[0]),nativeSlots(String.join(" ",r)));}
                var origins=new ArrayList<Vec3>();var ticks=new ArrayList<Integer>();
                physics.nativeGroundPosts(event->{
                    eq(event.source(),ID);eq(event.event(),"minecraft:step");
                    int tick=(int)age.get();eq(slots(level),readRows.get(tick));
                    posts.add(event.event());origins.add(event.feet());ticks.add(tick);
                    if(!silent)eq(sounds.getLast().kind().name(),"minecraft:"+stepSound);
                    var before=slots(level);vibrations.postBodyGround(event);eq(slots(level),before);
                });
                var entities=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(155L,0),0));
                entities.bindResidentIdleAmbient(sounds::add);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                if(pair)vibrations.productionArrowSources(entities,Set.of());
                eq(entities.mobViews().size(),1);sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)eq(level.blocksTicking(new ChunkPos(x,z)),true);
                var expectedTicks=new ArrayList<Integer>();
                CompoundTag firstEvent=null;
                for(int tick=1;tick<=8;tick++){
                    age.set(tick);vibrations.tick(Set.of(LID.chunk()));
                    level.clearResidentReadSlots();
                    entities.tick(List.of(COL),tick,2);
                    var nativeRow=expected.get(tick);var live=entities.mobViews().getFirst();
                    eq(bits(live.position().x()),Long.parseUnsignedLong(nativeRow[2]));
                    eq(bits(live.velocity().x()),Long.parseUnsignedLong(nativeRow[3]));
                    eq(bits(live.velocity().y()),Long.parseUnsignedLong(nativeRow[4]));
                    if(Boolean.parseBoolean(nativeRow[5])){expectedTicks.add(tick);eq(ticks,expectedTicks);
                        if(firstEvent==null){var selector=(CompoundTag)listener(play).children().get("selector");
                            firstEvent=(CompoundTag)selector.children().get("event");eq(firstEvent.children().get("game_event"),new StringTag("minecraft:step"));
                            eq(firstEvent.children().get("source"),LiveItemEntities.uuidTag(ID));
                            var saved=store.read(COL).orElseThrow().tag().children().get("block_entities");
                            eq(((CompoundTag)((ListTag)saved).elements().getFirst()).children().get("listener"),listener(play));
                            eq(firstEvent.children().get("pos"),vec(live.position()));
                            eq(Float.floatToRawIntBits(((FloatTag)firstEvent.children().get("distance")).value()),Integer.parseUnsignedInt(results.get(tick)[2]));
                        }
                    }
                    eq(ticks,expectedTicks);
                    entities.flush(tick,()->{});
                    eq(disk.read(COL).entities().getFirst().children().get("Pos"),vec(live.position()));
                    eq(disk.read(COL).entities().getFirst().children().get("Motion"),vec(live.velocity()));
                }
                eq(ticks.size(),3);eq(sounds.stream().filter(a->a.kind().name().equals("minecraft:"+stepSound)).count(),silent?0L:3L);
                for(var sound:sounds)if(sound.kind().name().equals("minecraft:"+stepSound)){
                    eq(sound.kind().source(),calcite.wire.PlaySoundPackets.Source.NEUTRAL);
                    eq(sound.kind().volume(),.15F);eq(sound.pitch(),1F);
                }
                // The native first candidate is chosen on tick1, then travels
                // through the actual saved listener; subsequent steps while
                // busy do not replace it.
                age.set(9);vibrations.tick(Set.of(LID.chunk()));
                eq(play.state(LID).orElseThrow(),sensor("active",Integer.parseInt(results.get(ticks.getFirst())[3])));
                eq(listener(play),EMPTY);eq(play.blockEntity(LID).orElseThrow().children().get("last_vibration_frequency"),new IntTag(1));
                if(pair){
                    eq(play.state(SHRIEKER).orElseThrow(),shrieker());eq(play.blockEntity(SHRIEKER).orElseThrow(),shriekerRow());
                    eq(((ListTag)store.read(COL).orElseThrow().tag().children().get("block_entities")).elements().get(1),shriekerRow());
                }
                if(particles.get()==0)throw new AssertionError("missing physical receiver feedback");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        for(boolean pair:List.of(false,true)){
        run("cow",null,"entity.cow.step",false,pair);
        run("cow","moody","entity.cow_moody.step",false,pair);
        run("pig","big","entity.pig.step",false,pair);run("pig","mini","entity.pig.step",false,pair);
        run("mooshroom",null,"entity.cow.step",false,pair);run("sheep",null,"entity.sheep.step",false,pair);
        run("sheep",null,"entity.sheep.step",true,pair);
        }
        System.out.println("fourteen actual adult neutral travel paths incl seven complete headless sensor/shrieker pairs, native f32 step thresholds and pose/velocity, exact stock sound variants and Silent, one physical saved sensor arrival per body");
    }
}
