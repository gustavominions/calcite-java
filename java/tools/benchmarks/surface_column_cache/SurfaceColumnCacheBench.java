package calcite.world;
import java.nio.file.Path;
import java.nio.ByteBuffer;
import java.util.*;
import java.security.MessageDigest;
import java.lang.management.ManagementFactory;
public final class SurfaceColumnCacheBench {
    static long sample(SurfaceTerrain terrain,NoiseTerrain.Level level,int x,int z,MessageDigest digest){
        var chunk=terrain.chunk(x,z,level);
        long acc=0xcbf29ce484222325L;
        var bytes=ByteBuffer.allocate(4);
        for(int y=level.minY();y<level.topExclusive();y++)for(int dz=0;dz<16;dz++)for(int dx=0;dx<16;dx++){
            int state=chunk.state(dx,y,dz);acc=(acc^state)*0x100000001b3L;
            if(digest!=null){bytes.clear();bytes.putInt(state);digest.update(bytes.array());}
        }
        if(digest!=null){
            for(int dz=0;dz<16;dz++)for(int dx=0;dx<16;dx++){
                bytes.clear();bytes.putInt(chunk.oceanFloor(dx,dz));digest.update(bytes.array());
                bytes.clear();bytes.putInt(chunk.worldSurface(dx,dz));digest.update(bytes.array());
            }
            for(int sy=level.minY()>>4;sy<level.topExclusive()>>4;sy++)for(int pos:chunk.fluidUpdates(sy)){
                bytes.clear();bytes.putInt(pos);digest.update(bytes.array());
            }
        }
        return acc;
    }
    public static void main(String[] args)throws Exception{
        var assets=SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
        var a=new SurfaceTerrain(assets,"minecraft:overworld",-30011121L,ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:eroded_badlands")),null);
        var level=new NoiseTerrain.Level(-64,384);
        var digest=MessageDigest.getInstance("SHA-256");
        sample(a,level,13,-17,digest);sample(a,level,14,-17,digest);
        System.out.println("exact="+HexFormat.of().formatHex(digest.digest()));
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long thread=Thread.currentThread().threadId(), acc=1;
        for(int i=0;i<3;i++)acc=(acc^sample(a,level,13,-17,null))*0x100000001b3L;
        long[] times=new long[5],alloc=new long[5];
        for(int i=0;i<5;i++){
            long t=System.nanoTime(), before=bean.getThreadAllocatedBytes(thread);
            acc=(acc^sample(a,level,13,-17,null))*0x100000001b3L;
            alloc[i]=bean.getThreadAllocatedBytes(thread)-before;times[i]=System.nanoTime()-t;
        }
        Arrays.sort(times);Arrays.sort(alloc);
        System.out.println("median_ns="+times[2]+" median_alloc="+alloc[2]+" checksum="+Long.toUnsignedString(acc));
    }
}
