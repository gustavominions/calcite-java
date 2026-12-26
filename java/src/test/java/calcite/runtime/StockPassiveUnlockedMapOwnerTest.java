package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayMapPackets;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.file.*;
import java.io.IOException;

public final class StockPassiveUnlockedMapOwnerTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack map(int id){return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void write(Path path,Tag data)throws IOException{
        Files.createDirectories(path.getParent());
        byte[] image=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",data))));
        Files.write(path,AnvilCompression.GZIP.compress(image));
    }
    private static StockMapScaling.MapData data(boolean tracking,boolean locked){
        return new StockMapScaling.MapData("minecraft:overworld",0,0,0,tracking,true,locked,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null));
    }
    private record Player(StockPlayInventoryOwner inventory,StockLockedMapDelivery.Carrier receipt,AtomicReference<StockLockedMapDelivery.Pose> pose,String name){
        void slot(int slot,int id){
            var inv=inventory.inventory();
            for(int i=0;i<36;i++)if(inv.slot(i,inventory.selected())!=null)inv.setSlot(i,inventory.selected(),null);
            inv.setWorn(Equipment.OFFHAND,null);
            inv.setSlot(slot,inventory.selected(),map(id));
        }
        void offhand(int id){
            var inv=inventory.inventory();
            for(int i=0;i<36;i++)if(inv.slot(i,inventory.selected())!=null)inv.setSlot(i,inventory.selected(),null);
            inv.setWorn(Equipment.OFFHAND,map(id));
        }
        void location(boolean here,double x,double z,float yaw,long time){
            pose.set(new StockLockedMapDelivery.Pose(name,here?"minecraft:overworld":"minecraft:the_end",x,z,yaw,false,OptionalLong.of(time)));
        }
    }
    private static Player player(StockMapScaling owner,String name,int selected)throws Exception{
        var inventory=new StockPlayInventoryOwner(null,selected,()->true);
        var pose=new AtomicReference<>(new StockLockedMapDelivery.Pose(name,"minecraft:overworld",0,0,0,false));
        return new Player(inventory,owner.carrier(inventory,()->true,pose::get),pose,name);
    }
    private static String send(Player p,int id,boolean locked)throws Exception{
        var out=new ArrayList<byte[]>();
        p.receipt.tick(group->{out.addAll(group);return true;});
        if(out.isEmpty())return "-";
        eq(out.size(),1);var packet=PlayMapPackets.decode(out.getFirst());
        eq(packet.mapId(),id);eq(packet.locked(),locked);eq(packet.scale(),(byte)0);
        if(packet.patch().isPresent())eq(packet.patch().get(),new PlayMapPackets.ColorPatch(0,0,128,128,COLORS));
        return HexFormat.of().formatHex(out.getFirst());
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=root.resolve("data/minecraft/maps");
        write(folder.resolve("7.dat"),data(true,false).packedData());
        for(int i=8;i<=11;i++)write(folder.resolve(i+".dat"),data(false,false).packedData());
        write(folder.resolve("12.dat"),data(false,true).packedData());
        var originals=new HashMap<Path,byte[]>();
        try(var list=Files.list(folder)){for(var f:list.toList())originals.put(f,Files.readAllBytes(f));}
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var owner=world.stockMapScaling();var a=player(owner,"p1",0);var b=player(owner,"p2",4);var outsider=player(owner,"not carrying",0);
            b.slot(0,7);
            for(int i=0;i<32;i++){
                a.slot(i>=10&&i<20?0:1,7);
                a.location(i<10||i>=20,3+i*8.5,0,-95,i);b.location(true,-5,-8-i*10.5,42,i);
                out.add(send(i%2==0?a:b,7,false));eq(send(outsider,7,false),"-");
            }
            var third=player(owner,"p3",0);third.offhand(8);third.location(false,0,0,90,311);
            out.add(send(third,8,false));third.location(false,0,0,90,312);out.add(send(third,8,false));

            // The actual owner observes a now-selected map in its own level.
            // Future passive ticks in *any* holder must no longer send stale pixels.
            a.slot(0,7);a.location(true,3,0,-95,400);eq(send(a,7,false),"-");
            a.slot(1,7);eq(send(a,7,false),"-");b.slot(0,7);
            for(int i=0;i<10;i++){b.location(true,i*10,0,42,401+i);eq(send(b,7,false),"-");}
            // Same-level offhand on first observation, and selected slot other than zero.
            a.offhand(9);eq(send(a,9,false),"-");a.slot(2,9);eq(send(a,9,false),"-");
            b.slot(0,10);eq(send(b,10,false).equals("-"),false);b.slot(4,10);eq(send(b,10,false),"-");
            b.slot(0,10);eq(send(b,10,false),"-");
            // With no authoritative level receipt, a hand cannot authorize the no-draw subset.
            outsider.slot(0,11);outsider.pose.set(null);eq(send(outsider,11,false),"-");outsider.slot(1,11);eq(send(outsider,11,false),"-");
            // Ordinary locked maps may still be delivered in hand in the same level.
            a.slot(0,12);eq(send(a,12,true).equals("-"),false);
            a.receipt.close();b.receipt.close();third.receipt.close();outsider.receipt.close();
        }
        for(var e:originals.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-passive-unlocked-map");
        try{
            String table=exercise(root);
            if(args.length==1&&args[0].equals("--native-table"))System.out.print(table);
            else {
                String sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(table.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                eq(sha,"f1f04049ac0e621bd8deca579ee8d23fe474f4623f8bc95382e965cd698df410");
                System.out.println("stock passive unlocked maps: actual non-hand or different-level hand receipt, source raster unchanged, strict drawing refusal and own admitted recipients");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
