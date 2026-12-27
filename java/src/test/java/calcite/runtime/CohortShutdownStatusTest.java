package calcite.runtime;

import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PreparedCohortListener;
import calcite.world.LevelDatFile;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Watch the real cohort stop while a callback and the saved-world owner
 * are independently held, not a mock sequence of diagnostic strings. */
public final class CohortShutdownStatusTest {
    public static void main(String[] args)throws Exception {
        var registryPath=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(registryPath==null){calcite.test.StandaloneSkip.missing("registry snapshot");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(registryPath));
        var world=Files.createTempDirectory("calcite-cohort-stop-status");
        try{
            SavedWorldStartTest.setUp(world);
            var callbackEntered=new CountDownLatch(1);
            var releaseCallback=new CountDownLatch(1);
            var saveEntered=new CountDownLatch(1);
            var releaseSave=new CountDownLatch(1);
            var policy=new PreparedCohortService.Policy("stop-status",new UUID(55,1),32,true,
                    new TickRate(),()->17L,2,20,Duration.ofSeconds(5));
            var before=Files.readAllBytes(world.resolve("level.dat"));
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,1000,2);
                var executor=Executors.newSingleThreadExecutor()){
                var stopped=executor.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,
                        (name,digest,ip)->Optional.empty(),policy,
                        (ack,placed)->{throw new AssertionError("fixture has no clients");},
                        new PreparedCohortService.AfterTick(){
                            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){return tick<2;}
                            public void stopped()throws IOException{
                                callbackEntered.countDown();await(releaseCallback);
                            }
                        },save->new PreparedCohortService.TicketedWorld(){
                            final SavedWorldStart.StockClockSave clock=save.prepareStockClockSave();
                            public TicketedStockLevel level(){throw new AssertionError("no terrain work");}
                            public void settleBeforeGlobalPhase(){}
                            public void tick(){}
                            public void close()throws IOException{
                                saveEntered.countDown();await(releaseSave);
                                clock.flush(12346,clock.start().clocks(),25000,
                                        calcite.wire.PlayJoinPackets.Difficulty.HARD);
                            }
                        }));
                try{
                    reached(callbackEntered,stopped);
                    check(policy.shutdownStatus().waitingForDetails().equals("server-stopping callbacks"),policy.shutdownStatus().waitingForDetails());
                    check(!stopped.isDone(),"stop completed while callback held");
                    check(Arrays.equals(before,Files.readAllBytes(world.resolve("level.dat"))),"save ran too early");
                    assertLeaseHeld(world);
                    releaseCallback.countDown();
                    reached(saveEntered,stopped);
                    check(policy.shutdownStatus().waitingFor().equals("ticketed world owner close"),policy.shutdownStatus().waitingFor());
                    check(!stopped.isDone(),"stop completed while world saver held");
                    check(Arrays.equals(before,Files.readAllBytes(world.resolve("level.dat"))),"blocked save published bytes");
                    assertLeaseHeld(world);
                    releaseSave.countDown();
                    var complete=stopped.get(20,TimeUnit.SECONDS);
                    check(complete.exits().isEmpty(),"unexpected peers");
                    check(policy.shutdownStatus().waitingForDetails().equals("nothing"),policy.shutdownStatus().waitingForDetails());
                    check(Arrays.equals(before,Files.readAllBytes(world.resolve("level.dat_old"))),"backup does not match original");
                    check(LevelDatFile.readCurrent(world).time()==12346,"metadata save not published");
                    try(var reopened=SavedWorldStart.open(world)){check(reopened.metadata().time()==12346,"lease not released or save missing");}
                }finally{
                    releaseCallback.countDown();releaseSave.countDown();
                }
            }
        }finally{
            try(var files=Files.walk(world)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("cohort shutdown: callback and actual metadata save waits distinguished, owner lease held until exact backup and reopen");
    }
    private static void assertLeaseHeld(Path path)throws IOException{
        try(var ignored=SavedWorldStart.open(path)){throw new AssertionError("stop released the world lease early");}
        catch(IOException held){check(held.getMessage().contains("already held"),held.toString());}
    }
    private static void reached(CountDownLatch reached,Future<?> future)throws Exception{
        if(!reached.await(15,TimeUnit.SECONDS)){
            if(future.isDone())future.get(); // surface unexpected owner failure
            throw new AssertionError("owner did not reach blocked stage");
        }
    }
    private static void await(CountDownLatch release)throws IOException{
        try{
            if(!release.await(20,TimeUnit.SECONDS))throw new IOException("fixture release timed out");
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();throw new IOException("fixture interrupted",interrupted);
        }
    }
    private static void check(boolean test,String message){if(!test)throw new AssertionError(message);}
}
