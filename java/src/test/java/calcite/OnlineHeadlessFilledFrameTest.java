package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.test.StandaloneSkip;
import java.nio.file.*;
import java.util.*;

public final class OnlineHeadlessFilledFrameTest {
    public static void main(String[] args)throws Exception{
        String assetsPath=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assetsPath==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(assetsPath),temp=Files.createTempDirectory("online-headless-filled-frame");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);StockProductionFilledFrameFixture.prepare(root);
            for(boolean cold:List.of(false,true))try(var save=SavedWorldStart.open(root)){
                var publications=new LiveBlockPublications();
                var factory=new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionHeadlessFrameFixture.allocator(),23456);
                    owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                    if(cold)StockProductionFilledFrameFixture.cold(owner,save);
                    else StockProductionFilledFrameFixture.exercise(owner,save,publications);
                }
            }
            Path collision=temp.resolve("collision");StockWorldInitializer.createFlat(collision,assets,43);
            StockProductionFilledFrameFixture.prepareCollision(collision);
            for(boolean cold:List.of(false,true))try(var save=SavedWorldStart.open(collision)){
                var publications=new LiveBlockPublications();
                var factory=new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionHeadlessFrameFixture.allocator(),23456);
                    owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                    if(cold)StockProductionFilledFrameFixture.collisionCold(save);
                    else StockProductionFilledFrameFixture.collision(owner,save,publications);
                }
            }
            System.out.println("actual second-birth UUID collision: neither prospective item nor sound published, source and cold sidecar unchanged");
        }finally{try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
