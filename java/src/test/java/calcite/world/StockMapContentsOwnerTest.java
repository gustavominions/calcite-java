package calcite.world;

import calcite.runtime.StockMapScaling;
import calcite.runtime.StockMapScaling.MapData;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemTransient.MapStep;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class StockMapContentsOwnerTest {
    private static final String PREFIX="data/minecraft/maps/";
    private static final byte[] RASTER=new byte[128*128];
    static{for(int i=0;i<RASTER.length;i++)RASTER[i]=(byte)(i*73+11);}
    private static final CompoundTag BANNER=new CompoundTag(Map.of(
            "pos",new IntArrayTag(new int[]{2,64,-3}),"color",new StringTag("red"),"name",new StringTag("home")));
    private static final CompoundTag FRAME=new CompoundTag(Map.of(
            "pos",new IntArrayTag(new int[]{5,64,1}),"rotation",new IntTag(90),"entity_id",new IntTag(19)));
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag data(Path path)throws IOException{
        return (CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(path)).tag()).children().get("data");
    }
    private static CompoundTag index(int id){return new CompoundTag(Map.of("map",new IntTag(id)));}
    private static Stack result(MapStep step,int id){
        return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id)),
                new Change(Component.MAP_POST_PROCESSING,step)));
    }
    private static int id(Stack result){
        eq(result.patch().stream().noneMatch(p->p.component()==Component.MAP_POST_PROCESSING),true);
        return ((NumberValue)result.patch().stream().filter(p->p.component()==Component.MAP_ID).findFirst().orElseThrow().value()).value();
    }
    private static CompoundTag source(){
        var data=new LinkedHashMap<>(new MapData("minecraft:overworld",0,0,1,false,true,false).freshData().children());
        data.put("colors",new ByteArrayTag(RASTER));
        data.put("banners",new ListTag(10,List.of(BANNER)));
        data.put("frames",new ListTag(10,List.of(FRAME)));
        return new CompoundTag(data);
    }
    private static CompoundTag locked(){
        var fields=new LinkedHashMap<>(source().children());fields.remove("frames");fields.put("locked",new ByteTag((byte)1));
        return new CompoundTag(fields);
    }
    private static void durable(Path scratch)throws Exception{
        var root=Files.createDirectory(scratch.resolve("world"));var logs=Files.createDirectory(scratch.resolve("rescue"));
        SavedWorldStartTest.setUp(root);var maps=root.resolve(PREFIX);var index=maps.resolve("last_id.dat");var zero=maps.resolve("0.dat");
        var one=maps.resolve("1.dat");var two=maps.resolve("2.dat");var three=maps.resolve("3.dat");
        WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(index),index(0));
        WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(zero),source());
        byte[] oldIndex=Files.readAllBytes(index),original=Files.readAllBytes(zero),newIndex,newMap;
        try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
            var store=world.stockMapScaling();var source=store.snapshot(0);
            eq(source.packedData(),source());eq(source==store.snapshot(0),true);
            // NBT arrays cannot be mutated behind the owner.
            byte[] copy=source.contents().colors().value();copy[0]^=99;eq(source.contents().colors().value()[0],RASTER[0]);
            world.rescueTick(51);
            eq(id(store.process(result(MapStep.LOCK,0))),1);
            eq(data(index),index(1));eq(data(one),locked());eq(store.snapshot(1).packedData(),locked());
            eq(source.packedData(),source());eq(Arrays.equals(original,Files.readAllBytes(zero)),true);
            newIndex=Files.readAllBytes(index);newMap=Files.readAllBytes(one);
            var batches=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin"))).batches();
            eq(batches.size(),1);var batch=batches.getFirst();eq(batch.tick(),51L);
            eq(batch.records().stream().map(RescueJournalFrames.Record::key).toList(),List.of(PREFIX+"last_id.dat",PREFIX+"1.dat"));
            eq(Arrays.equals(newIndex,batch.records().getFirst().payload()),true);eq(Arrays.equals(newMap,batch.records().getLast().payload()),true);
        }
        Files.write(index,oldIndex);Files.delete(one);
        try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
            var store=world.stockMapScaling();eq(Arrays.equals(newIndex,Files.readAllBytes(index)),true);eq(Arrays.equals(newMap,Files.readAllBytes(one)),true);
            eq(store.snapshot(0).packedData(),source());eq(store.snapshot(1).packedData(),locked());
            world.rescueTick(52);eq(id(store.process(result(MapStep.SCALE,0))),2);
            eq(data(two),new MapData("minecraft:overworld",192,192,2,false,true,false).freshData());
            eq(Arrays.equals(original,Files.readAllBytes(zero)),true);
        }
        try(var world=SavedWorldStart.open(root)){
            var f=new LinkedHashMap<>(source().children());f.put("calcite:marks",new ListTag(0,List.of()));
            WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(zero),new CompoundTag(f));
            var store=world.stockMapScaling();eq(store.snapshot(0).contents().marks(),f.get("calcite:marks"));
            eq(id(store.process(result(MapStep.LOCK,0))),0);eq(Files.notExists(three),true);eq(data(index),index(2));
        }
    }
    static String table(){
        var fields=new LinkedHashMap<>(source().children());
        var out=new StringBuilder();
        for(Tag raster:List.<Tag>of(new ByteArrayTag(RASTER),new IntArrayTag(new int[]{1,2,3}),
                new ByteArrayTag(new byte[]{1,2}),new StringTag("bad"))){
            fields.put("colors",raster);
            for(Tag scale:List.<Tag>of(new ByteTag((byte)1),new DoubleTag(-2.1),new IntTag(259),new StringTag("bad"))){
                fields.put("scale",scale);
                var d=MapData.read(new CompoundTag(fields));if(d==null){out.append("none\n");continue;}
                var pixels=d.contents().colors().value();long sum=0;long weighted=0;
                for(int i=0;i<pixels.length;i++){sum+=Byte.toUnsignedInt(pixels[i]);weighted+=(long)(i+1)*Byte.toUnsignedInt(pixels[i]);}
                out.append(d.scale()).append(' ').append(d.tracking()).append(' ').append(d.unlimited()).append(' ').append(d.locked())
                   .append(' ').append(sum).append(' ').append(weighted).append('\n');
            }
        }
        for(var data:List.of(source(),locked(),new MapData("minecraft:overworld",192,192,2,false,true,false).freshData())){
            var d=MapData.read(data);var packed=d.packedData();
            out.append(d.dimension()).append(' ').append(d.centerX()).append(' ').append(d.centerZ()).append(' ').append(d.scale())
                    .append(' ').append(d.tracking()).append(' ').append(d.unlimited()).append(' ').append(d.locked()).append(' ')
                    .append(packed.children().containsKey("banners")).append(' ').append(packed.children().containsKey("frames")).append('\n');
            byte[] pixels=d.contents().colors().value();
            for(int row=0;row<128;row++){
                for(int col=0;col<128;col++){if(col!=0)out.append(',');out.append(Byte.toUnsignedInt(pixels[row*128+col]));}
                out.append('\n');
            }
        }
        return out.toString();
    }
    public static void main(String[] args)throws Exception {
        if(args.length==1&&args[0].equals("--native-table")){System.out.print(table());return;}
        String reference=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(table().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        eq(reference,"7eb007a54e4072b3dab7534e13e4bcb959b932a2d649e0ff542ea3b422fa2e03");
        var dir=Files.createTempDirectory("map-contents-owner");
        try{durable(dir);}finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("Map raster/banner/frame owner: cached source; native locked copy; index+map exact recovery; scale clears; unsupported marks retained");
    }
}
