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
public final class StockTrackingMultipleFixedFramesTest {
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
    private static CompoundTag savedFrame(int x,int y,int z,int entity,int rotation){
        return new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{x,y,z}),"rotation",new IntTag(rotation),"entity_id",new IntTag(entity)));
    }
    private static ListTag frameRows(){
        return new ListTag(10,List.of(
                savedFrame(12,64,4,500,0),
                savedFrame(1,64,4,101,0),
                savedFrame(4,64,4,99,180),
                savedFrame(2,64,8,501,90),
                savedFrame(2,64,13,502,-90),
                savedFrame(4,64,10,503,270),
                savedFrame(5,64,9,504,180)));
    }
    private static void writeMap(Path path,Tag frames,boolean unknown)throws IOException{
        var data=new StockMapScaling.MapData(OVER,64,64,1,true,false,true,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,frames,null)).packedData();
        if(unknown){
            var fields=new HashMap<>(data.children());fields.put("unknown",new StringTag("untouched"));data=new CompoundTag(fields);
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
        String drain()throws IOException {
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
    private static String rows(StockMapScaling maps){
        var all=((ListTag)maps.snapshot(7).contents().frames()).elements();
        var signature=new ArrayList<String>();
        for(var raw:all){
            var m=((CompoundTag)raw).children();var at=((IntArrayTag)m.get("pos")).value();
            signature.add(((IntTag)m.get("entity_id")).value()+":"+((IntTag)m.get("rotation")).value()+":"+at[0]+","+at[1]+","+at[2]);
        }
        return String.join(" ",signature);
    }
    private static void run(StringBuilder out,long time,Peer near,Peer far,Peer other)throws IOException{
        out.append("run ").append(time).append(" near ").append(near.drain()).append('\n');
        out.append("run ").append(time).append(" far ").append(far.drain()).append('\n');
        out.append("run ").append(time).append(" other ").append(other.drain()).append('\n');
    }
    private static String exercise(Path root)throws Exception{
        var out=new StringBuilder();Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var folder=Files.createDirectories(root.resolve("data/minecraft/maps"));
        writeMap(folder.resolve("7.dat"),frameRows(),false);
        var eight=new ArrayList<Tag>(frameRows().elements());eight.add(savedFrame(8,64,4,600,0));
        writeMap(folder.resolve("8.dat"),new ListTag(10,eight),false);
        var duplicate=new ArrayList<Tag>(frameRows().elements());duplicate.set(0,savedFrame(9,64,4,77,0));duplicate.set(1,savedFrame(9,64,4,78,90));
        writeMap(folder.resolve("9.dat"),new ListTag(10,duplicate),false);
        writeMap(folder.resolve("10.dat"),frameRows(),false); // actual anchor (10,64,4) absent
        writeMap(folder.resolve("11.dat"),frameRows(),true); // unknown physical data
        var before=new LinkedHashMap<Path,byte[]>();try(var files=Files.list(folder)){for(var f:files.toList())before.put(f,Files.readAllBytes(f));}
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities"));var store=new ItemEntityAnvil(dir);
        var east=new LinkedHashMap<>(frame("filled_map",1,7,false).children());east.put("Facing",new ByteTag((byte)5));
        var entities=List.of(frame("filled_map",4,7,false),new CompoundTag(east),
                frame("filled_map",8,8,false),frame("filled_map",9,9,false),frame("filled_map",10,10,false),frame("filled_map",11,11,false),
                frame("filled_map",14,7,true));
        store.initializeIfAbsent(CENTER,entities,1,()->{});var side=store.read(CENTER);
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var journal=Files.createDirectory(root.resolveSibling("multi-frame-rescue"));
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=world.stockMapScaling();
            eq(maps.fixedFrameMapEligible(7),false);eq(maps.fixedFrameMapEligible(7,END,ANCHOR),false);
            eq(maps.fixedFrameMapEligible(7,OVER,new BlockPos(6,64,4)),false);
            // A cache update must replace exactly one existing row;
            // a fabricated index growth or simultaneous two-row
            // change cannot enter the exclusive saved-map writer.
            var source=maps.snapshot(7);
            var firstChange=source.replaceFrame(ANCHOR,101,90);
            var both=firstChange.replaceFrame(new BlockPos(1,64,4),102,270);
            eq(source.validFrameReplacement(firstChange),true);
            eq(source.validFrameReplacement(both),false);
            eq(source.replaceFrame(new BlockPos(6,64,4),999,0),null);
            try(var near=new Peer(world,maps,files,1,OVER,new Vec3(4,64,4),null);
                var far=new Peer(world,maps,files,2,OVER,new Vec3(800,64,800),null);
                var other=new Peer(world,maps,files,3,END,new Vec3(4,64,4),null)){
                var allocator=new AtomicInteger(100);
                var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,allocator::incrementAndGet,
                        ()->{throw new AssertionError("saved identity");});
                owner.bindFixedMapReceipts((id,at)->maps.fixedFrameMapEligible(id,OVER,at),frame->{
                    var at=frame.anchor();
                    out.append("receipt ").append(frame.entity()).append(" ").append(at.x()).append(',').append(at.y()).append(',').append(at.z())
                            .append(" ").append(frame.rotation()).append(" ").append(frame.gameTime()).append('\n');
                    maps.tickFixedFrame(OVER,frame);run(out,frame.gameTime(),near,far,other);
                },maps::notePhysicalMapFrame);
                owner.activate(CENTER);eq(allocator.get(),102);
                var tracker=new FixedFrameTracker();
                var pair=tracker.refresh(owner,near.position,2,CENTER::equals,CENTER::equals);
                eq(pair.size(),8);eq(PlayEntityMetadata.read(pair.get(2)).entity(),101);eq(PlayEntityMetadata.read(pair.get(6)).entity(),102);
                eq(new FixedFrameTracker().refresh(owner,far.position,2,CENTER::equals,CENTER::equals).size(),0);
                var listed=Map.of(CENTER,1L);
                var stale=owner.prepareResidents(List.of(),listed);
                eq(owner.tickPrepared(stale,List.of(),Map.of(CENTER,2L),0,2),false);
                near.expect(null);far.expect(null);other.expect(null);
                owner.tick(List.of(),listed,0,2);out.append("rows ").append(rows(maps)).append('\n');
                eq(((ListTag)maps.snapshot(7).contents().frames()).elements().size(),7);
                eq(Arrays.equals(before.get(folder.resolve("7.dat")),Files.readAllBytes(folder.resolve("7.dat"))),true);
                world.rescueTick(1);world.checkpointStockMapFrames();var first=Files.readAllBytes(folder.resolve("7.dat"));
                eq(Arrays.equals(first,before.get(folder.resolve("7.dat"))),false);
                for(int time=1;time<=30;time++){
                    owner.tick(List.of(CENTER),listed,time,2);
                    near.expect(null);far.expect(null);other.expect(null);
                }
                world.checkpointStockMapFrames();eq(Arrays.equals(first,Files.readAllBytes(folder.resolve("7.dat"))),true);
                owner.tick(List.of(),Map.of(),31,2);owner.unload(CENTER);
                owner.activate(CENTER);eq(allocator.get(),104);
                owner.tick(List.of(),Map.of(CENTER,2L),32,2);out.append("rows ").append(rows(maps)).append('\n');
                eq(Arrays.equals(first,Files.readAllBytes(folder.resolve("7.dat"))),true);
                owner.unload(CENTER);
                owner.tick(List.of(),Map.of(),33,2);near.expect(null);far.expect(null);other.expect(null);
                world.rescueTick(32);world.checkpointStockMapFrames();
                eq(Arrays.equals(first,Files.readAllBytes(folder.resolve("7.dat"))),false);
                eq(store.read(CENTER).digest(),side.digest());eq(store.read(CENTER).entities(),side.entities());
            }
        }
        for(var e:before.entrySet())if(!e.getKey().getFileName().toString().equals("7.dat"))eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        byte[] last=Files.readAllBytes(folder.resolve("7.dat"));
        Files.write(folder.resolve("7.dat"),before.get(folder.resolve("7.dat")));
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(last,Files.readAllBytes(folder.resolve("7.dat"))),true);
            var maps=world.stockMapScaling();out.append("cold rows ").append(rows(maps)).append('\n');
            try(var cold=new Peer(world,maps,files,4,OVER,new Vec3(4,64,4),"filled_map")){
                out.append("cold ").append(cold.drain()).append('\n');
            }
        }
        return out.toString();
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-tracking-multiple-frames");
        try{
            var output=exercise(root.resolve("positive"));
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(output);
            else{
                eq(digest(output.getBytes(java.nio.charset.StandardCharsets.US_ASCII)),"45cc21eedbf2d5a0718687eeba1c201c2f0165418d943ffb122dbed4c3236d14");
                System.out.println("actual tracking fixed frame coexistence: two real frames, seven saved anchors, old/new entity-key collision, checkpoint/cold native order and existing recipients");
            }
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
