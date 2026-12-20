package calcite.world;

import calcite.wire.ScalarItemStacks;
import calcite.wire.ProtocolException;
import calcite.wire.NbtCodec;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class StockBannerOptionsTest {
    public static void main(String[] args) throws Exception {
        var registry = ScalarItemStacks.builtin();
        var component = ScalarItemStacks.Component.PROVIDES_BANNER_PATTERNS;
        if (registry.componentId(component) != 68) throw new AssertionError("wrong stock banner pattern set ID");
        String value = "{id:paper,components:{provides_banner_patterns:['stripe_top','base','stripe_top']}}";
        var wire = from(value, "wire");
        var saved = from(value, "nbt");
        if (wire.unsupported() != null || saved.unsupported() != null) throw new AssertionError("unsupported banner options");
        var decoded = ItemsStockOracle.run(Map.of("from","wire","to","nbt"),wire.data());
        if (!Arrays.equals(saved.data().getFirst(), decoded.data().getFirst()))
            throw new AssertionError("banner option order or repeated entries changed");
        var normal = (NbtCodec.CompoundTag)SnbtInspection.parse(value, false);
        if (StockItemData.fromSavedPlay(normal).status() != StockItemData.Read.DecodedStatus.UNSUPPORTED)
            throw new AssertionError("banner options unexpectedly enabled for normal saved slots");
        var opt = (NbtCodec.CompoundTag)SnbtInspection.parse("{id:flower_banner_pattern,components:{provides_banner_patterns:'#pattern_item/flower'}}", false);
        var read = StockItemData.fromOracleFields(opt.children(), true);
        if (read.status() != StockItemData.Read.DecodedStatus.OK) throw new AssertionError("missing vanilla banner tag");
        try {
            registry.writeCreative((short)36, read.stack());
            throw new AssertionError("banner options unexpectedly enabled as creative input");
        } catch (ProtocolException expected) { }
        var same = from("{id:flower_banner_pattern}","wire");
        var canonical = from("{id:flower_banner_pattern,components:{provides_banner_patterns:'#pattern_item/flower'}}","wire");
        if (!Arrays.equals(same.data().getFirst(),canonical.data().getFirst()))
            throw new AssertionError("default banner pattern retained as explicit wire patch");
        if (from("{id:paper,components:{provides_banner_patterns:'#unknown'}}","wire").unsupported() == null)
            throw new AssertionError("unknown tag was silently projected");
    }

    private static ItemsStockOracle.Result from(String value, String to) throws Exception {
        return ItemsStockOracle.run(Map.of("from","snbt","to",to,"value",value), List.of());
    }
}
