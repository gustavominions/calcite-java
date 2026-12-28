package calcite;
import calcite.runtime.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Native inaccessible hanging candidate omission in the actual held FULL owner. */
public final class OnlineClosedHangingNeighborTest {
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){calcite.test.StandaloneSkip.missing("stock play assets");return;}
        var assets=Path.of(path);var temp=Files.createTempDirectory("closed-stock-hanging");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);StockClosedHangingFixture.prepare(root);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            try(var save=SavedWorldStart.open(root)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,d->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionHeadlessFrameFixture.allocator(),23456L);owner.bindFunctionRunner(ignored->{});
                    StockClosedHangingFixture.exercise(owner,save);
                }
            }
            try(var save=SavedWorldStart.open(root)){StockClosedHangingFixture.cold(root);}
            System.out.println("native closed hanging column omitted: held source remains admitted, no neighbor demand; identical reopened candidate breaks frame at actual due; physical cold exact");
        }finally{try(var walk=Files.walk(temp)){for(var file:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
    }
}
