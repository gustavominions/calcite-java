package calcite.runtime;

import calcite.world.ChunkPos;
import calcite.world.FreshFlatDecoration;
import calcite.world.FreshStockDecoration;
import calcite.world.StockWorldGeneration;
import java.io.IOException;
import java.util.ArrayList;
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
    private final Map<ChunkPos,CompletableFuture<Void>> running=new HashMap<>();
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
            if(Math.abs((long)at.x()-other.x())<=2 && Math.abs((long)at.z()-other.z())<=2)
                conflicts.add(e.getValue());
        }
        if(!conflicts.isEmpty())return CompletableFuture.allOf(conflicts.toArray(CompletableFuture[]::new));
        running.put(at,new CompletableFuture<>());
        return null;
    }
    private void release(ChunkPos at){
        CompletableFuture<Void> returned;
        synchronized(this){returned=running.remove(at);}
        returned.complete(null);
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
        return advanceStages(cohort,permit,freshFinishRoom);
    }

    private CompletableFuture<Map<ChunkPos,FreshStockDecoration.Column>> advanceStages(StockWorldGeneration.Cohort cohort,
            AtomicBoolean permit,GenerationCpuRoom freshFinishRoom) {
        while(permit.get()){
            // On this path Finish follows take(). A terminal false probe would wait
            // once for no work and overwrite the worker's last real stage duration.
            if(freshFinishRoom!=null&&(cohort instanceof FreshStockDecoration stock&&!stock.hasPendingStage()
                    ||cohort instanceof FreshFlatDecoration flat&&!flat.hasPendingStage()))break;
            var room=cpuRoom;
            if(room!=null)room.waitBeforeStage(permit);
            if(!permit.get())return CompletableFuture.completedFuture(null);
            var pass=cohort.nextDecoration();
            if(pass!=null){
                var wait=claim(pass);
                // Return this worker to the pool; run the same stage after the owners return.
                if(wait!=null)return wait.thenComposeAsync(unused->advanceStages(cohort,permit,freshFinishRoom),workers);
            }
            boolean more,ran=false;
            long began=0;
            try {
                if(!permit.get())return CompletableFuture.completedFuture(null);
                if(room!=null){began=room.stageStarted();ran=true;}
                more=cohort.advance();
            }finally{
                try{if(ran)room.stageFinished(began);}
                finally{if(pass!=null)release(pass);}
            }
            if(!more)break;
        }
        if(!permit.get())return CompletableFuture.completedFuture(null);
        return cohort.take().map(CompletableFuture::completedFuture)
                .orElseGet(()->CompletableFuture.failedFuture(new IOException("stock decoration did not complete")));
    }
}
