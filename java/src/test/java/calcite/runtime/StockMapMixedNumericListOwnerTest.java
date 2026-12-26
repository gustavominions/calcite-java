package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemTransient.MapStep;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

public final class StockMapMixedNumericListOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final int PIXELS=128*128;
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag wrap(Tag t){return new CompoundTag(Map.of("",t));}
    private static Tag color(int i){
        int v=i*73+11;
        return switch(i%6){
            case 0->new ByteTag((byte)v);case 1->new ShortTag((short)(v+256));
            case 2->new IntTag(v-65536);case 3->new LongTag(4294967296L+v);
            case 4->new FloatTag(v+.75F);default->new DoubleTag(-v-.75D);
        };
    }
    private static ListTag mixed(int n,int bad){
        var values=new ArrayList<Tag>(n);
        for(int i=0;i<n;i++)values.add(wrap(i==n-1?switch(bad){
            case 1->new StringTag("bad");
            case 2->wrap(new IntTag(17));
            case 3->new CompoundTag(Map.of("",new IntTag(17),"extra",new IntTag(1)));
            default->color(i);
        }:color(i)));
        return new ListTag(10,values);
    }
    private static byte[] expected(){
        var out=new byte[PIXELS];
        for(int i=0;i<out.length;i++)out[i]=(byte)(i%6==5?-(i*73+11):i*73+11);
        return out;
    }
    private static ListTag position(Tag... v){return new ListTag(10,Arrays.stream(v).map(StockMapMixedNumericListOwnerTest::wrap).map(t->(Tag)t).toList());}
    private static CompoundTag map(Tag colors,boolean locked,boolean markers){
        var data=new LinkedHashMap<>(new StockMapScaling.MapData(DIM,0,0,1,false,false,locked).packedData().children());
        data.put("colors",colors);
        if(markers){
            data.put("banners",new ListTag(10,List.of(new CompoundTag(Map.of("pos",position(new ShortTag((short)-40),
                    new IntTag(64),new FloatTag(12.8F)),"color",new StringTag("red"),"name",new StringTag("mixed"))))));
            data.put("frames",new ListTag(10,List.of(new CompoundTag(Map.of("pos",position(new LongTag(4294967316L),
                    new ByteTag((byte)60),new DoubleTag(-10.6D)),"rotation",new IntTag(270),"entity_id",new IntTag(19))))));
        }
        return new CompoundTag(data);
    }
    private static void write(Path file,CompoundTag data)throws IOException{
        Files.createDirectories(file.getParent());
        var root=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data));
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",root))));
    }
    private static Stack stack(int id){return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static String send(StockLockedMapDelivery.Carrier c,int id,byte[] pixels)throws IOException{
        var out=new ArrayList<byte[]>();c.tick(group->{out.addAll(group);return true;});
        if(pixels==null){eq(out.size(),0);return "-";}
        eq(out.size(),1);var pkt=PlayMapPackets.decode(out.getFirst());eq(pkt.mapId(),id);eq(pkt.locked(),true);
        eq(pkt.patch().orElseThrow(),new PlayMapPackets.ColorPatch(0,0,128,128,pixels));
        eq(Arrays.equals(out.getFirst(),pkt.encode()),true);
        return HexFormat.of().formatHex(out.getFirst());
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);var folder=root.resolve("data/minecraft/maps");
        write(folder.resolve("1.dat"),map(mixed(PIXELS,0),true,true));
        write(folder.resolve("2.dat"),map(mixed(7,0),true,false));
        write(folder.resolve("3.dat"),map(mixed(PIXELS,1),true,false));
        write(folder.resolve("4.dat"),map(mixed(7,2),true,false));
        write(folder.resolve("5.dat"),map(mixed(7,3),true,false));
        write(folder.resolve("6.dat"),map(mixed(PIXELS,0),false,false));
        var index=folder.resolve("last_id.dat");write(index,new CompoundTag(Map.of("map",new IntTag(6))));
        var originals=new LinkedHashMap<Path,byte[]>();for(int i=1;i<=6;i++){var f=folder.resolve(i+".dat");originals.put(f,Files.readAllBytes(f));}
        var bytes=expected();var blank=new byte[PIXELS];var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var inv=new PlayerInventory<Stack>();inv.setSlot(0,0,stack(1));var uuid=new UUID(2026,1);
            files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
            var owner=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
            var other=new StockPlayInventoryOwner(null,0,()->true,null,maps,world.stockPlayerInventory());
            try(var carrier=maps.carrier(owner,()->true,()->new StockLockedMapDelivery.Pose("holder",DIM,0,0,0,false));
                var observer=maps.carrier(other,()->true,()->new StockLockedMapDelivery.Pose("observer",DIM,0,0,0,false))){
                out.add(send(carrier,1,bytes));eq(send(observer,1,null),"-");
                owner.inventory().setSlot(0,0,stack(2));out.add(send(carrier,2,blank));
                for(int i=3;i<=5;i++){owner.inventory().setSlot(0,0,stack(i));eq(maps.snapshot(i),null);out.add(send(carrier,i,null));}
                eq(Arrays.equals(maps.snapshot(6).contents().colors().value(),bytes),true);
                var result=new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(6)),
                        new Change(Component.MAP_POST_PROCESSING,MapStep.LOCK)));
                var made=maps.process(result);
                eq(ScalarItemStacks.builtin().effective(made,Component.MAP_ID),new NumberValue(7));
                eq(ScalarItemStacks.builtin().effective(made,Component.MAP_POST_PROCESSING),null);
                owner.inventory().setSlot(0,0,made);out.add(send(carrier,7,bytes));eq(send(observer,7,null),"-");
            }
        }
        for(var e:originals.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        try(var world=SavedWorldStart.open(root)){
            var data=world.stockMapScaling().snapshot(7).packedData();
            eq(data.children().get("colors"),new ByteArrayTag(bytes));eq(data.children().get("locked"),new ByteTag((byte)1));
            eq(Files.notExists(folder.resolve("8.dat")),true);
        }
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-map-mixed-numeric-list");
        try{
            var out=exercise(root);
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(out);
            else{
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(out.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"5b46a173518317054b9cc7435f7125e7f2434c1f9b67241c6fef0d2ca441e973");
                System.out.println("mixed saved map numeric lists: physical NbtOps unwrap, six raster tag kinds, mixed marker positions, invalid whole refusal, canonical durable LOCK, exact holder packets");
            }
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
