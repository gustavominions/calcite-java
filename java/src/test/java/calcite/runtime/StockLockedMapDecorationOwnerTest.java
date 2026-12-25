package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayMapPackets;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.util.*;
import java.nio.file.*;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

public final class StockLockedMapDecorationOwnerTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack map(int id){return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void write(Path path,Tag data)throws IOException{
        Files.createDirectories(path.getParent());
        byte[] image=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",data))));
        Files.write(path,AnvilCompression.GZIP.compress(image));
    }
    private static StockMapScaling.MapData data(boolean unlimited){
        return new StockMapScaling.MapData("minecraft:overworld",0,0,0,true,unlimited,true,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null));
    }
    private record Player(StockPlayInventoryOwner inventory,StockLockedMapDelivery.Carrier receipt,AtomicReference<StockLockedMapDelivery.Pose> pose,String name){
        void set(Stack stack){inventory.inventory().setSlot(0,0,stack);}
        void location(double x,double z,float yaw,boolean here,boolean hidden){
            pose.set(new StockLockedMapDelivery.Pose(name,here?"minecraft:overworld":"minecraft:the_end",x,z,yaw,hidden));
        }
    }
    private static Player player(StockMapScaling owner,String name)throws Exception{
        var inventory=new StockPlayInventoryOwner(null,0,()->true);
        var pose=new AtomicReference<>(new StockLockedMapDelivery.Pose(name,"minecraft:overworld",0,0,0,false));
        return new Player(inventory,owner.carrier(inventory,()->true,pose::get),pose,name);
    }
    private static String send(Player p,int id)throws Exception{
        var out=new ArrayList<byte[]>();
        p.receipt.tick(group->{out.addAll(group);return true;});
        if(out.isEmpty())return "-";
        eq(out.size(),1);
        var packet=PlayMapPackets.decode(out.getFirst());
        eq(packet.mapId(),id);eq(packet.locked(),true);eq(packet.scale(),(byte)0);
        if(packet.patch().isPresent())eq(packet.patch().get(),new PlayMapPackets.ColorPatch(0,0,128,128,COLORS));
        return HexFormat.of().formatHex(out.getFirst());
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=root.resolve("data/minecraft/maps");var seven=folder.resolve("7.dat");var eight=folder.resolve("8.dat");
        write(seven,data(false).packedData());write(eight,data(true).packedData());
        byte[] before=Files.readAllBytes(seven),beforeWide=Files.readAllBytes(eight);
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var owner=world.stockMapScaling();
            var a=player(owner,"p1");var b=player(owner,"p2");var outsider=player(owner,"outsider");
            a.set(map(7));b.set(map(7));eq(send(outsider,7),"-");
            for(int i=0;i<32;i++){
                double ax=-70.+i*6.5;double az=i%3==0?-63.0:20.25-i;
                float ayaw=(float)(-179.+i*17.);
                double bx=i<5?10.25:i<10?80.:i<14?320.:-17.25+i;
                double bz=i%2==0?-11.75:63.0;
                a.location(ax,az,ayaw,true,false);b.location(bx,bz,-90F,!(i>=14&&i<18),i>=19&&i<23);
                out.add(send(i%2==0?a:b,7));eq(send(outsider,7),"-");
            }
            a.location(3,4,7,true,false);b.set(null);out.add(send(a,7));
            b.location(8,8,11,true,false);b.set(map(7));out.add(send(b,7));
            b.receipt.close();out.add(send(a,7));
            var c=player(owner,"p2");c.set(map(7));c.location(8,8,11,true,false);out.add(send(c,7));
            a.set(map(8));
            for(int i=0;i<18;i++){
                a.location(i*55.25,-650.,-45F,true,false);out.add(send(a,8));
            }
            // The map holder's actual pose is required. No arbitrary caller can
            // make its tracked position appear without a current owner sample.
            outsider.pose.set(null);outsider.set(map(8));eq(send(outsider,8),"-");
            outsider.receipt.close();a.receipt.close();c.receipt.close();
        }
        eq(Arrays.equals(before,Files.readAllBytes(seven)),true);eq(Arrays.equals(beforeWide,Files.readAllBytes(eight)),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-map-decorations-owner");
        try{
            var table=exercise(root);
            if(args.length==1&&args[0].equals("--native-table"))System.out.print(table);
            else {
                var sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(table.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                eq(sha,"6070359270b3dbc1a3baadd9cf4da6bdb95d40035ac2c6cd5c85f8997b1ce4e3");
                var path=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
                if(path!=null){
                    var equipment=StockLockedMapDelivery.hiddenEquipment(calcite.wire.PinnedVanillaRegistrySnapshot.load(Path.of(path)));
                    if(equipment==null)throw new AssertionError("missing negotiated map invisibility equipment");
                    System.out.println("actual pinned map invisibility equipment has "+equipment.size()+" items");
                }
                System.out.println("stock locked tracking maps: player marker movement, ordinary off-map/unlimited, hidden and dimensions, holder/rejoin and dirty cadence");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
