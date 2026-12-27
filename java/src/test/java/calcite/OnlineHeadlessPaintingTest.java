package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.test.StandaloneSkip;
import java.nio.file.*;
import java.util.*;

public final class OnlineHeadlessPaintingTest {
    public static void main(String[] args)throws Exception{
        String assetsPath=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(assetsPath==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(assetsPath),temp=Files.createTempDirectory("online-headless-painting");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var sizes=EnvironmentOracle.open(assets.resolve("server-26.4.1.jar"),false).stockPaintingSizes();
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);StockProductionPaintingFixture.prepare(root,sizes);
            for(boolean cold:List.of(false,true))try(var save=SavedWorldStart.open(root)){
                var publications=new LiveBlockPublications();
                var factory=new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionHeadlessFrameFixture.allocator(),23456);
                    owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                    if(cold)StockProductionPaintingFixture.cold(owner,save,sizes);
                    else StockProductionPaintingFixture.exercise(owner,save,publications,sizes);
                }
            }
            // An authenticated export can be overlaid by another registry
            // selection; it must not authorize local stock geometry just
            // because the original file itself was verified.
            var changed=registry.withRegistryEntries(Map.of("minecraft:painting_variant",Map.of("minecraft:alban",
                    new calcite.wire.NbtCodec.CompoundTag(Map.of("width",new calcite.wire.NbtCodec.IntTag(2),
                            "height",new calcite.wire.NbtCodec.IntTag(1))))));
            Path mismatch=temp.resolve("mismatch");StockWorldInitializer.createFlat(mismatch,assets,43);
            StockProductionPaintingFixture.prepareMismatch(mismatch);
            try(var save=SavedWorldStart.open(mismatch)){
                var publications=new LiveBlockPublications();
                var factory=new OnlineWorldFactory(assets,changed,publications,(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionHeadlessFrameFixture.allocator(),23456);
                    owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("spawn_mobs",0);
                    StockProductionPaintingFixture.mismatch(owner,save,publications);
                }
            }
            System.out.println("actual changed synchronized painting registry refuses ordinary pinned geometry");
        }finally{try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
