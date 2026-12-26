package calcite.runtime;

import calcite.game.Vec3;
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
public final class StockFixedMapFrameEndToEndTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final List<String> VARIANTS=List.of(
            "ocean_monument_map","woodland_mansion_map","buried_trial_chambers_map","jungle_pyramid_map","swamp_hut_map",
            "desert_village_map","plains_village_map","savanna_village_map","snowy_village_map","taiga_village_map",
            "buried_treasure_map","buried_ancient_city_map","buried_mineshaft_map","desert_pyramid_map","abandoned_camp_map",
            "warm_ocean_ruins_map");
    private static final byte[] COLORS=new byte[128*128];
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final String FULL="47196fe9cd62e5b63382b381931151091bd49ab4683a34951f54fcc1c8d24ca1";
    private static final String DELTA="6539fc7294074c47a02ef48bcccf9abce46806529973dd685553eec477e31203";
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
        row.put("Facing",new ByteTag((byte)5));row.put("Fixed",new ByteTag((byte)1));
        row.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:"+type),"count",new IntTag(3),
                "components",new CompoundTag(components))));
        return new CompoundTag(row);
    }
    private static void writeMap(Path path,boolean tracking,boolean locked)throws IOException{
        var data=new StockMapScaling.MapData(OVER,64,64,1,tracking,false,locked,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null)).packedData();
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
    private static String exercise(String type)throws Exception{
        boolean variant=!type.equals("filled_map");
        var out=new StringBuilder();
        if(variant)out.append("minecraft:").append(type).append('\n');
        var root=Files.createTempDirectory("stock-fixed-map-frame-e2e");
        try{
            SavedWorldStartTest.setUp(root);
            var folder=root.resolve("data/minecraft/maps");Files.createDirectories(folder);
            writeMap(folder.resolve("7.dat"),false,true);
            writeMap(folder.resolve("8.dat"),true,true); // unproved moving markers
            writeMap(folder.resolve("9.dat"),false,false); // unproved drawing in pending inventory below
            var mapBefore=Files.readAllBytes(folder.resolve("7.dat"));
            var dir=root.resolve("dimensions/minecraft/overworld/entities");Files.createDirectories(dir);
            var store=new ItemEntityAnvil(dir);
            var rows=List.of(frame(type,4,7,false),frame(type,8,8,false),frame(type,12,9,false),frame(type,14,7,true));
            store.initializeIfAbsent(CENTER,rows,1,()->{});
            var side=store.read(CENTER);
            try(var world=SavedWorldStart.open(root)){
                var maps=world.stockMapScaling();
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                var pending=new StockPlayInventoryOwner(null,0,()->true);
                pending.inventory().setSlot(0,0,new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(9)))));
                try(var guard=maps.observeFrameDraw(pending,()->true,()->null);
                    var near=new Peer(world,maps,files,1,OVER,new Vec3(4,64,4),variant?type:null);
                    var far=new Peer(world,maps,files,2,OVER,new Vec3(800,64,800),variant?"filled_map":null);
                    var other=new Peer(world,maps,files,3,END,new Vec3(4,64,4),null)){
                    if(variant){
                        out.append("inventory near ").append(near.drain()).append('\n');
                        out.append("inventory far ").append(far.drain()).append('\n');
                    }
                    var allocator=new AtomicInteger(100);
                    var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,allocator::incrementAndGet,
                            ()->{throw new AssertionError("saved identity");});
                    // Exactly the actual TicketedStockWorld production callback;
                    // no detached fake sender or guessed map ID is supplied.
                    owner.bindFixedFrameTracking(maps::fixedFrameMapEligible,stack->maps.tickFixedFrame(OVER,stack),maps::notePhysicalMapFrame);
                    owner.activate(CENTER);eq(allocator.get(),101);
                    var tracker=new FixedFrameTracker();
                    var pair=tracker.refresh(owner,near.position,2,CENTER::equals,CENTER::equals);
                    eq(pair.size(),4);
                    var decoded=PlayEntityMetadata.read(pair.get(2));
                    eq(decoded.entity(),101);
                    Stack carried=null;
                    for(var f:decoded.fields())if(f.value() instanceof PlayEntityMetadata.ItemStack item)carried=item.value();
                    eq(carried.count(),1);eq(carried.item(),StockItemData.id("minecraft:"+type));
                    eq(ITEMS.effective(carried,Component.MAP_ID),new NumberValue(7));
                    if(variant)for(var body:pair)out.append("pair ").append(HexFormat.of().formatHex(body)).append('\n');
                    eq(new FixedFrameTracker().refresh(owner,far.position,2,CENTER::equals,CENTER::equals).size(),0);
                    eq(new FixedFrameTracker().refresh(owner,other.position,2,p->false,CENTER::equals).size(),0);
                    var listed=Map.of(CENTER,1L);
                    var stale=owner.prepareResidents(List.of(),listed);
                    eq(owner.tickPrepared(stale,List.of(),Map.of(CENTER,2L),0,2),false);
                    near.expect(null);far.expect(null);other.expect(null);
                    // First run0 is the native initial section/needs-sync turn.
                    owner.tick(List.of(),listed,0,2);
                    if(variant){
                        out.append("frame 0 near ").append(near.drain()).append('\n');
                        out.append("frame 0 far ").append(far.drain()).append('\n');
                    }else{near.expect(FULL);far.expect(FULL);}
                    other.expect(null);
                    int runs=1;
                    for(int time=1;time<56;time++){
                        boolean active=time<3||time>=8;
                        owner.tick(active?List.of(CENTER):List.of(),listed,time,2);
                        String hash=null;
                        boolean due=active&&runs%10==0;
                        int run=runs;
                        if(active){if(runs==50)hash=DELTA;runs++;}
                        if(variant&&due){
                            out.append("frame ").append(run).append(" near ").append(near.drain()).append('\n');
                            out.append("frame ").append(run).append(" far ").append(far.drain()).append('\n');
                        }else {near.expect(hash);far.expect(hash);}
                        other.expect(null);
                    }
                    eq(runs,51);
                    // True listing withdrawal, then unload preserves physical rows;
                    // no later turn may read a stale fixed-frame receipt.
                    owner.tick(List.of(),Map.of(),56,2);owner.unload(CENTER);
                    owner.tick(List.of(),Map.of(),57,2);
                    near.expect(null);far.expect(null);other.expect(null);
                    eq(store.read(CENTER).digest(),side.digest());
                    eq(store.read(CENTER).entities(),side.entities());
                }
            }
            eq(Arrays.equals(mapBefore,Files.readAllBytes(folder.resolve("7.dat"))),true);
            return out.toString();
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        if(args.length==0||!args[0].equals("--native-variants"))exercise("filled_map");
        var output=new StringBuilder();
        for(var variant:VARIANTS)output.append(exercise(variant));
        if(args.length>0&&args[0].equals("--native-variants"))System.out.print(output);
        else {
            eq(digest(output.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII)),"abeebecf7e049feb8d5d8b85cc8271a7de06337173d76c717beb709d7ea49cac");
            System.out.println("fixed frame end-to-end: 17 exact stock map types, physical pairing and due frames to true same-level carriers, wrong-type/ID distinction, idle/retired and cold files unchanged");
        }
    }
}
