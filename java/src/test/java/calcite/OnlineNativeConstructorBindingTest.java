package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.test.StandaloneSkip;
import java.nio.file.*;
import java.util.*;

/** Actual normal OnlineWorldFactory's owner-clock binding and recording gate. */
public final class OnlineNativeConstructorBindingTest {
    public static void main(String[] args)throws Exception{
        String assetsPath=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assetsPath==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(assetsPath),temp=Files.createTempDirectory("online-constructor-owner");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);StockProductionConstructorFixture.prepare(root);
            try(var save=SavedWorldStart.open(root)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    var ids=StockProductionConstructorFixture.allocator();owner.bindEntityIds(ids,12345L); // same overload as production cohort
                    owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                    StockProductionConstructorFixture.exercise(owner,save,ids);
                }
            }
            try(var save=SavedWorldStart.open(root)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),9876L);
                    owner.bindFunctionRunner(ignored->{});StockProductionConstructorFixture.immediatelyAfterBind(owner,save,9876L);
                }
            }
            try(var tape=ReplayInputTape.record(temp.resolve("fixture.input"));var save=SavedWorldStart.open(root)){
                tape.tick(1000L);var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                factory.withReplaySeeds(tape);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),1000L);
                    owner.bindFunctionRunner(ignored->{});owner.handedMillis(1000L);StockProductionConstructorFixture.legacy(owner,save);
                }
            }
            System.out.println("second factory cold lease seeds from actual first bind receipt; duplicate and uncertain controls; recording factory gate retains the unseeded legacy body owner");
        }finally{try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
