package calcite.world;
import java.util.*;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.HexFormat;
public final class QuartPaletteStreamBench {
    public static void main(String[] args)throws Exception {
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var r=source.resolver(new ClimateRouter("minecraft:overworld",42));
        int rounds=Integer.parseInt(args[0]),warm=Integer.parseInt(args[1]);
        var meter=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        meter.setThreadAllocatedMemoryEnabled(true);
        var md=MessageDigest.getInstance("SHA-256");
        long cpu=0,alloc=0,wall=0;
        for(int i=-warm;i<rounds;i++){
            // Distinct chunk positions, not repeated memoized fixture outputs.
            var at=new ChunkPos((i%25)-5,(i/25)-10);
            long c=meter.getCurrentThreadCpuTime(),a=meter.getCurrentThreadAllocatedBytes(),t=System.nanoTime();
            var result=r.quartPalettes(at,-64,384);
            long dt=System.nanoTime()-t,dc=meter.getCurrentThreadCpuTime()-c,da=meter.getCurrentThreadAllocatedBytes()-a;
            if(i>=0){
                cpu+=dc;alloc+=da;wall+=dt;
                for(var s:result)md.update(s.wire());
            }
        }
        System.out.printf(Locale.ROOT,"columns=%d cpu_ms=%.3f wall_ms=%.3f alloc=%d hash=%s%n",rounds,cpu/1e6,wall/1e6,alloc,HexFormat.of().formatHex(md.digest()));
    }
}
