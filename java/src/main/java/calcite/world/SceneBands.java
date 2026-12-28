package calcite.world;

import java.util.ArrayList;
import java.util.concurrent.*;

/** The native scene draws eight rows per band, in bounded groups of at most 64 bands.
 *  Each band owns disjoint rows of the unpublished picture and any ray/mark scratch.
 *  The pool is private to the picture; no worker survives completion or cancellation. */
final class SceneBands {
    static final int ROWS=8, BANDS=64;
    private SceneBands(){}

    @FunctionalInterface interface Band {void draw(int first,int rows);}

    static int workers(int width,int height,boolean strokes){
        int workers=Math.min(BANDS,Math.min((height+ROWS-1)/ROWS,Runtime.getRuntime().availableProcessors()));
        // A structure band stores depth, color and a one-byte mark for its four rays per pixel.
        // Bound that concurrent scratch independently of the output image and loaded terrain.
        if(strokes){
            long scratch=(long)width*ROWS*4*(Integer.BYTES+Float.BYTES+1);
            workers=(int)Math.min(workers,Math.max(1,Runtime.getRuntime().maxMemory()/8/scratch));
        }
        return Math.max(1,workers);
    }

    static void check(){
        if(Thread.currentThread().isInterrupted())throw new CancellationException("scene rendering canceled");
    }

    static void run(int height,int workers,Band body){
        if(height<1||workers<1||workers>BANDS)throw new IllegalArgumentException("invalid scene band count");
        check();
        if(workers==1||height<=ROWS){
            for(int first=0;first<height;first+=ROWS){
                check();body.draw(first,Math.min(ROWS,height-first));
            }
            check();return;
        }
        var pool=Executors.newFixedThreadPool(Math.min(workers,(height+ROWS-1)/ROWS),
                Thread.ofPlatform().name("calcite-scene-band-",0).factory());
        try{
            var pending=new ArrayList<Future<?>>(BANDS);
            for(int group=0;group<height;group+=ROWS*BANDS){
                check();pending.clear();
                int end=Math.min(height,group+ROWS*BANDS);
                for(int row=group;row<end;row+=ROWS){
                    int first=row;
                    pending.add(pool.submit(()->{
                        check();body.draw(first,Math.min(ROWS,height-first));check();
                    }));
                }
                // Wait for every row of this group before admitting the next one.
                for(var future:pending)future.get();
            }
            check();
        }catch(InterruptedException canceled){
            Thread.currentThread().interrupt();
            throw new CancellationException("scene rendering canceled");
        }catch(ExecutionException failure){
            var cause=failure.getCause();
            if(cause instanceof RuntimeException runtime)throw runtime;
            if(cause instanceof Error error)throw error;
            throw new IllegalStateException("scene band failed",cause);
        }finally{
            pool.shutdownNow();
            // An interrupted renderer must not return or release its private terrain until
            // all workers have stopped reading it, even if cancellation is signalled again.
            boolean interrupted=Thread.interrupted();
            for(;;)try{
                if(pool.awaitTermination(Long.MAX_VALUE,TimeUnit.NANOSECONDS))break;
            }catch(InterruptedException again){interrupted=true;}
            if(interrupted)Thread.currentThread().interrupt();
        }
        check();
    }
}
