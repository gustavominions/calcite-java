package calcite.world;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** Native cached level-six receipt, exact existing Java stream, bounded reset and immutable bodies. */
public final class StockPeriodicDeflateTest {
    private static final int INLINE=255*AnvilRegionFile.SECTOR_BYTES-5;
    private static volatile int sink;
    private static int limit(int n){return (int)Math.min(INLINE,n+((n+7L)>>>3)+((n+63L)>>>6)+64);}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static List<byte[]> physical(Path directory)throws IOException{
        var rows=new ArrayList<byte[]>();
        for(String phase:List.of("before","cut","next"))for(int i=0;i<4;i++)
            rows.add(Files.readAllBytes(directory.resolve(phase).resolve(i+".nbt")));
        return rows;
    }
    private static List<byte[]> boundaries(){
        var rng=new Random(42);var rows=new ArrayList<byte[]>();
        for(int n:new int[]{0,1,2,264,388,450,511,512,513,8191,8192,8193,65536,500000,900000}){
            var plain=new byte[n];rows.add(plain);var noise=new byte[n];rng.nextBytes(noise);rows.add(noise);
        }
        return rows;
    }
    private static void exact(Path directory,Path nativeFile)throws Exception{
        var rows=physical(directory);var nativeData=ByteBuffer.wrap(Files.readAllBytes(nativeFile)).order(ByteOrder.LITTLE_ENDIAN);
        check(nativeData.getInt()==rows.size(),"native receipt count");int packed=0,nativePacked=0;
        try(var session=new AnvilCompression.BoundedDeflate()){
            var prior=new ArrayList<byte[]>();var expectedBodies=new ArrayList<byte[]>();
            for(var raw:rows){
                int n=nativeData.getInt();byte[] nativeEncoded=new byte[n];nativeData.get(nativeEncoded);
                check(ByteBuffer.wrap(nativeEncoded).getInt()==n-4&&nativeEncoded[4]==2,"native region envelope");
                check(Arrays.equals(raw,AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(nativeEncoded,5,n))),"native decoded raw");
                byte[] old=AnvilCompression.DEFLATE.compressDeflateBounded(raw,limit(raw.length));
                byte[] actual=session.encode(raw,limit(raw.length));
                check(Arrays.equals(old,actual)&&Arrays.equals(raw,AnvilCompression.DEFLATE.decompress(actual)),"physical stream differs");
                prior.add(actual);expectedBodies.add(old);packed+=actual.length;nativePacked+=n-5;
            }
            check(!nativeData.hasRemaining(),"native receipt suffix");
            checkBoundaries(session);
            for(int i=0;i<prior.size();i++)check(Arrays.equals(prior.get(i),expectedBodies.get(i)),"prior row aliases scratch");
        }
        checkClosed();
        System.out.println("12 physical exact Java zlib streams, "+packed+" Java compressed/"+nativePacked+" native compressed bytes, 30 exact-cap/refusal/reset stress inputs, previous output arrays unchanged");
    }
    private static void checkBoundaries(AnvilCompression.BoundedDeflate session)throws Exception{
        byte[] previous=null,expectedPrevious=null;
        for(var raw:boundaries()){
            byte[] old=AnvilCompression.DEFLATE.compressDeflateBounded(raw,limit(raw.length));
            byte[] actual=session.encode(raw,old.length);
            check(Arrays.equals(old,actual)&&Arrays.equals(raw,AnvilCompression.DEFLATE.decompress(actual)),"boundary exact cap");
            try{session.encode(raw,old.length-1);throw new AssertionError("actual one-byte-short cap accepted");}
            catch(AnvilCompression.SizeLimit wanted){check(wanted.getMessage().contains("reservation"),wanted.toString());}
            check(Arrays.equals(old,session.encode(raw,old.length)),"reuse after clean refusal");
            check(Arrays.equals(old,actual)&&Arrays.equals(previous,expectedPrevious),"previous output aliases scratch");
            previous=actual;expectedPrevious=old;
        }
    }
    private static void checkClosed()throws Exception{
        var closed=new AnvilCompression.BoundedDeflate();closed.close();closed.close();
        try{closed.encode(new byte[1],INLINE);throw new AssertionError("post-close reuse");}catch(IllegalStateException wanted){}
    }
    private static long[] batch(List<byte[]> rows,boolean reused,int rounds)throws Exception{
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();long thread=Thread.currentThread().threadId();
        var allocated=bean.getThreadAllocatedBytes(thread);long cpu=bean.getCurrentThreadCpuTime(),start=System.nanoTime();int bytes=0;
        for(int i=0;i<rounds;i++){
            if(reused){try(var session=new AnvilCompression.BoundedDeflate()){
                for(byte[] raw:rows){byte[] result=session.encode(raw,limit(raw.length));bytes+=result.length+result[0];}
            }}else for(byte[] raw:rows){byte[] result=AnvilCompression.DEFLATE.compressDeflateBounded(raw,limit(raw.length));bytes+=result.length+result[0];}
        }
        long wall=System.nanoTime()-start,spent=bean.getCurrentThreadCpuTime()-cpu,allocation=bean.getThreadAllocatedBytes(thread)-allocated;
        sink=bytes;
        return new long[]{wall,spent,allocation,bytes};
    }
    private static void bench(Path directory)throws Exception{
        var source=physical(directory);var small=new ArrayList<byte[]>();for(int i=0;i<128;i++)small.add(source.get(i%source.size()));
        // Independently stress larger incompressible/compressible payloads, not
        // claim those synthetic payloads are captured stock terrain records.
        var big=new ArrayList<byte[]>();for(var raw:boundaries())if(raw.length>=8192)big.add(raw);
        for(var profile:List.of("physical","stress")){
            var rows=profile.equals("physical")?small:big;int rounds=profile.equals("physical")?128:4;
            batch(rows,false,rounds/2);batch(rows,true,rounds/2);
            for(int i=0;i<8;i++){
                boolean reused=i%4==1||i%4==2;var r=batch(rows,reused,rounds);
                System.out.printf(Locale.ROOT,"%s\t%s\t%.3f\t%.3f\t%d\t%d%n",profile,reused?"B":"A",r[0]/1e6,r[1]/1e6,r[2],r[3]);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[0].equals("--bench")){bench(Path.of(args[1]));return;}
        if(args.length==0){
            try(var session=new AnvilCompression.BoundedDeflate()){checkBoundaries(session);}
            checkClosed();
            System.out.println("30 exact-cap/refusal/reset inputs, independent output arrays and closed session refusal");return;
        }
        if(args.length!=2)throw new IllegalArgumentException("physical-directory native-receipt");
        exact(Path.of(args[0]),Path.of(args[1]));
    }
}
