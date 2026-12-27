package calcite;

import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual factory stock default-clock marker, with pause/rule and unsupported-owner controls. */
public final class OnlineStockSleepClockTest {
    private static final String OVER="minecraft:overworld",CLOCK="minecraft:overworld";
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("online-stock-sleep-clock");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            try(var save=SavedWorldStart.open(root)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                    owner.changeClock(CLOCK,false,13000);owner.pauseClock(CLOCK,true);owner.setGameRule("advance_time",1);
                    eq(owner.skipNight(OVER),true,"explicit native wake marker on paused stock clock");
                    var morning=owner.commandClock(OVER,CLOCK,false).orElseThrow();
                    eq(morning.totalTicks(),24000L,"pinned wake marker");eq(morning.paused(),true,"paused retained");eq(morning.partialTick(),0F,"marker clears partial");
                    eq(owner.skipNight(OVER),false,"already-at-marker no extra day");eq(owner.commandClock(OVER,CLOCK,false).orElseThrow(),morning,"already marker clock stable");
                    owner.changeClock(CLOCK,false,13000);owner.setGameRule("advance_time",0);
                    var night=owner.commandClock(OVER,CLOCK,false).orElseThrow();
                    eq(owner.skipNight(OVER),false,"advance_time disabled");eq(owner.commandClock(OVER,CLOCK,false).orElseThrow(),night,"disabled clock stable");
                    owner.setGameRule("advance_time",1);
                    eq(owner.skipNight("minecraft:the_nether"),false,"no cross-realm sleep admission");
                    owner.pluginClock(OVER).orElseThrow().set(17000);
                    var local=owner.commandClock(OVER,CLOCK,false).orElseThrow();
                    eq(local.totalTicks(),17000L,"existing local override control");
                    eq(owner.skipNight(OVER),false,"local override not admitted");eq(owner.commandClock(OVER,CLOCK,false).orElseThrow(),local,"local override unchanged");
                }
            }
            try(var tape=ReplayInputTape.record(tmp.resolve("recorded.input"));var save=SavedWorldStart.open(root)){
                tape.tick(12345L);var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                factory.withReplaySeeds(tape);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                    var before=owner.commandClock(OVER,CLOCK,false).orElseThrow();
                    eq(owner.skipNight(OVER),false,"recording sleep-marker route withheld");eq(owner.commandClock(OVER,CLOCK,false).orElseThrow(),before,"recorded clock unchanged");
                }
            }
            System.out.println("actual stock factory pinned wake marker paused 13000→24000, already-at marker stable, advance_time=false and other realm/local override/recording refuse");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
