package calcite.world;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

public final class EndMaterialCeilingBench {
    private static volatile NoiseTerrain.Chunk[] keep;
    public static void main(String[] args)throws Exception {
        var terrain=new NoiseTerrain("minecraft:end",42);
        var level=new NoiseTerrain.Level(0,256);
        var timer=ManagementFactory.getThreadMXBean();
        var digest=MessageDigest.getInstance("SHA-256");
        int[][] pos={{71,-4},{73,27},{-69,-23},{121,-11},{-118,30},{900,-2403}};
        for(int i=0;i<25;i++) {
            var chunks=new NoiseTerrain.Chunk[pos.length];
            long cpu=timer.getCurrentThreadCpuTime(),wall=System.nanoTime();
            for(int j=0;j<chunks.length;j++) chunks[j]=terrain.chunk(pos[j][0],pos[j][1],level);
            long wallNs=System.nanoTime()-wall,cpuNs=timer.getCurrentThreadCpuTime()-cpu;
            keep=chunks;
            if(i>=11)System.out.printf(Locale.ROOT,"%d %.3f %.3f%n",i,wallNs/6000d,cpuNs/6000d);
            if(i==24)for(var c:chunks) {
                for(int y=0;y<256;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
                    int id=c.state(x,y,z);digest.update((byte)(id>>>8));digest.update((byte)id);
                }
                for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
                    int f=c.oceanFloor(x,z),s=c.worldSurface(x,z);
                    digest.update((byte)(f>>>8));digest.update((byte)f);digest.update((byte)(s>>>8));digest.update((byte)s);
                }
                for(int section=0;section<16;section++) {
                    var marks=c.fluidUpdates(section);
                    int sz=marks.size();digest.update((byte)(sz>>>8));digest.update((byte)sz);
                    for(int offset:marks) {digest.update((byte)(offset>>>8));digest.update((byte)offset);}
                }
            }
        }
        System.out.println(HexFormat.of().formatHex(digest.digest()));
    }
}
