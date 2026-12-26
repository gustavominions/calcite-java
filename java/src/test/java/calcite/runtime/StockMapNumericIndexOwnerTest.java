package calcite.runtime;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Physical exclusive saved map index, real allocation, canonical cold reopen. */
public final class StockMapNumericIndexOwnerTest {
    private static final String DIM="minecraft:overworld",MAPS="data/minecraft/maps";
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private record Case(String name,Tag raw,int initial){}
    private static final List<Case> CASES=List.of(
            new Case("absent",null,-1),
            new Case("byte",new ByteTag((byte)5),5),
            new Case("short",new ShortTag((short)32760),32760),
            new Case("int",new IntTag(55),55),
            new Case("long-wrap",new LongTag(4294967360L),64),
            new Case("negative-long-wrap",new LongTag(-4294967290L),6),
            new Case("float",new FloatTag(19.75F),19),
            new Case("double",new DoubleTag(200.99D),200),
            new Case("negative-fraction",new DoubleTag(-1.75D),-1),
            new Case("negative-zero",new FloatTag(-0.0F),0));
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void write(Path file,CompoundTag data)throws IOException{
        Files.createDirectories(file.getParent());
        var root=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data));
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",root))));
    }
    private static CompoundTag data(Path file)throws IOException{
        var named=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(file)),NbtCodec.DEFAULT_LIMITS);
        return (CompoundTag)((CompoundTag)named.tag()).children().get("data");
    }
    private static CompoundTag index(Tag value){return new CompoundTag(value==null?Map.of():Map.of("map",value));}
    private static String allocate(SavedWorldStart world,Path folder,int id)throws Exception{
        var maps=world.stockMapScaling();
        var stack=maps.freshStockMap(DIM,-64.01,63.99);
        eq(ITEMS.effective(stack,Component.MAP_ID),new NumberValue(id));
        var map=maps.snapshot(id);eq(map,new StockMapScaling.MapData(DIM,-128,0,0,true,false,false));
        var index=data(folder.resolve("last_id.dat"));
        eq(index,index(new IntTag(id)));eq(data(folder.resolve(id+".dat")),map.packedData());
        var w=new PacketWriter();ITEMS.stockMapCodec().write(w,stack);
        return id+" "+HexFormat.of().formatHex(NbtCodec.writeNetwork(index))+" "+HexFormat.of().formatHex(w.toByteArray())+
                " "+map.dimension()+" "+map.centerX()+" "+map.centerZ()+" "+map.scale()+" "+map.tracking()+" "+map.unlimited()+" "+map.locked()+" "+map.contents().colors().value().length+"\n";
    }
    private static String exercise(Path root,Case c)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var folder=root.resolve(MAPS);var idx=folder.resolve("last_id.dat");
        write(idx,index(c.raw()));
        var source=folder.resolve("65535.dat");
        write(source,new StockMapScaling.MapData(DIM,0,0,0,false,false,true).packedData());
        byte[] original=Files.readAllBytes(source);
        var out=new StringBuilder(c.name()+" "+c.initial()+"\n");
        try(var world=SavedWorldStart.open(root)){
            out.append(allocate(world,folder,c.initial()+1));
            out.append(allocate(world,folder,c.initial()+2));
        }
        try(var world=SavedWorldStart.open(root)){
            eq(world.stockMapScaling().snapshot(c.initial()+1).centerX(),-128);
            out.append(allocate(world,folder,c.initial()+3));
        }
        eq(Arrays.equals(original,Files.readAllBytes(source)),true);
        eq(Files.notExists(folder.resolve((c.initial()+4)+".dat")),true);
        return out.toString();
    }
    private static void refuse(Path root,Tag value)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);var folder=root.resolve(MAPS);
        var idx=folder.resolve("last_id.dat");write(idx,index(value));var before=Files.readAllBytes(idx);
        try(var world=SavedWorldStart.open(root)){
            try{world.stockMapScaling().freshStockMap(DIM,0,0);throw new AssertionError("invalid or exhausted index admitted");}
            catch(UncheckedIOException expected){}
        }
        eq(Arrays.equals(before,Files.readAllBytes(idx)),true);
        try(var files=Files.list(folder)){eq(files.count(),1L);}
    }
    private static void collision(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);var folder=root.resolve(MAPS);
        write(folder.resolve("last_id.dat"),index(new LongTag(4294967298L)));
        var occupied=folder.resolve("3.dat");
        write(occupied,new StockMapScaling.MapData(DIM,0,0,0,false,false,true).packedData());
        var before=Files.readAllBytes(occupied);
        try(var world=SavedWorldStart.open(root)){allocate(world,folder,4);}
        eq(Arrays.equals(before,Files.readAllBytes(occupied)),true);
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-map-numeric-index");
        try{
            var out=new StringBuilder();
            for(var c:CASES)out.append(exercise(root.resolve(c.name()),c));
            int bad=0;
            for(var value:List.<Tag>of(new StringTag("5"),new IntTag(-2),new LongTag(4294967294L),
                    new FloatTag(Float.NaN),new DoubleTag(Double.POSITIVE_INFINITY),new DoubleTag(1e40),new IntTag(Integer.MAX_VALUE)))
                refuse(root.resolve("refuse-"+bad++),value);
            collision(root.resolve("collision"));
            if(args.length>0&&args[0].equals("--native-table"))System.out.print(out);
            else{
                eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))),"9756b5f9c1316ab60ef987fa92af40c3e4d88e385841c2167509b561464017da");
                System.out.println("numeric map index: actual native six number codecs, canonical durable next ID/cold reopen, exact stack, collision/exhaustion refusal and source protection");
            }
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}
