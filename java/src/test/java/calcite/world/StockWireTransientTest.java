package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class StockWireTransientTest {
    public static void main(String[] args) throws Exception {
        var registry = ScalarItemStacks.builtin();
        for (var type : List.of(ScalarItemStacks.Component.MAP_POST_PROCESSING,
                                ScalarItemStacks.Component.ADDITIONAL_TRADE_COST)) {
            int id = registry.componentId(type);
            var body = new PacketWriter().varInt(1).varInt(StockItemData.id("minecraft:stone")).varInt(1).varInt(0)
                    .varInt(id).varInt(type == ScalarItemStacks.Component.MAP_POST_PROCESSING ? 1 : -9).toByteArray();
            var wire = probe(body,"wire");
            if (wire.unsupported()!=null || !Arrays.equals(body,wire.data().getFirst()))
                throw new AssertionError("no transient wire round trip");
            var nbt = probe(body,"nbt");
            var root = (NbtCodec.CompoundTag)NbtCodec.readNetwork(new PacketReader(nbt.data().getFirst()),NbtCodec.DEFAULT_LIMITS);
            if (!root.children().get("components").equals(new NbtCodec.CompoundTag(Map.of())))
                throw new AssertionError("transient entry saved to NBT");
            var hash = (Map<?,?>)probe(body,"hash").output().get("hash");
            if (!((Map<?,?>)hash.get("added")).equals(Map.of(type.key(),
                    "error: Component of type " + type.key() + " is not encodable")))
                throw new AssertionError("transient entry became an ordinary hash");
            try {
                StockItemData.fromClientboundStack(new PacketReader(body));
                throw new AssertionError("ordinary stack reader accepted a transient payload");
            } catch (ProtocolException expected) { }
            var item = ItemsStockOracle.run(Map.of("from","snbt","to","wire","value",
                    "{id:stone,components:{'" + type.key() + "':0}}"),List.of());
            if (item.output().get("error")==null || !item.data().isEmpty())
                throw new AssertionError("transient field admitted as persistent document");
        }
        var map = ScalarItemStacks.Component.MAP_POST_PROCESSING;
        int type = registry.componentId(map);
        var nested = new PacketWriter().varInt(1).varInt(StockItemData.id("minecraft:paper")).varInt(1).varInt(0)
                .varInt(registry.componentId(ScalarItemStacks.Component.USE_REMAINDER))
                .varInt(StockItemData.id("minecraft:stone")).varInt(1).varInt(1).varInt(0).varInt(type).varInt(1);
        if (probe(nested.toByteArray(),"wire").unsupported()==null) throw new AssertionError("nested wire input widened");
    }

    private static ItemsStockOracle.Result probe(byte[] body,String to) throws Exception {
        return ItemsStockOracle.run(Map.of("from","wire","to",to),List.of(body));
    }
}
