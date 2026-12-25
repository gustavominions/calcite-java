package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayMapPackets;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.util.*;
import java.nio.file.*;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class StockLockedMapDeliveryTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack map(int id){return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void write(Path path,Tag data)throws IOException{
        Files.createDirectories(path.getParent());
        byte[] image=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",data))));
        Files.write(path,AnvilCompression.GZIP.compress(image));
    }
    private static StockMapScaling.MapData data(boolean locked,boolean tracking){
        return new StockMapScaling.MapData("minecraft:overworld",64,64,1,tracking,false,locked,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,null,null));
    }
    private record Player(StockPlayInventoryOwner inventory,StockLockedMapDelivery.Carrier receipt,AtomicBoolean active){
        void set(int slot,Stack stack){inventory.inventory().setSlot(slot,0,stack);}
    }
    private static Player player(StockMapScaling owner)throws Exception{
        var inventory=new StockPlayInventoryOwner(null,0,()->true);var active=new AtomicBoolean(true);
        return new Player(inventory,owner.carrier(inventory,active::get),active);
    }
    private static String send(Player p)throws Exception{
        var output=new ArrayList<byte[]>();
        p.receipt.tick(group->{output.addAll(group);return true;});
        if(output.isEmpty())return "-";
        eq(output.size(),1);
        var packet=PlayMapPackets.decode(output.getFirst());
        eq(packet.mapId(),7);eq(packet.locked(),true);eq(packet.scale(),(byte)1);
        eq(packet.decorations(),Optional.of(List.of()));eq(packet.patch().get(),new PlayMapPackets.ColorPatch(0,0,128,128,COLORS));
        return HexFormat.of().formatHex(output.getFirst());
    }
    private static String exercise(Path dir)throws Exception{
        SavedWorldStartTest.setUp(dir);
        var maps=dir.resolve("data/minecraft/maps");var seven=maps.resolve("7.dat");
        write(seven,data(true,false).packedData());
        write(maps.resolve("8.dat"),data(true,true).packedData());write(maps.resolve("9.dat"),data(false,false).packedData());
        Files.write(maps.resolve("10.dat"),new byte[]{3,20,20});
        byte[] before=Files.readAllBytes(seven);
        String table;
        try(var world=SavedWorldStart.open(dir)){
            var owner=world.stockMapScaling();var a=player(owner);a.set(0,map(7));var b=player(owner);
            var r=new ArrayList<String>();
            r.add(send(a));b.set(0,map(7));r.add(send(b));r.add(send(a));
            a.set(0,null);eq(send(a),"-");a.set(0,map(7));r.add(send(a));
            a.set(0,null);r.add(send(b));a.set(0,map(7));r.add(send(a));
            b.receipt.close();r.add(send(a));var c=player(owner);c.set(0,map(7));c.inventory.inventory().setWorn(Equipment.OFFHAND,map(7));r.add(send(c));
            table=String.join("\n",r)+"\n";eq(send(c),"-");
            var d=player(owner);d.set(0,map(7));var attempts=new ArrayList<byte[]>();
            d.receipt.tick(group->{attempts.addAll(group);return false;});eq(attempts.size(),1);
            eq(send(d),r.getFirst());eq(send(d),"-");
            d.set(0,map(8));eq(send(d),"-");d.set(0,map(9));eq(send(d),"-");
            d.set(0,map(900000));eq(send(d),"-");
            d.set(0,map(10));eq(send(d),"-");eq(send(d),"-");
            // Map recipient state is private to each life; a closed receipt never sends.
            c.receipt.close();eq(send(c),"-");
            var third=player(owner);third.inventory.inventory().setWorn(Equipment.OFFHAND,map(7));eq(send(third),r.getFirst());
            var decorated=player(owner);
            var marks=new calcite.wire.StockItemOrnaments.MapMarks(Map.of("target",
                    new calcite.wire.StockItemOrnaments.Mark("minecraft:red_x",0,0,0)));
            var row=new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(7)),
                    new Change(Component.MAP_DECORATIONS,marks)));
            decorated.set(0,row);eq(send(decorated),"-");
            // Native named decorations persist on the map even when its stack changes.
            decorated.set(0,map(7));eq(send(decorated),"-");
            decorated.receipt.close();a.receipt.close();d.receipt.close();third.receipt.close();
        }
        eq(Arrays.equals(before,Files.readAllBytes(seven)),true);
        return table;
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-locked-map-recipient");
        try{
            String table=exercise(root);
            if(args.length==1&&args[0].equals("--native-table"))System.out.print(table);
            else {
                String sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(table.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                eq(sha,"62923bea4260b417bddf0b1be5c823f98364844a1b147bdc341e5917a81a6301");
                System.out.println("stock locked map owner: four raw native packets; first/rejoin/duplicate-holder updates, own recipient, failure not acknowledged, unsupported maps omitted, original save unchanged");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
