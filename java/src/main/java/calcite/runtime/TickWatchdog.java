package calcite.runtime;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Independent thread for Calx Watch.Next/Pause/Stop hang detection. The owner supplies the crash
 * policy; this reusable class reports exactly once, and does not force-halt the hosting JVM.
 * It starts disarmed; call next(deadline, millisPerTick) at the start of each monitored tick.
 */
public final class TickWatchdog implements AutoCloseable {
    public record Hang(long lateNanos, float expectedMillis, String ownerName, List<StackTraceElement> ownerStack) {
        public Hang { ownerStack=List.copyOf(ownerStack); }
    }
    private final Object guard=new Object();
    private final long maxNanos;
    private final Thread owner,watcher;
    private final Consumer<Hang> onHang;
    private boolean active,stopped;
    private long deadline;
    private float expectedMillis;
    public TickWatchdog(Duration maxLate,Thread owner,Consumer<Hang> onHang) {
        if(maxLate.isNegative()||maxLate.isZero())throw new IllegalArgumentException("max lateness must be positive");
        Duration cap=Duration.ofNanos(9_000_000_000_000_000_000L);
        this.maxNanos=maxLate.compareTo(cap)>=0?cap.toNanos():maxLate.toNanos();
        this.owner=Objects.requireNonNull(owner);this.onHang=Objects.requireNonNull(onHang);
        watcher=Thread.ofPlatform().daemon().name("Server Watchdog").start(this::monitor);
    }
    public void next(long nextTickDeadline,float millisecondsPerTick){
        synchronized(guard){
            if(stopped)return;
            active=true;deadline=nextTickDeadline;expectedMillis=millisecondsPerTick;guard.notifyAll();
        }
    }
    /** A backlog is pacing debt, not time spent inside the current tick. */
    static long tickReference(long now,long next){return next-now>0?next:now;}
    public void tick(long now,long next,long tickNanos){
        next(tickReference(now,next),(float)tickNanos/1_000_000f);
    }
    public void pause(){synchronized(guard){active=false;guard.notifyAll();}}
    private void monitor(){
        try{
            while(true){
                long late;float ms;
                synchronized(guard){
                    while(!stopped&&!active)guard.wait();
                    if(stopped)return;
                    late=System.nanoTime()-deadline;
                    if(late<=maxNanos){
                        long wait=late<0 && maxNanos>Long.MAX_VALUE+late?Long.MAX_VALUE:maxNanos-late;
                        TimeUnit.NANOSECONDS.timedWait(guard,Math.max(1,wait));
                        continue;
                    }
                    ms=expectedMillis;stopped=true;
                }
                onHang.accept(new Hang(late,ms,owner.getName(),List.of(owner.getStackTrace())));
                return;
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
    }
    @Override public void close() {
        synchronized(guard){stopped=true;guard.notifyAll();}
        if(Thread.currentThread()==watcher)return;
        boolean interrupted=false;
        for(;;)try{watcher.join();break;}catch(InterruptedException ex){interrupted=true;}
        if(interrupted)Thread.currentThread().interrupt();
    }
}
