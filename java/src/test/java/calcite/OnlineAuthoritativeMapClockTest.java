package calcite;

import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** The real factory's signed game-time receipt, without substituting wall time or a replay gate. */
public final class OnlineAuthoritativeMapClockTest {
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),temp=Files.createTempDirectory("online-signed-map-clock");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            for(boolean recording:List.of(false,true)){
                StockNetherMapClockTcpTest.savedTime(root,-1);
                try(var tape=ReplayInputTape.record(temp.resolve(recording?"recorded.input":"normal.input"));var save=SavedWorldStart.open(root)){
                    var normal=new AtomicBoolean(false);var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},normal::get,true,false,dim->501L);
                    if(recording){tape.tick(12345L);factory.withReplaySeeds(tape);}
                    try(var owner=factory.open(save)){
                        owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                        eq(owner.gameTime(),-1L,"actual signed game time");
                        eq(owner.authoritativeGameTime(),recording?OptionalLong.empty():OptionalLong.of(-1),"stock history signed receipt vs recorded refusal");
                        if(!recording){
                            owner.tick();eq(owner.authoritativeGameTime(),OptionalLong.of(-1),"frozen game-time receipt");
                            normal.set(true);owner.tick();eq(owner.authoritativeGameTime(),OptionalLong.of(0),"one ordinary game tick");
                        }
                    }
                }
            }
            System.out.println("actual stock factory signed game time -1 retained, frozen turn does not advance, one normal turn reaches0, recorded factory remains without map-time authority");
        }finally{try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
