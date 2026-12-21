package calcite.world;

import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

public final class StockOverworldDenseWarm {
    private static volatile float[][] held;
    public static void main(String[] args)throws Exception {
        boolean fast=args[0].equals("grid");
        long seed=Long.parseLong(args[1]);
        var terrain=new TerrainDensity("minecraft:overworld",seed);
        var timer=ManagementFactory.getThreadMXBean();
        var positions=new int[][]{{0,0},{-112,80},{-16,-16},{320,-64},{1040,1976},{5984,-1936}};
        // Keep the same packed X/Z/Y volumes as base fill.
        positions[4][1]=1968;
        for(int round=0;round<16;round++) {
            var ctx=terrain.context();
            float[][] all=new float[positions.length*2][];
            long cpu=timer.getCurrentThreadCpuTime(),wall=System.nanoTime();
            for(int i=0;i<positions.length;i++)for(int part=0;part<2;part++) {
                var v=new TerrainNoise.Volume(16,192,16,positions[i][0],-64+192*part,positions[i][1],1,1,1);
                all[i*2+part]=terrain.densityForBaseTerrain(ctx,v,fast);
            }
            long elapsed=System.nanoTime()-wall,used=timer.getCurrentThreadCpuTime()-cpu;
            held=all;
            if(round>=7)System.out.printf(Locale.ROOT,"%.5f %.5f%n",elapsed/(positions.length*1e6),used/(positions.length*1e6));
            if(round==15) {
                var sha=MessageDigest.getInstance("SHA-256");
                for(var a:all)for(float f:a) {
                    int bits=Float.floatToRawIntBits(f);
                    for(int i=24;i>=0;i-=8)sha.update((byte)(bits>>>i));
                }
                System.out.println(HexFormat.of().formatHex(sha.digest()));
            }
        }
    }
}
