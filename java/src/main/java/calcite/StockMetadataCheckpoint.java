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
    private SavedWorldStart.StockClockSave.Checkpoint waitingForEntities;
    /** No metadata publication while the exact preceding sidecar receipt is
     * physically outstanding or has not been collected by its live owner. */
    void waitForEntities(SavedWorldStart.StockClockSave.Checkpoint cut){
        if(pending!=null||waitingForEntities!=null)throw new IllegalStateException("previous metadata cut still pending");
        waitingForEntities=cut;
    }
    void entitiesAccepted(ExecutorService lane)throws IOException{
        var cut=waitingForEntities;if(cut==null)return;
        waitingForEntities=null;publish(cut,lane);
    }
    void entitiesRefused(Throwable failure){
        var cut=waitingForEntities;waitingForEntities=null;
        if(cut!=null)try{cut.close();}catch(IOException|RuntimeException cleanup){failure.addSuppressed(cleanup);}
    }
    /** Publish the exact staged receipt on the existing serial storage lane.
     * Record/replay and callers without that lane retain the blocking route. */
    void publish(SavedWorldStart.StockClockSave.Checkpoint cut,ExecutorService lane)throws IOException {
        if(lane==null){try(cut){cut.publish();}return;}
        if(pending!=null||waitingForEntities!=null)throw new IllegalStateException("previous metadata cut still pending");
        var task=new FutureTask<Void>(()->{try(cut){cut.publish();}return null;});
        try{lane.execute(task);pending=task;}
        catch(RejectedExecutionException refused){
            var failure=new IOException("stock metadata lane refused sealed checkpoint",refused);
            try{cut.close();}catch(IOException|RuntimeException cleanup){failure.addSuppressed(cleanup);}
            throw failure;
        }
    }
    /** Only observe completed results during ordinary ticks. */
    void poll()throws IOException {if(pending!=null&&pending.isDone())drain();}
    /** Do not abandon a sealed journal or close its world lease under the writer. */
    void drain()throws IOException {
        if(waitingForEntities!=null)throw new IOException("metadata checkpoint still awaits entity owner");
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
