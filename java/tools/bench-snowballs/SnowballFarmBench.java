package calcite.runtime;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.CRC32C;
import calcite.game.Vec3;

/** Run with the same JDK and classpath order for reference/candidate. No profiler in timing. */
public final class SnowballFarmBench {
    private static final ThreadMXBean MX=(ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static final long TID=Thread.currentThread().threadId();
    private static final int VIEWERS=12;
    private static long alloc(){return MX.getThreadAllocatedBytes(TID);}
    private static long cpu(){return MX.getCurrentThreadCpuTime();}
    private static void record(CRC32C crc,List<byte[]> packets){for(var p:packets)crc.update(p,0,p.length);}
    private static Vec3 viewer(int i){return new Vec3(24+(i%5)*.1,64,8);}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("snowball-farm-bench");
        try{
            var world=new SnowballFarmTrackingTest.World();
            var owner=SnowballFarmTrackingTest.scene(root,world,SnowballFarmTrackingTest.BALLS);
            var trackers=new LiveSnowballTracker[VIEWERS];
            for(int i=0;i<VIEWERS;i++){
                trackers[i]=new LiveSnowballTracker(1);trackers[i].refresh(owner.snowballViews(),owner.snowballBursts(),viewer(i),c->true);
            }
            long snapshotsCpu=0,snapshotsAlloc=0,trackingCpu=0,trackingAlloc=0,hash=0,frames=0;
            var crc=new CRC32C();
            for(int step=0;step<14;step++){
                owner.tick(SnowballFarmTrackingTest.COLUMNS,step+1,2);
                long a=alloc(),t=cpu(),sum=0;
                for(int i=0;i<64;i++){
                    var views=owner.snowballViews();var v=views.get(i*97%views.size());sum+=Double.doubleToRawLongBits(v.position().x());
                }
                long c=cpu()-t,b=alloc()-a;
                if(step>=4){snapshotsCpu+=c;snapshotsAlloc+=b;hash+=sum;}
                a=alloc();t=cpu();long n=0;
                for(int i=0;i<VIEWERS;i++){
                    var packets=trackers[i].refresh(owner.snowballViews(),owner.snowballBursts(),viewer(i),q->true);n+=packets.size();
                    if(step>=4)record(crc,packets);
                }
                c=cpu()-t;b=alloc()-a;
                if(step>=4){trackingCpu+=c;trackingAlloc+=b;frames+=n;}
            }
            var before=owner.snowballViews();world.wall=true;owner.tick(SnowballFarmTrackingTest.COLUMNS,15,2);
            var bursts=owner.snowballBursts();var dead=owner.snowballViews();long hitCpu=0,hitAlloc=0,hitFrames=0;
            for(int i=0;i<14;i++){
                var tracker=new LiveSnowballTracker(1);tracker.refresh(before,List.of(),viewer(0),c->true);
                long a=alloc(),t=cpu();var packets=tracker.refresh(dead,bursts,viewer(0),c->true);
                if(i>=4)record(crc,packets);
                long c=cpu()-t,b=alloc()-a;
                if(i>=4){hitCpu+=c;hitAlloc+=b;hitFrames+=packets.size();}
            }
            System.out.printf(Locale.ROOT,"snapshots_cpu_ms=%.3f snapshots_alloc=%d track_cpu_ms=%.3f track_alloc=%d impact_cpu_ms=%.3f impact_alloc=%d frames=%d hit_frames=%d hash=%016x crc=%08x%n",
                    snapshotsCpu/10e6,snapshotsAlloc/10,trackingCpu/10e6,trackingAlloc/10,hitCpu/10e6,hitAlloc/10,frames,hitFrames,hash,crc.getValue());
        }finally{SnowballFarmTrackingTest.cleanup(root);}
    }
}
