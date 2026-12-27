package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Test-only physical fixed-frame owner that produces two real map-only rescue cuts. */
public final class StockTimedMapFrameFixture {
    private static final String OVER="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final List<Integer> IDS=List.of(7,8,9);
    private static final String MAPS="data/minecraft/maps/";
    private StockTimedMapFrameFixture(){}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static int x(int id){return 4+id-7;}
    public static Path path(Path world,int id){return world.resolve(MAPS+id+".dat");}
    private static CompoundTag row(int id){
        int x=x(id);
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item_frame"),
                "UUID",LiveItemEntities.uuidTag(new UUID(1838,id)),
                "Pos",new ListTag(6,List.of(new DoubleTag(x+.5),new DoubleTag(64.5),new DoubleTag(4.5))),
                "block_pos",new IntArrayTag(new int[]{x,64,4}),"Facing",new ByteTag((byte)4),
                "Fixed",new ByteTag((byte)1),"Item",new CompoundTag(Map.of(
                        "id",new StringTag("minecraft:filled_map"),"count",new IntTag(1),
                        "components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(id)))))));
    }
    private static byte[] image(StockMapScaling.MapData data)throws IOException{
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data.packedData())))));
    }
    private static Map<Integer,byte[]> bodies(Path world)throws IOException{
        var found=new LinkedHashMap<Integer,byte[]>();
        for(int id:IDS)found.put(id,Files.readAllBytes(path(world,id)));
        return Collections.unmodifiableMap(found);
    }
    public record Cuts(Map<Integer,byte[]> first,Map<Integer,byte[]> last,byte[] entities){}
    public static Cuts produce(Path world,Path logs)throws Exception{
        Files.createDirectories(world.resolve(MAPS));
        for(int id:IDS){
            byte[] raster=new byte[128*128];for(int i=0;i<raster.length;i++)raster[i]=(byte)(73*i+id);
            var frames=new ListTag(10,List.of(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{x(id),64,4}),
                    "rotation",new IntTag(180),"entity_id",new IntTag(90+id)))));
            var data=new StockMapScaling.MapData(OVER,64,64,id-7,true,false,true,
                    new StockMapScaling.SavedContents(new ByteArrayTag(raster),null,frames,null));
            Files.write(path(world,id),image(data));
        }
        var entities=Files.createDirectories(world.resolve("dimensions/minecraft/overworld/entities"));
        var store=new ItemEntityAnvil(entities);
        store.initializeIfAbsent(CENTER,IDS.stream().map(StockTimedMapFrameFixture::row).toList(),1,()->{});
        byte[] originalEntities=Files.readAllBytes(entities.resolve(CENTER.regionFilename()));
        var source=store.read(CENTER);
        Map<Integer,byte[]> first,last;
        try(var saved=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var maps=saved.stockMapScaling();
            var inventory=new StockPlayInventoryOwner(null,0,()->true);
            var pose=new StockLockedMapDelivery.Pose("fixture",OVER,4,4,0,false,OptionalLong.of(0));
            try(var recipient=maps.carrier(inventory,()->true,()->pose)){
                recipient.tick(group->true); // register an actual current packet sink
                var allocator=new AtomicInteger(100);
                var holder=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,allocator::incrementAndGet,
                        ()->{throw new AssertionError("unexpected fresh identity");});
                holder.bindFixedMapReceipts((id,at)->maps.fixedFrameMapEligible(id,OVER,at),
                        frame->maps.tickFixedFrame(OVER,frame),maps::notePhysicalMapFrame);
                holder.activate(CENTER);
                check(allocator.get()==103,"first physical frame holders absent");
                new FixedFrameTracker().refresh(holder,new Vec3(4,64,4),2,CENTER::equals,CENTER::equals);
                holder.tick(List.of(),Map.of(CENTER,1L),0,2);
                saved.rescueTick(11);saved.checkpointStockMapFrames();first=bodies(world);
                holder.tick(List.of(),Map.of(),51,2);holder.unload(CENTER);
                holder.activate(CENTER);
                check(allocator.get()==106,"second physical frame holders absent");
                holder.tick(List.of(),Map.of(CENTER,2L),52,2);
                holder.unload(CENTER);saved.rescueTick(52);saved.checkpointStockMapFrames();last=bodies(world);
                for(int id:IDS){
                    check(!Arrays.equals(first.get(id),last.get(id)),"second real frame save missing "+id);
                    var map=maps.snapshot(id);
                    var frame=(CompoundTag)((ListTag)map.contents().frames()).elements().getFirst();
                    check(((IntTag)frame.children().get("entity_id")).value()>=104,"not physical second frame "+id);
                }
                check(store.read(CENTER).digest().equals(source.digest())&&store.read(CENTER).entities().equals(source.entities()),
                        "frame-only map checkpoint changed entity sidecar");
            }
        }
        check(Arrays.equals(originalEntities,Files.readAllBytes(entities.resolve(CENTER.regionFilename()))),"physical frame sidecar changed");
        return new Cuts(first,last,originalEntities);
    }
}
