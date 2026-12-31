package calcite.wire;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.util.*;
import java.util.function.Function;
import java.util.zip.GZIPInputStream;

/** Same exact cached named writer and data, only primitive span owner varies. */
public final class BenchmarkStockPackedStorageArrays {
    record Body(Named named,byte[] expected){}
    record Timing(double wall,double cpu,long allocated,long check){}
    private static final com.sun.management.ThreadMXBean CPU=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static volatile long sink;
    private static long cpu(){return CPU.getCurrentThreadCpuTime();}
    private static long alloc(){return CPU.getThreadAllocatedBytes(Thread.currentThread().threadId());}
    private static void cache(Tag tag,IdentityHashMap<Tag,PalettePayload> table)throws IOException{
        if(tag instanceof CompoundTag fields)for(var e:fields.children().entrySet()){
            if(e.getKey().equals("palette")&&e.getValue() instanceof ListTag rows){
                for(var child:rows.elements())if(!table.containsKey(child))table.put(child,NbtCodec.cachePalettePayload(child));
            }else cache(e.getValue(),table);
        }else if(tag instanceof ListTag rows)for(var child:rows.elements())cache(child,table);
    }
    private static List<Body> stock()throws Exception{
        var rows=new ArrayList<Body>();
        try(var in=new DataInputStream(new GZIPInputStream(Objects.requireNonNull(BenchmarkStockPackedStorageArrays.class.getResourceAsStream("/calcite/world/stock-save-tables-native.nbt.gz"))))){
            for(int i=0;i<8;i++){byte[] b=in.readNBytes(in.readInt());rows.add(new Body(NbtCodec.readNamed(b,NbtCodec.DEFAULT_LIMITS),b));}
            if(in.read()!=-1)throw new AssertionError("complete native FULL inputs");
        }
        try(var in=Objects.requireNonNull(BenchmarkStockPackedStorageArrays.class.getResourceAsStream("/calcite/world/native-managed-generated-full.nbt"))){
            byte[] b=in.readAllBytes();rows.add(new Body(NbtCodec.readNamed(b,NbtCodec.DEFAULT_LIMITS),b));
        }
        return List.copyOf(rows);
    }
    private static byte[] encode(Body b,boolean packed,Function<Tag,PalettePayload> cache)throws IOException{
        return packed?NbtCodec.writeNamedWithPaletteCache(b.named,cache):NbtCodec.writeNamedWithPaletteCacheScalar(b.named,cache);
    }
    private static Timing time(List<Body> rows,boolean packed,Function<Tag,PalettePayload> cache,int reps)throws Exception{
        long hash=0,a=alloc(),thread=cpu(),start=System.nanoTime();
        for(int rep=0;rep<reps;rep++)for(var row:rows){
            byte[] serialized=encode(row,packed,cache);
            hash=Long.rotateLeft(hash,5)^serialized.length;
            hash+=serialized[serialized.length/2]+serialized[serialized.length/3]+serialized[serialized.length-2];
        }
        long end=System.nanoTime(),t=cpu(),used=alloc()-a;
        return new Timing((end-start)*1e-6,(t-thread)*1e-6,used,hash);
    }
    private static void print(String stage,int r,Timing t){
        sink=t.check();System.out.printf(Locale.ROOT,"%s %d %.4f %.4f %d %d%n",stage,r,t.wall,t.cpu,t.allocated,t.check);
    }
    public static void main(String[] args)throws Exception{
        boolean packed=args[0].equals("packed");var stock=stock();var table=new IdentityHashMap<Tag,PalettePayload>();
        for(var row:stock)cache(row.named.tag(),table);
        Function<Tag,PalettePayload> lookup=table::get;
        var ordinary=stock.subList(0,5);var dense=stock.subList(5,8);var generated=stock.subList(8,9);
        var arrays=StockPackedStorageArraysTest.witness().stream().filter(r->r.count()>=256&&r.kind()!=7)
                .map(r->new Body(r.named(),r.expected())).toList();
        for(var rows:List.of(stock,arrays))for(var body:rows){
            if(!Arrays.equals(encode(body,true,lookup),body.expected)||!Arrays.equals(encode(body,false,lookup),body.expected))
                throw new AssertionError("full native byte identity");
        }
        for(int w=0;w<4;w++){
            sink=time(ordinary,packed,lookup,32).check();
            sink=time(dense,packed,lookup,8).check();
            sink=time(generated,packed,lookup,128).check();
            sink=time(arrays,packed,lookup,8).check();
        }
        for(int r=0;r<7;r++){
            print("ordinary",r,time(ordinary,packed,lookup,32));
            print("dense",r,time(dense,packed,lookup,8));
            print("generated",r,time(generated,packed,lookup,128));
            print("native-arrays",r,time(arrays,packed,lookup,8));
        }
    }
}
