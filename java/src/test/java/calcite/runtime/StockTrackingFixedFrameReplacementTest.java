package calcite.runtime;

import calcite.game.Vec3;
import calcite.game.BlockPos;
import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.util.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicInteger;
import java.io.IOException;

/** Physical map frame, actual resident run callback and actual same-level map carrier sinks. */
public final class StockTrackingFixedFrameReplacementTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final byte[] COLORS=new byte[128*128];
    private static final BlockPos ANCHOR=new BlockPos(4,64,4);
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(73*i+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static String digest(byte[] bytes)throws Exception{
        return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static CompoundTag frame(String type,int x,int id,boolean named){
        var components=new LinkedHashMap<String,Tag>();
        components.put("minecraft:map_id",new IntTag(id));
        if(named)components.put("minecraft:custom_name",new StringTag("not ordinary"));
        var row=new LinkedHashMap<String,Tag>();
        row.put("id",new StringTag("minecraft:item_frame"));
        row.put("UUID",LiveItemEntities.uuidTag(new UUID(2026,100+x)));
        row.put("Pos",new ListTag(6,List.of(new DoubleTag(x+.5),new DoubleTag(64.5),new DoubleTag(4.5))));
        row.put("block_pos",new IntArrayTag(new int[]{x,64,4}));
        row.put("Facing",new ByteTag((byte)4));row.put("Fixed",new ByteTag((byte)1));
        row.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:"+type),"count",new IntTag(3),
                "components",new CompoundTag(components))));
        return new CompoundTag(row);
    }
    private static Tag frameRows(int x,int entity,int rotation){
        return new ListTag(10,List.of(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{x,64,4}),
                "rotation",new IntTag(rotation),"entity_id",new IntTag(entity)))));
    }
    private static void writeMap(Path path,int x,int entity,boolean tracking,boolean locked,boolean unknown)throws IOException{
        var row=x<0?null:frameRows(x,entity,180);
        var data=new StockMapScaling.MapData(OVER,64,64,1,tracking,false,locked,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,row,null)).packedData();
        if(unknown||x==12){
            var fields=new HashMap<>(data.children());
            if(unknown)fields.put("unknown",new StringTag("untouched"));
            else fields.put("banners",new ListTag(10,List.of(new CompoundTag(Map.of(
                    "pos",new IntArrayTag(new int[]{8,64,8}),"name",new CompoundTag(Map.of("text",new StringTag("unadmitted"))))))));
            data=new CompoundTag(fields);
        }
        byte[] image=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data))));
        Files.write(path,AnvilCompression.GZIP.compress(image));
    }
    private static final class Peer implements AutoCloseable {
        final StockLockedMapDelivery.Carrier carrier;
        final ArrayList<byte[]> output=new ArrayList<>();
        final Vec3 position;
        Peer(SavedWorldStart world,StockMapScaling maps,PlayerSaveFiles files,int serial,String dimension,Vec3 position,String held)throws Exception{
            this.position=position;
            var uuid=new UUID(2026,serial);
            var data=new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION),
                    "Inventory",new ListTag(10,List.of())));
            if(held!=null){
                var inv=new PlayerInventory<Stack>();
                inv.setSlot(0,0,new Stack(StockItemData.id("minecraft:"+held),1,List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
                data=StockPlayerSlots.write(data,inv,0);
            }
            files.save(uuid,data);
            var inv=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
            carrier=maps.carrier(inv,()->true,()->new StockLockedMapDelivery.Pose("peer"+serial,dimension,
                    position.x(),position.z(),0,false,OptionalLong.of(0)));
            carrier.tick(group->{output.addAll(group);return true;});
            eq(output.size(),held==null?0:1);
        }
        String drain()throws Exception {
            if(output.isEmpty())return "-";
            eq(output.size(),1);var packet=output.removeFirst();
            eq(PlayMapPackets.decode(packet).mapId(),7);
            return HexFormat.of().formatHex(packet);
        }
        void expect(String hash)throws Exception{
            if(hash==null){eq(output.size(),0);return;}
            eq(output.size(),1);var packet=output.removeFirst();eq(digest(packet),hash);
        }
        public void close(){carrier.close();}
    }
    private static String row(StockMapScaling maps){
        var frame=(CompoundTag)((ListTag)maps.snapshot(7).contents().frames()).elements().getFirst();
        var m=frame.children();var at=((IntArrayTag)m.get("pos")).value();
        return ((IntTag)m.get("entity_id")).value()+" "+((IntTag)m.get("rotation")).value()+" "+at[0]+","+at[1]+","+at[2];
    }
    private static void run(StringBuilder out,int time,Peer near,Peer far,Peer other)throws Exception{
        out.append("run ").append(time).append(" near ").append(near.drain()).append('\n');
        out.append("run ").append(time).append(" far ").append(far.drain()).append('\n');
        out.append("run ").append(time).append(" other ").append(other.drain()).append('\n');
    }
    private static String exercise(Path root)throws Exception{
        var out=new StringBuilder();Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var folder=Files.createDirectories(root.resolve("data/minecraft/maps"));
        writeMap(folder.resolve("7.dat"),4,99,true,true,false);
        writeMap(folder.resolve("8.dat"),7,98,true,true,false); // wrong actual anchor
        writeMap(folder.resolve("9.dat"),-1,97,true,true,false); // no prior saved frame
        writeMap(folder.resolve("10.dat"),10,96,true,false,false); // unlocked drawing
        writeMap(folder.resolve("11.dat"),11,95,true,true,true); // unknown physical saved field
        writeMap(folder.resolve("12.dat"),12,94,true,true,false); // existing banner index outside slice
        var before=new LinkedHashMap<Path,byte[]>();try(var files=Files.list(folder)){for(var f:files.toList())before.put(f,Files.readAllBytes(f));}
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities"));
        var store=new ItemEntityAnvil(dir);
        var rows=List.of(frame("filled_map",4,7,false),frame("filled_map",8,8,false),frame("filled_map",9,9,false),
                frame("filled_map",10,10,false),frame("filled_map",11,11,false),frame("filled_map",12,12,false),frame("filled_map",14,7,true));
        store.initializeIfAbsent(CENTER,rows,1,()->{});var side=store.read(CENTER);
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var journal=Files.createDirectory(root.resolveSibling("frame-rescue"));
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=world.stockMapScaling();
            eq(maps.fixedFrameMapEligible(7),false);
            eq(maps.fixedFrameMapEligible(7,END,ANCHOR),false);
            eq(maps.fixedFrameMapEligible(7,OVER,new BlockPos(5,64,4)),false);
            var drawInventory=new StockPlayInventoryOwner(null,0,()->true);
            drawInventory.inventory().setSlot(0,0,new Stack(StockItemData.id("minecraft:filled_map"),1,
                    List.of(new Change(Component.MAP_ID,new NumberValue(10)))));
            try(var drawGuard=maps.observeFrameDraw(drawInventory,()->true,()->new StockLockedMapDelivery.Pose("draw",OVER,4,4,0,false));
                var near=new Peer(world,maps,files,1,OVER,new Vec3(4,64,4),null);
                var far=new Peer(world,maps,files,2,OVER,new Vec3(800,64,800),null);
                var other=new Peer(world,maps,files,3,END,new Vec3(4,64,4),null)){
                var allocator=new AtomicInteger(100);
                var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,allocator::incrementAndGet,
                        ()->{throw new AssertionError("saved identity");});
                owner.bindFixedMapReceipts((id,at)->maps.fixedFrameMapEligible(id,OVER,at),frame->{
                    var at=frame.anchor();
                    out.append("receipt ").append(frame.entity()).append(" ").append(at.x()).append(',').append(at.y()).append(',').append(at.z())
                            .append(" ").append(frame.rotation()).append(" ").append(frame.gameTime()).append('\n');
                    maps.tickFixedFrame(OVER,frame);
                },maps::notePhysicalMapFrame);
                owner.activate(CENTER);eq(allocator.get(),101);
                var tracker=new FixedFrameTracker();
                var pair=tracker.refresh(owner,near.position,2,CENTER::equals,CENTER::equals);
                eq(pair.size(),4);eq(PlayEntityMetadata.read(pair.get(2)).entity(),101);
                eq(new FixedFrameTracker().refresh(owner,far.position,2,CENTER::equals,CENTER::equals).size(),0);
                var listed=Map.of(CENTER,1L);var stale=owner.prepareResidents(List.of(),listed);
                eq(owner.tickPrepared(stale,List.of(),Map.of(CENTER,2L),0,2),false);
                near.expect(null);far.expect(null);other.expect(null);
                owner.tick(List.of(),listed,0,2);run(out,0,near,far,other);
                out.append("row ").append(row(maps)).append('\n');
                eq(row(maps),"101 90 4,64,4");
                eq(Arrays.equals(before.get(folder.resolve("7.dat")),Files.readAllBytes(folder.resolve("7.dat"))),true);
                world.rescueTick(1);world.checkpointStockMapFrames();
                var first=Files.readAllBytes(folder.resolve("7.dat"));
                eq(Arrays.equals(first,before.get(folder.resolve("7.dat"))),false);
                for(int time=1;time<=50;time++){
                    owner.tick(List.of(CENTER),listed,time,2);
                    if(time%10==0)run(out,time,near,far,other);else{near.expect(null);far.expect(null);other.expect(null);}
                }
                world.checkpointStockMapFrames();eq(Arrays.equals(first,Files.readAllBytes(folder.resolve("7.dat"))),true);
                owner.tick(List.of(),Map.of(),51,2);owner.unload(CENTER);
                owner.activate(CENTER);eq(allocator.get(),102);
                owner.tick(List.of(),Map.of(CENTER,2L),52,2);run(out,52,near,far,other);
                out.append("row ").append(row(maps)).append('\n');
                eq(row(maps),"102 90 4,64,4");
                eq(Arrays.equals(first,Files.readAllBytes(folder.resolve("7.dat"))),true);
                owner.unload(CENTER);
                world.rescueTick(52);world.checkpointStockMapFrames();eq(Arrays.equals(first,Files.readAllBytes(folder.resolve("7.dat"))),false);
                eq(store.read(CENTER).digest(),side.digest());eq(store.read(CENTER).entities(),side.entities());
            }
        }
        for(var e:before.entrySet())if(!e.getKey().getFileName().toString().equals("7.dat"))eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        byte[] finalMap=Files.readAllBytes(folder.resolve("7.dat"));
        // Simulate loss of the target publication while the actual
        // map-only rescue record survived. Replay must restore exact bytes.
        Files.write(folder.resolve("7.dat"),before.get(folder.resolve("7.dat")));
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(finalMap,Files.readAllBytes(folder.resolve("7.dat"))),true);
            var maps=world.stockMapScaling();eq(row(maps),"102 90 4,64,4");
            try(var cold=new Peer(world,maps,files,4,OVER,new Vec3(4,64,4),"filled_map")){
                out.append("cold ").append(cold.drain()).append('\n');
            }
        }
        return out.toString();
    }
    private static void refusal(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var folder=Files.createDirectories(root.resolve("data/minecraft/maps"));var path=folder.resolve("7.dat");
        writeMap(path,4,99,true,true,false);var original=Files.readAllBytes(path);
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities"));var store=new ItemEntityAnvil(dir);
        store.initializeIfAbsent(CENTER,List.of(frame("filled_map",4,7,false)),1,()->{});
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();
            var allocator=new AtomicInteger(100);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,allocator::incrementAndGet,
                    ()->{throw new AssertionError("saved identity");});
            owner.bindFixedMapReceipts((id,at)->maps.fixedFrameMapEligible(id,OVER,at),
                    frame->maps.tickFixedFrame(OVER,frame),maps::notePhysicalMapFrame);
            owner.activate(CENTER);eq(allocator.get(),101);var listed=Map.of(CENTER,1L);
            owner.tick(List.of(),listed,0,2);
            // Native framed_map returns before any marker change when
            // there is no actual in-play level recipient.
            eq(row(maps),"99 180 4,64,4");
            world.checkpointStockMapFrames();eq(Arrays.equals(original,Files.readAllBytes(path)),true);
            var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            try(var peer=new Peer(world,maps,files,1,OVER,new Vec3(4,64,4),null)){
                for(int time=1;time<=10;time++)owner.tick(List.of(CENTER),listed,time,2);
                eq(row(maps),"101 90 4,64,4");eq(peer.output.size(),1);
                eq(Arrays.equals(original,Files.readAllBytes(path)),true);
                // Physical before-image drift after an actual pending
                // update must not be overwritten by a later checkpoint.
                writeMap(path,4,500,true,true,false);var drift=Files.readAllBytes(path);
                boolean denied=false;try{world.checkpointStockMapFrames();}catch(IOException expected){denied=true;}
                eq(denied,true);eq(Arrays.equals(drift,Files.readAllBytes(path)),true);
            }
            owner.unload(CENTER);
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-tracking-fixed-frame");
        try{
            var output=exercise(root.resolve("positive"));refusal(root.resolve("refusal"));
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(output);
            else{
                eq(digest(output.getBytes(java.nio.charset.StandardCharsets.US_ASCII)),"5703de57dd950fd5399fbe6f333c528b87c3960d88422d89b24e14b325ffb0ee");
                System.out.println("actual physical locked tracking fixed frame: native saved anchor replacement and marker cadence, pending map checkpoint, cold holder, refused other sources");
            }
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
