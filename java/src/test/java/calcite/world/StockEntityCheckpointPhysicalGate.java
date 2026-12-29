package calcite.world;

import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Held actual no-rescue inline write after source preflight. */
public final class StockEntityCheckpointPhysicalGate {
    public static final class Cut implements AutoCloseable{
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        public void await()throws Exception{
            if(!entered.await(8,TimeUnit.SECONDS))throw new AssertionError("actual entity writer did not enter physical boundary");
        }
        @Override public void close(){release.countDown();}
    }
    private final AtomicReference<Cut> next=new AtomicReference<>();
    public StockEntityCheckpointPhysicalGate(SavedWorldStart save)throws IOException{
        save.observeStockEntityCheckpointWrite(()->{
            var cut=next.getAndSet(null);if(cut==null)return;
            cut.entered.countDown();
            try{if(!cut.release.await(10,TimeUnit.SECONDS))throw new AssertionError("tick owner waited for physical entity write");}
            catch(InterruptedException failure){Thread.currentThread().interrupt();throw new IllegalStateException(failure);}
        });
    }
    /** Exercise the actual physical metadata plan, bypassing only the
     * coordinator's expected wait, with no prospective writes. */
    public static void refuseEarlyMetadata(SavedWorldStart save)throws Exception{
        var clock=save.prepareStockClockSave();
        var field=clock.getClass().getDeclaredField("inFlight");field.setAccessible(true);
        var cut=(SavedWorldStart.StockClockSave.Checkpoint)field.get(clock);
        if(cut==null)throw new AssertionError("missing exact staged level checkpoint");
        try{cut.publish();throw new AssertionError("physical metadata owner accepted an entity receipt too early");}
        catch(IOException expected){if(!expected.getMessage().contains("awaits accepted entity image"))throw expected;}
    }
    public Cut hold(){
        var cut=new Cut();if(!next.compareAndSet(null,cut))throw new AssertionError("one physical gate only");return cut;
    }
}
