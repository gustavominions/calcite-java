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

public final class StockItemBounceEventOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos LID=new BlockPos(11,65,8),FLOOR=new BlockPos(8,64,8);
    private static final UUID ID=new UUID(3046,1),PLAYER=new UUID(3830,3),PICKUP_OWNER=new UUID(3830,4);
    private static final BlockPos SHRIEKER=new BlockPos(13,65,8);
    private static final Vec3 BEFORE=new Vec3(8.5,65.02,8.5),ZERO=new Vec3(0,0,0),LANDED=new Vec3(8.5,65,8.5);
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
    private static int shrieker(boolean active){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_shrieker"),"properties",
                new CompoundTag(Map.of("shrieking",new StringTag(""+active),"can_summon",new StringTag("false"),"waterlogged",new StringTag("false"))))));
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
        final Path dir;final boolean pair,slime;
        Store(Path dir,boolean pair,boolean slime)throws IOException{this.dir=Files.createDirectories(dir);this.pair=pair;this.slime=slime;}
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
                    lid.set(8,0,8,REG.blockStates().decode(new StringTag(slime?"minecraft:slime_block":"minecraft:stone")));
                    lid.set(11,1,8,sensor("inactive",0));if(pair)lid.set(13,1,8,shrieker(false));
                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(lid.kind(),REG.blockStates(),lid));
                    f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                    var rows=new ArrayList<Tag>();rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
                            "x",new IntTag(11),"y",new IntTag(65),"z",new IntTag(8),"listener",EMPTY,"last_vibration_frequency",new IntTag(0))));
                    if(pair)rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_shrieker"),
                            "x",new IntTag(13),"y",new IntTag(65),"z",new IntTag(8),"listener",EMPTY,"warning_level",new IntTag(3))));
                    f.put("block_entities",new ListTag(10,rows));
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
    private static void run(String mode)throws Exception{
        boolean pair=!mode.equals("isolated"),slime=!mode.equals("stone")&&!mode.equals("fresh")&&!mode.equals("headless-stone"),
                quiet=mode.startsWith("headless"),dampened=mode.startsWith("dampened:"),
                owned=pair&&!mode.equals("unowned")&&!mode.equals("headless-unowned"),
                online=!mode.equals("offline")&&!quiet&&!mode.equals("pickup-owner-only"),gone=mode.equals("expired"),fresh=mode.equals("fresh");
        boolean pickup=mode.startsWith("pickup");
        String kind="item";
        var root=Files.createTempDirectory("stock-item-bounce-event-"+kind);
        var age=new AtomicLong();var order=new ArrayList<String>();var particles=new AtomicInteger();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));var fields=new LinkedHashMap<>(body(kind).children());
            if(owned)fields.put("Thrower",LiveItemEntities.uuidTag(PLAYER));
            if(pickup)fields.put("Owner",LiveItemEntities.uuidTag(PICKUP_OWNER));
            if(dampened)fields.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:"+mode.substring("dampened:".length())),1,List.of())));
            if(gone)fields.put("Age",new ShortTag((short)5999));
            disk.initializeIfAbsent(COL,fresh?List.of():List.of(new CompoundTag(fields)),0,()->{});
            var store=new Store(root.resolve("region"),pair,slime);var shrieks=new AtomicInteger();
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
                    public void event(BlockPos p,int id,int n){
                        eq(p,SHRIEKER);eq(id,3007);eq(n,0);
                        eq(wref[0].hasBlockTick(ref[0].blockKind(shrieker(false)),SHRIEKER),true);shrieks.incrementAndGet();
                    }
                    public void sound(BlockPos p,String key){}
                    public void blockChanged(BlockPos p){}
                },new Random(0),1,2,false,true,true);
                var blocks=new LiveBlockUpdates(play,n->REG.blockStates().decode(new StringTag(n)),fluids,512);ref[0]=blocks;
                var vibrations=new LiveSavedVibrations(level,play,blocks);vibrations.feedback((from,sensor,ticks)->{particles.incrementAndGet();eq(sensor.equals(LID)||pair&&sensor.equals(SHRIEKER),true);return true;});
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                List<String> nativeRows;
                try(var in=Objects.requireNonNull(StockItemBounceEventOwnerTest.class.getResourceAsStream("stock-item-bounce-event-source.tsv"))){
                    nativeRows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
                }
                List<Long> friction=nativeSlots(nativeRows.get(3));eq(nativeSlots(nativeRows.get(4)),friction);
                var accepted=new AtomicReference<CompoundTag>();
                physics.farmlandDraw(()->{throw new AssertionError("slime does not draw farmland");});
                physics.nativeBouncePosts(event->{
                    eq(event.source(),ID);eq(event.feet(),LANDED);eq(listener(play),EMPTY);
                    eq(slots(level),friction);order.add("bounce");vibrations.postItemBounce(event);
                    accepted.set(listener(play));eq(slots(level),friction);
                });
                physics.nativeGroundPosts(event->{
                    eq(event.source(),ID);eq(event.feet(),LANDED);if(slime)eq(listener(play),accepted.get());
                    else eq(listener(play),EMPTY);
                    if(!pair)eq(slots(level),friction);order.add("hit_ground");vibrations.postBodyGround(event);
                    if(slime)eq(listener(play),accepted.get()); // equal distance/frequency keeps first
                    if(!pair)eq(slots(level),friction);
                });
                var entities=new LiveItemEntities(physics,disk,new AtomicInteger(2)::incrementAndGet,()->ID);
                entities.activate(COL);
                if(quiet)vibrations.productionArrowSources(entities,Set.of());
                else vibrations.arrowSources(entities,mode.equals("pickup-owner-only")?Set.of(PICKUP_OWNER):online?Set.of(PLAYER):Set.of());
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)eq(level.blocksTicking(new ChunkPos(x,z)),true);
                level.clearResidentReadSlots();
                if(fresh){
                    var stack=new Stack(StockItemData.id("minecraft:apple"),1,List.of());
                    entities.drop(PLAYER,stack,new Vec3(8.5,65.36,8.5),new Vec3(0,-.2,0),8).orElseThrow();
                    entities.tick(List.of(COL),0,2);eq(order,List.of());
                }
                entities.tick(List.of(COL),1,2);eq(order,dampened?List.of():slime?List.of("bounce","hit_ground"):List.of("hit_ground"));
                if(!gone){var live=entities.views().getFirst();eq(live.position(),LANDED);eq(live.onGround(),true);}
                else eq(entities.views(),List.of());
                if(dampened){
                    eq(slots(level),friction);eq(listener(play),EMPTY);eq(shrieks.get(),0);eq(particles.get(),0);
                    entities.flush(1,()->{});eq(store.read(COL).orElseThrow().tag().children().get("block_entities"),new ListTag(10,List.of(play.blockEntity(LID).orElseThrow(),play.blockEntity(SHRIEKER).orElseThrow())));
                    return;
                }
                if(pair&&!quiet&&(!owned||!online)){eq(listener(play),EMPTY);eq(shrieks.get(),0);return;}
                var nativeBody=nativeRows.get(5).split(" ");
                if(slime&&!gone)eq(bits(entities.views().getFirst().velocity().y()),Long.parseUnsignedLong(nativeBody[1]));
                entities.flush(1,()->{});
                var c=(CompoundTag)listener(play).children().get("selector");var event=(CompoundTag)c.children().get("event");
                eq(event.children().get("game_event"),new StringTag(slime?"minecraft:bounce":"minecraft:hit_ground"));
                eq(event.children().get("source"),LiveItemEntities.uuidTag(ID));
                eq(event.children().get("pos"),vec(LANDED));
                var nativeResult=nativeRows.get(6).split(" ");
                float distance=Float.intBitsToFloat(Integer.parseUnsignedInt(nativeResult[0]));
                eq(event.children().get("distance"),new FloatTag(distance));
                eq(c.children().get("tick"),new LongTag(0));
                if(gone)eq(disk.read(COL).entities(),List.of());
                else eq(((DoubleTag)disk.read(COL).entities().getFirst().children().get("fall_distance")).value(),0.0);
                var saved=store.read(COL).orElseThrow().tag().children().get("block_entities");
                eq(((CompoundTag)((ListTag)saved).elements().getFirst()).children().get("listener"),listener(play));
                // Actual saved sensor ticks the carried vibration and activates once.
                for(int t=1;t<=(int)distance;t++){age.set(t);vibrations.tick(Set.of(LID.chunk()));}
                eq(play.state(LID).orElseThrow(),sensor("active",Integer.parseInt(nativeResult[1])));
                eq(listener(play),EMPTY);eq(play.blockEntity(LID).orElseThrow().children().get("last_vibration_frequency"),new IntTag(2));
                if(pair&&quiet){
                    for(int t=(int)distance+1;t<=(int)distance+2;t++){age.set(t);vibrations.tick(Set.of(LID.chunk()));}
                    eq(shrieks.get(),0);eq(play.state(SHRIEKER).orElseThrow(),shrieker(false));
                    var row=play.blockEntity(SHRIEKER).orElseThrow();eq(row.children().get("listener"),EMPTY);eq(row.children().get("warning_level"),new IntTag(3));
                    eq(((ListTag)store.read(COL).orElseThrow().tag().children().get("block_entities")).elements().get(1),row);
                }else if(pair){
                    var row=play.blockEntity(SHRIEKER).orElseThrow();
                    var target=(CompoundTag)row.children().get("listener");
                    var selector=(CompoundTag)target.children().get("selector");
                    var next=(CompoundTag)selector.children().get("event");
                    eq(next.children().get("source"),LiveItemEntities.uuidTag(ID));eq(next.children().containsKey("projectile_owner"),false);
                    eq(next.children().get("game_event"),new StringTag("minecraft:sculk_sensor_tendrils_clicking"));
                    eq(next.children().get("pos"),vec(new Vec3(11.5,65.5,8.5)));eq(next.children().get("distance"),new FloatTag(2));
                    eq(selector.children().get("tick"),new LongTag((int)distance));eq(shrieks.get(),0);
                    for(int t=(int)distance+1;t<=(int)distance+2;t++){age.set(t);vibrations.tick(Set.of(LID.chunk()));}
                    eq(shrieks.get(),1);eq(play.state(SHRIEKER).orElseThrow(),shrieker(true));
                    eq(play.blockEntity(SHRIEKER).orElseThrow().children().get("warning_level"),new IntTag(0));
                    var cold=store.read(COL).orElseThrow();
                    eq(((ListTag)cold.tag().children().get("block_entities")).elements().get(1),play.blockEntity(SHRIEKER).orElseThrow());
                    eq(SavedChunkFeed.decodeStock(cold,BOUNDS).world().block(13,65,8),shrieker(true));
                }
                if(particles.get()==0)throw new AssertionError("missing physical receiver feedback");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        for(var mode:List.of("isolated","stone","bounce","expired","unowned","offline","fresh","pickup","pickup-owner-only",
                "headless-unowned","headless-stone","headless-offline","dampened:white_wool","dampened:black_carpet","dampened:light_gray_wool_slab","dampened:orange_wool_stairs"))run(mode);
        int checked=0;
        for(String dye:"white orange magenta light_blue yellow lime pink gray light_gray cyan purple blue brown green red black".split(" "))
            for(String suffix:List.of("_wool","_carpet","_wool_slab","_wool_stairs")){
                eq(StockSavedItemConstructor.dampens(new CompoundTag(Map.of("id",new StringTag("minecraft:"+dye+suffix)))),true);checked++;
            }
        eq(checked,64);for(String id:List.of("apple","stone","white_concrete","white_cushion","black_bed","string"))
            eq(StockSavedItemConstructor.dampens(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id)))),false);
        System.out.println("16 physical item landing scenes: pickup lock distinct from thrower, complete headless pair sensor-only, four dampened physical posts preserve cache/signed motion, all 64 stock tag IDs, cold Anvil");
    }
}
