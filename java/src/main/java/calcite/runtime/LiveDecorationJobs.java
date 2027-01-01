package calcite.runtime;

import calcite.world.ChunkPos;
import calcite.world.FreshFlatDecoration;
import calcite.world.FreshStockDecoration;
import calcite.world.FreshStockBiomeDependencies;
import calcite.world.FreshStockRingDependencies;
import calcite.world.StockWorldGeneration;
import java.io.IOException;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns running 3x3 feature passes for one live ticket frontier. */
final class LiveDecorationJobs {
    private final Executor workers;
    private GenerationCpuRoom cpuRoom;
    // Explicit exact comparison lane; default portable generation unchanged.
    private final FreshStockBiomeDependencies sharedBiomes=Boolean.getBoolean("calcite.referenceSharedStockBiomes")
            ?new FreshStockBiomeDependencies():null;
    FreshStockBiomeDependencies.Stats sharedBiomeStats(){return sharedBiomes==null?null:sharedBiomes.stats();}
    private final FreshStockRingDependencies sharedRings=Boolean.getBoolean("calcite.referenceSharedStockRings")
            ?new FreshStockRingDependencies():null;
    FreshStockRingDependencies.Stats sharedRingStats(){return sharedRings==null?null:sharedRings.stats();}
    private final Map<ChunkPos,CompletableFuture<Void>> running=new HashMap<>();
    // Only the ordinary fresh room-bound path reserves known-ready passes.
    // A waiter is the already issued cohort/permit, not another generator job.
    private record PendingClaim(ChunkPos at,AtomicBoolean permit,CompletableFuture<Boolean> ready){}
    private record Grant(PendingClaim pending,boolean admitted){}
    private final ArrayDeque<PendingClaim> freshWaiting=new ArrayDeque<>();
    LiveDecorationJobs(Executor workers){this.workers=workers;}
    void bindCpuRoom(GenerationCpuRoom room){
        if(cpuRoom!=null)throw new IllegalStateException("generation CPU room already bound");
        cpuRoom=java.util.Objects.requireNonNull(room);
    }

    <T> CompletableFuture<T> submit(Callable<CompletableFuture<T>> start){
        return CompletableFuture.supplyAsync(()->{
            try{return start.call();}
            catch(Exception e){throw new CompletionException(e);}
        },workers).thenCompose(f->f);
    }

    @FunctionalInterface interface Next<A,B>{B apply(A input)throws IOException;}
    static <A,B> CompletableFuture<B> then(CompletableFuture<A> f,Next<A,B> next){
        return f.thenApply(value->{
            try{return next.apply(value);}catch(IOException e){throw new CompletionException(e);}
        });
    }

    private synchronized CompletableFuture<Void> claim(ChunkPos at){
        var conflicts=new ArrayList<CompletableFuture<Void>>();
        for(var e:running.entrySet()){
            var other=e.getKey();
            if(overlaps(at,other))conflicts.add(e.getValue());
        }
        if(!conflicts.isEmpty())return CompletableFuture.allOf(conflicts.toArray(CompletableFuture[]::new));
        running.put(at,new CompletableFuture<>());
        return null;
    }
    private static boolean overlaps(ChunkPos a,ChunkPos b){
        return Math.abs((long)a.x()-b.x())<=2&&Math.abs((long)a.z()-b.z())<=2;
    }
    private boolean blocked(ChunkPos at){
        for(var other:running.keySet())if(overlaps(at,other))return true;
        return false;
    }
    /** null means this worker already holds the ready pass. Otherwise
     * a single future hands back a reserved pass or its withdrawn permit. */
    private synchronized CompletableFuture<Boolean> claimFresh(ChunkPos at,AtomicBoolean permit){
        if(!permit.get())return CompletableFuture.completedFuture(false);
        if(!blocked(at)){running.put(at,new CompletableFuture<>());return null;}
        var ready=new CompletableFuture<Boolean>();
        freshWaiting.addLast(new PendingClaim(at,permit,ready));
        return ready;
    }
    /** D243: an existing holder's unissued dependency can be discarded
     * immediately. A reservation already granted (or a running job) is
     * not in this queue and must return through the ordinary worker fence. */
    void withdrawUnstarted(AtomicBoolean permit){
        permit.set(false);
        if(sharedBiomes!=null)sharedBiomes.release(permit);
        if(sharedRings!=null)sharedRings.release(permit);
        if(cpuRoom==null)return;
        PendingClaim withdrawn=null;
        synchronized(this){
            for(var it=freshWaiting.iterator();it.hasNext();){
                var next=it.next();
                if(next.permit==permit){it.remove();withdrawn=next;break;}
            }
        }
        // Only an unissued pass can finish on the owner thread. Its
        // revoked permit also prevents publication by the continuation.
        if(withdrawn!=null)withdrawn.ready.complete(false);
    }

