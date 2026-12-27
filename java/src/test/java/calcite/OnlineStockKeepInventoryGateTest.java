package calcite;

import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual factory current keep-inventory rule and recording fallback. */
public final class OnlineStockKeepInventoryGateTest {
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("online-stock-keep-inventory");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            try(var save=SavedWorldStart.open(root)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                    owner.setGameRule("keep_inventory",0);
                    eq(owner.stockKeepInventory(),Optional.of(false),"actual current false");
                    owner.setGameRule("keep_inventory",1);
                    eq(owner.stockKeepInventory(),Optional.of(true),"actual current true");
                }
            }
            try(var tape=ReplayInputTape.record(tmp.resolve("recorded.input"));var save=SavedWorldStart.open(root)){
                tape.tick(12345L);var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                factory.withReplaySeeds(tape);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                    owner.setGameRule("keep_inventory",0);
                    eq(owner.stockKeepInventory(),Optional.empty(),"recorded current false withheld");
                    owner.setGameRule("keep_inventory",1);
                    eq(owner.stockKeepInventory(),Optional.empty(),"recorded current true withheld");
                }
            }
            System.out.println("actual stock factory keep-inventory current true/false; recorded owner retains prepared fallback");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
