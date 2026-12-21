package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.Locale;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class EndOwnerColumnsBench {
    private static volatile NoiseTerrain.Column[] retained;
    public static void main(String[] args)throws Exception {
        boolean fast=args[0].equals("fast"),cluster=args[1].equals("cluster");
        var terrain=new NoiseTerrain("minecraft:end",42);
        var level=new NoiseTerrain.Level(0,256);
        var timer=ManagementFactory.getThreadMXBean();
        var hash=MessageDigest.getInstance("SHA-256");
        // Four 5-apart bounding corners, as End City start uses; each group goes to another site.
        for(int round=0;round<24;round++) {
            var owner=fast?terrain.endColumns(level):null;
            var columns=new NoiseTerrain.Column[64];
            long cpu=timer.getCurrentThreadCpuTime(),wall=System.nanoTime();
            for(int i=0;i<16;i++) {
                int bx=1040+(cluster?i%4*16:i*107), bz=-176+(cluster?i/4*16:i*113);
                for(int t=0;t<4;t++) {
                    int x=bx+((t&1)!=0?5:0),z=bz+((t&2)!=0?5:0);
                    columns[i*4+t]=owner==null?terrain.column(x,z,level):owner.at(x,z);
                }
            }
            long wallNs=System.nanoTime()-wall,cpuNs=timer.getCurrentThreadCpuTime()-cpu;
            retained=columns;
            if(round>=8)System.out.printf(Locale.ROOT,"%s %s %.3f %.3f%n",args[0],args[1],
                    wallNs/64_000d,cpuNs/64_000d);
            if(round==23)for(var c:columns) {
                hash.update((byte)c.worldSurface());hash.update((byte)c.oceanFloor());
                for(int y=0;y<c.height();y++) {
                    int id=c.state(y);hash.update((byte)(id>>8));hash.update((byte)id);
                }
            }
        }
        System.out.println(args[0]+" "+args[1]+" "+HexFormat.of().formatHex(hash.digest()));
    }
}
