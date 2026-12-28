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

public final class StockRocketPistonPushOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos LID=new BlockPos(8,66,8),FLOOR=new BlockPos(8,64,8);
    private static final UUID ID=new UUID(3046,1);
    private static final Vec3 BEFORE=new Vec3(8.6,65.96,8.5),ZERO=new Vec3(0,0,0),LANDED=new Vec3(8.6,65.9375,8.5);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int state(String name,String key,String value){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(Map.of(key,new StringTag(value))))));
    }
    private static CompoundTag rocket(){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:firework_rocket"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(BEFORE));f.put("Motion",vec(ZERO));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Life",new IntTag(1));f.put("LifeTime",new IntTag(30));
        f.put("FireworksItem",new CompoundTag(Map.of("id",new StringTag("minecraft:firework_rocket"),"count",new IntTag(1))));
        f.put("fall_distance",new DoubleTag(4));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    private static CompoundTag item(int id,double z)throws Exception{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3046,id)));
        f.put("Pos",vec(new Vec3(7.95,65.96,z)));f.put("Motion",vec(ZERO));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)10));f.put("PickupDelay",new ShortTag((short)8));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
        f.put("fall_distance",new DoubleTag(2));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;Store(Path dir)throws IOException{this.dir=Files.createDirectories(dir);}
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
                    lid.set(8,1,8,state("farmland","moisture","7"));
                    lid.set(7,1,8,state("farmland","moisture","7"));
                    lid.set(8,2,8,REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:moving_piston"),"properties",new CompoundTag(Map.of("facing",new StringTag("down"),"type",new StringTag("normal")))))));

                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(lid.kind(),REG.blockStates(),lid));
                    f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                    f.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:piston"),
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
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-rocket-piston-push");
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,List.of(item(2,8.2),rocket(),item(3,8.8)),0,()->{});
            var store=new Store(root.resolve("region"));
            var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var age=new AtomicLong();
            try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},
                    new Immediate(),true,TICKS,()->0L,BOUNDS);var keep=level.holdSpawn(COL);var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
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
                var events=new ArrayList<String>();var duringDraw=new AtomicReference<LiveItemEntities>();
                physics.farmlandDraw(()->{
                    var owner=duringDraw.get();int items=(int)owner.views().stream().filter(v->v.position().y()==65.9375).count();
                    boolean orb=owner.fireworkViews().getFirst().position().y()==65.9375;
                    events.add(items+":"+orb);
                });
                var entities=new LiveItemEntities(physics,disk,new AtomicInteger(2)::incrementAndGet,UUID::randomUUID);
                var blocks=new LiveBlockUpdates(play,n->REG.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                blocks.pistonBodyPush(entities::pushNativePiston);duringDraw.set(entities);
                entities.activate(COL);eq(entities.fireworkViews().size(),1);eq(entities.views().size(),2);
                var piston=ResidentPistonShape.read(play.blockEntity(LID).orElseThrow());
                eq(piston.progress(),.5F);
                List<String> sourceRows;
                try(var in=Objects.requireNonNull(StockRocketPistonPushOwnerTest.class.getResourceAsStream("stock-rocket-piston-push-source.tsv"))){
                    sourceRows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
                }
                var row=sourceRows.get(1).split(" ");
                var kind=blocks.blockKind(level.block(LID).orElseThrow());
                blocks.tick(kind,LID);
                for(var hit:entities.fireworkViews()){eq(hit.position().y(),LANDED.y());eq(bits(hit.position().y()-BEFORE.y()),Long.parseUnsignedLong(row[2]));}
                eq(events,List.of("1:false","1:true","2:true"));eq(ResidentPistonShape.read(play.blockEntity(LID).orElseThrow()).progress(),1F);
                for(var hit:entities.views()){eq(hit.position().y(),65.9375);eq(hit.onGround(),true);eq(bits(hit.position().y()-65.96),Long.parseUnsignedLong(sourceRows.getFirst().split(" ")[2]));}
                entities.flush(8,()->{});
                for(var tag:disk.read(COL).entities()){
                    eq(bits(((DoubleTag)tag.children().get("fall_distance")).value()),Long.parseUnsignedLong(row[4]));
                    if(tag.children().get("id").equals(new StringTag("minecraft:firework_rocket"))){
                        eq(tag.children().get("LifeTime"),new IntTag(30));eq(tag.children().get("FireworksItem"),rocket().children().get("FireworksItem"));
                    }
                }
                blocks.tick(kind,LID);
                eq(level.block(LID).orElseThrow(),REG.blockStates().decode(new StringTag("minecraft:stone")));
                entities.tick(List.of(COL),9,2);eq(events,List.of("1:false","1:true","2:true"));
                entities.flush(9,()->{});
                for(var tag:disk.read(COL).entities()){
                    eq(bits(((DoubleTag)tag.children().get("fall_distance")).value()),Long.parseUnsignedLong(row[4]));
                    if(tag.children().get("id").equals(new StringTag("minecraft:firework_rocket"))){
                        eq(tag.children().get("LifeTime"),new IntTag(30));eq(tag.children().get("FireworksItem"),rocket().children().get("FireworksItem"));
                    }
                }

            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("mixed actual piston item→rocket→item immediate landing order, physical free rocket retains lifetime and stack, next own flight no duplicate");
    }
}
