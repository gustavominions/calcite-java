package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.Locale;
import java.util.Map;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class StockXzBiomeBench {
    private static volatile int[] held;
    public static void main(String[] args)throws Exception {
        long seed=Long.parseLong(args[0]);
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var timer=ManagementFactory.getThreadMXBean();
        for(int round=0;round<18;round++) {
            var resolver=source.resolver(new ClimateRouter("minecraft:overworld",seed));
            var data=new int[16*24*64];
            int at=0;
            long cpu=timer.getCurrentThreadCpuTime(),wall=System.nanoTime();
            for(int x=-8;x<-4;x++)for(int z=3;z<7;z++) {
                for(var section:resolver.quartPalettes(new ChunkPos(x,z),-64,384))
                    for(int i=0;i<64;i++)data[at++]=section.get(i);
            }
            long elapsed=System.nanoTime()-wall,used=timer.getCurrentThreadCpuTime()-cpu;
            held=data;
            if(round>=8)System.out.printf(Locale.ROOT,"%.6f %.6f%n",elapsed/1e6,used/1e6);
            if(round==17){
                var sha=MessageDigest.getInstance("SHA-256");
                for(int b:data){sha.update((byte)(b>>8));sha.update((byte)b);}
                System.out.println(HexFormat.of().formatHex(sha.digest()));
            }
        }
    }
}
