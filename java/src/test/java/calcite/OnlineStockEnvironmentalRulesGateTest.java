package calcite;

import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual factory primitive environmental damage mask and recorded fallback. */
public final class OnlineStockEnvironmentalRulesGateTest {
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("online-stock-environment-rules");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            try(var save=SavedWorldStart.open(root)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                    for(int mask=0;mask<8;mask++){
                        owner.setGameRule("drowning_damage",(mask&1)!=0?1:0);
                        owner.setGameRule("fire_damage",(mask&2)!=0?1:0);
                        owner.setGameRule("fall_damage",(mask&4)!=0?1:0);
                        for(int saved=0;saved<8;saved++)eq(owner.stockEnvironmentalDamageRules(saved),mask,"exact current mask "+mask);
                    }
                }
            }
            try(var tape=ReplayInputTape.record(tmp.resolve("recorded.input"));var save=SavedWorldStart.open(root)){
                tape.tick(12345L);var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                factory.withReplaySeeds(tape);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                    owner.setGameRule("drowning_damage",0);owner.setGameRule("fire_damage",0);owner.setGameRule("fall_damage",0);
                    for(int saved=0;saved<8;saved++)eq(owner.stockEnvironmentalDamageRules(saved),saved,"recorded saved mask unchanged");
                    owner.setGameRule("drowning_damage",1);owner.setGameRule("fire_damage",1);owner.setGameRule("fall_damage",1);
                    for(int saved=0;saved<8;saved++)eq(owner.stockEnvironmentalDamageRules(saved),saved,"recorded saved mask unchanged");
                }
            }
            System.out.println("actual factory all 64 live current/saved environmental masks,16 recorded saved fallbacks unchanged");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
