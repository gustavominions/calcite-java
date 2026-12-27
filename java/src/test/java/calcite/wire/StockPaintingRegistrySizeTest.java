package calcite.wire;

import calcite.world.EnvironmentOracle;
import calcite.wire.NbtCodec.*;
import calcite.test.StandaloneSkip;
import java.nio.file.*;
import java.util.*;

/** The same local verified vanilla bundle and native synchronized registry export. */
public final class StockPaintingRegistrySizeTest {
    public static void main(String[] args)throws Exception{
        String assetsPath=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assetsPath==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(assetsPath);
        var sizes=EnvironmentOracle.open(assets.resolve("server-26.4.1.jar"),false).stockPaintingSizes();
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var nativeSizes=new LinkedHashMap<String,EnvironmentOracle.StockPaintingSize>();
        for(byte[] packet:registry.fullPackets()){
            var data=ConfigurationPackets.readRegistry(packet);
            if(!data.id().equals("minecraft:painting_variant"))continue;
            for(var entry:data.entries()){
                if(!(entry.data() instanceof CompoundTag m)||
                        !(m.children().get("width") instanceof IntTag width)||
                        !(m.children().get("height") instanceof IntTag height))throw new AssertionError("native registry painting dimensions");
                nativeSizes.put(entry.id(),new EnvironmentOracle.StockPaintingSize(width.value(),height.value()));
            }
        }
        if(sizes.size()!=51||new HashSet<>(sizes.values()).size()!=9||!sizes.equals(nativeSizes))throw new AssertionError("native verified variant sizes");
        var typed=registry.paintingDimensions();
        if(typed.size()!=51||sizes.entrySet().stream().anyMatch(e->{
            var p=typed.get(e.getKey());return p==null||p.width()!=e.getValue().width()||p.height()!=e.getValue().height();
        }))throw new AssertionError("actual production typed registry projection");
        System.out.println("all 51 verified local painting_variant dimensions equal the native synchronized NBT values, nine size pairs");
    }
}
