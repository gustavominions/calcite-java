package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.test.StandaloneSkip;
import java.nio.file.*;
import java.util.*;

public final class OnlineHeadlessShriekerRosterTest {
    public static void main(String[] args)throws Exception{
        String assetsPath=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assetsPath==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(assetsPath),temp=Files.createTempDirectory("online-headless-shrieker");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            for(boolean recording:List.of(false,true)){
                Path root=temp.resolve(recording?"recorded":"world");StockWorldInitializer.createFlat(root,assets,42);StockProductionShriekerRosterFixture.prepare(root,true);
                try(var tape=ReplayInputTape.record(temp.resolve(recording?"recorded.input":"normal.input"));var save=SavedWorldStart.open(root)){
                    var pub=new LiveBlockPublications();var factory=new OnlineWorldFactory(assets,registry,pub,(where,edit)->{},()->false,true,false,dim->501L);
                    if(recording){tape.tick(12345L);factory.withReplaySeeds(tape);}
                    try(var owner=factory.open(save)){
                        owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                        StockProductionShriekerRosterFixture.headless(owner,pub,!recording);
                    }
                }
                StockProductionShriekerRosterFixture.physicalHeadless(root,!recording);
            }
            System.out.println("actual stock factory complete empty cohort roster: selected native tendrils consumed without shriek, warning 3 retained, no packet or new body, physical cold receipt; actual recorded factory retains prior refusal");
        }finally{try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
