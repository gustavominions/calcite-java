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

/** Physical fixed frames in the two previously unsupported stock tracking dimensions. */
public final class StockTrackingFixedFrameDimensionsTest {
    private static final String NETHER="minecraft:the_nether",END="minecraft:the_end",OVER="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final byte[] COLORS=new byte[128*128];
    // Source data_2d(direction)*90, not the item's displayed rotation.
    private static final int[] ROT={-90,-90,180,0,90,270};
    private static final long BASE=((long)Integer.MAX_VALUE-4)*10+3;
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static BlockPos at(int d){return new BlockPos(2+d,64,3);}
    private static CompoundTag savedFrame(int d,int entity,int rotation){
        var p=at(d);return new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{p.x(),p.y(),p.z()}),
                "entity_id",new IntTag(entity),"rotation",new IntTag(rotation)));
    }
    private static void saveMap(Path map,String dim,int d,boolean empty)throws IOException{
        var data=new StockMapScaling.MapData(dim,0,0,1,true,false,true,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,
                        empty?null:new ListTag(10,List.of(savedFrame(d,90+d,180))),null));
        Files.write(map,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",
                new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data.packedData()))))));
    }
    private static CompoundTag frame(int dir,int id){
        var p=at(dir%6);
        return new CompoundTag(Map.of(
                "id",new StringTag(dir%2==0?"minecraft:item_frame":"minecraft:glow_item_frame"),
                "UUID",LiveItemEntities.uuidTag(new UUID(1738,dir)),
                "Pos",new ListTag(6,List.of(new DoubleTag(p.x()+.5),new DoubleTag(p.y()+.5),new DoubleTag(p.z()+.5))),
                "block_pos",new IntArrayTag(new int[]{p.x(),p.y(),p.z()}),
                "Facing",new ByteTag((byte)(dir%6)),"ItemRotation",new ByteTag((byte)7),
                "Fixed",new ByteTag((byte)1),
                "Item",new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),"count",new IntTag(1),
                        "components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(id)))))));
    }
    private static final class Peer implements AutoCloseable{
        final ArrayList<byte[]> out=new ArrayList<>();
        final StockLockedMapDelivery.Carrier carrier;
        Peer(StockMapScaling maps,String name,String dimension,StockPlayInventoryOwner inventory)throws Exception{
            // Intentionally disagree with the frame's actual realm clock.
            carrier=maps.carrier(inventory,()->true,()->new StockLockedMapDelivery.Pose(name,dimension,
                    1,2,0,false,OptionalLong.of(180)));
            carrier.tick(packets->{out.addAll(packets);return true;});
        }
        Peer(StockMapScaling maps,String name,String dimension)throws Exception{
            this(maps,name,dimension,new StockPlayInventoryOwner(null,0,()->true));
        }
        public void close(){carrier.close();}
    }
    private static int spin(long time){
        long s=(int)(time/10);
        return ((int)(s*s*34187121L+s*121L)>>15)&15;
    }
    private static int directionRot(int dir){return (int)((ROT[dir]+(ROT[dir]<0?-8:8))*16.0/360.0)&15;}
    private static void checkPackets(Peer p,String dimension,long time,boolean first)throws IOException{
        eq(p.out.size(),6);
        for(int i=0;i<6;i++){
            var expected=new PlayMapPackets.Update(7+i,(byte)1,true,Optional.of(List.of(
                    new PlayMapPackets.Decoration(1,(byte)(2+i),(byte)3,
                            (byte)(dimension.equals(NETHER)?spin(time):directionRot(i)),Optional.empty()))),
                    first?Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,COLORS)):Optional.empty()).encode();
            eq(Arrays.equals(p.out.get(i),expected),true);
        }
        p.out.clear();
    }
    private static void checkRow(StockMapScaling maps,int d,int entity){
        eq(maps.snapshot(7+d).contents().frames(),new ListTag(10,List.of(savedFrame(d,entity,ROT[d]))));
    }
    private static void exercise(Path root,String dimension)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var folder=Files.createDirectories(root.resolve("data/minecraft/maps"));
        var sideFolder=Files.createDirectories(root.resolve("dimensions/"+dimension.replace(':','/')+"/entities"));
        var storage=new ItemEntityAnvil(sideFolder);var rows=new ArrayList<CompoundTag>();
        for(int d=0;d<6;d++){saveMap(folder.resolve((7+d)+".dat"),dimension,d,d%2!=0);rows.add(frame(d,7+d));}
        saveMap(folder.resolve("20.dat"),OVER,0,true);rows.add(frame(6,20)); // unrelated frame with valid stock map in another realm
        storage.initializeIfAbsent(CENTER,rows,1,()->{});
        var originalSection=storage.read(CENTER);
        var old=new ArrayList<byte[]>();for(int d=0;d<6;d++)old.add(Files.readAllBytes(folder.resolve((7+d)+".dat")));
        byte[] wrong=Files.readAllBytes(folder.resolve("20.dat"));
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-rescue"));
        var checkpoint=new ArrayList<byte[]>();
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=world.stockMapScaling();
            eq(maps.fixedFrameMapEligible(7,OVER,at(0)),false);
            eq(maps.fixedFrameMapEligible(7,dimension,at(0)),true);
            eq(maps.fixedFrameMapEligible(8,dimension,at(1)),false); // no arbitrary new index key
            var ids=new AtomicInteger(100);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),storage,ids::incrementAndGet,
                    ()->{throw new AssertionError();});
            maps.bindPhysicalFrames(owner,dimension);
            owner.activate(CENTER);eq(ids.get(),106);
            var listed=Map.of(CENTER,1L);
            try(var other=new Peer(maps,"other",OVER)){
                owner.tick(List.of(),listed,BASE,2);eq(other.out.size(),0);
                world.checkpointStockMapFrames();
                for(int d=0;d<6;d++)eq(Arrays.equals(old.get(d),Files.readAllBytes(folder.resolve((7+d)+".dat"))),true);
                try(var near=new Peer(maps,"near",dimension);var far=new Peer(maps,"far",dimension)){
                    for(int time=1;time<=110;time++){
                        owner.tick(List.of(CENTER),listed,BASE+time,2);
                        if(time==10||time==60||time==110){
                            checkPackets(near,dimension,BASE+time,time==10);checkPackets(far,dimension,BASE+time,time==10);
                            for(int d=0;d<6;d++)checkRow(maps,d,101+d);
                            world.rescueTick(time);world.checkpointStockMapFrames();
                            for(int d=0;d<6;d++){
                                byte[] image=Files.readAllBytes(folder.resolve((7+d)+".dat"));
                                if(time==10)checkpoint.add(image);
                                else eq(Arrays.equals(image,checkpoint.get(d)),true); // Nether spin is live-only
                            }
                        }else{eq(near.out.size(),0);eq(far.out.size(),0);}
                        eq(other.out.size(),0);
                    }
                }
                owner.unload(CENTER);
            }
        }
        eq(storage.read(CENTER).digest(),originalSection.digest());
        eq(Arrays.equals(wrong,Files.readAllBytes(folder.resolve("20.dat"))),true);
        for(int d=0;d<6;d++)Files.write(folder.resolve((7+d)+".dat"),old.get(d));
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=world.stockMapScaling();
            for(int d=0;d<6;d++){
                eq(Arrays.equals(checkpoint.get(d),Files.readAllBytes(folder.resolve((7+d)+".dat"))),true);
                checkRow(maps,d,101+d);
                // Read cold marker rotation, which native MapData.read builds without a live level.
                var uuid=new UUID(9128,d);
                var inv=new PlayerInventory<Stack>();
                inv.setSlot(0,0,new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(7+d)))));
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                var data=StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION),
                        "Inventory",new ListTag(10,List.of()))),inv,0);
                files.save(uuid,data);
                var held=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
                try(var peer=new Peer(maps,"cold"+d,dimension,held)){
                    eq(peer.out.size(),1);
                    var markers=PlayMapPackets.decode(peer.out.getFirst()).decorations().orElseThrow().stream().filter(v->v.type()==1).toList();
                    eq(markers,List.of(new PlayMapPackets.Decoration(1,(byte)(2+d),(byte)3,(byte)directionRot(d),Optional.empty())));
                }
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-tracking-frame-dimensions");
        try{
            exercise(root.resolve("nether"),NETHER);exercise(root.resolve("end"),END);
            System.out.println("12 physical frames: six faces per realm, native Nether time wrap / End yaw, 72 live packets, 12 cold markers, exact map rescue");
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
