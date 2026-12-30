package calcite.plugin;

import java.io.*;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** Real platform worker and raw clocks for the explicitly trusted local storage owner. The save
 * owner never releases its lease while an interrupted Java reader can still change physical data.
 * JVM SPI is cooperative: an uninterruptible callback is waited out, unlike a Wasm forced trap. */
final class LocalProviderCallLane implements AutoCloseable {
    record Limit(long cpu,long wall){
        static Limit ordinary(int worldgenMillis,boolean recentlyFaulted){
            long cpu=worldgenMillis*1_000_000L;
            // isolation.calx backstop_ns also keeps the 50ms scheduler
            // floor when the operator chooses a very short CPU budget.
            long backstop=Math.max(4*cpu,50_000_000L);
            return new Limit(cpu,recentlyFaulted?backstop:Math.max(backstop,10_000_000_000L));
        }
        static Limit recovery(int worldgenMillis){
            long cpu=Math.max(worldgenMillis,30_000)*1_000_000L;
            return new Limit(cpu,4*cpu);
        }
    }
    static final class Fault extends IOException {
        private final long cpu,wall;private final boolean timed,chargeable;
        Fault(String reason,long cpu,long wall,boolean timed,boolean chargeable,Throwable cause){super(reason,cause);this.cpu=cpu;this.wall=wall;this.timed=timed;this.chargeable=chargeable;}
        long cpu(){return cpu;}long wall(){return wall;}boolean timed(){return timed;}boolean chargeable(){return chargeable;}
    }
    @FunctionalInterface interface Factory {LocalStorageProvider.Reader open()throws IOException;}
    private static final ThreadMXBean CPU=discover();
    private static ThreadMXBean discover(){try{return ManagementFactory.getThreadMXBean();}
        catch(SecurityException|UnsupportedOperationException unavailable){return null;}}
    private static long cpu(Thread thread){
        try{return CPU!=null&&CPU.isThreadCpuTimeSupported()&&CPU.isThreadCpuTimeEnabled()?CPU.getThreadCpuTime(thread.threadId()):-1;}
        catch(SecurityException|UnsupportedOperationException failure){return -1;}
    }
    private final Thread owner=Thread.currentThread();
    private final Supplier<Limit> limits;
    private Thread worker;
    private final ExecutorService executor=Executors.newSingleThreadExecutor(task->{
        worker=Thread.ofPlatform().daemon().name("local-storage-provider").unstarted(task);return worker;
    });
    private LocalStorageProvider.Reader reader;
    private boolean closed;
    private LocalProviderCallLane(Supplier<Limit> limits){this.limits=Objects.requireNonNull(limits);}
    static LocalProviderCallLane open(Factory factory,Supplier<Limit> limits)throws IOException{
        var lane=new LocalProviderCallLane(limits);
        try{lane.run(()->{lane.reader=Objects.requireNonNull(factory.open());return null;});return lane;}
        catch(IOException|RuntimeException failure){
            try{lane.close();}catch(IOException cleanup){failure.addSuppressed(cleanup);}throw failure;
        }
    }
    private static final class Job<T> implements Runnable{
        final Callable<T> action;final CountDownLatch done=new CountDownLatch(1);
        volatile boolean began,cancelledBeforeStart;final long startWall=System.nanoTime();long startCpu,endCpu,endWall;T result;Throwable failure;
        Job(Callable<T> action){this.action=action;}
        @Override public void run(){
            startCpu=cpu(Thread.currentThread());began=true;
            try{
                if(cancelledBeforeStart)throw new InterruptedIOException("provider owner stopped before invocation");
                if(startCpu<0)throw new IOException("provider worker CPU clock unavailable");
                result=action.call();
            }catch(Throwable problem){failure=problem;}
            finally{endCpu=cpu(Thread.currentThread());endWall=System.nanoTime();done.countDown();Thread.interrupted();}
        }
    }
    private void owner()throws IOException{if(Thread.currentThread()!=owner||closed)throw new IOException("local provider worker owner ended");}
    byte[] invoke(byte[] input)throws IOException{owner();return run(()->Objects.requireNonNull(reader.invoke(input)));}
    private <T> T run(Callable<T> action)throws IOException{
        owner();var limit=limits.get();var job=new Job<T>(action);executor.execute(job);
        boolean interrupted=false;String stop=null;
        // Poll only a running platform worker's CPU clock. Scheduler delay and blocked file sync
        // consume wall, not CPU. No synthetic held time, no VM-wide clock configuration changes.
        while(job.done.getCount()!=0){
            try{if(job.done.await(5,TimeUnit.MILLISECONDS))break;}
            catch(InterruptedException cancelled){interrupted=true;if(stop==null)stop="provider owner interrupted";job.cancelledBeforeStart=true;worker.interrupt();}
            if(stop==null){
                long elapsed=System.nanoTime()-job.startWall;
                if(job.began){long now=cpu(worker);
                    if(job.startCpu<0||now<job.startCpu)stop="provider worker CPU clock unavailable";
                    else if(now-job.startCpu>=limit.cpu)stop="provider CPU budget exceeded";
                }
                if(stop==null&&elapsed>=limit.wall)stop="provider wall budget exceeded";
                if(stop!=null){job.cancelledBeforeStart=true;worker.interrupt();}
            }
            // A Java callback can ignore interrupts. Never cancel the future and treat that as
            // completed: its actual return is the only safe physical-store release boundary.
        }
        long wall=Math.max(0,job.endWall-job.startWall),cpu=job.startCpu<0||job.endCpu<job.startCpu?-1:job.endCpu-job.startCpu;
        if(stop==null){if(cpu<0)stop="provider worker CPU clock unavailable";
            else if(cpu>=limit.cpu)stop="provider CPU budget exceeded";
            else if(wall>=limit.wall)stop="provider wall budget exceeded";}
        if(interrupted)Thread.currentThread().interrupt();
        if(stop!=null){boolean timed=stop.equals("provider CPU budget exceeded")||stop.equals("provider wall budget exceeded");
            throw new Fault(stop,cpu,wall,timed,timed,job.failure);}
        if(job.failure!=null)throw new Fault(Objects.toString(job.failure.getMessage(),"provider callback failed"),cpu,wall,false,true,job.failure);
        return job.result;
    }
    @Override public void close()throws IOException{
        if(closed)return;owner();
        // A completed call may have been interrupted by its owner; cleanup still executes on the
        // same worker. Restore the caller interrupt only after the actual reader has been closed.
        boolean interrupted=Thread.interrupted();
        try{if(reader!=null)run(()->{try{reader.close();}finally{reader=null;}return null;});}
        finally{closed=true;executor.shutdown();if(interrupted)Thread.currentThread().interrupt();}
    }
}
