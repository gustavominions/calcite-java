package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets;
import calcite.game.ScheduledBlockTicks;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Two actual generation executors hold opposite realm closures; never
 * fake native worker counts for synchronous Java POI/entity owners. */
public final class StockShutdownDimensionWaitTest {
    private static final String OVER="minecraft:overworld",DEEP="fixture:deep";
    private static final ChunkPos AT=new ChunkPos(1001,-1001);
    private static final class Blocked implements TicketedStockChunks.Generate {
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        public StockWorldGeneration.Cohort begin(ChunkPos at)throws IOException{
            if(!at.equals(AT))throw new AssertionError(at);
            entered.countDown();
            try{if(!release.await(20,TimeUnit.SECONDS))throw new IOException("fixture block timeout");
                throw new IOException("fixture exits before producing a new column");}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
        }
    }
    private static TicketedStockWorld.Spec spec(Path world,String dimension,Blocked generate)throws IOException{
        return new TicketedStockWorld.Spec(dimension,StockLocalBlockCommandOwnerTest.settings(world),
                SavedChunkTicks.stockOwner(),generate,o->new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){}
                    public void fluid(ScheduledBlockTicks.Owned t){}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t){}
                },1,1,dimension.equals(OVER),1,1,()->true,t->{});
    }
    private static void start(TicketedStockLevel level)throws IOException{
        level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33))));
        if(!level.startWork(AT,true))throw new AssertionError("generation not submitted");
    }
    private static void waitFor(TicketedStockWorld.MultiDimension world,List<PreparedCohortService.DimensionShutdownWait> target)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        for(;;){
            var have=world.shutdownWaits();
            if(have.equals(target))return;
            if(System.nanoTime()>=end)throw new AssertionError("actual close "+have+" != "+target);
            Thread.sleep(1);
        }
    }
    private static PreparedCohortService.DimensionShutdownWait drain(String name){
        return new PreparedCohortService.DimensionShutdownWait(name,"generation worker drain",1);
    }
    private record EntityCut(TicketedStockWorld.MultiDimension owner,ItemEntityAnvil disk,UUID uuid){}
    private static void entityWait(Path root)throws Exception{
        var at=new ChunkPos(80,90);var ready=new CompletableFuture<EntityCut>();
        var close=new CountDownLatch(1);
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)
            StockProductionConstructorFixture.seed(root,OVER,new ChunkPos(at.x()+dx,at.z()+dz),null,List.of(),List.of());
        try(var executor=Executors.newSingleThreadExecutor()){
            var done=executor.submit(()->{
                try(var save=SavedWorldStart.open(root);
                    var world=new TicketedStockWorld.MultiDimension(save,List.of(spec(root,OVER,new Blocked())))){
                    world.bindItems(save,new StockEntityIds());
                    try(var hold=StockProductionConstructorFixture.hold(world,OVER,at)){
                        var items=world.liveItems(OVER).orElseThrow();
                        var p=new calcite.game.Vec3(at.x()*16+8.5,64,at.z()*16+8.5);
                        var drop=items.drop(null,new calcite.wire.ScalarItemStacks.Stack(
                                StockItemData.id("minecraft:diamond"),1,List.of()),p,new calcite.game.Vec3(0,0,0),10).orElseThrow();
                        ready.complete(new EntityCut(world,save.stockEntityStorage(OVER),drop.uuid()));
                        if(!close.await(10,TimeUnit.SECONDS))throw new AssertionError("entity fixture close not released");
                    }
                }
                return true;
            });
            try{
                var cut=ready.get(10,TimeUnit.SECONDS);
                synchronized(cut.disk()){
                    close.countDown();
                    waitFor(cut.owner(),List.of(new PreparedCohortService.DimensionShutdownWait(OVER,"entity chunks",0)));
                    if(done.isDone())throw new AssertionError("entity save closed while actual sidecar held");
                    if(!cut.disk().read(at).entities().isEmpty())throw new AssertionError("entity published before sidecar release");
                }
                if(!done.get(15,TimeUnit.SECONDS)||!cut.owner().shutdownWaits().isEmpty())
                    throw new AssertionError("entity completion diagnostic");
                try(var cold=SavedWorldStart.open(root)){
                    var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
                    var rows=disk.read(at).entities();
                    if(rows.size()!=1||!cut.uuid().equals(LiveItemEntities.uuid(rows.getFirst().children().get("UUID"))))
                        throw new AssertionError("real saved entity not retained");
                }
            }finally{close.countDown();}
        }
    }

    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("stock-shutdown-dimension-waits");
        var over=new Blocked();var deep=new Blocked();var owner=new CompletableFuture<TicketedStockWorld.MultiDimension>();
        try{
            SavedWorldStartTest.setUp(root);
            try(var executor=Executors.newSingleThreadExecutor()){
                var done=executor.submit(()->{
                    try(var save=SavedWorldStart.open(root);
                        var world=new TicketedStockWorld.MultiDimension(save,List.of(spec(root,OVER,over),spec(root,DEEP,deep)))){
                        start(world.level(OVER));start(world.level(DEEP));
                        if(!over.entered.await(5,TimeUnit.SECONDS)||!deep.entered.await(5,TimeUnit.SECONDS))
                            throw new AssertionError("actual workers did not enter");
                        owner.complete(world);
                    }
                    return true;
                });
                try{
                    var world=owner.get(10,TimeUnit.SECONDS);
                    waitFor(world,List.of(drain(OVER),drain(DEEP)));
                    if(done.isDone())throw new AssertionError("closed while two generation workers held");
                    try(var stale=SavedWorldStart.open(root)){throw new AssertionError("physical lease released");}
                    catch(IOException held){if(!held.getMessage().contains("already held"))throw held;}
                    over.release.countDown();
                    waitFor(world,List.of(drain(DEEP)));
                    if(done.isDone())throw new AssertionError("closed while second actual generation worker held");
                    deep.release.countDown();
                    if(!done.get(15,TimeUnit.SECONDS)||!world.shutdownWaits().isEmpty())
                        throw new AssertionError("completion did not retire diagnostics");
                    try(var cold=SavedWorldStart.open(root)){
                        if(cold.metadata().time()!=12345)throw new AssertionError("fixture metadata changed");
                    }
                }finally{over.release.countDown();deep.release.countDown();}
            }
            entityWait(root);
            System.out.println("actual two realm generation threads 1+1 -> 0+1 -> nothing; actual held entity-sidecar owner phase and cold physical item");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
