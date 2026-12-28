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

public final class StockLidItemFallOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos LID=new BlockPos(8,65,8),FLOOR=new BlockPos(8,63,8);
    private static final UUID ID=new UUID(3046,1);
    private static final Vec3 BEFORE=new Vec3(8.5,64.02,8.5),ZERO=new Vec3(0,0,0),LANDED=new Vec3(8.5,63.9375,8.5);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int state(String name,String key,String value){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(Map.of(key,new StringTag(value))))));
    }
    private static CompoundTag item()throws Exception{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(BEFORE));f.put("Motion",vec(ZERO));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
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
                    var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    floor.set(8,15,8,state("farmland","moisture","7"));
                    var lid=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    lid.set(8,1,8,state("shulker_box","facing","down"));
                    doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),REG.blockStates(),floor));
                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(lid.kind(),REG.blockStates(),lid));
                    f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                    f.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:shulker_box"),
                            "x",new IntTag(8),"y",new IntTag(65),"z",new IntTag(8))))));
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
    private static CompoundTag entity(ItemEntityAnvil disk)throws Exception{
        var saved=disk.read(COL).entities();eq(saved.size(),1);return saved.getFirst();
    }
    private static long bits(double d){return Double.doubleToRawLongBits(d);}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-lid-item-fall");
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,List.of(item()),0,()->{});
            var store=new Store(root.resolve("region"));
            try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},
                    new Immediate(),true,TICKS,()->0L,BOUNDS);var keep=level.holdSpawn(COL)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))));
                StockLocalBlockCommandOwnerTest.load(level,COL);level.promoteWaitingBodies();level.settleBetweenTicks();
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int n){throw new AssertionError();}
                    public void sound(BlockPos p,String key){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                var draws=new AtomicInteger();physics.farmlandDraw(draws::incrementAndGet);
                var entities=new LiveItemEntities(physics,disk,new AtomicInteger(2)::incrementAndGet,UUID::randomUUID);
                play.lids.bodyPush(entities::pushNativeLid);
                var menu=new StockPlayInventoryOwner(null,0,()->true);
                eq(menu.openStorage(play,List.of(LID),StockStorageMenu.Kind.SHULKER,()->true,ignored->{}),true);
                var rows=new ArrayList<String[]>();
                try(var in=Objects.requireNonNull(StockLidItemFallOwnerTest.class.getResourceAsStream("stock-lid-item-fall-source.tsv"))){
                    for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList())rows.add(line.split(" "));
                }
                for(int tick=1;tick<=7;tick++){
                    play.lids.tick(Set.of(LID.chunk()));
                    eq(Float.floatToRawIntBits(play.lids.progress(LID)),Integer.parseUnsignedInt(rows.get(tick-1)[3]));
                }
                entities.activate(COL);eq(entities.views().getFirst().position(),BEFORE);
                var r=rows.get(7);float from=Float.intBitsToFloat(Integer.parseUnsignedInt(r[2]));
                float to=Float.intBitsToFloat(Integer.parseUnsignedInt(r[3]));var swept=LiveShulkerLids.sweptLid(level.block(LID).orElseThrow(),LID,from,to);
                eq(bits(swept.minY()),Long.parseUnsignedLong(r[4]));eq(bits(swept.maxY()),Long.parseUnsignedLong(r[5]));
                play.lids.tick(Set.of(LID.chunk()));
                var hit=entities.views().getFirst();eq(hit.position(),LANDED);eq(hit.onGround(),true);eq(draws.get(),0);
                entities.flush(8,()->{});
                eq(entity(disk).children().get("Pos"),vec(LANDED));
                eq(bits(((DoubleTag)entity(disk).children().get("fall_distance")).value()),Long.parseUnsignedLong(rows.get(8)[1]));
                // Entity ID 3 has its fourth movement pass on its first
                // own tick; only now can native Body.land consume the lid.
                entities.tick(List.of(COL),9,2);
                eq(draws.get(),1);eq(entities.views().getFirst().position(),LANDED);
                entities.flush(9,()->{});
                eq(bits(((DoubleTag)entity(disk).children().get("fall_distance")).value()),Long.parseUnsignedLong(rows.get(9)[2]));
                eq(level.block(FLOOR).orElseThrow(),state("farmland","moisture","7"));
                entities.tick(List.of(COL),10,2);eq(draws.get(),1);
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("actual downward shulker menu lid push, exact native strip/progress, physical pending fall after push and one next-own-turn farmland landing draw");
    }
}
