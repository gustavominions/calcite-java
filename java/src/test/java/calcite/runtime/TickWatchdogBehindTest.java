package calcite.runtime;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public final class TickWatchdogBehindTest {
    public static void main(String[] args)throws Exception{
        if(TickWatchdog.tickReference(10,20)!=20||TickWatchdog.tickReference(20,10)!=20
                ||TickWatchdog.tickReference(Long.MAX_VALUE-3,Long.MIN_VALUE+3)!=Long.MIN_VALUE+3
                ||TickWatchdog.tickReference(Long.MIN_VALUE+3,Long.MAX_VALUE-3)!=Long.MIN_VALUE+3)
            throw new AssertionError("watchdog deadline order");
        var rate=new TickRate();rate.setRate(200);
        var entered=new CountDownLatch(1);var released=new CountDownLatch(1);var hang=new CountDownLatch(1);
        var count=new AtomicInteger();var stopped=new AtomicInteger();var reports=new AtomicInteger();
        var start=new AtomicLong();var received=new AtomicLong();var report=new AtomicReference<TickWatchdog.Hang>();
        var loop=new TickLoop(rate,now->{
            int n=count.incrementAndGet();
            try{
                if(n<=30)Thread.sleep(35);
                else {start.set(System.nanoTime());entered.countDown();released.await();}
                return true;
            }catch(InterruptedException failure){Thread.currentThread().interrupt();throw new IllegalStateException(failure);}
        },ignored->{},stopped::incrementAndGet,
                new TickLoop.WatchPolicy(Duration.ofMillis(500),r->{received.set(System.nanoTime());report.set(r);reports.incrementAndGet();hang.countDown();}));
        try(loop){
            loop.start();
            try{
                if(!entered.await(6,TimeUnit.SECONDS)||reports.get()!=0)
                    throw new AssertionError("paced backlog incorrectly considered a single hung tick");
                if(!hang.await(4,TimeUnit.SECONDS))throw new AssertionError("genuine blocked tick was not reported");
                if(received.get()-start.get()<TimeUnit.MILLISECONDS.toNanos(500)
                        ||report.get().lateNanos()<TimeUnit.MILLISECONDS.toNanos(500))
                    throw new AssertionError("watchdog used pre-tick pacing debt");
            }finally{released.countDown();}
            loop.requestStop();
        }
        if(count.get()!=31||reports.get()!=1||stopped.get()!=1||loop.failure().isEmpty())
            throw new AssertionError("watchdog did not stop exactly once");
        System.out.println("paced backlog survived 30 slow ticks; genuine blocked tick reported once");
    }
}
