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

public final class StockSnowballSplashOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos LID=new BlockPos(11,65,8);
    private static final UUID ID=new UUID(3053,1);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    private static int sensor(String phase,int power){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"properties",
                new CompoundTag(Map.of("sculk_sensor_phase",new StringTag(phase),"power",new StringTag(""+power),"waterlogged",new StringTag("false"))))));
    }
    private static CompoundTag body(int mode,boolean silent)throws Exception{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:snowball"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("HasBeenShot",new ByteTag((byte)1));f.put("LeftOwner",new ByteTag((byte)1));
        f.put("Pos",vec(new Vec3(8.5,mode==1?64.95:65.56,8.5)));
        f.put("Motion",vec(new Vec3(0,mode==1?-.08:-.3,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:snowball"),1,List.of())));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(silent)f.put("Silent",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final int mode;Store(Path dir,int mode)throws IOException{this.dir=Files.createDirectories(dir);this.mode=mode;}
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

                    int water=REG.blockStates().decode(new StringTag("minecraft:water"));
                    for(int x=6;x<=10;x++)for(int z=6;z<=10;z++)lid.set(x,0,z,water);
                    if(mode==2){
                        // Sole east flow: adjacent air with water below it.
                        lid.set(9,0,8,0);
                        var lower=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                        lower.set(9,15,8,water);
                        doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(lower.kind(),REG.blockStates(),lower));
                    }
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
    private static void run(int mode,boolean silent)throws Exception{
        var root=Files.createTempDirectory("stock-snowball-splash");
        var age=new AtomicLong();var posts=new AtomicInteger();var particles=new AtomicInteger();
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,List.of(body(mode,silent)),0,()->{});
            var store=new Store(root.resolve("region"),mode);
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
                var vibrations=new LiveSavedVibrations(level,play,blocks);
                vibrations.feedback((from,sensor,ticks)->{particles.incrementAndGet();eq(sensor,LID);return true;});
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                physics.nativeSlimeReceiver(vibrations::stockSlimeReceiver);
                physics.nativeProjectileSplashSound(sounds::add);
                List<String> nativeRows;
                try(var in=Objects.requireNonNull(StockSnowballSplashOwnerTest.class.getResourceAsStream("stock-snowball-splash-source.tsv"))){
                    nativeRows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
                }
                var expected=nativeRows.stream().filter(r->r.startsWith("t "+mode+" ")).map(r->r.split(" ")).toList();
                var nativeSplash=nativeRows.stream().filter(r->r.startsWith("v ")).findFirst().orElseThrow().split(" ");
                var asked=nativeSlots(nativeRows.stream().filter(r->r.startsWith("0 ")).findFirst().orElseThrow());
                eq(asked,nativeSlots(nativeRows.stream().filter(r->r.startsWith("1 ")).findFirst().orElseThrow()));
                physics.nativeGroundPosts(event->{
                    eq(event.event(),"minecraft:splash");eq(event.source(),ID);eq(sounds.size(),silent?0:1);
                    posts.incrementAndGet();eq(slots(level),asked);
                    var before=slots(level);vibrations.postBodyGround(event);eq(slots(level),before);
                });
                var entities=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(1785L,0),0));
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)eq(level.blocksTicking(new ChunkPos(x,z)),true);
                for(int tick=1;tick<=4;tick++){
                    age.set(tick);vibrations.tick(Set.of(LID.chunk()));level.clearResidentReadSlots();
                    entities.tick(List.of(COL),tick,2);
                    var nativeRow=expected.get(tick-1);var live=entities.snowballViews().getFirst();
                    eq(bits(live.position().y()),Long.parseUnsignedLong(nativeRow[3]));
                    eq(bits(live.velocity().y()),Long.parseUnsignedLong(nativeRow[4]));
                    eq(bits(live.position().x()),Long.parseUnsignedLong(nativeRow[8]));
                    eq(bits(live.velocity().x()),Long.parseUnsignedLong(nativeRow[9]));
                    eq(entities.bodyRandomState(ID).orElseThrow(()->new AssertionError("missing selected native saved snowball stream")).seed(),Long.parseLong(nativeRow[5]));
                    eq(posts.get(),mode!=1&&tick>=2?1:0);
                    entities.flush(tick,()->{});
                    var saved=disk.read(COL).entities().getFirst().children();
                    eq(saved.get("Pos"),vec(live.position()));eq(saved.get("Motion"),vec(live.velocity()));
                    if(mode!=1&&tick==2){
                        var selector=(CompoundTag)listener(play).children().get("selector");var event=(CompoundTag)selector.children().get("event");
                        eq(event.children().get("game_event"),new StringTag("minecraft:splash"));
                        eq(event.children().get("source"),LiveItemEntities.uuidTag(ID));
                        eq(event.children().get("pos"),vec(live.position()));
                        eq(Float.floatToRawIntBits(((FloatTag)event.children().get("distance")).value()),Integer.parseUnsignedInt(nativeSplash[5]));
                        // Body's feet are wet but the old center-cell test still sees air.
                        eq(physics.fluid(live.position()),LiveItemEntities.Fluid.NONE);
                        var rows=store.read(COL).orElseThrow().tag().children().get("block_entities");
                        eq(((CompoundTag)((ListTag)rows).elements().getFirst()).children().get("listener"),listener(play));
                    }
                }
                if(mode!=1){
                    if(!silent){
                        var sound=sounds.getFirst();eq(sound.kind().name(),"minecraft:entity.generic.splash");eq(sound.kind().source(),calcite.wire.PlaySoundPackets.Source.NEUTRAL);
                        eq(Float.floatToRawIntBits(sound.kind().volume()),Integer.parseUnsignedInt(nativeSplash[3]));
                        eq(Float.floatToRawIntBits(sound.pitch()),Integer.parseUnsignedInt(nativeSplash[4]));
                    }
                    for(int t=5;t<=6;t++){age.set(t);vibrations.tick(Set.of(LID.chunk()));}
                    eq(play.state(LID).orElseThrow(),sensor("active",Integer.parseInt(nativeSplash[6])));
                    eq(listener(play),EMPTY);eq(play.blockEntity(LID).orElseThrow().children().get("last_vibration_frequency"),new IntTag(2));
                    if(particles.get()==0)throw new AssertionError("missing physical receiver feedback");
                }else {eq(sounds.size(),0);eq(listener(play),EMPTY);eq(particles.get(),0);}
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        run(0,false);run(0,true);run(1,false);run(2,false);
        System.out.println("actual source-water snowball shallow entry, subsequent native water drag and source-current impulse, first wet tick suppressed, exact splash RNG and saved physical receiver, Silent draws retained");
    }
}
