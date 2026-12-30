package calcite.world;

import calcite.runtime.TicketedStockChunks;
import java.io.IOException;
import java.util.concurrent.*;

/** Disposable test-only hold on the actual region inbox, before the real
 * periodic terrain producer hands its physical region captures to it. */
public final class StockQueueRegionLaneTestGate implements AutoCloseable {
    private final SavedWorldStart world;
    private final CountDownLatch release=new CountDownLatch(1);
    private final StockRegionInbox.Pending held;
    public StockQueueRegionLaneTestGate(SavedWorldStart world,String dimension)throws Exception{
        this.world=world;
        var entered=new CountDownLatch(1);
        // No test terrain mutation or fabricated save receipt: this simply
        // reserves an inbox turn while the actual physical saves queue.
        held=world.stockRegionInbox.submit(new StockRegionInbox.Region(dimension,Integer.MIN_VALUE,Integer.MIN_VALUE),0,
                new TicketedStockChunks.Storage.RegionWrite(){
                    public void publish()throws IOException{
                        entered.countDown();
                        try{if(!release.await(15,TimeUnit.SECONDS))throw new IOException("test region gate timed out");}
                        catch(InterruptedException failure){Thread.currentThread().interrupt();throw new IOException(failure);}
                    }
                    public void close(){release.countDown();}
                });
        if(!entered.await(5,TimeUnit.SECONDS))throw new IOException("test region gate did not enter actual inbox");
    }
    public void awaitTwoCaptures()throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(world.regionReceiptWait().staged()<2&&System.nanoTime()<until)Thread.sleep(1);
        var wait=world.regionReceiptWait();
        if(wait.staged()!=2||wait.uncollectedResults()!=2||world.regionWaitCounts().queuedWrites()!=2)
            throw new AssertionError("periodic owner did not hand two real MCA region cuts before waiting: "+wait);
    }
    /** The actual region read runs after its earlier physical region and
     * can inspect the other still-queued region before its next write. */
    public void releaseWithRead(String dimension,ChunkPos at,Callable<Void> reader)throws Exception{
        var read=world.stockRegionInbox.ask(new StockRegionInbox.Region(dimension,at.regionX(),at.regionZ()),()->{
            try{return reader.call();}
            catch(IOException e){throw e;}
            catch(Exception e){throw new IOException(e);}
        });
        if(read==null)throw new AssertionError("actual region read bypassed held inbox");
        release.countDown();read.await();
    }
    @Override public void close()throws IOException{release.countDown();held.await();}
}
