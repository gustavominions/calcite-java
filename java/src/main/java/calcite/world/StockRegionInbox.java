package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage.RegionWrite;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.LongSupplier;

/** One ordinary terrain pass at a time, with independent saved reads picked
 * at region boundaries. Physical CAS, journal and header still use the world lease. */
final class StockRegionInbox implements AutoCloseable {
    static final int WRITE_CAPACITY=8;
    private static final int READS=32;
    static final long WRITE_WAIT_NS=1_000_000_000L; // native CAL-1750
    static final long WRITE_HELD_BYTES=64L<<20;
    sealed interface ReadScope permits Region,RegionSpan {String dimension();boolean includes(Region region);}
    record Region(String dimension,int x,int z) implements ReadScope {
        Region {Objects.requireNonNull(dimension);}
        public boolean includes(Region region){return equals(region);}
    }
    /** The stock generation input scan can open a two-by-two square of
     * regions. Its complete frozen cut, not just the center, depends on
     * every earlier overlapping region pass. */
    record RegionSpan(String dimension,int minX,int maxX,int minZ,int maxZ) implements ReadScope {
        RegionSpan {
            Objects.requireNonNull(dimension);
            if(minX>maxX||(long)maxX-minX>1||minZ>maxZ||(long)maxZ-minZ>1)
                throw new IllegalArgumentException("stock region read span is not bounded");
        }
        public boolean includes(Region region){
            return dimension.equals(region.dimension)&&region.x>=minX&&region.x<=maxX
                    &&region.z>=minZ&&region.z<=maxZ;
        }
    }
    @FunctionalInterface interface Read<T>{T run()throws IOException;}
    private record Write(Region region,long since,long sequence,long bytes,FutureTask<Void> task){}
    private record Ask(ReadScope scope,long sequence,FutureTask<?> task){}
    private final ArrayDeque<Write> writes=new ArrayDeque<>();
    private final ArrayDeque<Ask> reads=new ArrayDeque<>();
    private final LongSupplier nanoTime;
    private Thread lane;
    private boolean running,closed;
    // Queue cardinalities + active operation kind in one coherent volatile word.
    // A stalled physical write/read can never block the shutdown diagnostic.
    private int activeKind; // 0 idle, 1 write, 2 read; inbox monitor only
    private String activeDimension;
    // A single immutable packed-array cut; no world/inbox/worker lock needed
    // by the stop observer. At most 41 accepted region jobs are represented.
    private record Diagnostic(int total,String[] dimensions,int[] counts,int size){}
    private static final Diagnostic IDLE=new Diagnostic(0,new String[0],new int[0],0);
    private volatile Diagnostic diagnostic=IDLE;
    private static int add(String[] names,int[] counts,int size,String name,int packed){
        for(int i=0;i<size;i++)if(names[i].equals(name)){counts[i]+=packed;return size;}
        names[size]=name;counts[size]=packed;return size+1;
    }
    private void publishDiagnostic(){
        int total=writes.size()|(reads.size()<<8)|(activeKind<<16);
        if(total==0){diagnostic=IDLE;return;}
        int bound=writes.size()+reads.size()+(activeKind==0?0:1),size=0;
        var names=new String[bound];var counts=new int[bound];
        if(activeKind!=0)size=add(names,counts,size,activeDimension,activeKind<<16);
        for(var write:writes)size=add(names,counts,size,write.region.dimension(),1);
        for(var read:reads)size=add(names,counts,size,read.scope.dimension(),1<<8);
        diagnostic=new Diagnostic(total,names,counts,size);
    }
    private static SavedWorldStart.RegionWaitCounts counts(int cut){
        return new SavedWorldStart.RegionWaitCounts(cut&255,(cut>>>8)&255,(cut>>>16)==1,(cut>>>16)==2);
    }
    SavedWorldStart.RegionWaitCounts diagnostic(){return counts(diagnostic.total());}
    SavedWorldStart.RegionWaitDetails diagnosticDetails(){
        var cut=diagnostic;
        var dimensions=new java.util.ArrayList<SavedWorldStart.DimensionRegionWait>(cut.size());
        for(int i=0;i<cut.size();i++)dimensions.add(new SavedWorldStart.DimensionRegionWait(cut.dimensions()[i],counts(cut.counts()[i])));
        dimensions.sort(java.util.Comparator.comparing(SavedWorldStart.DimensionRegionWait::dimension));
        return new SavedWorldStart.RegionWaitDetails(counts(cut.total()),dimensions);
    }
    private long sequence,heldBytes;
    private long readsDueThrough; // reads queued when an overdue region was selected

    StockRegionInbox(){this(System::nanoTime);}
    StockRegionInbox(LongSupplier nanoTime){this.nanoTime=Objects.requireNonNull(nanoTime);}

