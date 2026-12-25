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
    public static void main(String[] args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var scratch=Files.createTempDirectory("online-first-level");
        try{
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
            System.out.println("OnlineFirstLevelStartupTest: real cohort first save before worldOpened, exact former level.dat and named journal");
        }finally{try(var paths=Files.walk(scratch)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
