package calcite;

import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual production wrapper exposes only the live rule of the admitted ordinary stock wake owner. */
public final class OnlineStockSleepQuorumGateTest {
    private static final String OVER="minecraft:overworld",CLOCK="minecraft:overworld";
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("online-stock-sleep-quorum");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            try(var save=SavedWorldStart.open(root)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                    eq(owner.stockSleepingPercentage(OVER),OptionalInt.of(100),"current default stock rule");
                    owner.setGameRule("players_sleeping_percentage",50);
                    eq(owner.stockSleepingPercentage(OVER),OptionalInt.of(50),"current changed stock rule");
                    eq(save.sleepingPercentage(),100,"old saved snapshot not mutated by rule lens");
                    eq(owner.stockSleepingPercentage("minecraft:the_nether"),OptionalInt.empty(),"other realm withheld");
                    owner.pluginClock(OVER).orElseThrow().set(17000);
                    eq(owner.stockSleepingPercentage(OVER),OptionalInt.empty(),"local clock override withheld");
                }
            }
            try(var tape=ReplayInputTape.record(tmp.resolve("recorded.input"));var save=SavedWorldStart.open(root)){
                tape.tick(12345L);var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                factory.withReplaySeeds(tape);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                    owner.setGameRule("players_sleeping_percentage",75);
                    eq(owner.stockSleepingPercentage(OVER),OptionalInt.empty(),"recorded current rule withheld");
                }
            }
            System.out.println("actual factory live sleep rule lens default100→50, frozen initial save100 unchanged; other realm, local clock override and recording withheld");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
