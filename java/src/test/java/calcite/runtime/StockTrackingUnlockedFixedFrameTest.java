package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Actual tracking frames on unlocked maps, only while physical drawing is impossible. */
public final class StockTrackingUnlockedFixedFrameTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final byte[] COLORS=new byte[16384];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static BlockPos at(int id){return new BlockPos(id-5,64,3);}
    private static ListTag row(int id,int entity,int rotation){
        var a=at(id);
        return new ListTag(10,List.of(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{a.x(),a.y(),a.z()}),
                "entity_id",new IntTag(entity),"rotation",new IntTag(rotation)))));
    }
    private static void mapFile(Path file,int id,boolean empty)throws IOException{
        var source=new StockMapScaling.MapData(OVER,0,0,1,true,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,empty?null:row(id,91+id,0),null));
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",source.packedData()))))));
    }
    private static CompoundTag frame(int id){
        var a=at(id);
        return new CompoundTag(Map.of(
                "id",new StringTag("minecraft:item_frame"),"UUID",LiveItemEntities.uuidTag(new UUID(713,id)),
                "Pos",new ListTag(6,List.of(new DoubleTag(a.x()+.5),new DoubleTag(a.y()+.5),new DoubleTag(a.z()+.5))),
                "block_pos",new IntArrayTag(new int[]{a.x(),a.y(),a.z()}),"Facing",new ByteTag((byte)4),
                "Fixed",new ByteTag((byte)1),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),
                    "count",new IntTag(1),"components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(id)))))));
    }
    private static Stack map(int id){
        return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));
    }
    private static StockPlayInventoryOwner holding(int map)throws Exception{
        var inv=new StockPlayInventoryOwner(null,0,()->true);
        inv.inventory().setSlot(0,0,map(map));
        return inv;
    }
    private static StockLockedMapDelivery.Pose pose(String name,String dim,double x){
        return new StockLockedMapDelivery.Pose(name,dim,x,x,0,false,OptionalLong.of(0));
    }
    private static final class Peer implements AutoCloseable{
        final StockPlayInventoryOwner inventory;
        final StockLockedMapDelivery.Carrier carrier;
        final ArrayList<byte[]> out=new ArrayList<>();
        Peer(StockMapScaling maps,String name,String dim,double x)throws Exception{
            inventory=new StockPlayInventoryOwner(null,0,()->true);
            carrier=maps.carrier(inventory,()->true,()->pose(name,dim,x));
            carrier.tick(group->{out.addAll(group);return true;});
        }
        public void close(){carrier.close();}
    }
    private static void exact(Peer p)throws IOException{
        eq(p.out.size(),2);
        for(int id=7;id<=8;id++){
            var expected=new PlayMapPackets.Update(id,(byte)1,false,Optional.of(List.of(
                    new PlayMapPackets.Decoration(1,(byte)at(id).x(),(byte)3,(byte)4,Optional.empty()))),
                    Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,COLORS))).encode();
            eq(Arrays.equals(expected,p.out.get(id-7)),true);
        }
        p.out.clear();
    }
    private static void exercise(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var dir=Files.createDirectories(root.resolve("data/minecraft/maps"));var original=new ArrayList<byte[]>();
        var entities=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        var rows=new ArrayList<CompoundTag>();
        for(int id=7;id<=11;id++){
            var path=dir.resolve(id+".dat");mapFile(path,id,id!=7&&id!=10);original.add(Files.readAllBytes(path));rows.add(frame(id));
        }
        var journal=Files.createDirectory(root.resolveSibling("unlocked-frame-rescue"));
        entities.initializeIfAbsent(CENTER,rows,1,()->{});var side=entities.read(CENTER);
        var after=new ArrayList<byte[]>();
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=world.stockMapScaling();
            var pose8=new AtomicReference<>(pose("off-level",END,3));
            var pose9=new AtomicReference<>(pose("pending",OVER,800));
            var offhand=new StockPlayInventoryOwner(null,0,()->true);
            offhand.inventory().setWorn(Equipment.OFFHAND,map(10));
            var mainhand=new StockPlayInventoryOwner(null,0,()->true);
            mainhand.inventory().setWorn(Equipment.MAINHAND,map(11));
            try(var clipped=maps.observeFrameDraw(holding(7),()->true,()->pose("clipped",OVER,800));
                var offlevel=maps.observeFrameDraw(holding(8),()->true,pose8::get);
                var pending=maps.observeFrameDraw(holding(9),()->true,pose9::get);
                var blocked=maps.observeFrameDraw(offhand,()->true,()->pose("offhand",OVER,2));
                var unknown=maps.observeFrameDraw(mainhand,()->true,()->pose("mainhand",END,800));
                var near=new Peer(maps,"near",OVER,3);var far=new Peer(maps,"far",OVER,800);
                var other=new Peer(maps,"other",END,3)){
                var ids=new AtomicInteger(100);
                var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),entities,ids::incrementAndGet,()->{throw new AssertionError();});
                maps.bindPhysicalFrames(owner,OVER);
                owner.activate(CENTER);eq(ids.get(),103); // 10/11 denied; 9 temporarily reserved
                var pair=new FixedFrameTracker().refresh(owner,new calcite.game.Vec3(3,64,3),16,CENTER::equals,CENTER::equals);
                eq(pair.size(),12);
                // The possible drawing receipt disappears before the
                // actual due turn. The pending growth must not publish.
                pose9.set(null);
                var listed=Map.of(CENTER,1L);
                owner.tick(List.of(),listed,1,2);
                exact(near);exact(far);eq(other.out.size(),0);
                eq(maps.snapshot(7).contents().frames(),row(7,101,90));
                eq(maps.snapshot(8).contents().frames(),row(8,102,90));
                eq(maps.snapshot(9).contents().frames(),null);
                for(int id=7;id<=11;id++){
                    var data=maps.snapshot(id);eq(data.locked(),false);eq(Arrays.equals(data.contents().colors().value(),COLORS),true);
                    eq(Arrays.equals(Files.readAllBytes(dir.resolve(id+".dat")),original.get(id-7)),true);
                }
                world.rescueTick(1);world.checkpointStockMapFrames();
                for(int id=7;id<=11;id++)after.add(Files.readAllBytes(dir.resolve(id+".dat")));
                // A real receiver equips the first map within the raster.
                // Another guard enters the map's realm. No ordinary map
                // inventory turn has yet occurred; the due frame itself
                // must notice both before it publishes any more bytes.
                near.inventory.inventory().setSlot(0,0,map(7));pose8.set(pose("off-level",OVER,3));
                for(int t=2;t<=11;t++)owner.tick(List.of(CENTER),listed,t,2);
                eq(near.out.size(),0);eq(far.out.size(),0);eq(other.out.size(),0);
                eq(maps.fixedFrameMapEligible(7,OVER,at(7)),false);eq(maps.fixedFrameMapEligible(8,OVER,at(8)),false);
                near.inventory.inventory().setSlot(0,0,null);pose8.set(pose("off-level",END,3));pose9.set(pose("pending",OVER,800));
                for(int t=12;t<=22;t++)owner.tick(List.of(CENTER),listed,t,2);
                owner.unload(CENTER);owner.activate(CENTER);eq(ids.get(),103);
                eq(near.out.size(),0);eq(far.out.size(),0);eq(other.out.size(),0);
                world.rescueTick(22);world.checkpointStockMapFrames();
                for(int id=7;id<=11;id++)eq(Arrays.equals(Files.readAllBytes(dir.resolve(id+".dat")),after.get(id-7)),true);
                owner.unload(CENTER);
            }
        }
        eq(entities.read(CENTER).digest(),side.digest());
        for(int id=7;id<=8;id++)Files.write(dir.resolve(id+".dat"),original.get(id-7));
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=world.stockMapScaling();
            eq(maps.snapshot(7).contents().frames(),row(7,101,90));eq(maps.snapshot(8).contents().frames(),row(8,102,90));
            for(int id=7;id<=11;id++){
                eq(maps.snapshot(id).locked(),false);
                eq(Arrays.equals(after.get(id-7),Files.readAllBytes(dir.resolve(id+".dat"))),true);
                if(id>=9)eq(Arrays.equals(after.get(id-7),original.get(id-7)),true);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-tracking-unlocked-frame");
        try{exercise(root.resolve("positive"));
            System.out.println("unlocked tracking: two actual frame writes / four exact packets; clipped/offlevel accepted, missing receipt, offhand and distinct mainhand refused, later drawing fences whole owner; cold rescue exact");
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
