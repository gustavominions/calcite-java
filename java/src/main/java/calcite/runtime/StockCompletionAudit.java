package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.*;

/** Owner-thread observation gate. Completed physical results stay with their original Futures;
 * only the observation of completion may move, and only on detached replay. */
final class StockCompletionAudit {
    private static final long WAIT_SECONDS=10;
    private static final class Job {
        final StockCompletionReceipt issued;
        StockCompletionReceipt.State terminal;
        Job(StockCompletionReceipt issued){this.issued=issued;}
    }
    private final ReplayInputTape tape;
    private final String dimension;
    // Only live owners retain futures strongly; retired jobs can be reclaimed normally.
    private final Map<Future<?>,Job> jobs=new WeakHashMap<>();
    private final Map<Future<?>,Boolean> intrinsic=new WeakHashMap<>();
    private long serial;
    StockCompletionAudit(ReplayInputTape tape,String dimension){this.tape=tape;this.dimension=dimension;}

    StockCompletionReceipt issue(StockWorkReceipt.JobKind kind,ChunkPos at,ChunkDistanceManager.Demand demand){
        var receipt=new StockCompletionReceipt(dimension,Math.incrementExact(serial),kind,at,demand.holderSerial(),
                demand.epoch(),StockCompletionReceipt.State.ISSUED);
        if(tape.mode()==ReplayInputTape.Mode.REPLAY){
            try{tape.acceptStockIssue(receipt);}
            catch(IOException failure){throw new UncheckedIOException(failure);}
        }else tape.stockCompletion(receipt);
        serial=receipt.serial();return receipt;
    }
    <T extends Future<?>> T own(StockCompletionReceipt issued,T future){
        if(future==null||issued==null||issued.state()!=StockCompletionReceipt.State.ISSUED||!issued.dimension().equals(dimension)
                ||issued.serial()!=serial||jobs.containsKey(future)||intrinsic.containsKey(future))
            throw new IllegalStateException("invalid stock Future binding");
        var accepted=issued.state(StockCompletionReceipt.State.ADMITTED);
        if(tape.mode()==ReplayInputTape.Mode.REPLAY)accept(accepted);
        else tape.stockCompletion(accepted);
        jobs.put(future,new Job(issued));return future;
    }
    void intrinsic(Future<?> future){
        if(!future.isDone()||jobs.containsKey(future)||intrinsic.putIfAbsent(future,Boolean.TRUE)!=null)
            throw new IllegalStateException("invalid intrinsic stock completion");
    }
    boolean done(Future<?> future){
        var job=jobs.get(future);
        if(job==null){
            if(!intrinsic.containsKey(future)||!future.isDone())
                throw new IllegalStateException("unbound stock Future");
            return true;
        }
        try{
            if(tape.mode()==ReplayInputTape.Mode.RECORD){
                var actual=future.isDone()?terminal(future,false):StockCompletionReceipt.State.PENDING;
                verifyMonotonic(job,actual);
                tape.stockCompletion(job.issued.state(actual));
                return actual!=StockCompletionReceipt.State.PENDING;
            }
            var expected=tape.peekStockCompletion();
            if(!expected.sameJob(job.issued)||(expected.state()==StockCompletionReceipt.State.ISSUED||
                    expected.state()==StockCompletionReceipt.State.ADMITTED))
                throw new ProtocolException("different stock Future observation");
            if(expected.state()==StockCompletionReceipt.State.PENDING){
                // An early worker completion is not visible yet and still occupies
                // its recorded slot. No saved byte or result is fabricated.
                verifyMonotonic(job,expected.state());tape.acceptStockCompletion(expected);return false;
            }
            var actual=terminal(future,true);
            if(actual!=expected.state())throw new ProtocolException("different stock Future terminal state");
            verifyMonotonic(job,actual);tape.acceptStockCompletion(expected);return true;
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static void verifyMonotonic(Job job,StockCompletionReceipt.State observed)throws ProtocolException{
        if(job.terminal!=null&&job.terminal!=observed)throw new ProtocolException("nonmonotonic stock Future completion");
        if(observed!=StockCompletionReceipt.State.PENDING)job.terminal=observed;
    }
    private static StockCompletionReceipt.State terminal(Future<?> future,boolean wait)throws IOException{
        try{
            if(wait)future.get(WAIT_SECONDS,TimeUnit.SECONDS);
            else future.get(); // isDone() was already observed true on the recording owner
            return StockCompletionReceipt.State.SUCCEEDED;
        }catch(CancellationException cancelled){return StockCompletionReceipt.State.CANCELLED;}
        catch(ExecutionException failed){return StockCompletionReceipt.State.FAILED;}
        catch(TimeoutException timeout){throw new IOException("recorded stock Future not ready",timeout);}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("stock Future wait interrupted",interrupted);}
    }
    private void accept(StockCompletionReceipt receipt){
        try{tape.acceptStockCompletion(receipt);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
}
