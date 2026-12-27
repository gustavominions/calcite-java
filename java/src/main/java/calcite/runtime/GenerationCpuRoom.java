package calcite.runtime;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** CAL-3106: bounded, independent room for tick CPU between real generation stages. */
public final class GenerationCpuRoom {
    static final long WINDOW_NS=100_000_000L,LOOK_NS=5_000_000L,LIMIT_NS=5_000_000_000L,
            NAP_NS=3_000_000L,MOST_WAIT=4;
    private static final int FILE_LIMIT=4096;
    record Limit(String group,double cores,LongSupplier groupUsed) {
        static final Limit NONE=new Limit("",0,()->-1);
    }
    record Look(boolean full,long next){}
    private record Sample(long at,long used){}

    static final class Meter {
        private final Supplier<Limit> quota;private final LongSupplier processUsed;
        private Limit limit=Limit.NONE;
        private double most;private long limitDue;
        private boolean grouped=true;
        private final ArrayDeque<Sample> looks=new ArrayDeque<>();
        Meter(Supplier<Limit> quota,LongSupplier processUsed){this.quota=quota;this.processUsed=processUsed;}
        Look look(long now){
            if(now>=limitDue){
                limitDue=now+LIMIT_NS;
                Limit next=quota.get();
                if(!Objects.equals(next.group,limit.group))looks.clear();
                limit=next;most=limit.cores*WINDOW_NS*90/100.0;
            }
            if(most==0){looks.clear();return new Look(false,limitDue);}
            long used=limit.groupUsed.getAsLong();
            boolean actualGroup=used>=0;
            if(actualGroup!=grouped){grouped=actualGroup;looks.clear();}
            if(!actualGroup)used=processUsed.getAsLong();
            if(used<0){looks.clear();return new Look(false,now+LOOK_NS);}
            while(!looks.isEmpty()){
                Sample first=looks.peekFirst(),next=null;
                if(looks.size()>1){var i=looks.iterator();i.next();next=i.next();}
                if(now-first.at<=2*WINDOW_NS&&(next==null||now-next.at<WINDOW_NS))break;
                looks.removeFirst();
            }
            Sample first=looks.isEmpty()?new Sample(now,used):looks.peekFirst();
            looks.addLast(new Sample(now,used));
            double spent=Math.max(0,used-first.used);
            long took=now-first.at;
            double lately=took>WINDOW_NS?spent*WINDOW_NS/took:spent;
            return new Look(lately>=most,now+LOOK_NS);
        }
    }
    private static final class Worker { long last; }
    private final Meter meter;
    private final LongSupplier clock;
    private final LongConsumer nap;
    private final long began;
    private final ReentrantLock meterLock=new ReentrantLock();
    private volatile Look cached=new Look(false,0);
    private final AtomicInteger rushes=new AtomicInteger();
    private final LongAdder waited=new LongAdder();
    private final ThreadLocal<Worker> workers=ThreadLocal.withInitial(Worker::new);
    private volatile boolean ticking,stopped;

    GenerationCpuRoom(Meter meter,LongSupplier clock,LongConsumer nap){
        this.meter=meter;this.clock=clock;this.nap=nap;began=clock.getAsLong();
    }
    /** No probes or waits off Linux, with the native setting off, or without a finite quota. */
    public static GenerationCpuRoom linux(boolean enabled){
        if(!enabled||!"Linux".equalsIgnoreCase(System.getProperty("os.name")))return null;
        var os=ManagementFactory.getOperatingSystemMXBean();
        LongSupplier process=os instanceof com.sun.management.OperatingSystemMXBean bean?bean::getProcessCpuTime:()->-1;
        return new GenerationCpuRoom(new Meter(()->limitIn(small(Path.of("/proc/self/cgroup")),Path.of("/sys/fs/cgroup")),process),
                System::nanoTime,LockSupport::parkNanos);
    }
    /** Owner-only change; workers see the idle/preparation/stop bypass without reading owner state. */
    public void ticking(boolean active){if(!stopped)ticking=active;}
    public void stop(){stopped=true;ticking=false;}
    boolean full(){
        if(stopped||!ticking||rushes.get()!=0)return false;
        long now=clock.getAsLong()-began;
        if(now>=cached.next&&meterLock.tryLock()){
            try{if(now>=cached.next)cached=meter.look(now);}
            finally{meterLock.unlock();}
        }
        return !stopped&&ticking&&rushes.get()==0&&cached.full;
    }
    /** The actual stage's previous time is thread-owned; waits do not add to it. */
    long stageStarted(){return clock.getAsLong();}
    void stageFinished(long start){workers.get().last=Math.max(0,clock.getAsLong()-start);}
    void waitBeforeStage(java.util.concurrent.atomic.AtomicBoolean permit){
        if(!permit.get()||Thread.currentThread().isInterrupted()||!full())return;
        long last=workers.get().last;
        long most=last>Long.MAX_VALUE/MOST_WAIT?Long.MAX_VALUE:last*MOST_WAIT;
        long start=clock.getAsLong(),elapsed=0;
        while(elapsed<most&&permit.get()&&!Thread.currentThread().isInterrupted()&&full()){
            nap.accept(Math.min(NAP_NS,most-elapsed));
            elapsed=Math.max(0,clock.getAsLong()-start);
        }
        waited.add(elapsed);
    }
    long waitedNanos(){return waited.sum();}
    int rushCount(){return rushes.get();}
    public final class Rush implements AutoCloseable {
        private boolean closed;
        private Rush(){rushes.incrementAndGet();}
        @Override public void close(){if(!closed){closed=true;rushes.decrementAndGet();}}
    }
    public Rush rush(){return new Rush();}

