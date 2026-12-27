package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Duplicate physical map rows: index last-value semantics, not live decoration deduplication. */
public final class StockTrackingDuplicateFrameRowsTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos A=new BlockPos(2,64,3),B=new BlockPos(3,64,3),C=new BlockPos(4,64,4);
    private static final byte[] COLORS=new byte[16384];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag banner(BlockPos at,String color,String name){
        var data=new LinkedHashMap<String,Tag>();
        data.put("pos",new IntArrayTag(new int[]{at.x(),at.y(),at.z()}));
        if(color!=null)data.put("color",new StringTag(color));
        data.put("name",new StringTag(name));return new CompoundTag(data);
    }
    private static final BlockPos P=new BlockPos(5,64,9);
    private static final CompoundTag FIRST=banner(P,"blue","early"),LAST=banner(P,"orange","last"),Q=banner(A,null,"at frame");
    private static final ListTag RAW_BANNERS=new ListTag(10,List.of(FIRST,Q,LAST));
    private static final ListTag SAVED_BANNERS=new ListTag(10,List.of(Q,LAST));
    private static CompoundTag frameRow(BlockPos p,int entity,int rotation){
        return new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{p.x(),p.y(),p.z()}),
                "entity_id",new IntTag(entity),"rotation",new IntTag(rotation)));
    }
    private static final ListTag RAW_FRAMES=new ListTag(10,List.of(frameRow(A,90,0),frameRow(C,91,180),frameRow(A,99,180)));
    private static final ListTag SAVED_FRAMES=new ListTag(10,List.of(frameRow(A,101,90),frameRow(C,91,180),frameRow(B,102,270)));
    private static StockMapScaling.MapData data(boolean locked,Tag banners,Tag frames){
        return new StockMapScaling.MapData(OVER,0,0,1,true,false,locked,new StockMapScaling.SavedContents(
                new ByteArrayTag(COLORS),banners,frames,null));
    }
    private static void write(Path path,StockMapScaling.MapData source)throws IOException{
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",source.packedData()))))));
    }
    private static CompoundTag physical(BlockPos a,int facing){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item_frame"),"UUID",LiveItemEntities.uuidTag(new UUID(1067,a.x())),
                "Pos",new ListTag(6,List.of(new DoubleTag(a.x()+.5),new DoubleTag(a.y()+.5),new DoubleTag(a.z()+.5))),
                "block_pos",new IntArrayTag(new int[]{a.x(),a.y(),a.z()}),"Facing",new ByteTag((byte)facing),
                "Fixed",new ByteTag((byte)1),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),"count",new IntTag(1),
                        "components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(7)))))));
    }
    private static PlayMapPackets.Decoration icon(int kind,int x,int z,int yaw,String name){
        return new PlayMapPackets.Decoration(kind,(byte)x,(byte)z,(byte)yaw,
                name==null?Optional.empty():Optional.of(new StringTag(name)));
    }
    private static List<PlayMapPackets.Decoration> live(boolean both){
        // A's earlier runtime decoration id 90 remains in the native
        // decoration list: only the LAST saved index entity 99 is removed.
        var out=new ArrayList<>(List.of(icon(11,5,9,8,"last"),icon(10,2,3,8,"at frame"),
                icon(1,2,3,0,null),icon(1,4,4,8,null),icon(1,2,3,4,null)));
        if(both)out.add(icon(1,3,3,12,null));return out;
    }
    private static List<PlayMapPackets.Decoration> cold(){
        return List.of(icon(10,2,3,8,"at frame"),icon(11,5,9,8,"last"),icon(1,2,3,4,null),
                icon(1,4,4,8,null),icon(1,3,3,12,null));
    }
    private static final class Peer implements AutoCloseable{
        final StockLockedMapDelivery.Carrier carrier;
        final ArrayList<byte[]> out=new ArrayList<>();
        Peer(StockMapScaling maps,String name,String dim,double x,StockPlayInventoryOwner inv)throws Exception{
            carrier=maps.carrier(inv,()->true,()->new StockLockedMapDelivery.Pose(name,dim,x,x,0,false,OptionalLong.of(0)));
            carrier.tick(group->{out.addAll(group);return true;});
        }
        Peer(StockMapScaling maps,String name,String dim,double x)throws Exception{
            this(maps,name,dim,x,new StockPlayInventoryOwner(null,0,()->true));
        }
        public void close(){carrier.close();}
    }
    private static void exact(Peer peer,List<PlayMapPackets.Decoration> expected,boolean locked,boolean first)throws IOException{
        eq(peer.out.size(),1);
        var packet=new PlayMapPackets.Update(7,(byte)1,locked,Optional.of(expected),
                first?Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,COLORS)):Optional.empty()).encode();
        eq(Arrays.equals(packet,peer.out.removeFirst()),true);
    }
    private static void exercise(Path root,boolean locked)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var path=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        write(path,data(locked,RAW_BANNERS,RAW_FRAMES));byte[] original=Files.readAllBytes(path),after;
        var store=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        store.initializeIfAbsent(CENTER,List.of(physical(A,4),physical(B,5)),1,()->{});
        var section=store.read(CENTER);var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-rescue"));
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=world.stockMapScaling();var source=maps.snapshot(7);
            eq(source.frameEntity(A),99);eq(source.replaceFrame(A,99,180)==source,true);
            var changed=source.replaceFrame(A,101,90);
            eq(changed.contents().banners(),SAVED_BANNERS);
            eq(changed.contents().frames(),new ListTag(10,List.of(frameRow(A,101,90),frameRow(C,91,180))));
            eq(source.validFrameReplacement(changed),true);
            eq(source.validFrameReplacement(data(locked,SAVED_BANNERS,
                    new ListTag(10,List.of(frameRow(A,101,90),frameRow(C,100,180))))),false);
            var ids=new AtomicInteger(100);var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,ids::incrementAndGet,
                    ()->{throw new AssertionError();});
            maps.bindPhysicalFrames(owner,OVER);owner.activate(CENTER);eq(ids.get(),102);
            var listed=Map.of(CENTER,1L);
            try(var other=new Peer(maps,"other",END,3)){
                owner.tick(List.of(),listed,0,2);eq(other.out.size(),0);
                world.checkpointStockMapFrames();eq(Arrays.equals(original,Files.readAllBytes(path)),true);
                try(var near=new Peer(maps,"near",OVER,3);var far=new Peer(maps,"far",OVER,800)){
                    for(int t=1;t<=30;t++){
                        owner.tick(List.of(CENTER),listed,t,2);
                        if(t==10){exact(near,live(false),locked,true);exact(far,live(false),locked,true);}
                        else if(t==30){exact(near,live(true),locked,false);exact(far,live(true),locked,false);}
                        else{eq(near.out.size(),0);eq(far.out.size(),0);}
                        eq(other.out.size(),0);
                    }
                    eq(maps.snapshot(7).contents().frames(),SAVED_FRAMES);
                    eq(maps.snapshot(7).contents().banners(),SAVED_BANNERS);
                    eq(Arrays.equals(original,Files.readAllBytes(path)),true);
                    world.rescueTick(30);world.checkpointStockMapFrames();after=Files.readAllBytes(path);
                    owner.unload(CENTER);
                }
            }
        }
        eq(store.read(CENTER).digest(),section.digest());Files.write(path,original);
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(Files.readAllBytes(path),after),true);
            var maps=world.stockMapScaling();
            eq(maps.snapshot(7).contents().frames(),SAVED_FRAMES);eq(maps.snapshot(7).contents().banners(),SAVED_BANNERS);
            var uuid=new UUID(1880,1);var inv=new PlayerInventory<Stack>();
            inv.setSlot(0,0,new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
            var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
            var holder=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
            try(var cold=new Peer(maps,"cold",OVER,800,holder)){exact(cold,cold(),locked,true);}
        }
    }
    public static void main(String[] args)throws Exception{
        var many=new ArrayList<Tag>();for(int i=0;i<32;i++)many.add(frameRow(A,i,90));
        var duplicates=data(true,null,new ListTag(10,many));
        eq(duplicates.replaceableFrameSource(),true);eq(duplicates.frameEntity(A),31);
        eq(duplicates.insertFrame(B,102,270).contents().frames(),new ListTag(10,List.of(frameRow(A,31,90),frameRow(B,102,270))));
        many.set(0,frameRow(A,77,45));eq(data(true,null,new ListTag(10,many)).replaceableFrameSource(),false);
        var root=Files.createTempDirectory("stock-tracking-duplicate-frames");
        try{exercise(root.resolve("locked"),true);exercise(root.resolve("unlocked"),false);
            System.out.println("duplicate canonical frame/banner rows: four physical frames; eight live + two cold packets; last index row authoritative, earlier marker survives only live; exact rescue");
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