    private void release(ChunkPos at){
        CompletableFuture<Void> returned;
        ArrayList<Grant> grants=null;
        synchronized(this){
            returned=running.remove(at);
            // Native ready nodes are dispatched once: make the compatible
            // waiting passes ready here, before another worker can claim
            // their region. A blocked pass does not consume a worker or nap.
            if(!freshWaiting.isEmpty()){
                for(var it=freshWaiting.iterator();it.hasNext();){
                    var next=it.next();
                    boolean admitted=next.permit.get();
                    if(admitted&&blocked(next.at))continue;
                    it.remove();
                    if(admitted)running.put(next.at,new CompletableFuture<>());
                    if(grants==null)grants=new ArrayList<>();
                    grants.add(new Grant(next,admitted));
                }
            }
        }
        returned.complete(null);
        // A continuation may execute immediately; never call it under the
        // claim lock and never let it reclaim an already reserved pass.
        if(grants!=null)for(var grant:grants)grant.pending.ready.complete(grant.admitted);
    }

    /** Same meter and per-worker last-job duration as the decoration and Finish paths. */
    GenerationCpuRoom cpuRoom(){return cpuRoom;}

    /** Only the two ordinary fresh generators expose their exact terminal cursor. */
    GenerationCpuRoom roomForFreshFinish(StockWorldGeneration.Cohort cohort){
        return cohort instanceof FreshStockDecoration||cohort instanceof FreshFlatDecoration?cpuRoom:null;
    }

    CompletableFuture<Map<ChunkPos,FreshStockDecoration.Column>> advance(StockWorldGeneration.Cohort cohort,
            AtomicBoolean permit) {
        return advance(cohort,permit,null);
    }

    CompletableFuture<Map<ChunkPos,FreshStockDecoration.Column>> advance(StockWorldGeneration.Cohort cohort,
            AtomicBoolean permit,GenerationCpuRoom freshFinishRoom) {
        if(permit.get()&&freshFinishRoom!=null){
            if(cohort instanceof FreshStockDecoration stock)stock.stageCpuRings();
            else if(cohort instanceof FreshFlatDecoration flat)flat.stageCpuRings();
        }
        boolean shared=permit.get()&&freshFinishRoom!=null&&sharedBiomes!=null
                &&cohort instanceof FreshStockDecoration stock&&stock.admitSharedStockBiomes(sharedBiomes,permit);
        boolean sharedRing=false;
        try{
            sharedRing=permit.get()&&freshFinishRoom!=null&&sharedRings!=null
                    &&cohort instanceof FreshStockDecoration stock&&stock.admitSharedStockRings(sharedRings,permit);
            var result=advanceStages(cohort,permit,freshFinishRoom);
            if(!shared&&!sharedRing)return result;
            final boolean rings=sharedRing;
            return result.whenComplete((body,error)->finishShared(cohort,permit,shared,rings));
        }catch(RuntimeException|Error error){
            finishShared(cohort,permit,shared,sharedRing);
            throw error;
        }
    }

    private void finishShared(StockWorldGeneration.Cohort cohort,AtomicBoolean permit,boolean biomes,boolean rings){
        try{if(biomes)finishSharedBiomes(cohort,permit);}
        finally{if(rings){
            try{sharedRings.release(permit);}
            finally{((FreshStockDecoration)cohort).finishSharedStockRings();}
        }}
    }

    private void finishSharedBiomes(StockWorldGeneration.Cohort cohort,AtomicBoolean permit){
        try{sharedBiomes.release(permit);}
        finally{((FreshStockDecoration)cohort).finishSharedStockBiomes();}
    }

