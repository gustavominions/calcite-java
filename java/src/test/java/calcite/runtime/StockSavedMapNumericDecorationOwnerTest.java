package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Actual read-only saved banner/frame numeric codec through ordinary map delivery. */
public final class StockSavedMapNumericDecorationOwnerTest {
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether";
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static final List<String> BANNERS=List.of(
            "{pos:[B;-48b,64b,12b],color:'magenta?',name:'byte'}",
            "{pos:[L;4294967256L,64L,12L],color:'orange',name:'wrapped long'}",
            "{pos:[-30s,64s,12s],color:'yellow',name:'short list'}",
            "{pos:[-20.75d,64.99d,12.9d],color:7b,name:'default white'}",
            "{pos:[I;-10,64,12,77],color:'lime',name:'partial int'}",
            "{pos:[L;0L,64L,12L,99L],color:'minecraft:red',name:'partial long'}",
            "{pos:[B;10b,64b,12b,1b],color:'purple',name:'partial byte'}",
            "{pos:[20.7d,64d,12d,0d],color:'pink',name:'partial number'}",
            "{pos:[2147483648d,64d,-2147483649d],color:'cyan',name:'saturated'}",
            "{pos:[I;-48,64,12],color:'red',name:'last byte key'}");
    private static final List<String> FRAMES=List.of(
            "{pos:[B;-22b,60b,-10b],rotation:-95s,entity_id:10b}",
            "{pos:[L;4294967280L,60L,5L],rotation:4294967386L,entity_id:4294967307L}",
            "{pos:[-8.75f,60.5f,-3.25f],rotation:-10.3f,entity_id:12.9d}",
            "{pos:[I;-5,60,4,777],rotation:270,entity_id:13}",
            "{pos:[L;4L,62L,10L],rotation:180d,entity_id:4294967306L}",
            "{pos:[2147483648d,60d,-2147483649d],rotation:2147483648d,entity_id:-2147483649d}");
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Tag tag(String raw){
        var read=CommandSnbtPrefix.read(raw,0).orElseThrow();
        eq(read.translation(),null);eq(read.end(),raw.length());return read.value();
    }
    private static Stack map(int id){return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static StockMapScaling.MapData data(String dim,boolean tracking,boolean unlimited,List<Tag> banners,List<Tag> frames){
        return new StockMapScaling.MapData(dim,0,0,1,tracking,unlimited,true,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),new ListTag(10,banners),new ListTag(10,frames),null));
    }
    private static void write(Path file,StockMapScaling.MapData data)throws IOException{
        Files.createDirectories(file.getParent());
        var root=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data.packedData()));
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",root))));
    }
    private static String send(StockLockedMapDelivery.Carrier c,int id)throws IOException{
        var out=new ArrayList<byte[]>();c.tick(group->{out.addAll(group);return true;});
        if(out.isEmpty())return "-";
        eq(out.size(),1);var packet=PlayMapPackets.decode(out.getFirst());eq(packet.mapId(),id);eq(packet.locked(),true);
        if(packet.patch().isPresent())eq(packet.patch().get(),new PlayMapPackets.ColorPatch(0,0,128,128,COLORS));
        eq(Arrays.equals(out.getFirst(),packet.encode()),true);return HexFormat.of().formatHex(out.getFirst());
    }
    private static StockPlayInventoryOwner savedHolder(SavedWorldStart world,PlayerSaveFiles files,StockMapScaling maps,int serial,int id)throws Exception{
        var inv=new PlayerInventory<Stack>();if(id>=0)inv.setSlot(0,0,map(id));
        var uuid=new UUID(2026,serial);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=root.resolve("data/minecraft/maps");
        var banners=BANNERS.stream().map(StockSavedMapNumericDecorationOwnerTest::tag).toList();
        var frames=FRAMES.stream().map(StockSavedMapNumericDecorationOwnerTest::tag).toList();
        write(folder.resolve("20.dat"),data(OVER,false,false,banners,frames));
        write(folder.resolve("21.dat"),data(NETHER,true,true,banners,frames));
        write(folder.resolve("22.dat"),data(OVER,false,true,List.of(tag("{pos:[I;1,64],name:'short'}")),List.of()));
        write(folder.resolve("23.dat"),data(OVER,false,true,List.of(tag("{pos:['1','64','2'],name:'nonnumeric'}")),List.of()));
        write(folder.resolve("24.dat"),data(OVER,false,true,List.of(),List.of(tag("{pos:[I;1,64,2],rotation:'invalid',entity_id:3}"))));
        write(folder.resolve("25.dat"),data(OVER,false,true,List.of(new CompoundTag(Map.of("pos",new IntArrayTag(new int[65]),"name",new StringTag("bound")))),List.of()));
        write(folder.resolve("26.dat"),new StockMapScaling.MapData(OVER,0,0,1,false,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),new ListTag(10,banners),null,null)));
        write(folder.resolve("27.dat"),new StockMapScaling.MapData(OVER,0,0,1,false,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),new ListTag(10,List.of(tag("{pos:[I;1,64,2],color:'unknown'}"))),null,null)));
        var originals=new LinkedHashMap<Path,byte[]>();try(var paths=Files.list(folder)){for(var f:paths.toList())originals.put(f,Files.readAllBytes(f));}
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var a=savedHolder(world,files,maps,1,20);var b=savedHolder(world,files,maps,2,21);var other=savedHolder(world,files,maps,3,-1);
            var pos=new AtomicReference<>(new StockLockedMapDelivery.Pose("peer2",NETHER,0,0,135,false,OptionalLong.of(0)));
            try(var first=maps.carrier(a,()->true,()->new StockLockedMapDelivery.Pose("peer1",OVER,10,5,135,false,OptionalLong.of(300)));
                var second=maps.carrier(b,()->true,pos::get);
                var observer=maps.carrier(other,()->true,()->new StockLockedMapDelivery.Pose("observer",OVER,10,5,135,false))){
                out.add(send(first,20));eq(out.getFirst().equals("-"),false);out.add(send(first,20));eq(send(observer,20),"-");
                for(int i=0;i<13;i++){
                    pos.set(new StockLockedMapDelivery.Pose("peer2",NETHER,i*8.5-40,16,135,false,OptionalLong.of(i*19L+700)));
                    out.add(send(second,21));if(i==0)eq(out.getLast().equals("-"),false);eq(send(observer,21),"-");
                }
                // Native skips definitely unreadable saved rows, but the
                // resource-bound refusal remains distinct and fail-closed.
                for(int i=22;i<=24;i++){
                    a.inventory().setSlot(0,0,map(i));var displayed=send(first,i);
                    eq(displayed.equals("-"),false);
                    eq(PlayMapPackets.decode(HexFormat.of().parseHex(displayed)).decorations().orElseThrow(),List.of());
                }
                a.inventory().setSlot(0,0,map(25));eq(send(first,25),"-");
            }
            // The raw saved data is not normalized by the read-only packet projection.
            eq(maps.snapshot(20).contents().banners(),new ListTag(10,banners));
            eq(maps.snapshot(20).contents().frames(),new ListTag(10,frames));
            // This read-only codec does not widen the canonical saved-only
            // source accepted by the physical cartography LOCK owner.
            for(int i=26;i<=27;i++)eq(maps.savedOnlyLockSource(i,maps.snapshot(i)),false);
        }
        for(var e:originals.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-numeric-map-markers");
        try{
            var data=exercise(root);
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(data);
            else {
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"846907134cddd584cb90edcaa359c1c45c40a59b48f6e3053371aa0452a0a3f3");
                System.out.println("saved numeric banner/frame rows: signed/wrapped/truncated/saturated position and ID fields, bounded partial positions, default-white dye, real held map packets, original NBT untouched");
            }
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
