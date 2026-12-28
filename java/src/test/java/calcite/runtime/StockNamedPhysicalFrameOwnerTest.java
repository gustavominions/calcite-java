package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Source-native #1791 framed_map: add_named is after each real frame and
 * recipient pass. A canonical saved physical explorer stack is the source. */
public final class StockNamedPhysicalFrameOwnerTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final byte[] COLORS=new byte[128*128];
    private static final String TYPE="minecraft:mansion";
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*17+3);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void seed(Path file,String dim,boolean tracking)throws Exception{
        var data=new StockMapScaling.MapData(dim,0,0,0,tracking,false,true,new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null));
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data.packedData()))))));
    }
    private static Stack map(int id,int keyCount,double x,double z){
        var patches=new ArrayList<Change>();patches.add(new Change(Component.MAP_ID,new NumberValue(id)));
        if(keyCount>0){
            var marks=new LinkedHashMap<String,StockItemOrnaments.Mark>();
            marks.put("+",new StockItemOrnaments.Mark(TYPE,x,z,180));
            if(keyCount>1)marks.put("other",new StockItemOrnaments.Mark(TYPE,3,7,90));
            patches.add(new Change(Component.MAP_DECORATIONS,new StockItemOrnaments.MapMarks(marks)));
        }
        return new Stack(StockItemData.id("minecraft:woodland_mansion_map"),3,patches);
    }
    private static CompoundTag frame(int id,int x,int z,Stack stack)throws Exception{
        var components=new LinkedHashMap<String,Tag>();
        for(var change:stack.patch()){
            if(change.component()==Component.MAP_ID)components.put("minecraft:map_id",new IntTag(((NumberValue)change.value()).value()));
            else if(change.component()==Component.MAP_DECORATIONS)components.put("minecraft:map_decorations",((StockItemOrnaments.MapMarks)change.value()).saved());
        }
        var saved=new CompoundTag(Map.of("id",new StringTag(StockItemData.name(stack.item())),"count",new IntTag(stack.count()),"components",new CompoundTag(components)));
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item_frame"),
                "UUID",LiveItemEntities.uuidTag(new UUID(1791,id)),
                "Pos",new ListTag(6,List.of(new DoubleTag(x+.5),new DoubleTag(64.5),new DoubleTag(z+.5))),
                "block_pos",new IntArrayTag(new int[]{x,64,z}),"Facing",new ByteTag((byte)4),
                "Fixed",new ByteTag((byte)1),"Item",saved));
    }
    private static final class Peer implements AutoCloseable{
        final List<byte[]> packets=new ArrayList<>();
        final StockLockedMapDelivery.Carrier carrier;
        Peer(StockMapScaling maps,String name,String dim)throws Exception{
            var inv=new StockPlayInventoryOwner(null,0,()->true);
            carrier=maps.carrier(inv,()->true,()->new StockLockedMapDelivery.Pose(name,dim,600,600,0,false,OptionalLong.of(5)));
            try{carrier.tick(out->{packets.addAll(out);return true;});}catch(Exception e){throw new AssertionError(e);}
        }
        void clear(){packets.clear();}
        public void close(){carrier.close();}
    }
    private static int rotation(String dim,long time,int ordinary){
        if(!dim.equals("minecraft:the_nether"))return ordinary;
        int step=(int)(time/10L);return ((step*step*34187121+step*121)>>15)&15;
    }
    private static PlayMapPackets.Decoration marker(int kind,int x,int z,int yaw){
        return new PlayMapPackets.Decoration(kind,(byte)x,(byte)z,(byte)yaw,Optional.empty());
    }
    private static void firstFull(Peer peer,String dim,long time)throws Exception{
        eq(peer.packets.size(),2);
        var first=PlayMapPackets.decode(peer.packets.get(0));var second=PlayMapPackets.decode(peer.packets.get(1));
        eq(first.mapId(),7);eq(second.mapId(),8);
        var target=marker(StockItemOrnaments.mapMarkTypeId(TYPE),20,24,rotation(dim,time,8));
        eq(first.decorations().orElseThrow(),List.of(marker(1,8,8,rotation(dim,time,4)),target));
        eq(second.decorations().orElseThrow(),List.of(target));
        var raster=new PlayMapPackets.ColorPatch(0,0,128,128,COLORS);
        eq(first.patch().orElseThrow(),raster);eq(second.patch().orElseThrow(),raster);
        // Exact raw initial packets including named marker ordering.
        eq(Arrays.equals(peer.packets.get(0),new PlayMapPackets.Update(7,(byte)0,true,Optional.of(first.decorations().orElseThrow()),Optional.of(raster)).encode()),true);
        eq(Arrays.equals(peer.packets.get(1),new PlayMapPackets.Update(8,(byte)0,true,Optional.of(second.decorations().orElseThrow()),Optional.of(raster)).encode()),true);
        peer.clear();
    }
    private static void exercise(Path root,String dim)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=Files.createDirectories(root.resolve("data/minecraft/maps"));
        seed(folder.resolve("7.dat"),dim,true);seed(folder.resolve("8.dat"),dim,false);
        var raw7=Files.readAllBytes(folder.resolve("7.dat"));var raw8=Files.readAllBytes(folder.resolve("8.dat"));
        var rows=List.of(frame(1,4,4,map(7,1,10,12)),frame(2,8,4,map(7,1,-10,-12)),
                frame(3,12,4,map(7,0,0,0)),frame(4,4,8,map(8,1,10,12)),frame(5,8,8,map(8,0,0,0)),
                frame(6,12,8,map(8,2,99,99)));
        var disk=new ItemEntityAnvil(Files.createDirectories(root.resolve("physical-entities")));
        disk.initializeIfAbsent(CENTER,rows,1,()->{});var before=disk.read(CENTER);
        long time=123456789L;
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();
            var ids=new AtomicInteger(100);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),disk,ids::incrementAndGet,()->{throw new AssertionError("physical saved UUID");});
            maps.bindPhysicalFrames(owner,dim);owner.activate(CENTER);eq(ids.get(),105);
            try(var a=new Peer(maps,"near",dim);var b=new Peer(maps,"far",dim);var different=new Peer(maps,"other",dim.equals("minecraft:overworld")?"minecraft:the_nether":"minecraft:overworld")){
                // A named stack lacking the registered physical receipt does not
                // acquire a recipient even through the old direct callback.
                maps.tickFixedFrame(dim,new Stack(map(8,1,99,99).item(),1,map(8,1,99,99).patch()));
                eq(a.packets.size(),0);eq(b.packets.size(),0);
                owner.tick(List.of(CENTER),Map.of(CENTER,1L),time,2);
                firstFull(a,dim,time);firstFull(b,dim,time);eq(different.packets.size(),0);
                for(int i=1;i<=30;i++)owner.tick(List.of(CENTER),Map.of(CENTER,1L),time+i,2);
                for(var peer:List.of(a,b)){
                    // The second named frame cannot replace '+'; ordinary
                    // same-ID frames continue native due dirty cadence.
                    var updates=peer.packets.stream().map(p->{try{return PlayMapPackets.decode(p);}catch(Exception e){throw new AssertionError(e);}}).toList();
                    if(updates.isEmpty())throw new AssertionError("no subsequent dirty delta");
                    for(var update:updates)if(update.decorations().isPresent()){
                        var names=update.decorations().orElseThrow().stream().filter(m->m.type()==StockItemOrnaments.mapMarkTypeId(TYPE)).toList();
                        eq(names.size(),1);eq(names.getFirst().x(),(byte)20);eq(names.getFirst().y(),(byte)24);
                    }
                    peer.clear();
                }
                eq(different.packets.size(),0);
                eq(maps.snapshot(7).frameEntity(new BlockPos(4,64,4)),101);
                eq(maps.snapshot(7).frameEntity(new BlockPos(8,64,4)),102);
                eq(maps.snapshot(7).frameEntity(new BlockPos(12,64,4)),103);
                eq(Arrays.equals(Files.readAllBytes(folder.resolve("7.dat")),raw7),true);
                eq(Arrays.equals(Files.readAllBytes(folder.resolve("8.dat")),raw8),true);
                world.checkpointStockMapFrames();
                owner.unload(CENTER);
                eq(disk.read(CENTER).digest(),before.digest());
            }
        }
        eq(Arrays.equals(Files.readAllBytes(folder.resolve("8.dat")),raw8),true);
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();
            eq(maps.snapshot(7).frameEntity(new BlockPos(12,64,4)),103);
            eq(disk.read(CENTER).entities(),before.entities());
            var ids=new AtomicInteger(200);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),disk,ids::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(owner,dim);owner.activate(CENTER);eq(ids.get(),205);
            try(var peer=new Peer(maps,"cold",dim)){
                owner.tick(List.of(CENTER),Map.of(CENTER,2L),time+40,2);
                eq(peer.packets.size(),2);
                var tracked=PlayMapPackets.decode(peer.packets.getFirst());var untracked=PlayMapPackets.decode(peer.packets.getLast());
                eq(tracked.mapId(),7);eq(untracked.mapId(),8);
                var target=marker(StockItemOrnaments.mapMarkTypeId(TYPE),20,24,rotation(dim,time+40,8));
                eq(tracked.decorations().orElseThrow().size(),4);
                eq(tracked.decorations().orElseThrow().getLast(),target);
                eq(untracked.decorations().orElseThrow(),List.of(target));
                eq(maps.snapshot(7).frameEntity(new BlockPos(4,64,4)),201);
            }
            owner.unload(CENTER);
        }
    }
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("stock-named-frame");
        try{
            exercise(Files.createDirectory(temp.resolve("overworld")),"minecraft:overworld");
            exercise(Files.createDirectory(temp.resolve("nether")),"minecraft:the_nether");
            exercise(Files.createDirectory(temp.resolve("end")),"minecraft:the_end");
            System.out.println("named physical fixed frames: first-key wins, exact map packets, native Nether due time, same-dimension recipients, mixed frame cadence and cold maps");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
