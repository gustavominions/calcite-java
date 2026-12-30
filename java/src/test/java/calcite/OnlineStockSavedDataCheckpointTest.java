package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets.Difficulty;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual ordinary periodic local Save.Data family, including a stale
 * middle-file refusal and a younger live generation while the worker waits. */
public final class OnlineStockSavedDataCheckpointTest {
    static final List<String> NAMES=List.of("scheduled_events","random_sequences","stopwatches");
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static Path file(Path w,int i){return w.resolve("data/minecraft/"+NAMES.get(i)+".dat");}
    static byte[] read(Path w,int i)throws IOException{return Files.readAllBytes(file(w,i));}
    static CompoundTag payload(Path w,int i)throws IOException{
        return (CompoundTag)((CompoundTag)NbtCodec.readCompressedNamed(Files.newInputStream(file(w,i)),
                NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    static void same(Path w,List<byte[]> rows,String why)throws IOException{
        for(int i=0;i<3;i++)check(Arrays.equals(read(w,i),rows.get(i)),why+": "+NAMES.get(i));
    }
    static List<byte[]> images(Path w)throws IOException{return List.of(read(w,0),read(w,1),read(w,2));}
    static void proof(Path w,Path out,String phase)throws IOException{
        if(out==null)return;var dir=Files.createDirectories(out.resolve(phase));
        for(int i=0;i<3;i++)Files.copy(file(w,i),dir.resolve(NAMES.get(i)+".dat"));
    }
    static void step(PreparedCohortService.TicketedWorld owner)throws IOException{
        owner.handedMillis(1000+owner.gameTime()*50);owner.settleBeforeGlobalPhase();owner.tick();
    }
    static void drain(ExecutorService lane)throws Exception{lane.submit(()->{}).get(10,TimeUnit.SECONDS);}
    static class Gate implements AutoCloseable{
        final CountDownLatch release=new CountDownLatch(1);
        Gate(ExecutorService lane)throws Exception{
            var arrived=new CountDownLatch(1);
            lane.execute(()->{arrived.countDown();try{if(!release.await(20,TimeUnit.SECONDS))throw new AssertionError("owner waited on held worker");}
                catch(InterruptedException failure){Thread.currentThread().interrupt();}});
            check(arrived.await(5,TimeUnit.SECONDS),"worker gate did not start");
        }
        public void close(){release.countDown();}
    }
    static PreparedCohortService.TicketedWorld open(SavedWorldStart save,ExecutorService lane,
            Path assets,PinnedVanillaRegistrySnapshot registry,boolean candidate)throws IOException{
        save.enableTicketedBootstrap();
        var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
        factory.ordinaryEntityCheckpoints(candidate);
        var owner=factory.open(save,lane);
        owner.bindFunctionRunner(ignored->{});
        owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
        step(owner);
        owner.randomSequences().orElseThrow().draw("fixture:boot",100);
        owner.checkpointLocalWorld();
        return owner;
    }
    static void first(PreparedCohortService.TicketedWorld owner)throws IOException{
        owner.scheduledFunctions().orElseThrow().schedule("fixture:first",10000,
                new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"fixture:a"));
        owner.randomSequences().orElseThrow().draw("fixture:loot",31);
        check(owner.stopwatches().orElseThrow().create("fixture:first"),"first watch");
    }
    static void second(PreparedCohortService.TicketedWorld owner)throws IOException{
        owner.scheduledFunctions().orElseThrow().schedule("fixture:second",10001,
                new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION_TAG,"fixture:b"));
        owner.randomSequences().orElseThrow().draw("fixture:loot",79);
        check(owner.stopwatches().orElseThrow().create("fixture:second"),"second watch");
    }
    static void compare(Path w,CompoundTag events,CompoundTag random,Set<String> watchKeys)throws IOException{
        check(payload(w,0).equals(events),"saved event cut");
        check(payload(w,1).equals(random),"saved random cut");
        check(((CompoundTag)payload(w,2).children().get("stopwatches")).children().keySet().equals(watchKeys),"saved stopwatch cut");
    }
    static void refuseEarlyMetadata(SavedWorldStart save)throws Exception{
        var field=SavedWorldStart.class.getDeclaredField("stockClockSave");field.setAccessible(true);
        var clock=(SavedWorldStart.StockClockSave)field.get(save);
        var inFlight=clock.getClass().getDeclaredField("inFlight");inFlight.setAccessible(true);
        var cut=(SavedWorldStart.StockClockSave.Checkpoint)inFlight.get(clock);
        check(cut!=null,"expected held metadata cut");
        try{cut.publish();throw new AssertionError("metadata bypassed live owner acceptance");}
        catch(IOException expected){check(expected.getMessage().contains("accepted saved data"),expected.toString());}
    }
    static void healthy(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Path witness)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        try(var save=SavedWorldStart.openWithPlayerPoseContinuity(root);var lane=Executors.newSingleThreadExecutor()){
            var owner=open(save,lane,assets,registry,true);
            try{
                var before=images(root);byte[] level=Files.readAllBytes(root.resolve("level.dat"));
                proof(root,witness,"before");
                first(owner);
                owner.changeDifficulty(Difficulty.HARD);long captured=owner.gameTime();
                var events=owner.scheduledFunctions().orElseThrow().packed();var random=owner.randomSequences().orElseThrow().packed();
                try(var gate=new Gate(lane)){
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual periodic checkpoint");
                    same(root,before,"old file while worker held");
                    try{save.close();throw new AssertionError("lease closed beneath accepted data family");}
                    catch(IOException expected){check(expected.getMessage().contains("saved data checkpoint"),expected.toString());}
                    second(owner);owner.changeDifficulty(Difficulty.EASY);step(owner);step(owner);
                    check(owner.gameTime()==captured+2,"two real later world ticks were blocked");
                    check(!owner.completedTick(6000),"unexpected second checkpoint");
                    same(root,before,"old file after live turns");
                    check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat"))),"early metadata");
                }
                drain(lane);
                compare(root,events,random,Set.of("fixture:first"));proof(root,witness,"cut");
                check(new LongTag(0).equals(((CompoundTag)payload(root,2).children().get("stopwatches")).children().get("fixture:first")),"watch was encoded by later live state");
                check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat"))),"worker completion alone published metadata");
                refuseEarlyMetadata(save);
                check(!owner.completedTick(6000),"collect accepted family");
                drain(lane);
                check(LevelDatFile.readCurrent(root).time()==captured&&LevelDatFile.readCurrent(root).difficulty().name().equals("hard"),
                        "metadata not from captured turn");
                check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat_old"))),"old primary backup");
                var nextEvents=owner.scheduledFunctions().orElseThrow().packed();var nextRandom=owner.randomSequences().orElseThrow().packed();
                owner.checkpointLocalWorld();compare(root,nextEvents,nextRandom,Set.of("fixture:first","fixture:second"));
                proof(root,witness,"next");
                owner.close();
            }catch(Throwable failure){
                try{owner.close();}catch(Throwable close){if(close!=failure)failure.addSuppressed(close);}throw failure;
            }
        }
        try(var cold=SavedWorldStart.open(root)){
            check(cold.metadata().difficulty().name().equals("easy"),"cold later turn");
            check(((CompoundTag)payload(root,2).children().get("stopwatches")).children().size()==2,"cold stopwatch rows");
        }
        System.out.println("three actual periodic saved-data files, two later world ticks before worker release, exact earlier+younger capture and metadata/backup");
    }
    static void refused(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        var save=SavedWorldStart.openWithPlayerPoseContinuity(root);
        try(var lane=Executors.newSingleThreadExecutor()){
            var owner=open(save,lane,assets,registry,true);
            var old=images(root);byte[] level=Files.readAllBytes(root.resolve("level.dat"));
            first(owner);byte[] outside;
            var events=owner.scheduledFunctions().orElseThrow().packed();
            try(var gate=new Gate(lane)){
                owner.bringAutosaveForward(1);check(owner.completedTick(6000),"stale cut submitted");
                // Actual file replacement between capture and the serial worker.
                outside=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",
                        new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                                "data",new CompoundTag(Map.of("fixture:outside",new LongTag(172))))))));
                Files.write(file(root,1),outside);
            }
            drain(lane);
            check(payload(root,0).equals(events),"earlier accepted schedule");
            check(Arrays.equals(read(root,1),outside)&&Arrays.equals(read(root,2),old.get(2)),"stale middle row or suffix changed");
            try{owner.completedTick(6000);throw new AssertionError("stale middle file accepted");}
            catch(IOException expected){}
            check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat"))),"metadata published on failure");
            // Exact source recovery resumes only the unaccepted files; the
            // completed schedule image is now the live owner baseline.
            Files.write(file(root,1),old.get(1));byte[] acceptedSchedule=read(root,0);
            owner.checkpointLocalWorld();
            check(Arrays.equals(acceptedSchedule,read(root,0)),"accepted file was rewritten");
            compare(root,events,owner.randomSequences().orElseThrow().packed(),Set.of("fixture:first"));
            owner.close();
        }finally{save.close();}
        System.out.println("stale middle file refused, accepted prefix retired, unchanged suffix/level retained, exact source restoration and retry");
    }
    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(given);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var tmp=Files.createTempDirectory("online-stock-saved-data");
        try{healthy(tmp.resolve("healthy"),assets,registry,args.length==0?null:Path.of(args[0]));refused(tmp.resolve("refused"),assets,registry);}
        finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