    // Only the current process's local kernel cgroup files. No configured paths or
    // external probes; unread/malformed files select the native no-limit/fallback path.
    static Limit limitIn(String groups,Path base){
        if(groups==null)return Limit.NONE;
        for(String line:groups.split("\\R")){
            String[] parts=line.split(":",3);
            if(parts.length!=3||!java.util.Arrays.asList(parts[1].split(",")).contains("cpu"))continue;
            for(String mount:java.util.List.of("cpu,cpuacct","cpu")){
                Path root=base.resolve(mount),dir=groupDir(root,parts[2]);
                if(dir!=null&&(small(root.resolve("cpu.stat"))!=null||small(dir.resolve("cpu.stat"))!=null))
                    return findLimit(root,dir,true);
            }
        }
        for(String line:groups.split("\\R"))if(line.startsWith("0::")){
            Path dir=groupDir(base,line.substring(3).trim());
            return dir==null?Limit.NONE:findLimit(base,dir,false);
        }
        return Limit.NONE;
    }
    private static Path groupDir(Path root,String group){
        if(!group.startsWith("/"))return null;
        try{
            Path dir=root.resolve(group.substring(1)).normalize();
            return dir.startsWith(root)?dir:null;
        }catch(RuntimeException invalid){return null;}
    }
    private static Limit findLimit(Path root,Path dir,boolean v1){
        Path stat=dir.resolve("cpu.stat");
        if(small(stat)==null)stat=root.resolve("cpu.stat");
        if(!v1&&small(stat)==null)return Limit.NONE;
        double best=0;
        for(Path at=dir;at!=null&&at.startsWith(root);at=at.getParent()){
            long quota=0,period=0;
            if(v1){
                quota=positive(small(at.resolve("cpu.cfs_quota_us")));
                period=positive(small(at.resolve("cpu.cfs_period_us")));
            }else{
                String max=small(at.resolve("cpu.max"));
                if(max!=null){
                    String[] fields=max.trim().split("\\s+");
                    if(fields.length>=2){quota=positive(fields[0]);period=positive(fields[1]);}
                }
            }
            if(quota>0&&period>0){
                double cores=(double)quota/period;
                if(best==0||cores<best){best=cores;stat=at.resolve("cpu.stat");}
            }
            if(at.equals(root))break;
        }
        Path source=stat;
        return new Limit(stat.toString(),best,()->used(source,v1));
    }
    private static long used(Path stat,boolean v1){
        if(v1)return positiveOrZero(small(stat.resolveSibling("cpuacct.usage")));
        String value=small(stat);
        if(value!=null)for(String line:value.split("\\R"))if(line.startsWith("usage_usec ")){
            long micro=positiveOrZero(line.substring(11));
            return micro>=0&&micro<=Long.MAX_VALUE/1000?micro*1000:-1;
        }
        return -1;
    }
    private static long positive(String value){return Math.max(0,positiveOrZero(value));}
    private static long positiveOrZero(String value){
        if(value==null)return -1;
        try{long n=Long.parseLong(value.trim());return n<0?-1:n;}
        catch(NumberFormatException invalid){return -1;}
    }
    private static String small(Path path){
        try(var input=Files.newInputStream(path)){
            byte[] bytes=input.readNBytes(FILE_LIMIT+1);
            return bytes.length>FILE_LIMIT?null:new String(bytes,StandardCharsets.UTF_8);
        }catch(IOException|SecurityException denied){return null;}
    }
}