    static final class Pending {
        private final FutureTask<Void> task;
        private Pending(FutureTask<Void> task){this.task=task;}
        boolean done(){return task.isDone();}
        void await()throws IOException{awaitResult(task);}
    }
    static final class PendingRead<T>{
        private final FutureTask<T> task;
        private PendingRead(FutureTask<T> task){this.task=task;}
        T await()throws IOException{return awaitResult(task);}
    }

    /** Never abandon an accepted operation while it may still modify the
     * durable owner (or its cached read state). Restore interruption after
     * its definitive completion under the existing owner contract. */
    private static <T> T awaitResult(FutureTask<T> task)throws IOException{
        boolean interrupted=false;
        try{
            for(;;)try{return task.get();}
            catch(InterruptedException waiting){interrupted=true;}
            catch(ExecutionException failure){
                var cause=failure.getCause();
                if(cause instanceof IOException e)throw e;
                if(cause instanceof RuntimeException e)throw e;
                if(cause instanceof Error e)throw e;
                throw new IOException("stock region worker failed",cause);
            }
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }

    private void wake(){
        if(lane==null)lane=Thread.ofPlatform().daemon().name("calcite-stock-region-write").start(this::drain);
        notifyAll();
    }

    Pending submit(Region region,long bytes,RegionWrite capture)throws IOException{
        Objects.requireNonNull(region);Objects.requireNonNull(capture);
        var task=new FutureTask<Void>(()->{try(capture){capture.publish();}return null;});
        synchronized(this){
            if(!closed&&writes.size()<WRITE_CAPACITY&&bytes>=0&&bytes<=(16L<<20)){
                writes.addLast(new Write(region,nanoTime.getAsLong(),++sequence,bytes,task));heldBytes+=bytes;publishDiagnostic();wake();
                return new Pending(task);
            }
        }
        // Retirement needs the world monitor, never hold the inbox monitor here.
        capture.close();throw new IOException("stock region inbox refused handoff");
    }

    /** A read arriving while the worker is idle can use the existing direct
     * world-lock path, without waking a lane just to read a single slot. */
    <T> PendingRead<T> ask(Region region,Read<T> operation)throws IOException{
        return askWithin(region,operation);
    }
    <T> PendingRead<T> askWithin(ReadScope scope,Read<T> operation)throws IOException{
        Objects.requireNonNull(scope);Objects.requireNonNull(operation);
        boolean interrupted=false;
        try{
            synchronized(this){
                if(Thread.currentThread()==lane)return null;
                while(!closed&&reads.size()>=READS)try{wait();}
                catch(InterruptedException waiting){interrupted=true;}
                if(closed)throw new IOException("stock region inbox is closed");
                if(!running&&writes.isEmpty()&&reads.isEmpty())return null;
                var task=new FutureTask<T>(operation::run);
                reads.addLast(new Ask(scope,++sequence,task));publishDiagnostic();wake();return new PendingRead<>(task);
            }
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }
    synchronized int pendingReads(){return reads.size();}

    /** The prospective grouped save is not a committed held native write:
     * do not fabricate an after-image. An overlapping ask waits behind
     * the earlier capture for any region in its scope. Independent asks
     * can pass pending writes. */
    private boolean eligible(Ask ask){
        for(var write:writes)if(write.sequence<ask.sequence&&ask.scope.includes(write.region))return false;
        return true;
    }
    private FutureTask<?> next(){
        Ask readable=null;
        for(var ask:reads)if(eligible(ask)){readable=ask;break;}
        var oldest=writes.peekFirst();
        // Bound write starvation. After each overdue region, allow asks
        // already in the inbox their turn, unless held by an earlier write.
        if(readable!=null&&heldBytes<WRITE_HELD_BYTES&&(oldest==null||readable.sequence<=readsDueThrough
                ||nanoTime.getAsLong()-oldest.since<WRITE_WAIT_NS)){
            reads.remove(readable);activeKind=2;activeDimension=readable.scope.dimension();return readable.task;
        }
        if(oldest!=null){
            writes.removeFirst();heldBytes-=oldest.bytes;activeKind=1;activeDimension=oldest.region.dimension();return oldest.task;
        }
        return null;
    }
    private void drain(){
        for(;;){
            FutureTask<?> task;
            synchronized(this){
                // D2679 counts asks at region COMPLETION, not dispatch.
                // Include reads that joined while its actual body/header
                // force was outstanding. A later ask has a greater sequence
                // and cannot extend this bounded turn before the next write.
                if(activeKind==1)readsDueThrough=sequence;
                activeKind=0;activeDimension=null;
                while((task=next())==null){
                    running=false;publishDiagnostic();notifyAll();
                    if(closed)return;
                    try{wait();}catch(InterruptedException ignored){} // never cancel accepted receipts
                }
                running=true;publishDiagnostic();notifyAll();
            }
            task.run(); // outside inbox monitor; can enter the real storage owner
        }
    }

    /** The world retires staged receipts under its monitor before closing the
     * file lease. Never wait for a worker needing that monitor from close. */
    @Override public synchronized void close(){closed=true;notifyAll();}
}
