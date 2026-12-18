package calcite.runtime;

import java.util.List;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static calcite.runtime.RuntimeTest.*;

public final class RuntimeBoundaryTest {
    static void owners(){
        var l=new RegionLayout();
        // Two overlapping claims of one actor, a gap at a corner, and a distant second actor.
        l.update(List.of(new RegionLayout.Player(1,0,0,0,2,1),new RegionLayout.Player(2,0,4,2,2,2),
                         new RegionLayout.Player(3,0,50,2,1,3)),List.of());
        var s=l.snapshot();
        check(s.ownsChunkBox(0,1,-2,0,6,2));
        check(!s.ownsChunkBox(0,1,-2,-2,6,2));
        check(s.ownsChunkBox(0,0,7,-2,30,2));
        check(!s.ownsChunkBox(0,0,-3,-3,0,0));
        check(s.ownsChunkBox(0,70,1,1,0,0));
        eq(s.distanceToOtherRegionSquared(0,1,0,0).orElseThrow(),(49*16.0)*(49*16.0)+16.0*16);
        eq(s.distanceToOutsideSquared(0,1,0,0).orElseThrow(),32.0*32);
        eq(s.distanceToOutsideSquared(0,1,96,-3).orElseThrow(),0.0);
        eq(s.distanceToOutsideSquared(0,2,800,32).orElseThrow(),256.0);
        check(s.distanceToOutsideSquared(1,0,0,0).isEmpty());
        check(s.hasOtherDimRegions(1));check(!s.hasOtherDimRegions(0));
        for(int x=-5;x<55;x+=3)for(int z=-6;z<9;z+=2)for(long id=0;id<3;id++){
            boolean brute=true;
            for(int dx=0;dx<7;dx++)for(int dz=0;dz<4;dz++)if(s.owner(0,x+dx,z+dz)!=id)brute=false;
            eq(s.ownsChunkBox(0,id,x,z,x+6,z+3),brute);
        }
    }
    static void replay(){
        long play=5_000_000_000L;
        var c=new ReplayClock(true);eq(c.heard(3),3L);c.play(play);eq(c.heard(play),5_003_000_000L);
        eq(c.due(play),5_001_000_000L);
        int[][] vectors={{80,2},{60,2},{49,2},{98,2},{48,1},{99,3},{110,3},{1000,21},{0,1}};
        for(var v:vectors){
            var bot=new ReplayClock(true);bot.play(play);
            for(int j=0;j<7;j++)bot.ticked();
            long when=bot.heard(play)+v[0]*1_000_000L;int ticks=0;
            while(bot.due(play)<when){bot.ticked();ticks++;}
            eq(ticks,v[1]);
        }
        var j=new ReplayClock.JoinTimes();check(!j.timed(false));check(!j.timed(true));check(j.timed(true));check(j.timed(false));
        c.ticked();long at=c.heard(play);c.close(play+30_000_000);c.ticked();eq(c.heard(play+530_000_000)-at,500_000_000L);
    }
    static void monitor() throws Exception{
        var report=new AtomicReference<TickWatchdog.Hang>();var latched=new CountDownLatch(1);
        try(var monitor=new TickWatchdog(Duration.ofSeconds(1),Thread.currentThread(),r->{report.set(r);latched.countDown();})){
            monitor.next(System.nanoTime()+TimeUnit.SECONDS.toNanos(1),50);
            monitor.pause();
            monitor.next(System.nanoTime()-TimeUnit.SECONDS.toNanos(2),50);
            check(latched.await(3,TimeUnit.SECONDS));
            check(report.get().lateNanos()>1_000_000_000L);
            eq(report.get().expectedMillis(),50f);
        }
    }
    public static void main(String[] args) throws Exception {
        eq(ThreadBudget.plan(0,-1),new ThreadBudget(1,1,1,1,1));
        var threads=ThreadBudget.plan(4,53);eq(threads.generators(),53);eq(threads.readers(),10);eq(threads.stopSavers(),16);
        owners();replay();monitor();
        System.out.println("Runtime: owner envelope, replay timing, resource budget and watchdog cases passed");
    }
}
