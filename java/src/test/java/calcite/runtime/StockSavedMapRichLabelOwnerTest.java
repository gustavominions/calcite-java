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

/** The saved banner's passive label follows the ordinary live map packet owner. */
public final class StockSavedMapRichLabelOwnerTest {
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether";
    private static final byte[] COLORS=new byte[128*128];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static final List<String> ROWS=List.of(
            "{pos:[I;-50,64,8],color:'red',name:{text:'North',color:'red',bold:1b}}",
            "{pos:[I;-40,64,8],color:'orange',name:{text:'Equipe 🌊',color:'#a0b1c2',italic:0b}}",
            "{pos:[I;-30,64,8],color:'yellow',name:{text:'[',color:'red',bold:1b,extra:[{text:'A',color:'gold'},'] ']}}",
            "{pos:[I;-20,64,8],color:'lime',name:[' ~',{text:'★',underlined:1b,italic:0b}]}",
            "{pos:[I;-10,64,8],color:'blue',name:{text:'!',obfuscated:0b,strikethrough:1b}}",
            "{pos:[I;0,64,8],color:'purple',name:{text:'plain',type:'text'}}",
            "{pos:[I;10,64,8],color:'pink',name:{text:''}}",
            "{pos:[I;20,64,8],name:[{text:'alpha',extra:[' β']},' gamma']}",
            "{pos:[I;-50,64,8],color:'green',name:{text:'Nørth 🧭',color:'aqua',bold:0b}}",
            "{pos:[I;126,64,8],name:{text:'Edge',color:'gray',italic:1b}}",
            "{pos:[I;127,64,8],name:{text:'Off-map',color:'gold'}}",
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
        var folder=root.resolve("data/minecraft/maps");var rows=ROWS.stream().map(StockSavedMapRichLabelOwnerTest::tag).toList();
        write(folder.resolve("12.dat"),data(OVER,false,false,rows));
        write(folder.resolve("13.dat"),data(NETHER,true,true,rows));
        write(folder.resolve("14.dat"),data(OVER,false,true,List.of(tag("{pos:[I;1,64,2],name:{text:'x',click_event:{action:'suggest_command',command:'/say hello'}}}"))));
        write(folder.resolve("15.dat"),data(OVER,false,true,List.of(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{1,64,2}),"name",new StringTag("x".repeat(16385)))))));
        write(folder.resolve("16.dat"),data(OVER,false,true,List.of(tag("{pos:[I;1,64,2],name:{text:'x',extra:[{selector:'@a'}]}}"))));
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
                for(int i=14;i<=16;i++){a.inventory().setSlot(0,0,map(i));eq(send(first,i),"-");}
            }
        }
        for(var e:originals.entrySet())eq(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),true);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-rich-map-labels");
        try{
            var data=exercise(root);
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(data);
            else {
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"cae737d4d02ec4aa68c935534f6c1b84ffcd05bf9f7facf51da699b1c940a068");
                System.out.println("saved map rich labels: native passive literal/style/extras, ordered duplicate and clipping, actual direct player/map files, reactive labels refused, originals unchanged");
            }
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