    private CompletableFuture<Map<ChunkPos,FreshStockDecoration.Column>> advanceStages(StockWorldGeneration.Cohort cohort,
            AtomicBoolean permit,GenerationCpuRoom freshFinishRoom) {
        while(permit.get()){
            // On this path Finish follows take(). A terminal false probe would wait
            // once for no work and overwrite the worker's last real stage duration.
            if(freshFinishRoom!=null&&(cohort instanceof FreshStockDecoration stock&&!stock.hasPendingStage()
                    ||cohort instanceof FreshFlatDecoration flat&&!flat.hasPendingStage()))break;
            if(sharedRings!=null&&cohort instanceof FreshStockDecoration stock){
                var wait=stock.waitSharedStockRing();
                if(wait!=null)return wait.thenComposeAsync(unused->advanceStages(cohort,permit,freshFinishRoom),workers);
            }
            if(sharedBiomes!=null&&cohort instanceof FreshStockDecoration stock){
                var wait=stock.waitSharedStockBiome();
                if(wait!=null)return wait.thenComposeAsync(unused->advanceStages(cohort,permit,freshFinishRoom),workers);
            }
            var room=cpuRoom;
            boolean readyFresh=freshFinishRoom!=null;
            if(!readyFresh&&room!=null)room.waitBeforeStage(permit);
            if(!permit.get())return CompletableFuture.completedFuture(null);
            var pass=cohort.nextDecoration();
            if(pass!=null){
                if(readyFresh){
                    var wait=claimFresh(pass,permit);
                    if(wait!=null)return resumeFresh(wait,pass,cohort,permit,freshFinishRoom);
                }else{
                    var wait=claim(pass);
                    // Retained, generic and replay paths keep the old continuation.
                    if(wait!=null)return wait.thenComposeAsync(unused->advanceStages(cohort,permit,freshFinishRoom),workers);
                }
            }
            Boolean more=runClaimed(pass,cohort,permit,room,readyFresh);
            if(more==null)return CompletableFuture.completedFuture(null);
            if(!more)break;
        }
        return take(cohort,permit);
    }

    /** With the fresh ready reservation, the room wait comes after the
     * actual dispatch. Dispose the claim even if a permit expires in it. */
    private Boolean runClaimed(ChunkPos pass,StockWorldGeneration.Cohort cohort,AtomicBoolean permit,
            GenerationCpuRoom room,boolean waitForRoom){
        boolean ran=false;long began=0;
        try {
            if(waitForRoom&&room!=null)room.waitBeforeStage(permit);
            if(!permit.get())return null;
            if(room!=null){began=room.stageStarted();ran=true;}
            return cohort.advance();
        }finally{
            try{if(ran)room.stageFinished(began);}
            finally{if(pass!=null)release(pass);}
        }
    }

    private CompletableFuture<Map<ChunkPos,FreshStockDecoration.Column>> resumeFresh(
            CompletableFuture<Boolean> wait,ChunkPos pass,StockWorldGeneration.Cohort cohort,AtomicBoolean permit,
            GenerationCpuRoom room){
        var result=new CompletableFuture<Map<ChunkPos,FreshStockDecoration.Column>>();
        wait.whenComplete((admitted,failure)->{
            if(failure!=null){result.completeExceptionally(failure);return;}
            if(!admitted){result.complete(null);return;}
            try{
                workers.execute(()->{
                    try{
                        Boolean more=runClaimed(pass,cohort,permit,room,true);
                        if(more==null){result.complete(null);return;}
                        var next=more?advanceStages(cohort,permit,room):take(cohort,permit);
                        next.whenComplete((body,error)->{
                            if(error!=null)result.completeExceptionally(error);else result.complete(body);
                        });
                    }catch(Throwable error){result.completeExceptionally(error);}
                });
            }catch(RuntimeException rejected){
                try{release(pass);}
                finally{result.completeExceptionally(rejected);}
            }
        });
        return result;
    }

    /** One actual in-flight decoration barrier. The queued completion is
     * immutable and only the level owner can decide its source acceptance.
     * A worker never calls the level and never blocks waiting for that turn. */
    static final class RetainedJob{
        private record Handoff(StockWorldGeneration.RetainedDecorationCompletion event,CompletableFuture<Boolean> answer){}
        private volatile StockWorldGeneration.RetainedWorker worker;
        private final StockWorldGeneration.RetainedStream stream;
        private final AtomicBoolean permit,cancelObserved=new AtomicBoolean();
        private final java.util.concurrent.atomic.AtomicReference<Handoff> pending=new java.util.concurrent.atomic.AtomicReference<>();
        private final CompletableFuture<StockWorldGeneration.RetainedFinish> workerDone=new CompletableFuture<>();
        private final CompletableFuture<StockWorldGeneration.RetainedFinish> finished=new CompletableFuture<>();
        private RetainedJob(StockWorldGeneration.RetainedWorker worker,AtomicBoolean permit){
            this.worker=worker;this.stream=worker.stream();this.permit=permit;
        }
        StockWorldGeneration.RetainedStream stream(){return stream;}
        /** Worker output remains private until the owner validates its
         * final source/order receipt, just like each preceding turn. */
        CompletableFuture<StockWorldGeneration.RetainedFinish> workerDone(){return workerDone;}
        CompletableFuture<StockWorldGeneration.RetainedFinish> finished(){return finished;}
        void finishOnOwner(StockWorldGeneration.RetainedFinish result){
            if(!workerDone.isDone()||workerDone.getNow(null)!=result)
                throw new IllegalStateException("foreign retained FINISH result");
            finished.complete(result);
        }
        void refuseFinish(Throwable failure){finished.completeExceptionally(failure);}
        StockWorldGeneration.RetainedDecorationCompletion completion(){
            var current=pending.get();return current==null?null:current.event;
        }
        void resolve(StockWorldGeneration.RetainedDecorationCompletion event,boolean accepted){
            var current=pending.get();
            if(current==null||current.event!=event||!pending.compareAndSet(current,null))
                throw new IllegalStateException("foreign or repeated retained worker completion");
            current.answer.complete(accepted);
        }
        void cancel(){
            permit.set(false);var current=pending.getAndSet(null);
            if(current!=null)current.answer.complete(false);
            // Cancellation has no publication authority. Finish the public
            // observation only after the issued worker/claim has returned.
            if(cancelObserved.compareAndSet(false,true))workerDone.whenComplete((ignored,failure)->{
                if(failure==null)finished.complete(null);else finished.completeExceptionally(failure);
            });
        }
    }

