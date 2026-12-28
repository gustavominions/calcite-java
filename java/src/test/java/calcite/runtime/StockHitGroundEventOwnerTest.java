package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.ChunkTickets;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.*;

public final class StockHitGroundEventOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos LID=new BlockPos(11,65,8),FLOOR=new BlockPos(8,64,8);
    private static final UUID ID=new UUID(3046,1);
    private static final Vec3 BEFORE=new Vec3(8.5,65.02,8.5),ZERO=new Vec3(0,0,0),LANDED=new Vec3(8.5,64.9375,8.5);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int state(String name,String key,String value){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(Map.of(key,new StringTag(value))))));
    }
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    private static int sensor(String phase,int power){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"properties",
                new CompoundTag(Map.of("sculk_sensor_phase",new StringTag(phase),"power",new StringTag(""+power),"waterlogged",new StringTag("false"))))));
    }
    private static CompoundTag body(String kind)throws Exception{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+kind));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(BEFORE));f.put("Motion",vec(new Vec3(0,-.2,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        if(kind.equals("cow")){
            f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));f.put("NoGravity",new ByteTag((byte)1));
        }else{
            f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)10));
            if(kind.equals("item")){
                f.put("PickupDelay",new ShortTag((short)8));f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
            }else{f.put("Value",new ShortTag((short)7));f.put("Count",new IntTag(2));}
        }
        f.put("fall_distance",new DoubleTag(4));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final boolean honey;Store(Path dir,boolean honey)throws IOException{this.dir=Files.createDirectories(dir);this.honey=honey;}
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
                if(p.equals(COL)){
                    var lid=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    lid.set(8,0,8,honey?REG.blockStates().decode(new StringTag("minecraft:honey_block")):state("farmland","moisture","7"));
                    lid.set(11,1,8,sensor("inactive",0));
                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(lid.kind(),REG.blockStates(),lid));
                    f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                    f.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
                            "x",new IntTag(11),"y",new IntTag(65),"z",new IntTag(8),"listener",EMPTY,"last_vibration_frequency",new IntTag(0))))));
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
    private static void run(String kind,boolean honey)throws Exception{
        var root=Files.createTempDirectory("stock-hit-ground-event-"+kind);
        var sounds=new AtomicInteger();var age=new AtomicLong();var draws=new AtomicInteger();var posts=new AtomicInteger();var particles=new AtomicInteger();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,List.of(body(kind)),0,()->{});
            var store=new Store(root.resolve("region"),honey);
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
                    public void event(BlockPos p,int id,int n){}
                    public void sound(BlockPos p,String key){}
                    public void blockChanged(BlockPos p){}
                },new Random(0),1,2,false,true,true);
                var blocks=new LiveBlockUpdates(play,n->REG.blockStates().decode(new StringTag(n)),fluids,512);ref[0]=blocks;
                var vibrations=new LiveSavedVibrations(level,play,blocks);vibrations.feedback((from,sensor,ticks)->{particles.incrementAndGet();eq(sensor,LID);return true;});
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                List<String> nativeRows;
                try(var in=Objects.requireNonNull(StockHitGroundEventOwnerTest.class.getResourceAsStream("stock-hit-ground-event-source.tsv"))){
                    nativeRows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
                }
                List<Long> asked=nativeSlots(nativeRows.get(0)),friction=nativeSlots(nativeRows.get(1));
                eq(nativeSlots(nativeRows.get(2)),friction);
                Runnable draw=()->{if(honey)throw new AssertionError("honey must not draw soil");draws.incrementAndGet();eq(slots(level),asked);eq(listener(play),EMPTY);};
                physics.farmlandDraw(draw);physics.mobFarmlandDraw(fell->{draw.run();return false;});
                physics.honeySound(feet->{if(!honey)throw new AssertionError("unexpected honey sound");eq(feet,LANDED);eq(listener(play),EMPTY);sounds.incrementAndGet();});
                physics.nativeGroundPosts(event->{
                    eq(sounds.get(),honey?1:0);posts.incrementAndGet();eq(event.source(),ID);eq(event.feet(),LANDED);eq(listener(play),EMPTY);
                    var before=slots(level);eq(before,kind.equals("cow")?asked:friction);
                    vibrations.postBodyGround(event);eq(slots(level),before); // no second native dispatcher read
                });
                var entities=new LiveItemEntities(physics,disk,new AtomicInteger(2)::incrementAndGet,UUID::randomUUID);
                entities.activate(COL);
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)eq(level.blocksTicking(new ChunkPos(x,z)),true);
                level.clearResidentReadSlots();
                entities.tick(List.of(COL),1,2);eq(draws.get(),honey?0:1);eq(sounds.get(),honey?1:0);eq(posts.get(),1);
                entities.flush(1,()->{});
                eq(((DoubleTag)disk.read(COL).entities().getFirst().children().get("fall_distance")).value(),0.0);
                var c=(CompoundTag)listener(play).children().get("selector");var event=(CompoundTag)c.children().get("event");
                eq(event.children().get("game_event"),new StringTag("minecraft:hit_ground"));
                eq(event.children().get("source"),LiveItemEntities.uuidTag(ID));
                eq(event.children().get("pos"),vec(LANDED));
                var nativeResult=nativeRows.get(3).split(" ");
                float distance=Float.intBitsToFloat(Integer.parseUnsignedInt(nativeResult[0]));
                eq(event.children().get("distance"),new FloatTag(distance));
                eq(c.children().get("tick"),new LongTag(0));
                var saved=store.read(COL).orElseThrow().tag().children().get("block_entities");
                eq(((CompoundTag)((ListTag)saved).elements().getFirst()).children().get("listener"),listener(play));
                // Actual saved sensor ticks the carried vibration and activates once.
                for(int t=1;t<=3;t++){age.set(t);vibrations.tick(Set.of(LID.chunk()));}
                eq(play.state(LID).orElseThrow(),sensor("active",Integer.parseInt(nativeResult[1])));
                eq(listener(play),EMPTY);eq(play.blockEntity(LID).orElseThrow().children().get("last_vibration_frequency"),new IntTag(2));
                if(particles.get()==0)throw new AssertionError("missing physical receiver feedback");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        for(String kind:List.of("item","experience_orb","cow"))run(kind,false);
        for(String kind:List.of("item","experience_orb"))run(kind,true);
        System.out.println("five physical source-bearing HIT_GROUND events (farmland and honey): native cache before draw, later exactly-once sensor candidate after friction without cache replay, exact saved origin and physical frequency2 arrival");
    }
}
