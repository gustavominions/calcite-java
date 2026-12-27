package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.test.StandaloneSkip;
import java.nio.file.*;
import java.util.*;

public final class OnlineHeadlessFrameIndexTest {
    public static void main(String[] args)throws Exception{
        String assetsPath=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assetsPath==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(assetsPath),temp=Files.createTempDirectory("online-headless-frame-index");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);StockProductionFrameIndexFixture.prepare(root);
            for(int turn=0;turn<3;turn++)try(var save=SavedWorldStart.open(root)){
                var publications=new LiveBlockPublications();
                var factory=new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionHeadlessFrameFixture.allocator(),23456);
                    owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                    if(turn==0)StockProductionFrameIndexFixture.exercise(owner,save,publications);
                    else if(turn==1)StockProductionFrameIndexFixture.cold(owner,save,publications);
                    else StockProductionFrameIndexFixture.finalCold(save);
                }
            }
        }finally{try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
