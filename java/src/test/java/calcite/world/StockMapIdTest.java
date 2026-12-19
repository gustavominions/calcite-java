package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class StockMapIdTest {
    private static final HexFormat HEX = HexFormat.of();

    public static void main(String[] args) throws Exception {
        check("snbt", "{id:filled_map,components:{map_id:5b}}", "minecraft:filled_map", 5, "01ee0901003105", 645064431);
        check("json", "{\"id\":\"paper\",\"components\":{\"map_id\":-1}}", "minecraft:paper", -1,
                "019109010031ffffffff0f", 932039068);
        check("snbt", "{id:filled_map,components:{map_id:0}}", "minecraft:filled_map", 0, "01ee0901003100", -2146075228);

        var absent = run("snbt", "{id:filled_map,components:{\"!map_id\":{}}}", "wire", List.of());
        equal("01ee090000", HEX.formatHex(absent.data().getFirst()));
        var invalid = run("json", "{\"id\":\"paper\",\"components\":{\"map_id\":\"4\"}}", "wire", List.of());
        equal(Map.of("partial", true, "error", "Not a number: \"4\" missed input: {\"map_id\":\"4\"}"), invalid.output());

        var saved = (CompoundTag) SnbtInspection.parse("{id:paper,components:{map_id:-1}}", false);
        equal(StockItemData.Read.DecodedStatus.UNSUPPORTED, StockItemData.fromSaved(saved).status());
        var stack = StockItemData.fromSaved(saved, true).stack();
        try {
            ScalarItemStacks.builtin().stockPresentationCodec().write(new PacketWriter(), stack);
            throw new AssertionError("stock map IDs must not widen the earlier codec");
        } catch (ProtocolException expected) {}
    }

    private static void check(String from, String value, String item, int id, String encoded, int hash) throws Exception {
        byte[] wire = HEX.parseHex(encoded);
        for (String source : List.of(from, "wire")) {
            var data = source.equals("wire") ? List.of(wire) : List.<byte[]>of();
            var bytes = run(source, value, "wire", data);
            equal(Map.of("empty", false), bytes.output());
            if (!Arrays.equals(wire, bytes.data().getFirst())) throw new AssertionError("map ID wire mismatch");
            equal(Map.of("empty", false, "hash", Map.of("item", item, "count", 1,
                            "added", Map.of("minecraft:map_id", hash), "removed", List.of())),
                    run(source, value, "hash", data).output());
            var input = new PacketReader(run(source, value, "nbt", data).data().getFirst());
            var saved = (CompoundTag) NbtCodec.readNetwork(input, NbtCodec.DEFAULT_LIMITS);
            input.finish();
            equal(Map.of("minecraft:map_id", new IntTag(id)), ((CompoundTag) saved.children().get("components")).children());
            var restored = StockItemData.fromSaved(saved, true);
            equal(StockItemData.Read.DecodedStatus.OK, restored.status());
            equal(encoded, HEX.formatHex(StockItemData.toClientboundStack(restored.stack(), true)));
        }
    }

    private static ItemsStockOracle.Result run(String from, String value, String to, List<byte[]> data) throws Exception {
        var result = ItemsStockOracle.run(Map.of("from", from, "value", value, "to", to), data);
        equal(null, result.unsupported());
        return result;
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
