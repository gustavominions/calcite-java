package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage.RegionWrite;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One ordinary terrain region publication at a time. The enclosing save
 * owner still serializes the physical CAS, journal and region header. */
final class StockRegionInbox implements AutoCloseable {
    // The current live owner waits at each region boundary. A small finite
    // backlog also bounds independently staged dimensions during shutdown.
    private final ThreadPoolExecutor lane=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8),Thread.ofPlatform().daemon().name("calcite-stock-region-write").factory());

    static final class Pending {
        private final FutureTask<Void> task;
        private Pending(FutureTask<Void> task){this.task=task;}

        /** Do not abandon a possibly journaled write on interruption. The
         * calling live owner must accept the exact result once, or fail
         * without clearing the affected dirty holders. */
        void await()throws IOException{
            boolean interrupted=false;
            try{
                for(;;)try{task.get();return;}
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
    }

    /** On successful handoff the lane owns retirement, even if the caller's
     * wait is interrupted. A rejected handoff leaves no staged receipt. */
    Pending submit(RegionWrite capture)throws IOException{
        Objects.requireNonNull(capture);
        var task=new FutureTask<Void>(()->{try(capture){capture.publish();}return null;});
        try{lane.execute(task);}
        catch(RejectedExecutionException refused){
            capture.close();throw new IOException("stock region inbox refused handoff",refused);
        }
        return new Pending(task);
    }

    /** The world closes under its own monitor; never join a worker waiting
     * for that monitor here. All outstanding receipts are retired by the
     * world before its file lease closes; queued tasks finish as refused. */
    @Override public void close(){lane.shutdown();}
}