    RetainedJob startRetained(StockWorldGeneration.RetainedWorker worker,AtomicBoolean permit){
        if(worker.stream()==null)throw new IllegalArgumentException("retained worker has no intermediate completion stream");
        var job=new RetainedJob(worker,permit);
        continueRetained(job,null);
        return job;
    }

    private void continueRetained(RetainedJob job,StockWorldGeneration.RetainedDecorationCompletion accepted){
        if(job.workerDone.isDone())return;
        try{
            workers.execute(()->{
                try{
                    if(job.workerDone.isDone())return;
                    if(accepted!=null)job.worker.acknowledge(accepted);
                    runRetained(job);
                }catch(Throwable failure){
                    failRetained(job,failure);
                }
            });
        }catch(RuntimeException rejected){
            failRetained(job,rejected);
        }
    }

    private void failRetained(RetainedJob job,Throwable failure){
        job.permit.set(false);job.worker=null;job.workerDone.completeExceptionally(failure);
    }

    private void finishRetainedCanceled(RetainedJob job){
        var worker=job.worker;if(worker!=null)worker.cancel();
        job.worker=null;job.workerDone.complete(null);
    }

    private void runRetained(RetainedJob job){
        var cursor=job.worker;
        while(job.permit.get()&&cursor.hasPendingStage()){
            var pass=cursor.nextDecoration();
            if(pass!=null){
                var wait=claim(pass);
                if(wait!=null){
                    // No occupied worker or owned pass while waiting for an
                    // overlapping ordinary generation turn.
                    wait.whenComplete((unused,failure)->{
                        if(failure!=null)failRetained(job,failure);
                        else continueRetained(job,null);
                    });
                    return;
                }
            }
            boolean handed=false;
            long began=0;boolean metered=false;
            try{
                var room=cpuRoom;
                if(room!=null)room.waitBeforeStage(job.permit);
                if(!job.permit.get())break;
                if(room!=null){began=room.stageStarted();metered=true;}
                boolean advanced;
                try{advanced=cursor.advance();}
                finally{if(metered)room.stageFinished(began);}
                if(!advanced)throw new IllegalStateException("retained worker did not complete next native cursor");
                var complete=cursor.completion().orElse(null);
                if(complete==null)continue;
                if(pass==null||!pass.equals(complete.decoration().decoration()))
                    throw new IllegalStateException("retained completion differs from claimed decoration");
                var answer=new CompletableFuture<Boolean>();
                var pending=new RetainedJob.Handoff(complete,answer);
                if(!job.pending.compareAndSet(null,pending))throw new IllegalStateException("two outstanding retained completions");
                handed=true;
                // Keep the overlapping decoration claim until the owner accepts
                // or refuses the actual completion. No CPU meter spans the wait.
                answer.whenComplete((accepted,failure)->{
                    release(pass);
                    if(failure!=null)failRetained(job,failure);
                    else if(!accepted){job.permit.set(false);finishRetainedCanceled(job);}
                    else continueRetained(job,complete);
                });
                // Withdrawal racing event publication must also resolve the
                // just-issued barrier and release the claimed region.
                if(!job.permit.get()&&job.pending.compareAndSet(pending,null))answer.complete(false);
                return;
            }finally{if(pass!=null&&!handed)release(pass);}
        }
        if(!job.permit.get()){finishRetainedCanceled(job);return;}
        var output=cursor.takeStreamed().orElseThrow(()->new IllegalStateException("retained finish before all acknowledgements"));
        job.worker=null;job.workerDone.complete(output);
    }

    private static CompletableFuture<Map<ChunkPos,FreshStockDecoration.Column>> take(
            StockWorldGeneration.Cohort cohort,AtomicBoolean permit){
        if(!permit.get())return CompletableFuture.completedFuture(null);
        return cohort.take().map(CompletableFuture::completedFuture)
                .orElseGet(()->CompletableFuture.failedFuture(new IOException("stock decoration did not complete")));
    }
}
