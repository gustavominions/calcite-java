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

public final class StockSmallFireballPushOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos PISTON=new BlockPos(8,66,8),LID=new BlockPos(8,67,8);
    private static final UUID ID=new UUID(3046,1);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int state(String name,String key,String value){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(Map.of(key,new StringTag(value))))));
    }
    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final boolean farmland,byLid;Store(Path dir,boolean farmland,boolean byLid)throws IOException{this.dir=Files.createDirectories(dir);this.farmland=farmland;this.byLid=byLid;}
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
                    lid.set(8,1,8,farmland?state("farmland","moisture","0"):REG.blockStates().decode(new StringTag("minecraft:stone")));
                    lid.set(7,1,8,farmland?state("farmland","moisture","0"):REG.blockStates().decode(new StringTag("minecraft:stone")));
                    if(byLid)lid.set(8,3,8,state("shulker_box","facing","down"));else lid.set(8,2,8,REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:moving_piston"),"properties",new CompoundTag(Map.of("facing",new StringTag("down"),"type",new StringTag("normal")))))));

                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(lid.kind(),REG.blockStates(),lid));
                    f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                    if(byLid)f.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:shulker_box"),"x",new IntTag(8),"y",new IntTag(67),"z",new IntTag(8))))));
                    else f.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:piston"),
                            "x",new IntTag(8),"y",new IntTag(66),"z",new IntTag(8),
                            "blockState",new CompoundTag(Map.of("Name",new StringTag("minecraft:stone"))),
                            "facing",new IntTag(0),"progress",new FloatTag(0.5F),"extending",new ByteTag((byte)1),"source",new ByteTag((byte)0))))));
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
    private static CompoundTag small_fireball(Vec3 before)throws IOException{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:small_fireball"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(before));f.put("Motion",vec(ZERO));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("HasBeenShot",new ByteTag((byte)1));f.put("LeftOwner",new ByteTag((byte)1));
        f.put("acceleration_power",new DoubleTag(.1));
        f.put("fall_distance",new DoubleTag(4));f.put("Fire",new ShortTag((short)20));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));return new CompoundTag(f);
    }
    private static CompoundTag loose(int id,double z)throws IOException{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3046,id)));
        f.put("Pos",vec(new Vec3(7.95,65.96,z)));f.put("Motion",vec(ZERO));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)10));f.put("PickupDelay",new ShortTag((short)8));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:stone"),1,List.of())));
        f.put("fall_distance",new DoubleTag(2));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));return new CompoundTag(f);
    }
    private static void run(String[] row,String[] mixed)throws Exception{
        boolean farmland=Boolean.parseBoolean(row[0]),byLid=Boolean.parseBoolean(row[1]),cold=Boolean.parseBoolean(row[2]);
        var before=new Vec3(8.6,Double.longBitsToDouble(Long.parseUnsignedLong(row[3])),8.5);
        var landed=new Vec3(8.6,Double.longBitsToDouble(Long.parseUnsignedLong(row[4])),8.5);
        var root=Files.createTempDirectory("stock-small-fireball-push");
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,mixed==null?List.of(small_fireball(before)):List.of(loose(2,8.2),small_fireball(before),loose(3,8.8)),0,()->{});
            var store=new Store(root.resolve("region"),farmland,byLid);
            var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var age=new AtomicLong();
            try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},
                    new Immediate(),true,TICKS,()->0L,BOUNDS);var keep=level.holdSpawn(COL);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))));
                StockLocalBlockCommandOwnerTest.load(level,COL);level.promoteWaitingBodies();level.settleBetweenTicks();
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});wref[0]=play;play.bind(sim);
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int n){throw new AssertionError();}
                    public void sound(BlockPos p,String key){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                var events=new ArrayList<LiveItemPhysics.GroundLanding>();var calls=new ArrayList<String>();
                var rng=new WorldgenRandom.Legacy(3046);
                physics.farmlandDraw(()->{rng.nextFloat();calls.add("draw");});
                physics.nativeGroundPosts(event->{if(mixed==null)eq(event.source(),ID);eq(event.event(),"minecraft:hit_ground");
                    eq(event.height(),event.source().equals(ID)?.3125F:.25F);
                    eq(event.supportState(),farmland?state("farmland","moisture","0"):REG.blockStates().decode(new StringTag("minecraft:stone")));
                    events.add(event);calls.add("post");});
                var nextId=new AtomicInteger(2);
                var entities=new LiveItemEntities(physics,disk,nextId::incrementAndGet,UUID::randomUUID);
                var blocks=new LiveBlockUpdates(play,n->REG.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                blocks.pistonBodyPush(entities::pushNativePiston);play.lids.bodyPush(entities::pushNativeLid);
                if(byLid){
                    var menu=new StockPlayInventoryOwner(null,0,()->true);
                    eq(menu.openStorage(play,List.of(LID),StockStorageMenu.Kind.SHULKER,()->true,ignored->{}),true);
                    for(int tick=1;tick<=3;tick++)play.lids.tick(Set.of(LID.chunk()));
                }
                entities.activate(COL);eq(entities.blazeFireballViews().size(),1);eq(entities.blazeFireballViews().getFirst().position(),before);
                eq(rng.rawSeed(),Long.parseLong(row[12]));
                if(byLid){for(int tick=4;tick<=10;tick++)play.lids.tick(Set.of(LID.chunk()));}
                else {var kind=blocks.blockKind(level.block(PISTON).orElseThrow());blocks.tick(kind,PISTON);}
                var pushed=entities.blazeFireballViews().getFirst();eq(pushed.position(),landed);
                eq(bits(pushed.velocity().x()),Long.parseUnsignedLong(row[5]));eq(bits(pushed.velocity().y()),Long.parseUnsignedLong(row[6]));eq(bits(pushed.velocity().z()),Long.parseUnsignedLong(row[7]));
                if(mixed!=null){
                    eq(events.stream().map(e->e.source().getLeastSignificantBits()).toList(),List.of(Long.parseLong(mixed[1]),Long.parseLong(mixed[2]),Long.parseLong(mixed[3])));
                    eq(rng.rawSeed(),Long.parseLong(mixed[4]));
                    eq(calls,List.of("draw","post","draw","post","draw","post"));
                    entities.flush(10,()->{});var saved=disk.read(COL).entities();eq(saved.size(),3);
                    for(var physical:saved){eq(physical.children().get("fall_distance"),new DoubleTag(0));eq(physical.children().get("OnGround"),new ByteTag((byte)1));}
                    return;
                }
                eq(events.size(),Integer.parseInt(row[10]));eq(rng.rawSeed(),Long.parseLong(row[13]));
                if(!events.isEmpty())eq(events.getFirst().feet(),landed);
                entities.flush(10,()->{});
                var saved=disk.read(COL).entities().getFirst();
                eq(saved.children().get("fall_distance"),new DoubleTag(Double.longBitsToDouble(Long.parseUnsignedLong(row[8]))));
                eq(saved.children().get("OnGround"),new ByteTag((byte)(Boolean.parseBoolean(row[9])?1:0)));
                eq(saved.children().get("Pos"),vec(landed));eq(saved.children().get("UUID"),LiveItemEntities.uuidTag(ID));
                if(cold){
                    entities.unload(COL);
                    disk=new ItemEntityAnvil(root.resolve("entities"));
                    entities=new LiveItemEntities(physics,disk,nextId::incrementAndGet,UUID::randomUUID);
                    entities.activate(COL);eq(entities.blazeFireballViews().getFirst().position(),landed);
                }
                calls.clear();eq(physics.nativeSmallFireballGrounded(landed,null),true);
                entities.tick(List.of(COL),11,2);
                eq(events.size(),Integer.parseInt(row[10])+Integer.parseInt(row[11]));
                eq(rng.rawSeed(),Long.parseLong(row[14]));
                eq(calls,byLid?(farmland?List.of("draw","post"):List.of("post")):List.of());
                if(byLid)eq(events.getLast().feet(),landed);
                var own=entities.blazeFireballViews().getFirst();
                eq(bits(own.position().y()),Long.parseUnsignedLong(row[15]));
                eq(own.position().x(),landed.x());eq(own.position().z(),landed.z());
                eq(bits(own.velocity().x()),Long.parseUnsignedLong(row[16]));eq(bits(own.velocity().y()),Long.parseUnsignedLong(row[17]));eq(bits(own.velocity().z()),Long.parseUnsignedLong(row[18]));
                entities.flush(11,()->{});
                var after=disk.read(COL).entities().getFirst();
                eq(after.children().get("fall_distance"),new DoubleTag(Double.longBitsToDouble(Long.parseUnsignedLong(row[19]))));
                eq(after.children().get("OnGround"),new ByteTag((byte)(Boolean.parseBoolean(row[20])?1:0)));
                eq(after.children().get("Fire"),new ShortTag(Short.parseShort(row[21])));
                eq(after.children().get("acceleration_power"),new DoubleTag(.1));eq(after.children().get("Pos"),vec(landed));eq(after.children().get("UUID"),LiveItemEntities.uuidTag(ID));
                // Unlike the descending snowball, this stationary actual
                // native projectile must stay and never land repeatedly.
                entities.tick(List.of(COL),12,2);entities.flush(12,()->{});
                eq(rng.rawSeed(),Long.parseLong(row[14]));eq(events.size(),Integer.parseInt(row[10])+Integer.parseInt(row[11]));
                eq(disk.read(COL).entities().getFirst(),after);
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<String> rows;
        try(var in=Objects.requireNonNull(StockSmallFireballPushOwnerTest.class.getResourceAsStream("stock-small-fireball-push-source.tsv"))){rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();}
        for(var row:rows)if(!row.startsWith("mixed "))run(row.split(" "),null);
        run(rows.get(4).split(" "),rows.getLast().split(" "));
        System.out.println("8 actual native .3125 small fireball floor/piston/lid/cold rows: deferred/immediate landing, exact level RNG, retained physical Fire/accel and no duplicate; native mixed immediate order item→fireball→item");
    }
}
