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

public final class StockOtherProjectileFluidOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos LID=new BlockPos(11,65,8),SHRIEKER=new BlockPos(13,65,8);
    private static final UUID ID=new UUID(3053,1);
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
        return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_shrieker"),"x",new IntTag(13),"y",new IntTag(65),
                "z",new IntTag(8),"listener",EMPTY,"warning_level",new IntTag(3)));
    }
    private static CompoundTag body(int mode,boolean silent)throws Exception{
        boolean rocket=mode<2;
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(rocket?"minecraft:firework_rocket":"minecraft:small_fireball"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("HasBeenShot",new ByteTag((byte)1));
        f.put("Pos",vec(new Vec3(8.5,mode==0?65.56:mode==1?64.85:mode==2?65.679:65.05,8.5)));
        f.put("Motion",vec(new Vec3(0,mode==0?-.35:mode==1?-.15:mode==2?-.28:-.2,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        if(rocket){
            f.put("Life",new IntTag(4));f.put("LifeTime",new IntTag(30));f.put("ShotAtAngle",new ByteTag((byte)0));
            f.put("FireworksItem",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:firework_rocket"),1,List.of())));
        }else{
            f.put("LeftOwner",new ByteTag((byte)1));f.put("acceleration_power",new DoubleTag(.1));
            f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:fire_charge"),1,List.of())));
        }
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)(rocket?0:20)));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(silent)f.put("Silent",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final int mode;final boolean pair;Store(Path dir,int mode,boolean pair)throws IOException{this.dir=Files.createDirectories(dir);this.mode=mode;this.pair=pair;}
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
                    if(mode==0||mode==2){
                        // Sole east flow: adjacent air with water below it.
                        lid.set(9,0,8,0);
                        var lower=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                        lower.set(9,15,8,water);
                        doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(lower.kind(),REG.blockStates(),lower));
                    }
                    lid.set(11,1,8,sensor("inactive",0));if(pair)lid.set(13,1,8,shrieker());
                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(lid.kind(),REG.blockStates(),lid));
                    f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                    var rows=new ArrayList<Tag>();rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
                            "x",new IntTag(11),"y",new IntTag(65),"z",new IntTag(8),"listener",EMPTY,"last_vibration_frequency",new IntTag(0))));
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
    private static void run(int mode,boolean silent,boolean pair)throws Exception{
        var root=Files.createTempDirectory("stock-other-projectile-fluid");
        var age=new AtomicLong();var posts=new AtomicInteger();var particles=new AtomicInteger();
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,List.of(body(mode,silent)),0,()->{});
            var store=new Store(root.resolve("region"),mode,pair);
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
                    public void event(BlockPos p,int id,int n){if(p.equals(SHRIEKER))throw new AssertionError("no responsible player");}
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
                try(var in=Objects.requireNonNull(StockOtherProjectileFluidOwnerTest.class.getResourceAsStream("stock-other-projectile-fluid-source.tsv"))){
                    nativeRows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
                }
                var expected=nativeRows.stream().filter(r->r.startsWith("t "+mode+" ")).map(r->r.split(" ")).toList();
                boolean shouldSplash=mode==0||mode==2;
                String[] nativeSplash=shouldSplash?nativeRows.stream().filter(r->r.startsWith("v "+mode+" ")).findFirst().orElseThrow().split(" "):null;
                int splashTick=shouldSplash?Integer.parseInt(nativeSplash[2]):0;
                var eventSlots=shouldSplash?nativeSlots(nativeRows.stream().filter(r->r.startsWith((mode*10+1)+" ")).findFirst().orElseThrow()):List.<Long>of();
                var origins=new ArrayList<Vec3>();
                physics.nativeGroundPosts(event->{
                    eq(event.event(),"minecraft:splash");eq(event.source(),ID);eq(sounds.size(),silent?0:1);
                    eq(age.get(),(long)splashTick);eq(slots(level),eventSlots);
                    eq(bits(event.feet().x()),Long.parseUnsignedLong(nativeSplash[7]));eq(bits(event.feet().y()),Long.parseUnsignedLong(nativeSplash[8]));
                    posts.incrementAndGet();origins.add(event.feet());var before=slots(level);
                    vibrations.postBodyGround(event);eq(slots(level),before);
                });
                var entities=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(1785L,0),0));
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                if(pair)vibrations.productionArrowSources(entities,Set.of());
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)eq(level.blocksTicking(new ChunkPos(x,z)),true);
                int last=mode<2?5:4;
                for(int tick=1;tick<=last;tick++){
                    age.set(tick);vibrations.tick(Set.of(LID.chunk()));level.clearResidentReadSlots();
                    entities.tick(List.of(COL),tick,2);
                    var nativeRow=expected.get(tick-1);
                    Vec3 pos,vel;
                    if(mode<2){var r=entities.fireworkViews().getFirst();pos=r.position();vel=r.velocity();}
                    else{var r=entities.blazeFireballViews().getFirst();pos=r.position();vel=r.velocity();}
                    eq(bits(pos.y()),Long.parseUnsignedLong(nativeRow[3]));
                    eq(bits(vel.y()),Long.parseUnsignedLong(nativeRow[4]));
                    eq(bits(pos.x()),Long.parseUnsignedLong(nativeRow[8]));eq(bits(vel.x()),Long.parseUnsignedLong(nativeRow[9]));
                    eq(entities.bodyRandomState(ID).orElseThrow(()->new AssertionError("missing selected native projectile stream")).seed(),Long.parseLong(nativeRow[5]));
                    eq(posts.get(),shouldSplash&&tick>=splashTick?1:0);
                    entities.flush(tick,()->{});
                    var saved=disk.read(COL).entities().getFirst().children();
                    eq(saved.get("Pos"),vec(pos));eq(saved.get("Motion"),vec(vel));
                    if(mode<2)eq(saved.get("Life"),new IntTag(4+tick));
                    if(shouldSplash&&tick==splashTick){
                        var selector=(CompoundTag)listener(play).children().get("selector");var event=(CompoundTag)selector.children().get("event");
                        eq(event.children().get("game_event"),new StringTag("minecraft:splash"));
                        eq(event.children().get("source"),LiveItemEntities.uuidTag(ID));
                        eq(event.children().get("pos"),vec(origins.getFirst()));
                        eq(Float.floatToRawIntBits(((FloatTag)event.children().get("distance")).value()),Integer.parseUnsignedInt(nativeSplash[5]));
                        if(mode<2){if(pos.equals(origins.getFirst()))throw new AssertionError("rocket event must be its entry");}
                        else{eq(pos,origins.getFirst());eq(physics.fluid(pos),LiveItemEntities.Fluid.NONE);}
                        var rows=store.read(COL).orElseThrow().tag().children().get("block_entities");
                        eq(((CompoundTag)((ListTag)rows).elements().getFirst()).children().get("listener"),listener(play));
                    }
                }
                if(shouldSplash){
                    if(!silent){
                        var sound=sounds.getFirst();eq(sound.kind().name(),"minecraft:entity.generic.splash");eq(sound.kind().source(),calcite.wire.PlaySoundPackets.Source.NEUTRAL);
                        eq(Float.floatToRawIntBits(sound.kind().volume()),Integer.parseUnsignedInt(nativeSplash[3]));
                        eq(Float.floatToRawIntBits(sound.pitch()),Integer.parseUnsignedInt(nativeSplash[4]));
                        eq(sound.at(),origins.getFirst());
                    }
                    for(int t=last+1;t<=splashTick+4;t++){age.set(t);vibrations.tick(Set.of(LID.chunk()));}
                    eq(play.state(LID).orElseThrow(),sensor("active",Integer.parseInt(nativeSplash[6])));
                    eq(listener(play),EMPTY);eq(play.blockEntity(LID).orElseThrow().children().get("last_vibration_frequency"),new IntTag(2));
                    if(particles.get()==0)throw new AssertionError("missing physical receiver feedback");
                }else {eq(sounds.size(),0);eq(listener(play),EMPTY);eq(particles.get(),0);}
                if(pair){eq(play.state(SHRIEKER).orElseThrow(),shrieker());eq(play.blockEntity(SHRIEKER).orElseThrow(),shriekerRow());
                    eq(((ListTag)store.read(COL).orElseThrow().tag().children().get("block_entities")).elements().get(1),shriekerRow());}
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        for(boolean pair:List.of(false,true)){run(0,false,pair);run(0,true,pair);run(1,false,pair);run(2,false,pair);run(2,true,pair);run(3,false,pair);}
        System.out.println("twelve actual routes incl six complete headless sensor/shrieker pairs: free rocket entry splash/current before acceleration and small fireball endpoint splash/current before next water drag, first-wet suppression, exact body RNG and physical saved receivers");
    }
}
