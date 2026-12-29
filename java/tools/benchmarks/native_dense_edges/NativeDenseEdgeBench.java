package calcite.world;
import java.util.*;

public final class NativeDenseEdgeBench {
    static int turns=150;
    static void fill(String name) {
        var d=new TerrainDensity(name,42L);
        var c=d.context();
        var times=new long[80];
        long hash=0;
        for(int n=0;n<turns+times.length;n++) {
            int x=(-3+(n&3))*16,z=(5+((n>>2)&3))*16;
            var a=new TerrainNoise.Volume(16,192,16,x,-64,z,1,1,1);
            var b=new TerrainNoise.Volume(16,192,16,x,128,z,1,1,1);
            long t=System.nanoTime();float[] low=d.densityForBaseTerrain(c,a);float[] high=d.densityForBaseTerrain(c,b);long dt=System.nanoTime()-t;
            if(n>=turns)times[n-turns]=dt;
            for(float f:low)hash=Long.rotateLeft(hash,13)^Integer.toUnsignedLong(Float.floatToRawIntBits(f));
            for(float f:high)hash=Long.rotateLeft(hash,13)^Integer.toUnsignedLong(Float.floatToRawIntBits(f));
        }
        Arrays.sort(times);System.out.printf("%s density %.6f ms p95 %.6f hash %016x%n",name,(times[39]+times[40])/2e6,times[75]/1e6,hash);
    }
    static void full(String name) {
        var t=new NoiseTerrain(name,42L);var level=new NoiseTerrain.Level(-64,384);
        var times=new long[60];long hash=0xcbf29ce484222325L;int rounds=100+times.length;
        for(int n=0;n<rounds;n++) {
            int x=-3+(n&3),z=5+((n>>2)&3);
            long start=System.nanoTime();var a=t.chunk(x,z,level);long dt=System.nanoTime()-start;
            if(n>=100)times[n-100]=dt;
            for(int y=-64;y<320;y++)for(int j=0;j<16;j++) for(int i=0;i<16;i++)hash=(hash^a.state(i,y,j))*0x100000001b3L;
            for(int j=0;j<16;j++)for(int i=0;i<16;i++){hash=(hash^a.worldSurface(i,j))*0x100000001b3L;hash=(hash^a.oceanFloor(i,j))*0x100000001b3L;}
            for(int sy=-4;sy<20;sy++){var marks=a.fluidUpdates(sy);hash=(hash^marks.size())*0x100000001b3L;for(int mark:marks)hash=(hash^mark)*0x100000001b3L;}
        }
        Arrays.sort(times);System.out.printf("%s full %.6f ms p95 %.6f hash %016x%n",name,(times[29]+times[30])/2e6,times[56]/1e6,hash);
    }
    public static void main(String[] args) {
        if(args.length>0) for(String s:List.of("overworld","amplified")) full(s);
        else for(String s:List.of("overworld","amplified")) fill(s);
    }
}
