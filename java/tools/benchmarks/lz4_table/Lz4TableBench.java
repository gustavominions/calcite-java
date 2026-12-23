package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteArrayTag;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;

public final class Lz4TableBench {
    static List<byte[]> corpus() throws Exception {
        var inputs=new ArrayList<byte[]>();
        var random=new Random(3184491);
        for(int n:new int[]{0,12,13,8192,65535,65536,65537,131072}){
            for(int pattern=0;pattern<3;pattern++){
                byte[] payload=new byte[n];random.nextBytes(payload);
                if(pattern==1)for(int i=0;i<n;i++)payload[i]=(byte)(i%37);
                if(pattern==2)for(int i=n/4;i<n*3/4;i++)payload[i]=payload[i%29];
                var doc=ChunkNbtDocument.createFull(new ChunkPos(pattern,n),-4);
                var fields=new LinkedHashMap<>(doc.tag().children());fields.put("fixture",new ByteArrayTag(payload));
                inputs.add(NbtCodec.writeNamed(new NbtCodec.Named("",new NbtCodec.CompoundTag(fields))));
            }
        }
        return inputs;
    }
    static String run(List<byte[]> input,boolean verify)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        for(var raw:input){
            var result=AnvilCompression.LZ4.compress(raw);digest.update(result);
            if(verify&&!Arrays.equals(raw,AnvilCompression.LZ4.decompress(result)))throw new AssertionError("roundtrip");
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    public static void main(String[] args)throws Exception{
        var inputs=corpus();var expected=run(inputs,true);
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        for(int i=0;i<5;i++)if(!run(inputs,false).equals(expected))throw new AssertionError();
        for(int i=0;i<8;i++){
            long bytes=bean.getCurrentThreadAllocatedBytes(),cpu=bean.getCurrentThreadCpuTime();
            var actual=run(inputs,false);if(!actual.equals(expected))throw new AssertionError();
            System.out.printf("%d %d %s%n",bean.getCurrentThreadCpuTime()-cpu,bean.getCurrentThreadAllocatedBytes()-bytes,actual);
        }
    }
}
