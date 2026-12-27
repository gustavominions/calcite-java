package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.test.StandaloneSkip;
import java.nio.file.*;
import java.util.*;

public final class OnlineSavedIdleAmbientTest {
    public static void main(String[] args)throws Exception{
        String assetsPath=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assetsPath==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(assetsPath),temp=Files.createTempDirectory("online-saved-idle-ambient");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);StockProductionIdleAmbientFixture.prepare(root);
            try(var save=SavedWorldStart.open(root)){
                var publications=new LiveBlockPublications();
                var factory=new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                    if(args.length==1&&args[0].equals("--old-owner-probe")){
                        StockProductionIdleAmbientFixture.oldProbe(owner,publications);return;
                    }
                    StockProductionIdleAmbientFixture.exercise(owner,save,publications);
                }
            }
            try(var save=SavedWorldStart.open(root)){
                var publications=new LiveBlockPublications();
                var factory=new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                    StockProductionIdleAmbientFixture.coldLease(owner,save,publications);
                }
            }
            try(var tape=ReplayInputTape.record(temp.resolve("fixture.input"));var save=SavedWorldStart.open(root)){
                tape.tick(1000L);var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                factory.withReplaySeeds(tape);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),1000L);owner.bindFunctionRunner(ignored->{});owner.handedMillis(1000L);
                    StockProductionIdleAmbientFixture.legacy(owner,save);
                }
            }
            System.out.println("actual recording factory still refuses selected saved idle ambient private stream");
        }finally{try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
