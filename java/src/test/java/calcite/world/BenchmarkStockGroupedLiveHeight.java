package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Locale;

import static calcite.world.WorldChunk.Heightmap.*;

/** Same actual block mutation owner, retaining the old scalar heights for A/B. */
public final class BenchmarkStockGroupedLiveHeight {
    private static final com.sun.management.ThreadMXBean CPU=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static volatile long sink;
    private record Timing(double wall,double cpu,long allocated,long check){}
    private static long cpu(){return CPU.getCurrentThreadCpuTime();}
    private static long alloc(){return CPU.getThreadAllocatedBytes(Thread.currentThread().threadId());}
    private static int edit(WorldChunk c,boolean grouped,int x,int y,int z,int state){
        return grouped?c.setBlock(x,y,z,state):c.setBlockScalarHeights(x,y,z,state);
    }
    private static long check(WorldChunk c){
        long sum=0;
        for(var k:StockGroupedLiveHeightTest.MAPS)for(long w:c.heightWords(k))sum=Long.rotateLeft(sum,9)^w;
        return sum;
    }
    private static Timing sameMask(boolean grouped){
        var c=new WorldChunk(-64,24,StockGroupedLiveHeightTest.PROPS);int y=319;
        for(int z=0;z<16;z++)for(int x=0;x<16;x++)edit(c,grouped,x,y,z,1);
        long sum=0,a=alloc(),thread=cpu(),start=System.nanoTime();
        for(int rep=0;rep<128;rep++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            sum+=edit(c,grouped,x,y,z,10);sum+=edit(c,grouped,x,y,z,1);
        }
        long end=System.nanoTime(),t=cpu(),used=alloc()-a;
        return new Timing((end-start)*1e-6,(t-thread)*1e-6,used,sum^check(c));
    }
    private static Timing joinedRemoval(boolean grouped){
        var c=new WorldChunk(-64,24,StockGroupedLiveHeightTest.PROPS);int top=319;
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            edit(c,grouped,x,-64,z,1);edit(c,grouped,x,-61,z,294);
            edit(c,grouped,x,-59,z,89);edit(c,grouped,x,-57,z,4926);
        }
        // Existing occupied sections with empty cells in scanned local
        // columns; keep the long-scan branch distinct from the trace.
        for(int y=-32;y<top;y+=48)edit(c,grouped,15,y,15,1);
        long sum=0,a=alloc(),thread=cpu(),start=System.nanoTime();
        for(int rep=0;rep<32;rep++)for(int z=0;z<16;z++)for(int x=0;x<15;x++){
            sum+=edit(c,grouped,x,top,z,1);sum+=edit(c,grouped,x,top,z,0);
        }
        long end=System.nanoTime(),t=cpu(),used=alloc()-a;
        return new Timing((end-start)*1e-6,(t-thread)*1e-6,used,sum^check(c));
    }
    private static Timing nativeTrace(boolean grouped,List<StockGroupedLiveHeightTest.Profile> profiles){
        long sum=0,a=alloc(),thread=cpu(),start=System.nanoTime();
        for(int rep=0;rep<5;rep++)for(var profile:profiles){
            var c=StockGroupedLiveHeightTest.fresh(profile.bottom(),profile.sections());
            for(var s:profile.ops())sum+=edit(c,grouped,s.x(),s.y(),s.z(),s.state());
            sum=Long.rotateLeft(sum,9)^check(c);
        }
        long end=System.nanoTime(),t=cpu(),used=alloc()-a;
        return new Timing((end-start)*1e-6,(t-thread)*1e-6,used,sum);
    }
    private static void print(String kind,int round,Timing t){
        sink=t.check();System.out.printf(Locale.ROOT,"%s %d %.4f %.4f %d %d%n",kind,round,t.wall(),t.cpu(),t.allocated(),t.check());
    }
    public static void main(String[] args)throws Exception{
        boolean grouped=args[0].equals("grouped");var profiles=StockGroupedLiveHeightTest.profiles();
        for(int w=0;w<4;w++){sink=sameMask(grouped).check();sink=joinedRemoval(grouped).check();sink=nativeTrace(grouped,profiles).check();}
        for(int r=0;r<7;r++){print("same-mask",r,sameMask(grouped));print("joined-removal",r,joinedRemoval(grouped));print("native-trace",r,nativeTrace(grouped,profiles));}
    }
}
