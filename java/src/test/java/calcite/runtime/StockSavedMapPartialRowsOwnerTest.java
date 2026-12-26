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

/** Native saved list partials through the direct stock map packet owner. */
public final class StockSavedMapPartialRowsOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final byte[] COLORS=new byte[16384];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Tag tag(String raw){var p=CommandSnbtPrefix.read(raw,0).orElseThrow();eq(p.end(),raw.length());return p.value();}
    private static ListTag rows(String... raw){return calcite.command.BlockSavedText.list(Arrays.stream(raw).map(StockSavedMapPartialRowsOwnerTest::tag).toList());}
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
        write(folder.resolve("30.dat"),data(true,rows(
                "{pos:[I;-30,64,2],color:'red',name:'first'}",
                "{pos:[I;0,64],name:'short'}",
                "'noncompound'",
                "{pos:['x','y','z'],name:'bad'}",
                "{color:'green'}",
                "{pos:[I;5,64,4],color:'blue',name:'second'}",
                "{pos:[I;-30,64,2],color:'white',name:'replacement'}"),
                rows("{pos:[I;1,64,3],rotation:90,entity_id:11}",
                        "{pos:[I;2,64,3],rotation:'bad',entity_id:12}",
                        "{pos:[I;3,64,3],rotation:180}",
                        "{pos:[I;4,64],rotation:270,entity_id:14}",
                        "4",
                        "{pos:[I;5,64,3],rotation:180,entity_id:11}",
                        "{pos:[I;6,64,3],rotation:0,entity_id:15}")));
        write(folder.resolve("31.dat"),data(true,new StringTag("not-a-list"),rows("{pos:[I;-8,64,2],rotation:90,entity_id:7}")));
        write(folder.resolve("32.dat"),data(true,rows("{pos:[I;1,64],name:'short'}"),null));
        write(folder.resolve("33.dat"),data(true,rows("{pos:[I;1,64,2],name:{selector:'@a'}}"),null));
        write(folder.resolve("34.dat"),data(false,rows("{pos:[I;2,64],name:'bad'}"),null));
        write(folder.resolve("35.dat"),data(true,new ListTag(10,List.of(new CompoundTag(Map.of("pos",new IntArrayTag(new int[65]))))),null));
        var originals=new LinkedHashMap<Path,byte[]>();try(var paths=Files.list(folder)){for(var f:paths.toList())originals.put(f,Files.readAllBytes(f));}
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var inv=new PlayerInventory<Stack>();inv.setSlot(0,0,stack(30));var uuid=new UUID(2026,1);
            files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
            var player=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
            var other=new StockPlayInventoryOwner(null,0,()->true,null,maps,world.stockPlayerInventory());
            eq(maps.fixedFrameMapEligible(32),false);
            var partial=StockSavedMapDecorations.readDirect(maps.snapshot(30).contents());
            eq(partial.omittedBanners(),4);eq(partial.omittedFrames(),4);eq(partial.partial(),true);
            try(var carrier=maps.carrier(player,()->true,()->new StockLockedMapDelivery.Pose("holder",DIM,0,0,0,false));
                var observer=maps.carrier(other,()->true,()->new StockLockedMapDelivery.Pose("other",DIM,0,0,0,false))){
                out.add(send(carrier,30,4));out.add(send(carrier,30,-1));eq(send(observer,30,-1),"-");
                player.inventory().setSlot(0,0,stack(31));out.add(send(carrier,31,1));
                player.inventory().setSlot(0,0,stack(32));out.add(send(carrier,32,0));eq(send(observer,32,-1),"-");
                eq(maps.fixedFrameMapEligible(32),false);
                for(int id:List.of(33,35)){player.inventory().setSlot(0,0,stack(id));eq(send(carrier,id,-1),"-");}
                // Invalid rows are usable only by the direct saved display;
                // a durable cartography copy still needs canonical rows.
                eq(maps.savedOnlyLockSource(34,maps.snapshot(34)),false);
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
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(out.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"737729dd44a0fd756cdfe7d8eadc1389235a1df5e60d717faf9cfc6e5af1e890");
                System.out.println("saved map partial rows: actual unreadable marker omissions, ordered surviving markers, same holder packets, strict frame/LOCK/dynamic/bounds gates");
            }
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
