package calcite.runtime;

import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Passive codec only: the complete optional-key native map packing,
 * including opaque plugin marks and locked maps which this Java live raster
 * owner still does not admit. The reference generation branch writes only
 * disposable test artifacts, never mutating these maps in a server. */
public final class StockMapPackingSourceTest {
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static CompoundTag row(Object... fields){
        var out=new HashMap<String,Tag>();
        for(int i=0;i<fields.length;i+=2)out.put((String)fields[i],(Tag)fields[i+1]);
        return new CompoundTag(out);
    }
    private static Tag marks(int id){
        return row("sample",new ListTag(10,List.of(
                row("key",new StringTag("one"),"type",new StringTag("player"),"x",new DoubleTag(id+.25),
                        "z",new DoubleTag(-id-.5),"name",new StringTag("opaque mark"),"data",new ByteArrayTag(new byte[]{1,-2,3})),
                row("key",new StringTag("two"),"type",new StringTag("target_point"),"x",new DoubleTag(id),
                        "z",new DoubleTag(-id)))),
                "other",new ListTag(10,List.of(row("key",new StringTag("third"),"type",new StringTag("frame"),
                        "x",new DoubleTag(1),"z",new DoubleTag(2)))));
    }
    private static StockMapScaling.MapData initial(int id){
        boolean locked=id!=8&&id!=13,tracking=id!=10&&id!=14,unlimited=id==11||id==14;
        int scale=id==9?2:id==14?4:0;
        Tag banners=id==12||id==14?new ListTag(10,List.of(row("pos",new IntArrayTag(new int[]{1,70,2}),
                "color",new StringTag("blue"),"name",new StringTag("banner")))):null;
        Tag frames=id==14?new ListTag(10,List.of(row("pos",new IntArrayTag(new int[]{2,71,3}),
                "rotation",new IntTag(180),"entity_id",new IntTag(77)))):null;
        Tag opaque=id==8||id==13||id==14?marks(id):null;
        var content=new StockMapScaling.SavedContents(new ByteArrayTag(new byte[16384]),banners,frames,opaque);
        return new StockMapScaling.MapData("minecraft:overworld",-16,16,scale,tracking,unlimited,locked,content);
    }
    private static byte[] raw(StockMapScaling.MapData value)throws IOException{
        return NbtCodec.writeNamed(new Named("",row("data",value.packedData(),
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))));
    }
    private static StockMapScaling.MapData pixels(StockMapScaling.MapData before,int id,boolean next){
        // Pure codec fixture for native Maps' authorized pixel owner. The
        // actual Java stock map owner intentionally refuses these sources.
        var c=before.contents();byte[] colors=c.colors().value();colors[100+id]=(byte)(40+id);
        if(next){
            if(id==7){colors[200]=31;colors[201]=51;}
            else if(id==8)colors[200]=35;
            else if(id==9)colors[200]=53;
        }
        return new StockMapScaling.MapData(before.dimension(),before.centerX(),before.centerZ(),before.scale(),
                before.tracking(),before.unlimited(),before.locked(),
                new StockMapScaling.SavedContents(new ByteArrayTag(colors),c.banners(),c.frames(),c.marks(),c.bannerIndex(),c.frameIndex()));
    }
    private static void write(Path file,StockMapScaling.MapData data)throws IOException{
        Files.createDirectories(file.getParent());Files.write(file,AnvilCompression.GZIP.compress(raw(data)));
    }
    private static String digest(byte[] bytes){
        try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    public static void main(String[] args)throws Exception{
        // --witness is a native reference regeneration command only.
        boolean generating=args.length==2&&args[0].equals("--witness");
        Path witness=generating?Path.of(args[1]):null;
        Path root=Files.createTempDirectory("stock-map-packing");
        try{
            SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);
            Path maps=root.resolve("data/minecraft/maps");
            for(int id=7;id<=14;id++){
                write(maps.resolve(id+".dat"),initial(id));
                if(generating)write(witness.resolve("before/"+id+".dat"),initial(id));
            }
            var expected=new LinkedHashMap<String,String>();
            if(!generating){
                try(var input=StockMapPackingSourceTest.class.getResourceAsStream("/calcite/runtime/stock-map-packing-native.tsv")){
                    if(input==null)throw new IOException("missing native passive map images");
                    for(var line:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                        var f=line.split("\\t");expected.put(f[0]+":"+f[1],f[2]+":"+f[3]);
                    }
                }
                check(expected.size()==16,"passive native image count");
            }
            try(var world=SavedWorldStart.open(root)){
                var store=world.stockMapScaling();
                for(int id=7;id<=14;id++){
                    var source=store.snapshot(id);
                    check(source!=null&&!source.dryRasterSource()&&!store.rasterWritable(id,source),"unadmitted map was admitted: "+id);
                    check(source.contents().marks()==null||!source.replaceableFrameSource(),"opaque marks admitted as frames");
                    check(Arrays.equals(raw(source),AnvilCompression.GZIP.decompress(Files.readAllBytes(maps.resolve(id+".dat")))),"cold physical map pack "+id);
                    if(id==14)check(source.packedData().children().size()==11,"complete native optional map fields");
                    for(var phase:List.of("cut","next")){
                        var value=pixels(source,id,phase.equals("next"));
                        check(Objects.equals(value.contents().marks(),source.contents().marks()),"opaque marks changed");
                        if(generating)write(witness.resolve(phase+"/"+id+".dat"),value);
                        else{byte[] body=raw(value);check((body.length+":"+digest(body)).equals(expected.get(phase+":"+id)),"native passive map "+phase+" "+id);}
                    }
                }
            }
            // An unsupported row retains its exact physical fields and
            // order. Packing must not strip or interpret unknown contents.
            var unknown=new LinkedHashMap<String,Tag>();
            unknown.put("extra",new IntTag(47));unknown.put("pos",new IntArrayTag(new int[]{1,2,3}));
            unknown.put("color",new StringTag("blue"));
            var rawRow=new CompoundTag(unknown);
            var passive=new StockMapScaling.MapData("minecraft:overworld",0,0,0,true,false,true,
                    new StockMapScaling.SavedContents(new ByteArrayTag(new byte[16384]),new ListTag(10,List.of(rawRow)),null,null));
            check(((ListTag)passive.packedData().children().get("banners")).elements().getFirst()==rawRow,"unknown row rewritten");
            System.out.println("8 cold passive map shapes, max 11 optional keys; native complete packing; locked/opaque-mark raster admission unchanged");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
