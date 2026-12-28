package calcite;

import calcite.runtime.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PreparedCohortListener;
import calcite.wire.PreparedLoopbackLauncher;
import calcite.world.StockWorldInitializer;
import calcite.world.SavedWorldStart;
import java.nio.file.*;
import java.io.IOException;
import java.time.Duration;
import java.util.*;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;

/** Exercise the actual opt-in service startup and ordinary stock factory. */
public final class OnlineFirstLevelStartupTest {
    /** Hold the first real storage lane before publication. The exact
     * production factory read plan and scoreboard capture must finish while
     * the primary/backup/journal still have not changed; a mutation by that
     * same scoreboard writer must wait. */
    private static void overlappedReads(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var savePath=root.resolve("overlap");var logs=root.resolve("overlap-logs");
        StockWorldInitializer.createFlat(savePath,assets,55);
        byte[] before=Files.readAllBytes(savePath.resolve("level.dat"));
        var rate=new TickRate();var publications=new LiveBlockPublications();
        var factory=new OnlineWorldFactory(assets,registry,publications,(dim,edit)->{},rate::runs,true);
        var release=new java.util.concurrent.CountDownLatch(1);
        try(var owner=SavedWorldStart.openForReopenedStockStartup(savePath,logs,"overlap",16L<<20,123L);
            var lane=java.util.concurrent.Executors.newSingleThreadExecutor();
            var reader=java.util.concurrent.Executors.newSingleThreadExecutor()){
            lane.execute(()->{try{release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}});
            try{
                assert owner.enqueueStockFirstLevel(lane);
                var prepared=reader.submit(()->{
                    var board=owner.stockScoreboard();
                    assert board.data()!=null;
                    factory.prepareStartupReads(owner);
                    return board;
                });
                var board=prepared.get(10,java.util.concurrent.TimeUnit.SECONDS);
                assert Arrays.equals(before,Files.readAllBytes(savePath.resolve("level.dat")));
                assert !Files.exists(logs.resolve("journal-1.bin"));
                var write=reader.submit(()->{
                    var current=board.data();
                    var data=new calcite.wire.NbtCodec.CompoundTag(Map.of("Objectives",
                            new calcite.wire.NbtCodec.ListTag(10,List.of())));
                    board.checkpoint(current,data);
                    return null;
                });
                Thread.sleep(50);
                assert !write.isDone()&&!Files.exists(savePath.resolve("data/minecraft/scoreboard.dat"));
                assert Arrays.equals(before,Files.readAllBytes(savePath.resolve("level.dat")));
                release.countDown();write.get(10,java.util.concurrent.TimeUnit.SECONDS);
            }finally{release.countDown();}
            assert Arrays.equals(before,Files.readAllBytes(savePath.resolve("level.dat_old")));
            assert Files.isRegularFile(savePath.resolve("data/minecraft/scoreboard.dat"));
            assert Files.isRegularFile(logs.resolve("journal-1.bin"));
        }
    }

    public static void main(String[] args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var scratch=Files.createTempDirectory("online-first-level");
        try{
            overlappedReads(scratch,assets,registry);
            var world=scratch.resolve("world");var logs=scratch.resolve("logs");
            StockWorldInitializer.createFlat(world,assets,42);
            byte[] before=Files.readAllBytes(world.resolve("level.dat"));
            var observed=new AtomicBoolean();
            var rate=new TickRate();var publications=new LiveBlockPublications();
            var factory=new OnlineWorldFactory(assets,registry,publications,(dim,edit)->{},rate::runs,true);
            var startup=new PreparedCohortService.TicketedWorldFactory(){
                @Override public boolean refreshReopenedLevel(){return true;}
                @Override public PreparedCohortService.TicketedWorld open(SavedWorldStart owner)throws IOException{
                    return factory.open(owner);
                }
            };
            var policy=new PreparedCohortService.Policy("fixture",new UUID(21,7),32,true,rate,()->17L,2,20,Duration.ofSeconds(8));
            try(var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,200,30000,2)){
                PreparedCohortService.runWithTicketedWorld(listener,world,registry,(name,digest,ip)->Optional.empty(),policy,
                        (ack,placed)->{throw new AssertionError("no clients");},
                        new PreparedCohortService.AfterTick(){
                            @Override public void worldOpened(PreparedCohortService.TicketedWorld owner)throws IOException{
                                assert Arrays.equals(before,Files.readAllBytes(world.resolve("level.dat_old")));
                                byte[] current=Files.readAllBytes(world.resolve("level.dat"));
                                assert !Arrays.equals(before,current);
                                final String sha;
                                try{sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(current));}
                                catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
                                var journal=Files.readAllBytes(logs.resolve("journal-1.bin"));
                                assert new String(journal,java.nio.charset.StandardCharsets.ISO_8859_1).contains("level-sha256="+sha+"\n");
                                observed.set(true);
                                var commands=new StockFunctionCommands();
                                owner.bindFunctionRunner(callback->commands.scheduled(callback,owner.functions().orElseThrow(),
                                        (cmd,permission)->{throw new AssertionError("empty fixture command");}));
                            }
                            @Override public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){return tick<2;}
                        },startup,publications,null,new PreparedCohortService.RescueOptions(logs,16L<<20));
            }
            assert observed.get();
            try(var reopened=SavedWorldStart.open(world)){assert reopened.metadata().initialized();}
            System.out.println("OnlineFirstLevelStartupTest: held first writer overlapped actual scoreboard and generator/catalog reads, mutation waited; real cohort first save, exact former level.dat and named journal");
        }finally{try(var paths=Files.walk(scratch)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
