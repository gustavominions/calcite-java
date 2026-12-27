package calcite;

import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Existing physical forced anchor through real ordinary and recorded factory decorators. */
public final class OnlineRegionPlacementGateTest {
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("online-region-placement");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        try{
            Path root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var file=root.resolve(StockTimedTicketFixture.key("minecraft:overworld"));Files.createDirectories(file.getParent());
            var row=StockTimedTicketFixture.row("minecraft:forced",31,new ChunkPos(0,0),null);
            var data=new CompoundTag(Map.of("tickets",new ListTag(10,List.of(row))));
            Files.write(file,AnvilCompression.GZIP.compress(calcite.wire.NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data))))));
            for(boolean recording:List.of(false,true)){
                try(var tape=ReplayInputTape.record(tmp.resolve(recording?"recorded.input":"normal.input"));var save=SavedWorldStart.open(root)){
                    var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                    if(recording){tape.tick(12345L);factory.withReplaySeeds(tape);}
                    try(var owner=factory.open(save)){
                        owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                        var place=owner.regionPlacement();
                        if(recording){
                            if(!place.equals(RegionScheduler.Placement.empty()))throw new AssertionError("recording topology changed");
                        }else if(!place.players().isEmpty()||!place.tickets().contains(new RegionLayout.Ticket(0,0,0,1)))
                            throw new AssertionError("existing physical forced anchor missing from ordinary factory: "+place);
                    }
                }
            }
            System.out.println("actual factory existing physical forced anchor reaches ordinary read-only placement, recorded factory remains empty");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
