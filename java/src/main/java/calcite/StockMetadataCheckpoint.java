package calcite;

import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStart.StockClockSave.Checkpoint;
import calcite.world.SavedWorldStart.StockClockSave.OrdinaryOwner;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;

/** Server-tick deadline for the stock world's metadata checkpoint, independent of freeze. */
final class StockMetadataCheckpoint {
    private int remaining=6000;
    private record Pending(FutureTask<Void> task,OrdinaryGeneration generation) {}
    private Pending pending; // the physical task and its optional immutable ordinary cut
    record OrdinaryGeneration(long ordinal,long capturedTick,OrdinaryOwner owner,Checkpoint cut) {}
    record AcceptedGeneration(long ordinal,long capturedTick,OrdinaryOwner owner) {}
    private long nextOrdinal;
    private OrdinaryGeneration waitingForOwners;
    private AcceptedGeneration accepted;

    OrdinaryGeneration waitingGeneration(){return waitingForOwners;}
    AcceptedGeneration lastAccepted(){return accepted;}

    /** Like Calx Saving.Aside.gen, two saves at the same game time are distinct.
     * Local nonjournal identity only: not a journal base or permission to drop keys. */
    void waitForOwners(Checkpoint cut,OrdinaryOwner selected){
        if(pending!=null||waitingForOwners!=null)throw new IllegalStateException("previous metadata cut still pending");
        if(selected==null||cut.ordinaryOwner()!=selected)throw new IllegalStateException("ordinary physical owner does not match staged cut");
        nextOrdinal=Math.incrementExact(nextOrdinal);
        waitingForOwners=new OrdinaryGeneration(nextOrdinal,cut.capturedGameTime(),selected,cut);
    }
    boolean ownersAccepted(OrdinaryGeneration generation,ExecutorService lane)throws IOException{
        if(generation==null||waitingForOwners!=generation||!generation.cut().ordinaryOwnerAccepted())return false;
        waitingForOwners=null;
        publish(generation.cut(),lane,generation);
        return true;
    }
    boolean ownersRefused(OrdinaryGeneration generation,Throwable failure){
        if(generation==null||waitingForOwners!=generation)return false;
        waitingForOwners=null;
        try{generation.cut().close();}catch(IOException|RuntimeException cleanup){failure.addSuppressed(cleanup);}
        return true;
    }
    private void recordAccepted(OrdinaryGeneration done){
        accepted=new AcceptedGeneration(done.ordinal(),done.capturedTick(),done.owner());
    }
    /** Publish the exact staged receipt on the existing serial storage lane.
     * Record/replay and callers without that lane retain the blocking route. */
    void publish(SavedWorldStart.StockClockSave.Checkpoint cut,ExecutorService lane)throws IOException {
        publish(cut,lane,null);
    }
    private void publish(Checkpoint cut,ExecutorService lane,OrdinaryGeneration generation)throws IOException {
        if(lane==null){try(cut){cut.publish();}if(generation!=null)recordAccepted(generation);return;}
        if(pending!=null||waitingForOwners!=null)throw new IllegalStateException("previous metadata cut still pending");
        var task=new FutureTask<Void>(()->{try(cut){cut.publish();}return null;});
        try{lane.execute(task);pending=new Pending(task,generation);}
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
        try{lane.execute(task);pending=new Pending(task,null);}
        catch(RejectedExecutionException refused){throw new IOException("stock metadata lane refused exact pending level",refused);}
    }
    /** Only observe completed results during ordinary ticks. */
    void poll()throws IOException {if(pending!=null&&pending.task().isDone())drain();}
    /** Do not abandon a sealed journal or close its world lease under the writer. */
    void drain()throws IOException {
        if(waitingForOwners!=null)throw new IOException("metadata checkpoint still awaits storage owner");
        var current=pending;if(current==null)return;
        boolean interrupted=false;
        try{
            for(;;)try{current.task().get();if(current.generation()!=null)recordAccepted(current.generation());return;}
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
