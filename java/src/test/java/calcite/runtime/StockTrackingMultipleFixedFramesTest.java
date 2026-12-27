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
    private static void writeMap(Path path,Tag frames,boolean unknown)throws IOException{writeMap(path,frames,unknown,true);}
    private static void writeMap(Path path,Tag frames,boolean unknown,boolean locked)throws IOException{
        var data=new StockMapScaling.MapData(OVER,64,64,1,true,false,locked,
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
        var collisions=new ArrayList<Tag>(frameRows().elements());
        collisions.addAll(List.of(savedFrame(3,64,0,601,0),savedFrame(5,64,15,602,90),
                savedFrame(8,64,13,603,0),savedFrame(8,64,4,604,0)));
        // Earlier conservative collision guard remains exact for
        // the unsupported unlocked index source. The corresponding
        // canonical locked source now has its native retained receipt.
        writeMap(folder.resolve("8.dat"),new ListTag(10,collisions),false,false);
        var duplicate=new ArrayList<Tag>(frameRows().elements());duplicate.set(0,savedFrame(9,64,4,77,0));duplicate.set(1,savedFrame(9,64,4,78,90));
        writeMap(folder.resolve("9.dat"),new ListTag(10,duplicate),true);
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
    /** Actual missing anchor, not a stack-only or caller-provided change. */
    private static void growth(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var path=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        var eight=new ArrayList<>(frameRows().elements());eight.remove(2);eight.set(1,savedFrame(1,64,4,103,0));
        eight.addAll(List.of(savedFrame(3,64,0,601,0),savedFrame(5,64,15,602,90)));
        // Retain this deliberately conservative collision-reservation
        // witness for the existing unlocked/no-hand-draw source.
        // The canonical locked source now ports the native full index.
        writeMap(path,new ListTag(10,eight),false,false);var original=Files.readAllBytes(path);
        var entities=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        var east=new ChunkPos(1,0);
        entities.initializeIfAbsent(CENTER,List.of(frame("filled_map",4,7,false),frameAt(new BlockPos(6,64,1),7,606)),1,()->{});
        entities.initializeIfAbsent(east,List.of(frame("filled_map",29,7,false)),1,()->{});
        var originalSection=entities.read(CENTER);var eastSection=entities.read(east);
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var journal=Files.createDirectory(root.resolveSibling("growth-rescue"));byte[] last;
        String expected="103:0:1,64,4 501:90:2,64,8 502:-90:2,64,13 503:270:4,64,10 504:180:5,64,9 601:0:3,64,0 602:90:5,64,15 103:90:4,64,4 500:0:12,64,4";
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=world.stockMapScaling();var allocator=new AtomicInteger(100);
            class FrameSpace implements LiveItemEntities.World,calcite.game.ExperienceOrb.World {
                public boolean available(ChunkPos p){return p.equals(CENTER)||p.equals(east);}
                public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError();}
                public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
                public double groundFriction(Vec3 p){return .6;}
                public int minY(){return 0;}
                public List<calcite.game.BodyKinematics.Contact> blocks(calcite.game.Aabb b){return List.of();}
            }
            var space=new FrameSpace();
            var a=new LiveItemEntities(space,entities,allocator::incrementAndGet,()->{throw new AssertionError();});
            var b=new LiveItemEntities(space,entities,allocator::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(a,OVER);maps.bindPhysicalFrames(b,OVER);
            var source=maps.snapshot(7);
            eq(source.validFrameReplacement(source.insertFrame(ANCHOR,999,90)),false);
            eq(maps.fixedFrameMapEligible(7,OVER,ANCHOR),false); // old caller cannot add it
            a.activate(CENTER);eq(allocator.get(),101);
            b.activate(east);eq(allocator.get(),101); // one slot shared across regional owners
            var ticket=Map.of(CENTER,12L);
            a.tick(List.of(),ticket,1,2);
            eq(maps.snapshot(7)==source,true);
            world.checkpointStockMapFrames();eq(Arrays.equals(original,Files.readAllBytes(path)),true);
            a.unload(CENTER);b.unload(east);b.activate(east);eq(allocator.get(),102);
            a.activate(CENTER);eq(allocator.get(),102);
            // Closing a second level owner also frees its unsaved reservation;
            // a retained view in that retired owner can no longer tick the map.
            b.detachFrameMaps();a.unload(CENTER);a.activate(CENTER);eq(allocator.get(),103);
            try(var near=new Peer(world,maps,files,1,OVER,new Vec3(4,64,4),null);
                var far=new Peer(world,maps,files,2,OVER,new Vec3(800,64,800),null);
                var other=new Peer(world,maps,files,3,END,new Vec3(4,64,4),null)){
                var stale=a.prepareResidents(List.of(),ticket);
                eq(a.tickPrepared(stale,List.of(),Map.of(CENTER,13L),3,2),false);eq(maps.snapshot(7)==source,true);
                b.tick(List.of(),Map.of(east,19L),4,2);near.expect(null);far.expect(null);other.expect(null);
                eq(maps.snapshot(7)==source,true);b.unload(east);
                a.tick(List.of(),ticket,4,2);
                eq(rows(maps),expected);
                var marks=List.of(icon(-51,-59,0),icon(-59,-59,4),icon(-61,-55,4),icon(-61,-50,12),icon(-59,-53,12),icon(-58,-54,8),icon(-60,-63,0),icon(-58,-48,4));
                var packet=new PlayMapPackets.Update(7,(byte)1,false,Optional.of(marks),
                        Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,COLORS))).encode();
                eq(near.output.size(),1);eq(far.output.size(),1);eq(other.output.size(),0);
                eq(Arrays.equals(near.output.removeFirst(),packet),true);eq(Arrays.equals(far.output.removeFirst(),packet),true);
                eq(Arrays.equals(original,Files.readAllBytes(path)),true);
                world.rescueTick(4);world.checkpointStockMapFrames();
                last=Files.readAllBytes(path);eq(Arrays.equals(last,original),false);
                a.unload(CENTER);b.activate(east);eq(allocator.get(),103);b.unload(east);
            }
        }
        eq(entities.read(CENTER).digest(),originalSection.digest());eq(entities.read(east).digest(),eastSection.digest());
        Files.write(path,original);
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(last,Files.readAllBytes(path)),true);eq(rows(world.stockMapScaling()),expected);
        }
    }
    private static CompoundTag frameAt(BlockPos at,int map,int serial){
        var f=new LinkedHashMap<>(frame("filled_map",at.x(),map,false).children());
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(13581,serial)));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(at.x()+.5),new DoubleTag(at.y()+.5),new DoubleTag(at.z()+.5))));
        f.put("block_pos",new IntArrayTag(new int[]{at.x(),at.y(),at.z()}));
        return new CompoundTag(f);
    }

    // Balanced real anchors, many load-driven resizes, no tree bins.
    private static List<BlockPos> resizeAnchors(){
        var groups=new ArrayList<List<BlockPos>>();
        for(int i=0;i<64;i++)groups.add(new ArrayList<>());
        for(int y=64;y<=100;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            int h=("frame-"+x+","+y+","+z).hashCode();var group=groups.get((h^(h>>>16))&63);
            if(group.size()<5)group.add(new BlockPos(x,y,z));
        }
        var out=new ArrayList<BlockPos>(320);
        for(int i=0;i<320;i++)out.add(groups.get(i%64).get(i/64));
        return out;
    }
    private static String resizeRows()throws Exception{
        var anchors=resizeAnchors();
        var map=new StockMapScaling.MapData(OVER,64,64,1,true,false,true,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null));
        var out=new StringBuilder();eq(map.replaceableFrameSource(),true);
        for(int i=0;i<256;i++){
            var at=anchors.get(i);var next=map.insertFrame(at,1000+i,90);
            if(next==null)throw new AssertionError("refused "+i);
            eq(map.validFrameReplacement(next),false);
            var rows=((ListTag)next.contents().frames()).elements();
            eq(rows.size(),i+1);
            out.append("step ").append(i+1).append(" ").append(at.x()).append(',').append(at.y()).append(',').append(at.z());
            for(var row:rows){
                var p=((IntArrayTag)((CompoundTag)row).children().get("pos")).value();
                out.append(" ").append(p[0]).append(',').append(p[1]).append(',').append(p[2]);
            }
            out.append('\n');map=next;
        }
        eq(map.insertFrame(anchors.get(256),999,90),null);
        return out.toString();
    }
    private static void emptyPhysical(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var path=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        writeMap(path,null,false);var before=Files.readAllBytes(path);
        var entities=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        var anchors=resizeAnchors().subList(0,13);var rows=new ArrayList<CompoundTag>();
        for(int i=0;i<anchors.size();i++)rows.add(frameAt(anchors.get(i),7,900+i));
        entities.initializeIfAbsent(CENTER,rows,1,()->{});
        var side=entities.read(CENTER);byte[] finalMap;
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var journal=Files.createDirectory(root.resolveSibling("empty-rescue"));
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=world.stockMapScaling();var ids=new AtomicInteger(100);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),entities,ids::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(owner,OVER);
            owner.activate(CENTER);eq(ids.get(),113);eq(maps.snapshot(7).contents().frames(),null);
            var listed=Map.of(CENTER,1L);
            owner.tick(List.of(),listed,0,2);eq(maps.snapshot(7).contents().frames(),null); // still no recipients
            try(var near=new Peer(world,maps,files,1,OVER,new Vec3(4,64,4),null);
                var other=new Peer(world,maps,files,3,END,new Vec3(4,64,4),null)){
                for(int time=1;time<=10;time++)owner.tick(List.of(CENTER),listed,time,2);
                var first=PlayMapPackets.decode(near.output.getFirst());
                eq(first.patch().orElseThrow().colors().length,COLORS.length);
                eq(first.decorations().orElseThrow().size(),1);
                other.expect(null);
                var saved=((ListTag)maps.snapshot(7).contents().frames()).elements();
                eq(saved.size(),13);
                for(var a:anchors){if(maps.snapshot(7).frameEntity(a)<101)throw new AssertionError("missing "+a);}
                eq(Arrays.equals(before,Files.readAllBytes(path)),true);
                world.rescueTick(10);world.checkpointStockMapFrames();finalMap=Files.readAllBytes(path);
                owner.unload(CENTER);
            }
        }
        eq(entities.read(CENTER).digest(),side.digest());
        Files.write(path,before);
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(finalMap,Files.readAllBytes(path)),true);
            eq(((ListTag)world.stockMapScaling().snapshot(7).contents().frames()).elements().size(),13);
        }
    }
    private static PlayMapPackets.Decoration icon(int x,int z,int dir){
        return new PlayMapPackets.Decoration(1,(byte)x,(byte)z,(byte)dir,Optional.empty());
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals("--resize-table")){System.out.print(resizeRows());return;}
        var root=Files.createTempDirectory("stock-tracking-multiple-frames");
        try{
            var output=exercise(root.resolve("positive"));growth(root.resolve("new-anchor"));emptyPhysical(root.resolve("empty-name"));
            eq(digest(resizeRows().getBytes(java.nio.charset.StandardCharsets.US_ASCII)),
                    "24435fffc01905aff47ffdc4c0fe82c625bc16b1882fc9d096d3cdabe7ba0422");
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(output);
            else{
                eq(digest(output.getBytes(java.nio.charset.StandardCharsets.US_ASCII)),"45cc21eedbf2d5a0718687eeba1c201c2f0165418d943ffb122dbed4c3236d14");
                System.out.println("actual tracking fixed frame replacement and growth: shared collision capacity, empty to 13 physical and 256 index rows, live entity-key collision, exact recipient packets, physical checkpoint and cold rescue");
            }
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
