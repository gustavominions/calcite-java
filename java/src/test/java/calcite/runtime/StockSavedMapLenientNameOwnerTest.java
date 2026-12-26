package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

/** Native lenient optional banner names through the direct stock map packet owner. */
public final class StockSavedMapLenientNameOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final byte[] COLORS=new byte[16384];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Tag tag(String raw){var p=CommandSnbtPrefix.read(raw,0).orElseThrow();eq(p.end(),raw.length());return p.value();}
    private static ListTag rows(String... raw){return calcite.command.BlockSavedText.list(Arrays.stream(raw).map(StockSavedMapLenientNameOwnerTest::tag).toList());}
    private static CompoundTag data(boolean locked,Tag banners,Tag frames){
        var m=new LinkedHashMap<>(new StockMapScaling.MapData(DIM,0,0,1,false,false,locked).packedData().children());
        m.put("colors",new ByteArrayTag(COLORS));if(banners!=null)m.put("banners",banners);if(frames!=null)m.put("frames",frames);
        return new CompoundTag(m);
    }
    private static void write(Path file,CompoundTag data)throws IOException{
        Files.createDirectories(file.getParent());
        var root=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data));
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",root))));
    }
    private static Stack stack(int id){return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static String send(StockLockedMapDelivery.Carrier c,int id,int marks)throws IOException{
        var out=new ArrayList<byte[]>();c.tick(group->{out.addAll(group);return true;});
        if(marks<0){eq(out.size(),0);return "-";}
        eq(out.size(),1);var packet=PlayMapPackets.decode(out.getFirst());eq(packet.mapId(),id);eq(packet.locked(),true);
        eq(packet.patch().orElseThrow(),new PlayMapPackets.ColorPatch(0,0,128,128,COLORS));
        eq(packet.decorations().orElseThrow().size(),marks);
        eq(Arrays.equals(packet.encode(),out.getFirst()),true);
        return HexFormat.of().formatHex(out.getFirst());
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);var folder=root.resolve("data/minecraft/maps");
        var first=rows(
                "{pos:[I;-50,64,8],color:'red',name:-7b}",
                "{pos:[I;-40,64,8],color:'orange',name:-32000s}",
                "{pos:[I;-30,64,8],color:'yellow',name:12345}",
                "{pos:[I;-20,64,8],color:'lime',name:9223372036854770000L}",
                "{pos:[I;-10,64,8],color:'blue',name:1.25f}",
                "{pos:[I;0,64,8],color:'purple',name:-0.125d}",
                "{pos:[I;10,64,8],color:'pink',name:[B;1b,-2b]}",
                "{pos:[I;20,64,8],color:'gray',name:[I;1,2]}",
                "{pos:[I;30,64,8],color:'cyan',name:[L;1L,2L]}",
                "{pos:[I;40,64,8],name:[]}",
                "{pos:[I;50,64,8],color:'green',name:'retained'}",
                "{pos:[I;60,64,8],name:{keybind:'key.jump'}}");
        var second=rows(
                "{pos:[I;-12,64,8],color:'red',name:'original'}",
                "{pos:[I;10,64,8],color:'blue',name:[]}",
                "{pos:[I;-12,64,8],color:'green',name:17}",
                "{pos:[I;10,64,8],color:'red',name:{translate:'item.minecraft.map'}}");
        write(folder.resolve("40.dat"),data(true,first,null));
        write(folder.resolve("41.dat"),data(true,second,rows("{pos:[I;4,64,4],rotation:90,entity_id:99}")));
        write(folder.resolve("42.dat"),data(false,first,null));
        write(folder.resolve("43.dat"),data(true,rows("{pos:[I;1,64,2],name:{selector:'@a'}}"),null));
        write(folder.resolve("44.dat"),data(true,new ListTag(10,List.of(new CompoundTag(Map.of(
                "pos",new IntArrayTag(new int[]{2,64,2}),"name",new IntArrayTag(new int[65]))))),null));
        write(folder.resolve("45.dat"),data(true,rows("{pos:[I;1,64,2],name:['text',2]}"),null));
        var originals=new LinkedHashMap<Path,byte[]>();try(var paths=Files.list(folder)){for(var f:paths.toList())originals.put(f,Files.readAllBytes(f));}
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var inv=new PlayerInventory<Stack>();inv.setSlot(0,0,stack(40));var uuid=new UUID(2026,1);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();
            var player=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
            var other=new StockPlayInventoryOwner(null,0,()->true,null,maps,world.stockPlayerInventory());
            eq(maps.fixedFrameMapEligible(40),false);
            eq(maps.savedOnlyLockSource(42,maps.snapshot(42)),false);
            eq(StockSavedMapDecorations.read(maps.snapshot(40).contents()),null);
            var projection=StockSavedMapDecorations.readDirect(maps.snapshot(40).contents());
            eq(projection.omittedNames(),10);eq(projection.omittedRows(),false);eq(projection.partial(),true);
            eq(projection.marks().size(),12);
            try(var carrier=maps.carrier(player,()->true,()->new StockLockedMapDelivery.Pose("holder",DIM,0,0,0,false));
                var observer=maps.carrier(other,()->true,()->new StockLockedMapDelivery.Pose("other",DIM,0,0,0,false))){
                out.add(send(carrier,40,12));out.add(send(carrier,40,-1));eq(send(observer,40,-1),"-");
                eq(maps.fixedFrameMapEligible(40),false);
                player.inventory().setSlot(0,0,stack(41));out.add(send(carrier,41,3));eq(send(observer,41,-1),"-");
                for(int id:List.of(43,44,45)){player.inventory().setSlot(0,0,stack(id));eq(send(carrier,id,-1),"-");}
            }
        }
        // No new authority appears on cold world reopen; real persisted
        // holder still sees the same optional-name projection.
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();
            var player=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
            try(var carrier=maps.carrier(player,()->true,()->new StockLockedMapDelivery.Pose("holder",DIM,0,0,0,false))){
                out.add(send(carrier,40,12));eq(maps.fixedFrameMapEligible(40),false);
            }
        }
        for(var e:originals.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-map-partial-rows");
        try{
            var out=exercise(root);
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(out);
            else{
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(out.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"c79b19bfcd79791be3dff3fe07f3619b0ae147a2865acf16003007eb157fc2d1");
                System.out.println("saved map optional names: definite noncomponents omitted, native ordered marker replacement, direct and cold owner, strict frame/LOCK/interactive gates");
            }
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
