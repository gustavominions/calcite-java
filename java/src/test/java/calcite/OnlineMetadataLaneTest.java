package calcite;

import calcite.runtime.LiveBlockPublications;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.TickRate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayJoinPackets.Difficulty;
import calcite.world.LevelDatFile;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class OnlineMetadataLaneTest {
    private static final class Gate implements AutoCloseable {
        private final CountDownLatch released=new CountDownLatch(1);
        Gate(ExecutorService lane)throws Exception{
            var entered=new CountDownLatch(1);
            lane.execute(()->{
                entered.countDown();
                try{if(!released.await(15,TimeUnit.SECONDS))throw new AssertionError("metadata owner blocked behind held lane");}
                catch(InterruptedException e){throw new AssertionError(e);}
            });
            assert entered.await(5,TimeUnit.SECONDS);
        }
        public void close(){released.countDown();}
    }
    private static OnlineWorldFactory factory(Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var rate=new TickRate();
        return new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(dim,edit)->{},rate::runs,true);
    }
    private static void bind(PreparedCohortService.TicketedWorld owner){
        owner.bindFunctionRunner(ignored->{});
        owner.stockGameRules().set("random_tick_speed",0);
    }
    private static void step(PreparedCohortService.TicketedWorld owner)throws IOException{
        owner.handedMillis(1000+owner.gameTime()*50);owner.settleBeforeGlobalPhase();owner.tick();
    }
    private static void level(Path root,long time,Difficulty difficulty)throws Exception{
        var saved=LevelDatFile.readCurrent(root);
        assert saved.time()==time:saved.time()+" != "+time;
        assert saved.difficulty().name().equalsIgnoreCase(difficulty.name()):saved.difficulty();
    }
    private static void drain(ExecutorService lane)throws Exception{lane.submit(()->{}).get(10,TimeUnit.SECONDS);}
    private static void live(Path root,Path log,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        var factory=factory(assets,registry);
        long finalTime;
        try(var save=SavedWorldStart.openWithRescueJournal(root,log,"world",16L<<20);
                var lane=Executors.newSingleThreadExecutor()){
            var owner=factory.open(save,lane);
            bind(owner);
            try{
                step(owner);owner.changeDifficulty(Difficulty.HARD);
                var before=Files.readAllBytes(root.resolve("level.dat"));
                long captured=owner.gameTime();
                try(var gate=new Gate(lane)){
                    owner.bringAutosaveForward(1);
                    assert owner.completedTick(6000):"actual autosave cadence did not fire";
                    assert Arrays.equals(before,Files.readAllBytes(root.resolve("level.dat")));
                    assert !save.checkpointDrainedRescue();
                    // A new live tick and a new difficulty happen before the
                    // sealed, earlier metadata cut can publish its targets.
                    owner.changeDifficulty(Difficulty.EASY);step(owner);
                    assert owner.gameTime()>captured;
                    assert Arrays.equals(before,Files.readAllBytes(root.resolve("level.dat")));
                    assert !owner.completedTick(6000);
                }
                drain(lane);
                level(root,captured,Difficulty.HARD);
                assert Arrays.equals(before,Files.readAllBytes(root.resolve("level.dat_old")));
                owner.completedTick(6000); // collect completed receipt
                finalTime=owner.gameTime();
                // A freshly queued metadata target must not outlive the
                // actual closing world owner or the storage lease.
                var gate=new Gate(lane);
                owner.bringAutosaveForward(1);assert owner.completedTick(6000);
                try(var releases=Executors.newSingleThreadExecutor()){
                    releases.submit(()->{try{Thread.sleep(50);}catch(InterruptedException e){Thread.currentThread().interrupt();}gate.close();});
                    owner.close();
                }finally{gate.close();}
                level(root,finalTime,Difficulty.EASY);
            }catch(Throwable failure){
                try{owner.close();}catch(Throwable cleanup){failure.addSuppressed(cleanup);}
                throw failure;
            }
        }
        try(var save=SavedWorldStart.openWithRescueJournal(root,log,"world",16L<<20)){
            level(root,finalTime,Difficulty.EASY);
        }
    }
    private static void failed(Path root,Path log,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        var original=Files.readAllBytes(root.resolve("level.dat"));
        var factory=factory(assets,registry);long captured;
        boolean workerFailed=false,closeFailed=false,leaseFailed=false;
        var save=SavedWorldStart.openWithRescueJournal(root,log,"world",16L<<20);
        try(var lane=Executors.newSingleThreadExecutor()){
            var owner=factory.open(save,lane);bind(owner);step(owner);owner.changeDifficulty(Difficulty.HARD);
            captured=owner.gameTime();
            try(var gate=new Gate(lane)){
                owner.bringAutosaveForward(1);assert owner.completedTick(6000);
                assert Arrays.equals(original,Files.readAllBytes(root.resolve("level.dat")));
                // A physical before-image mismatch after the journal sealed.
                Files.write(root.resolve("level.dat"),new byte[]{1,2,3,4});
            }
            drain(lane);
            try{owner.completedTick(6000);}
            catch(IOException expected){workerFailed=true;}
            assert workerFailed&&Arrays.equals(Files.readAllBytes(root.resolve("level.dat")),new byte[]{1,2,3,4});
            try{owner.close();}
            catch(IOException|RuntimeException expected){closeFailed=true;}
        }finally{
            try{save.close();}
            catch(IOException expected){leaseFailed=true;}
        }
        assert workerFailed&&closeFailed&&leaseFailed;
        // Restore the exact last physical cut: a cold owner replays the
        // sealed failure receipt, not a later unaccepted live snapshot.
        Files.write(root.resolve("level.dat"),original);
        try(var recovered=SavedWorldStart.openWithRescueJournal(root,log,"world",16L<<20)){
            level(root,captured,Difficulty.HARD);
        }
    }
    public static void main(String[] args)throws Exception{
        var config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("online-metadata-lane");
        try{
            live(temp.resolve("live"),Files.createDirectory(temp.resolve("live-log")),assets,registry);
            failed(temp.resolve("failed"),Files.createDirectory(temp.resolve("failed-log")),assets,registry);
            System.out.println("online metadata lane: actual autosave returns while target held, next owner tick and difficulty isolated, exact backup and close drain, failure fence and cold sealed replay");
        }finally{try(var walk=Files.walk(temp)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
