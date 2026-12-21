import calcite.world.*;
import java.lang.management.ManagementFactory;
import java.util.Locale;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class EndChunkWarm {
    private static volatile NoiseTerrain.Chunk[] retain;
    public static void main(String[] args) throws Exception {
        var terrain=new NoiseTerrain("minecraft:end",42);
        var level=new NoiseTerrain.Level(0,256);
        var coordinates=args[0].equals("outer")
                ? new int[][]{{71,-4},{73,27},{-69,-23},{121,-11},{-118,30},{900,-2403}}
                : new int[][]{{-9,6},{0,0},{-35,19},{29,-20},{-2,3},{10,-7}};
        var timer=ManagementFactory.getThreadMXBean();
        var sha=MessageDigest.getInstance("SHA-256");
        for(int round=0;round<23;round++) {
            var chunks=new NoiseTerrain.Chunk[coordinates.length];
            long cpu=timer.getCurrentThreadCpuTime(), wall=System.nanoTime();
            for(int i=0;i<chunks.length;i++) chunks[i]=terrain.chunk(coordinates[i][0],coordinates[i][1],level);
            long wallNs=System.nanoTime()-wall,cpuNs=timer.getCurrentThreadCpuTime()-cpu;
            retain=chunks;
            if(round>=11) System.out.printf(Locale.ROOT,"%d %.3f %.3f%n",round,wallNs/(1_000d*chunks.length),cpuNs/(1_000d*chunks.length));
            if(round==22) for(var c:chunks) {
                for(int y=0;y<256;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++)
                    add(sha,c.state(x,y,z));
                for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    add(sha,c.worldSurface(x,z)); add(sha,c.oceanFloor(x,z));
                }
                for(int sy=0;sy<16;sy++) {
                    var m=c.fluidUpdates(sy); add(sha,m.size()); for(int offset:m)add(sha,offset);
                }
            }
        }
        System.out.println(HexFormat.of().formatHex(sha.digest()));
    }
    private static void add(MessageDigest d,int n) {
        for(int k=24;k>=0;k-=8)d.update((byte)(n>>>k));
    }
}
