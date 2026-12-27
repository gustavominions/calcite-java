package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.test.StandaloneSkip;
import java.nio.file.*;
import java.util.*;

public final class OnlineSavedChickenIdleTest {
    public static void main(String[] args)throws Exception{
        String assetsPath=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assetsPath==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(assetsPath),temp=Files.createTempDirectory("online-saved-chicken-idle");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);StockProductionChickenIdleFixture.prepare(root);
            try(var save=SavedWorldStart.open(root)){
                var publications=new LiveBlockPublications();
                var factory=new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),NOW);owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                    if(args.length==1&&args[0].equals("--old-owner-probe")){
                        StockProductionChickenIdleFixture.oldProbe(owner,save);return;
                    }
                    StockProductionChickenIdleFixture.exercise(owner,save,publications);
                }
            }
            for(boolean recording:List.of(false,true)){
                try(var tape=ReplayInputTape.record(temp.resolve(recording?"recorded.input":"normal.input"));var save=SavedWorldStart.open(root)){
                    var publications=new LiveBlockPublications();var factory=new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},()->false,true,false,dim->501L);
                    if(recording){tape.tick(NOW);factory.withReplaySeeds(tape);}
                    try(var owner=factory.open(save)){
                        owner.bindEntityIds(StockProductionConstructorFixture.allocator(),NOW);owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                        StockProductionChickenIdleFixture.coldLease(owner,save,publications,recording);
                    }
                }
            }
            System.out.println("actual recorded factory still refuses private chicken constructor/idle source");
        }finally{try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static final long NOW=45678;
}
