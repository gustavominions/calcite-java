package calcite.world;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

/** Warm JIT, distinct Overworld chunks through terrain and surface generation. */
public final class TerrainThroughputBench {
    record Result(long cpu,long bytes,long[] times,NoiseTerrain.Chunk[] chunks) {}

    private static ChunkPos position(int worker,int round) {
        return new ChunkPos(-20+worker*1000+round*7,-7-worker*3-round*11);
    }

    private static NoiseTerrain.Chunk generate(SurfaceTerrain terrain,int worker,int round) {
        var p=position(worker,round);
        return terrain.chunk(p.x(),p.z(),new NoiseTerrain.Level(-64,384));
    }

    public static void main(String[] args) throws Exception {
        if(args.length<4||args.length>5) throw new IllegalArgumentException("workers warmup chunks-per-worker surface-assets [seed]");
        int workers=Integer.parseInt(args[0]),warmup=Integer.parseInt(args[1]),count=Integer.parseInt(args[2]);
        long seed=args.length==5?Long.parseLong(args[4]):42L;
        if(workers<1||workers>16||warmup<0||count<1||count>32) throw new IllegalArgumentException();
        var assets=SurfaceAssets.open(Path.of(args[3]));
        var bean=(ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true); bean.setThreadCpuTimeEnabled(true);
        var ready=new CountDownLatch(workers); var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(workers)) {
            var futures=new ArrayList<java.util.concurrent.Future<Result>>();
            for(int i=0;i<workers;i++) {
                final int worker=i;
                futures.add(pool.submit(()->{
                    SurfaceTerrain terrain;
                    try {
                        var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
                        terrain=new SurfaceTerrain(assets,"minecraft:overworld",seed,source,null);
                        for(int r=0;r<warmup;r++) generate(terrain,worker,r);
                    } finally { ready.countDown(); }
                    start.await();
                    long cpu=bean.getCurrentThreadCpuTime(),bytes=bean.getCurrentThreadAllocatedBytes();
                    long[] times=new long[count]; var chunks=new NoiseTerrain.Chunk[count];
                    for(int r=0;r<count;r++) {
                        long t=System.nanoTime();
                        chunks[r]=generate(terrain,worker,warmup+r);
                        times[r]=System.nanoTime()-t;
                    }
                    return new Result(bean.getCurrentThreadCpuTime()-cpu,
                            bean.getCurrentThreadAllocatedBytes()-bytes,times,chunks);
                }));
            }
            ready.await();
            long begin=System.nanoTime(); start.countDown();
            var results=new ArrayList<Result>();
            for(var f:futures) results.add(f.get());
            long elapsed=System.nanoTime()-begin,cpu=0,bytes=0;
            long[] times=new long[workers*count]; int at=0;
            var sha=MessageDigest.getInstance("SHA-256"); var word=ByteBuffer.allocate(4);
            for(var result:results) {
                cpu+=result.cpu();bytes+=result.bytes();
                for(long t:result.times()) times[at++]=t;
                for(var chunk:result.chunks()) {
                    for(int y=-64;y<320;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                        word.putInt(0,chunk.state(x,y,z)); sha.update(word.array());
                    }
                }
            }
            java.util.Arrays.sort(times);
            System.out.printf(Locale.ROOT,"chunks=%d chunks_s=%.3f cpu_s=%.3f allocated_MB=%.2f p50_ms=%.3f p95_ms=%.3f hash=%s%n",
                    times.length,times.length/(elapsed/1e9),cpu/1e9,bytes/1e6,times[(times.length-1)/2]/1e6,
                    times[(int)Math.ceil(times.length*.95)-1]/1e6,HexFormat.of().formatHex(sha.digest()));
        }
    }
}
