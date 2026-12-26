package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.ProtocolException;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class StockWorkerAbortTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos AT=new ChunkPos(1001,-1001);
    private static final class BlockedGeneration implements TicketedStockChunks.Generate {
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),exited=new CountDownLatch(1);
        volatile boolean interrupted;
        public StockWorldGeneration.Cohort begin(ChunkPos at)throws IOException{
            if(!AT.equals(at))throw new AssertionError("wrong worker column");
            entered.countDown();
            try{
                if(!release.await(30,TimeUnit.SECONDS))throw new IOException("fixture blocked too long");
                throw new IOException("fixture deliberately stops before creating a body");
            }catch(InterruptedException e){
                interrupted=true;Thread.currentThread().interrupt();throw new IOException("fixture generation interrupted",e);
            }finally{exited.countDown();}
        }
        void waitEntered()throws InterruptedException{
            if(!entered.await(5,TimeUnit.SECONDS))throw new AssertionError("real worker never entered");
        }
    }
    public static void main(String[]args)throws Exception{
        Path root=Files.createTempDirectory("stock-worker-abort");
        try{
            Path live=root.resolve("live"),playback=root.resolve("playback");
            Files.createDirectory(live);Files.createDirectory(playback);
            SavedWorldStartTest.setUp(live);SavedWorldStartTest.setUp(playback);
            Path record=root.resolve("real.input"),bad=root.resolve("damaged.input");
            var original=new BlockedGeneration();
            try(var saved=SavedWorldStart.open(live);var tape=ReplayInputTape.recordStockViewAudit(record);
                var world=world(saved,live,original)){
                tape.tick(1);start(world.level(),tape);
                try{original.waitEntered();}
                finally{original.release.countDown();}
            }
            var receipts=new ArrayList<StockCompletionReceipt>();
            for(var r:CalciteInputLog.decode(Files.readAllBytes(record)).records())
                if(r.tag()==StockCompletionReceipt.TAG)receipts.add(StockCompletionReceipt.decode(r.body()));
            if(receipts.size()<3||receipts.get(0).state()!=StockCompletionReceipt.State.ISSUED||
                    receipts.get(1).state()!=StockCompletionReceipt.State.ADMITTED)
                throw new AssertionError("no genuine worker admission/observation");
            var first=receipts.get(0);
            var mismatch=new StockCompletionReceipt(first.dimension(),first.serial()+1,first.kind(),
                    first.position(),first.holder(),first.epoch(),StockCompletionReceipt.State.PENDING);
            // Keep the real issued/admitted pair; damage only the subsequent receipt.
            try(var tape=ReplayInputTape.recordStockViewAudit(bad)){
                tape.tick(1);tape.stockCompletion(first);tape.stockCompletion(receipts.get(1));tape.stockCompletion(mismatch);
            }
            var blocked=new BlockedGeneration();
            try(var saved=SavedWorldStart.open(playback);var tape=ReplayInputTape.replay(bad)){
                var world=world(saved,playback,blocked);
                var executor=actualExecutor(world);
                boolean[] closing={false};
                try{
                    try{
                        tape.replayTicks((now,in)->{
                            start(world.level(),in);
                            try{blocked.waitEntered();}
                            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                            closing[0]=true;
                            world.close();
                        });
                        throw new AssertionError("different shutdown receipt accepted");
                    }catch(UncheckedIOException expected){
                        if(!(expected.getCause() instanceof ProtocolException)||
                                !expected.getCause().getMessage().contains("different stock Future observation"))throw expected;
                    }
                    if(!executor.isShutdown()||!executor.isTerminated()||!blocked.interrupted||blocked.exited.getCount()!=0)
                        throw new AssertionError("actual worker survived divergent shutdown");
                    if(!tape.peekStockCompletion().equals(mismatch))
                        throw new AssertionError("cleanup consumed the wrong receipt");
                    Path generated=playback.resolve("dimensions/minecraft/overworld/region/r."+AT.regionX()+"."+AT.regionZ()+".mca");
                    if(Files.exists(generated))throw new AssertionError("divergence produced a new saved column");
                }finally{
                    if(!closing[0]){blocked.release.countDown();world.close();}
                }
            }
            System.out.println("actual interrupted generation executor terminated after mismatched receipt; original error preserved, no receipt or column accepted");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static TicketedStockWorld.MultiDimension world(SavedWorldStart saved,Path root,BlockedGeneration generator)throws IOException{
        var spec=new TicketedStockWorld.Spec(DIM,StockLocalBlockCommandOwnerTest.settings(root),SavedChunkTicks.stockOwner(),
                generator,owner->new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned tick){}
                    public void fluid(ScheduledBlockTicks.Owned tick){}
                    public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long t){}
                },1,1,true,1,1,()->true,t->{});
        return new TicketedStockWorld.MultiDimension(saved,List.of(spec));
    }
    private static void start(TicketedStockLevel level,ReplayInputTape tape)throws IOException{
        level.bindStockReadyAudit(tape,DIM);level.bindStockCompletionAudit();
        level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33))));
        if(!level.startWork(AT,true))throw new AssertionError("fixture did not submit real generation");
    }
    private static ExecutorService actualExecutor(TicketedStockWorld.MultiDimension world)throws Exception{
        // Inspect only our actual fixture's private executor, without adding a production escape hatch.
        var dimensions=TicketedStockWorld.MultiDimension.class.getDeclaredField("dimensions");dimensions.setAccessible(true);
        var realm=((Map<?,?>)dimensions.get(world)).get(DIM);
        var workers=TicketedStockWorld.class.getDeclaredField("workers");workers.setAccessible(true);
        return (ExecutorService)workers.get(realm);
    }
}
