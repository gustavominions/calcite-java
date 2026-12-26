package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.nio.file.*;
import java.time.Clock;
import java.io.IOException;

/** Real held fixed frame and ordinary player map owner, no drawing or extra recipient. */
public final class StockPassiveUnlockedFrameOwnerTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end",VARIANT="minecraft:woodland_mansion_map",CLASSIC="minecraft:filled_map";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(73*i+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack map(String type,int id){return new Stack(StockItemData.id(type),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static CompoundTag frame(int x,int id,boolean named){
        var components=new LinkedHashMap<String,Tag>();components.put("minecraft:map_id",new IntTag(id));
        if(named)components.put("minecraft:custom_name",new StringTag("unsupported frame"));
        var row=new LinkedHashMap<String,Tag>();
        row.put("id",new StringTag("minecraft:item_frame"));row.put("UUID",LiveItemEntities.uuidTag(new UUID(2026,100+x)));
        row.put("Pos",new ListTag(6,List.of(new DoubleTag(x+.5),new DoubleTag(64.5),new DoubleTag(4.5))));
        row.put("block_pos",new IntArrayTag(new int[]{x,64,4}));row.put("Facing",new ByteTag((byte)5));row.put("Fixed",new ByteTag((byte)1));
        row.put("Item",new CompoundTag(Map.of("id",new StringTag(VARIANT),"count",new IntTag(3),"components",new CompoundTag(components))));
        return new CompoundTag(row);
    }
    private static void write(Path path,boolean tracking)throws IOException{
        Files.createDirectories(path.getParent());
        var data=new StockMapScaling.MapData(OVER,64,64,1,tracking,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null)).packedData();
        byte[] image=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data))));
        Files.write(path,AnvilCompression.GZIP.compress(image));
    }
    private static StockPlayInventoryOwner inventory(SavedWorldStart world,PlayerSaveFiles files,StockMapScaling maps,
                                                     int serial,String type,int id,int slot)throws Exception{
        var uuid=new UUID(2026,serial);var inv=new PlayerInventory<Stack>();
        if(slot==40)inv.setWorn(PlayerInventory.Equipment.OFFHAND,map(type,id));
        else inv.setSlot(slot,0,map(type,id));
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
    }
    private static StockLockedMapDelivery.Pose pose(String name,String dim,double x){
        return new StockLockedMapDelivery.Pose(name,dim,x,x,0,false,OptionalLong.of(0));
    }
    private static final class Peer implements AutoCloseable{
        final StockPlayInventoryOwner inventory;
        final StockLockedMapDelivery.Carrier carrier;
        final StockLockedMapDelivery.FrameDrawGuard guard;
        final ArrayList<byte[]> output=new ArrayList<>();
        final AtomicReference<StockLockedMapDelivery.Pose> pose;
        Peer(SavedWorldStart world,PlayerSaveFiles files,StockMapScaling maps,int serial,String type,int slot,String dim,double x)throws Exception{
            inventory=inventory(world,files,maps,serial,type,7,slot);
            pose=new AtomicReference<>(pose("peer"+serial,dim,x));
            guard=maps.observeFrameDraw(inventory,()->true,pose::get);
            carrier=maps.carrier(inventory,()->true,pose::get);
            tick();eq(output.size(),1);
        }
        void tick()throws IOException{carrier.tick(group->{output.addAll(group);return true;});}
        String drain()throws Exception{
            if(output.isEmpty())return "-";
            eq(output.size(),1);var body=output.removeFirst();var packet=PlayMapPackets.decode(body);
            eq(packet.mapId(),7);eq(packet.locked(),false);eq(packet.scale(),(byte)1);
            if(packet.patch().isPresent())eq(packet.patch().orElseThrow(),new PlayMapPackets.ColorPatch(0,0,128,128,COLORS));
            return HexFormat.of().formatHex(body);
        }
        public void close(){carrier.close();guard.close();}
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);var folder=root.resolve("data/minecraft/maps");
        for(int i=7;i<=10;i++)write(folder.resolve(i+".dat"),i==8);
        var before=new LinkedHashMap<Path,byte[]>();try(var paths=Files.list(folder)){for(var path:paths.toList())before.put(path,Files.readAllBytes(path));}
        var dir=root.resolve("dimensions/minecraft/overworld/entities");Files.createDirectories(dir);
        var store=new ItemEntityAnvil(dir);
        store.initializeIfAbsent(CENTER,List.of(frame(4,7,false),frame(8,8,false),frame(10,9,false),frame(12,10,false),frame(14,7,true)),1,()->{});
        var side=store.read(CENTER);var out=new StringBuilder();
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            // A real admitted stock inventory whose ordinary carrier has
            // not ticked: no publisher and no recipient identity.
            var pendingUnknown=inventory(world,files,maps,4,CLASSIC,9,0);
            var pendingNear=inventory(world,files,maps,5,CLASSIC,10,40);
            try(var unknown=maps.observeFrameDraw(pendingUnknown,()->true,()->null);
                var dangerous=maps.observeFrameDraw(pendingNear,()->true,()->pose("pending",OVER,4));
                var near=new Peer(world,files,maps,1,VARIANT,1,OVER,4); // passive direct slot
                var far=new Peer(world,files,maps,2,CLASSIC,0,OVER,800); // selected, fully clipped
                var other=new Peer(world,files,maps,3,VARIANT,40,END,4)){ // offhand, other dimension
                out.append("inventory near ").append(near.drain()).append('\n');
                out.append("inventory far ").append(far.drain()).append('\n');
                out.append("inventory other ").append(other.drain()).append('\n');
                var ids=new AtomicInteger(100);
                var resident=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,ids::incrementAndGet,
                        ()->{throw new AssertionError("physical frame UUID");});
                resident.bindFixedFrameTracking(maps::fixedFrameMapEligible,stack->maps.tickFixedFrame(OVER,stack),maps::notePhysicalMapFrame);
                resident.activate(CENTER);eq(ids.get(),101);
                eq(maps.fixedFrameMapEligible(7),true);
                for(int i=8;i<=10;i++)eq(maps.fixedFrameMapEligible(i),false);
                var tracker=new FixedFrameTracker();
                var pair=tracker.refresh(resident,new Vec3(4,64,4),2,CENTER::equals,CENTER::equals);eq(pair.size(),4);
                for(var body:pair)out.append("pair ").append(HexFormat.of().formatHex(body)).append('\n');
                var metadata=PlayEntityMetadata.read(pair.get(2));eq(metadata.entity(),101);
                for(var field:metadata.fields())if(field.value() instanceof PlayEntityMetadata.ItemStack item){
                    eq(item.value().item(),StockItemData.id(VARIANT));eq(item.value().count(),1);
                }
                eq(new FixedFrameTracker().refresh(resident,new Vec3(800,64,800),2,CENTER::equals,CENTER::equals).size(),0);
                var listed=Map.of(CENTER,1L);var stale=resident.prepareResidents(List.of(),listed);
                eq(resident.tickPrepared(stale,List.of(),Map.of(CENTER,2L),0,2),false);
                eq(near.drain(),"-");eq(far.drain(),"-");eq(other.drain(),"-");
                resident.tick(List.of(),listed,0,2);
                out.append("frame 0 near ").append(near.drain()).append('\n');
                out.append("frame 0 far ").append(far.drain()).append('\n');
                eq(other.drain(),"-");
                int runs=1,time=1;
                for(;runs<60;time++){
                    boolean active=time<3||time>=8;boolean due=active&&runs%10==0;
                    resident.tick(active?List.of(CENTER):List.of(),listed,time,2);
                    if(due){
                        out.append("frame ").append(runs).append(" near ").append(near.drain()).append('\n');
                        out.append("frame ").append(runs).append(" far ").append(far.drain()).append('\n');
                    }else{eq(near.drain(),"-");eq(far.drain(),"-");}
                    eq(other.drain(),"-");if(active)runs++;
                }
                // A same-ID classic item enters possible drawing range
                // before its next ordinary inventory turn; the frame
                // callback itself must fence the shared raster now.
                far.pose.set(pose("peer2",OVER,4));
                eq(near.drain(),"-");eq(far.drain(),"-");eq(other.drain(),"-");
                resident.tick(List.of(CENTER),listed,time++,2);
                eq(maps.fixedFrameMapEligible(7),false);
                eq(near.drain(),"-");eq(far.drain(),"-");eq(other.drain(),"-");
                far.pose.set(pose("peer2",OVER,800));
                for(var p:List.of(near,far,other)){p.tick();eq(p.drain(),"-");}
                for(int i=0;i<12;i++)resident.tick(List.of(CENTER),listed,time++,2);
                eq(near.drain(),"-");eq(far.drain(),"-");eq(other.drain(),"-");
                out.append("draw_guard clipped true offlevel true in-range false\n");
                resident.tick(List.of(),Map.of(),time++,2);resident.unload(CENTER);resident.activate(CENTER);
                eq(ids.get(),101);eq(new FixedFrameTracker().refresh(resident,new Vec3(4,64,4),2,CENTER::equals,CENTER::equals).size(),0);
                eq(store.read(CENTER).digest(),side.digest());eq(store.read(CENTER).entities(),side.entities());
            }
        }
        for(var e:before.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return out.toString();
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-unlocked-fixed-frame");
        try{
            var output=exercise(root);
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(output);
            else {
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(output.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"a6caf5fe6d28408b8b9b7094f4f23c15b988f7fd15320c553a1272f17c221343");
                System.out.println("real unlocked nontracking map frame: native no-draw selected/offlevel proof, exact same-level due packets, pending unknown/draw guard, global re-entry refusal, physical saves unchanged");
            }
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
