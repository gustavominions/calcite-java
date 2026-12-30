package calcite;

import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;

/** Server-tick deadline for the stock world's metadata checkpoint, independent of freeze. */
final class StockMetadataCheckpoint {
    private int remaining=6000;
    private FutureTask<Void> pending; // one sealed immutable owner cut
    private SavedWorldStart.StockClockSave.Checkpoint waitingForOwners;
    /** No metadata publication while the exact preceding saved-data or sidecar receipt is
     * physically outstanding or has not been collected by its live owner. */
    void waitForOwners(SavedWorldStart.StockClockSave.Checkpoint cut){
        if(pending!=null||waitingForOwners!=null)throw new IllegalStateException("previous metadata cut still pending");
        waitingForOwners=cut;
    }
    void ownersAccepted(ExecutorService lane)throws IOException{
        var cut=waitingForOwners;if(cut==null)return;
        waitingForOwners=null;publish(cut,lane);
    }
    void ownersRefused(Throwable failure){
        var cut=waitingForOwners;waitingForOwners=null;
        if(cut!=null)try{cut.close();}catch(IOException|RuntimeException cleanup){failure.addSuppressed(cleanup);}
    }
    /** Publish the exact staged receipt on the existing serial storage lane.
     * Record/replay and callers without that lane retain the blocking route. */
    void publish(SavedWorldStart.StockClockSave.Checkpoint cut,ExecutorService lane)throws IOException {
        if(lane==null){try(cut){cut.publish();}return;}
        if(pending!=null||waitingForOwners!=null)throw new IllegalStateException("previous metadata cut still pending");
        var task=new FutureTask<Void>(()->{try(cut){cut.publish();}return null;});
        try{lane.execute(task);pending=task;}
        catch(RejectedExecutionException refused){
            var failure=new IOException("stock metadata lane refused sealed checkpoint",refused);
            try{cut.close();}catch(IOException|RuntimeException cleanup){failure.addSuppressed(cleanup);}
            throw failure;
        }
    }
    /** A known exact pending level image has no independent I/O authority:
     * all retries occupy the same existing serial metadata lane. */
    void retryLevelDue(SavedWorldStart.StockClockSave clock,long now,ExecutorService lane)throws IOException{
        if(lane==null||pending!=null||waitingForOwners!=null||!clock.levelRetryDue(now))return;
        submitLevelRetry(clock,now,false,lane);
    }
    void forceLevelRetry(SavedWorldStart.StockClockSave clock,ExecutorService lane)throws IOException{
        drain();if(!clock.hasPendingLevel())return;
        if(lane==null)throw new IOException("ordinary pending level has no metadata lane");
        submitLevelRetry(clock,System.nanoTime(),true,lane);drain();
    }
    private void submitLevelRetry(SavedWorldStart.StockClockSave clock,long now,boolean force,ExecutorService lane)throws IOException{
        if(pending!=null||waitingForOwners!=null)throw new IOException("previous metadata cut still pending");
        var task=new FutureTask<Void>(()->{clock.retryPendingLevel(now,force);return null;});
        try{lane.execute(task);pending=task;}
        catch(RejectedExecutionException refused){throw new IOException("stock metadata lane refused exact pending level",refused);}
    }
    /** Only observe completed results during ordinary ticks. */
    void poll()throws IOException {if(pending!=null&&pending.isDone())drain();}
    /** Do not abandon a sealed journal or close its world lease under the writer. */
    void drain()throws IOException {
        if(waitingForOwners!=null)throw new IOException("metadata checkpoint still awaits storage owner");
        var task=pending;if(task==null)return;
        boolean interrupted=false;
        try{
            for(;;)try{task.get();return;}
            catch(InterruptedException waiting){interrupted=true;}
            catch(ExecutionException failure){
                var cause=failure.getCause();
                if(cause instanceof IOException e)throw e;
                if(cause instanceof RuntimeException e)throw e;
                if(cause instanceof Error e)throw e;
                throw new IOException("stock metadata worker failed",cause);
            }
        }finally{pending=null;if(interrupted)Thread.currentThread().interrupt();}
    }

    void bringForward(int interval){
        remaining=Math.min(remaining,interval);
    }

    boolean due(int nextInterval){
        if(--remaining>0)return false;
        remaining=nextInterval;
        return true;
    }
}
