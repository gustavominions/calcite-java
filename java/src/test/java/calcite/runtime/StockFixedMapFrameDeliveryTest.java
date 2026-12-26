package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.NbtCodec;
import calcite.wire.PlayMapPackets;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.file.*;
import java.io.IOException;

/** Physical map files, real ordinary recipient owners and the fixed frame callback. */
public final class StockFixedMapFrameDeliveryTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end";
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(73*i+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack map(int id){return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static void write(Path path,StockMapScaling.MapData data)throws IOException{
        Files.createDirectories(path.getParent());
        byte[] image=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",data.packedData()))));
        Files.write(path,AnvilCompression.GZIP.compress(image));
    }
    private static StockMapScaling.MapData data(boolean tracking,boolean locked,Tag frames){
        return new StockMapScaling.MapData(OVER,64,64,1,tracking,false,locked,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,frames,null));
    }
    private static final class Recipient implements AutoCloseable {
        final String name;
        final StockPlayInventoryOwner inventory;
        final StockLockedMapDelivery.Carrier carrier;
        final AtomicReference<StockLockedMapDelivery.Pose> position=new AtomicReference<>();
        final ArrayList<byte[]> sent=new ArrayList<>();
        Recipient(StockMapScaling maps,String name)throws Exception{
            this.name=name;inventory=new StockPlayInventoryOwner(null,0,()->true);
            pose(OVER,false);carrier=maps.carrier(inventory,()->true,position::get);
        }
        void pose(String dimension,boolean hidden){
            position.set(new StockLockedMapDelivery.Pose(name,dimension,800,800,0,hidden,OptionalLong.of(0)));
        }
        void has(boolean has){inventory.inventory().setSlot(0,0,has?map(7):null);}
        void tick()throws IOException{carrier.tick(group->{sent.addAll(group);return true;});}
        String drain()throws IOException{
            if(sent.isEmpty())return "-";
            eq(sent.size(),1);
            var body=sent.removeFirst();var packet=PlayMapPackets.decode(body);
            eq(packet.mapId(),7);eq(packet.locked(),true);eq(packet.scale(),(byte)1);
            if(packet.patch().isPresent())eq(packet.patch().get(),new PlayMapPackets.ColorPatch(0,0,128,128,COLORS));
            if(packet.decorations().isPresent())eq(packet.decorations().get(),List.of());
            return HexFormat.of().formatHex(body);
        }
        public void close(){carrier.close();}
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=root.resolve("data/minecraft/maps");
        write(folder.resolve("7.dat"),data(false,true,null));
        write(folder.resolve("8.dat"),data(true,true,null));
        write(folder.resolve("9.dat"),data(false,false,null));
        write(folder.resolve("10.dat"),data(false,true,new ListTag(10,List.of(new CompoundTag(Map.of(
                "pos",new IntArrayTag(new int[]{4,5,6}),"rotation",new IntTag(90),"entity_id",new IntTag(99)))))));
        var originals=new LinkedHashMap<Path,byte[]>();
        try(var files=Files.list(folder)){for(var f:files.toList())originals.put(f,Files.readAllBytes(f));}
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var owner=world.stockMapScaling();
            var pending=new StockPlayInventoryOwner(null,0,()->true);
            pending.inventory().setSlot(0,0,map(9));
            try(var guard=owner.observeFrameDraw(pending,()->true,()->null)){
                eq(owner.fixedFrameMapEligible(7),true);
                for(int i=8;i<=11;i++)eq(owner.fixedFrameMapEligible(i),false);
            }
            try(var a=new Recipient(owner,"a");var b=new Recipient(owner,"b");var c=new Recipient(owner,"c")){
                b.has(true);c.pose(END,false);
                for(int i=0;i<18;i++){
                    if(i==4)b.has(false);
                    if(i==6)a.pose(OVER,true);
                    if(i==8){a.pose(OVER,false);b.has(true);}
                    if(i==11)c.has(true);
                    if(i==13)c.pose(OVER,false);
                    if(i==15)c.pose(END,false);
                    for(var player:List.of(a,b,c)){player.tick();out.add(i+" inventory "+player.name+" "+player.drain());}
                    // Same-level recipients are proven real live peers even when
                    // their positions (800,800) are far outside frame tracking.
                    owner.tickFixedFrame(OVER,map(7));
                    for(var player:List.of(a,b,c))
                        out.add(i+" frame "+player.name+" "+player.drain());
                    // Invalid maps do not create a frame carrier or a new packet.
                    for(int id=8;id<=11;id++)owner.tickFixedFrame(OVER,map(id));
                    for(var player:List.of(a,b,c))eq(player.drain(),"-");
                }
                // The actual lifetime close is removed from the candidate recipients.
                b.close();
                owner.tickFixedFrame(OVER,map(7));
                eq(b.drain(),"-");eq(c.drain(),"-");
            }
        }
        for(var e:originals.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-fixed-map-frame");
        try{
            String out=exercise(root);
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(out);
            else{
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(out.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"7ecb6c801d44e4f4e33141a5df188c472b55b4623deb714fc577c2b1ce98ef22");
                System.out.println("fixed map frame callback: physical immutable saved maps, shared inventory/frame recipient state, actual level sinks, no forged source or cross-level packets");
            }
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
