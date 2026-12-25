package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.test.StandaloneSkip;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;

public final class RecordedLevelRandomOwnerTest {
    private static final String OVER="minecraft:overworld";
    private record Draws(int command,long sound,int loot,WorldgenRandom.Legacy.State snapshot){}
    public static void main(String[] args)throws Exception{
        String conf=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(conf==null)StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(conf),temp=Files.createTempDirectory("recorded-level-owner");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=temp.resolve("world"),log=temp.resolve("owner.input"),replayed=temp.resolve("replayed");
            StockWorldInitializer.createFlat(root,assets,42);
            StockWeatherPersistence.capture(root.resolve("data/minecraft/weather.dat"),Map.of()).checkpoint(
                    new SavedWorldWeather.Banks(new PreparedOverworldEnvironment.Weather(0,0,0,false,false,true),Map.of()),()->{});
            ReplayWorldSnapshot.capture(root,ReplayWorldSnapshot.beside(log));
            Map<String,Draws> expected;
            List<String> opened;
            try(var tape=ReplayInputTape.record(log);var save=SavedWorldStart.open(root)){
                tape.tick(1000);
                var rate=new TickRate();var out=new LiveBlockPublications();
                var draws=new ArrayList<String>();opened=save.realms().stream().map(SavedWorldStart.Realm::name).toList();
                var factory=new OnlineWorldFactory(assets,registry,out,(where,edit)->{},rate::runs,true,false,
                        dim->{draws.add(dim);return StockLevelRandom.dimensionSeed(1103,dim);});
                factory.withReplaySeeds(tape);
                try(var world=factory.open(save)){
                    bind(world);world.handedMillis(1000);world.settleBeforeGlobalPhase();world.tick();
                    expected=draw(world,opened);
                }
                eq(draws,opened);
            }
            var actual=new LinkedHashMap<String,Draws>();
            var report=ReplayDriver.run(log,replayed,registry,(path,tape)->new ReplayDriver.Environment(){
                final TickRate rate=new TickRate();final LiveBlockPublications out=new LiveBlockPublications();
                PreparedCohortService.TicketedWorld owner;
                public PreparedCohortService.TicketedWorld openWorld(SavedWorldStart save)throws IOException{
                    var factory=new OnlineWorldFactory(assets,registry,out,(where,edit)->{},rate::runs,true,false,
                            dim->{throw new AssertionError("replay resampled "+dim);});
                    factory.withReplaySeeds(tape);owner=factory.open(save);bind(owner);return owner;
                }
                public PreparedWorldPlay.JoinPackets presentation(PinnedVanillaRegistrySnapshot registry,PreparedCohortService.TicketedWorld owner){return null;}
                public Optional<TickRate> rate(){return Optional.of(rate);}
                public Optional<LiveBlockPublications> publications(){return Optional.of(out);}
                public void afterTracking(long tick,List<PreparedWorldPlay> players)throws IOException{
                    eq(tick,1L);actual.putAll(draw(owner,opened));
                }
            });
            eq(report.ticks(),1L);eq(report.differences(),0L);eq(actual,expected);
            try(var before=SavedWorldStart.open(root);var after=SavedWorldStart.open(replayed)){
                var a=before.stockWeatherStart().shared();var b=after.stockWeatherStart().shared();eq(a,b);
                eq(a.thunderTime(),48043);eq(a.rainTime(),120668);
            }
            System.out.println("actual three-realm owner recording/reopen: native first thunder/rain timers and mixed command/sound/loot draws + terminal RNG snapshots identical; no live entropy sampled");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void bind(PreparedCohortService.TicketedWorld owner){
        owner.bindFunctionRunner(ignored->{});
        owner.stockGameRules().set("advance_weather",1);owner.stockGameRules().set("random_tick_speed",0);
    }
    private static Map<String,Draws> draw(PreparedCohortService.TicketedWorld world,List<String> dims){
        var out=new LinkedHashMap<String,Draws>();
        for(var name:dims){
            int a=world.commandRandom(name,1073741825).orElseThrow();
            long b=world.pluginSoundRandom(name).orElseThrow().getAsLong();
            var stream=(StockLevelRandom)world.commandLootRandom(name).orElseThrow();
            int c=Float.floatToRawIntBits(stream.nextFloat());
            out.put(name,new Draws(a,b,c,stream.snapshot()));
        }
        return out;
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
}
