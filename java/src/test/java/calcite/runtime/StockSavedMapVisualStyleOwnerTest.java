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

/** The saved banner's passive font and shadow color follows the ordinary live map packet owner. */
public final class StockSavedMapVisualStyleOwnerTest {
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether";
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static final List<String> ROWS=List.of(
            "{pos:[I;-50,64,8],color:'red',name:{text:'Green',shadow_color:-16711936,font:'uniform',bold:1b}}",
            "{pos:[I;-40,64,8],color:'orange',name:{text:'Long 🧭',shadow_color:4278190335L,font:':default'}}",
            "{pos:[I;-30,64,8],color:'yellow',name:{text:'Packed double',shadow_color:12.75d,font:'minecraft:alt',color:'#1234ab'}}",
            "{pos:[I;-20,64,8],color:'lime',name:{text:'Packed float',shadow_color:-15.25f,font:'example:ui/map',italic:0b}}",
            "{pos:[I;-10,64,8],color:'blue',name:{text:'RGBA',shadow_color:[0.1f,0.5f,0.9f,1.0f],font:'minecraft:uniform',strikethrough:1b}}",
            "{pos:[I;0,64,8],color:'purple',name:{text:'Mixed',shadow_color:[-1s,2b,0.5d,1],bold:0b}}",
            "{pos:[I;10,64,8],color:'pink',name:{text:'Wrap',shadow_color:[0.0f,-0.0f,1.01f,-0.1f],font:'minecraft:default'}}",
            "{pos:[I;20,64,8],name:{translate:'item.minecraft.filled_map',with:[{keybind:'key.jump',font:'uniform',shadow_color:5b}],font:'alt',shadow_color:[0d,1d,0.5d,0.25d],extra:[{text:'A',font:'uniform',shadow_color:3s}]}}",
            "{pos:[I;-50,64,8],color:'green',name:{keybind:'key.use',shadow_color:0s,font:'custom:font_1',color:'aqua',bold:0b}}",
            "{pos:[I;126,64,8],name:[{text:'Edge',shadow_color:[1.5f,0.01f,-0.01f,0.33f],font:'default'},{text:' ✦',shadow_color:4294967297.75d,font:'uniform'}]}",
            "{pos:[I;127,64,8],name:{text:'Off-map',font:'minecraft:alt'}}",
            "{pos:[I;30,64,8]}");
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Tag tag(String raw){
        var parsed=CommandSnbtPrefix.read(raw,0).orElseThrow();
        eq(parsed.translation(),null);eq(parsed.end(),raw.length());return parsed.value();
    }
    private static Stack map(int id){return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id))));}
    private static StockMapScaling.MapData data(String dim,boolean tracking,boolean unlimited,List<Tag> rows){
        return new StockMapScaling.MapData(dim,0,0,1,tracking,unlimited,true,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),new ListTag(10,rows),null,null));
    }
    private static void write(Path file,StockMapScaling.MapData data)throws IOException{
        Files.createDirectories(file.getParent());
        var root=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data.packedData()));
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",root))));
    }
    private static String send(StockLockedMapDelivery.Carrier carrier,int id)throws IOException{
        var out=new ArrayList<byte[]>();carrier.tick(group->{out.addAll(group);return true;});
        if(out.isEmpty())return "-";
        eq(out.size(),1);var packet=PlayMapPackets.decode(out.getFirst());eq(packet.mapId(),id);eq(packet.locked(),true);
        if(packet.patch().isPresent())eq(packet.patch().get(),new PlayMapPackets.ColorPatch(0,0,128,128,COLORS));
        eq(Arrays.equals(out.getFirst(),packet.encode()),true);
        return HexFormat.of().formatHex(out.getFirst());
    }
    private static StockPlayInventoryOwner savedHolder(SavedWorldStart world,PlayerSaveFiles files,StockMapScaling maps,int serial,int id)throws Exception{
        var inv=new PlayerInventory<Stack>();if(id>=0)inv.setSlot(0,0,map(id));
        var uuid=new UUID(2026,serial);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
    }
    private static String exercise(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=root.resolve("data/minecraft/maps");var rows=ROWS.stream().map(StockSavedMapVisualStyleOwnerTest::tag).toList();
        write(folder.resolve("12.dat"),data(OVER,false,false,rows));
        write(folder.resolve("13.dat"),data(NETHER,true,true,rows));
        write(folder.resolve("14.dat"),data(OVER,false,true,List.of(tag("{pos:[I;1,64,2],name:{text:'x',click_event:{action:'suggest_command',command:'/say hello'}}}"))));
        write(folder.resolve("15.dat"),data(OVER,false,true,List.of(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{1,64,2}),"name",new StringTag("x".repeat(16385)))))));
        write(folder.resolve("16.dat"),data(OVER,false,true,List.of(tag("{pos:[I;1,64,2],name:{text:'x',extra:[{selector:'@a'}]}}"))));
        int firstInvalid=17;
        for(String invalid:List.of(
                "{text:'x',font:'Bad:font'}",
                "{text:'x',font:'/a?'}",
                "{text:'x',shadow_color:['r','g','b','a']}",
                "{keybind:'key.jump',shadow_color:[0f,0f,1f]}",
                "{text:'x',shadow_color:[10000000000f,0f,0f,1f]}",
                "{translate:'x',with:[{text:'X',font:'uniform',hover_event:{action:'show_text',value:'Y'}}]}",
                "{text:'x',font:'uniform',click_event:{action:'suggest_command',command:'/say hello'}}",
                "{text:'x',font:'uniform',extra:[{selector:'@a'}]}")){
            int idx=firstInvalid++;
            write(folder.resolve(idx+".dat"),data(OVER,false,false,List.of(tag("{pos:[I;1,64,2],name:"+invalid+"}"))));
        }
        write(folder.resolve((firstInvalid++)+".dat"),data(OVER,false,false,List.of(new CompoundTag(Map.of(
                "pos",new IntArrayTag(new int[]{1,64,2}),"name",new CompoundTag(Map.of(
                        "text",new StringTag("invalid"),"shadow_color",new DoubleTag(Double.NaN))))))));
        // Display support does not activate the original durable LOCK copy.
        eq(StockSavedMapDecorations.copyableBannerLabels(new ListTag(10,List.of(tag(ROWS.getFirst())))),false);
        var originals=new LinkedHashMap<Path,byte[]>();try(var paths=Files.list(folder)){for(var f:paths.toList())originals.put(f,Files.readAllBytes(f));}
        var out=new ArrayList<String>();
        try(var world=SavedWorldStart.open(root)){
            var maps=world.stockMapScaling();var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var a=savedHolder(world,files,maps,1,12);var b=savedHolder(world,files,maps,2,13);var other=savedHolder(world,files,maps,3,-1);
            var pos=new AtomicReference<>(new StockLockedMapDelivery.Pose("peer2",NETHER,0,0,135,false,OptionalLong.of(0)));
            try(var first=maps.carrier(a,()->true,()->new StockLockedMapDelivery.Pose("peer1",OVER,10,5,135,false,OptionalLong.of(300)));
                var second=maps.carrier(b,()->true,pos::get);
                var observer=maps.carrier(other,()->true,()->new StockLockedMapDelivery.Pose("observer",OVER,10,5,135,false))){
                out.add(send(first,12));eq(out.getFirst().equals("-"),false);out.add(send(first,12));eq(send(observer,12),"-");
                for(int i=0;i<13;i++){
                    pos.set(new StockLockedMapDelivery.Pose("peer2",NETHER,i*8.5-40,16,135,false,OptionalLong.of(i*19L+700)));
                    out.add(send(second,13));if(i==0)eq(out.getLast().equals("-"),false);eq(send(observer,13),"-");
                }
                for(int i=14;i<firstInvalid;i++){a.inventory().setSlot(0,0,map(i));eq(send(first,i),"-");}
            }
        }
        for(var e:originals.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-visual-map-style");
        try{
            var data=exercise(root);
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(data);
            else {
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"02632675427d18cc4d97cdb601dd7bab56fe6fe6bc930806b4ed9788628935b0");
                System.out.println("saved map visual style: native passive font, packed and RGBA shadow color, nested client text, ordered duplicate and clipping, actual direct player/map files, reactive labels refused, originals unchanged");
            }
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
