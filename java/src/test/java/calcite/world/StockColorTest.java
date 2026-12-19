package calcite.world;

import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.DyeColor;
import calcite.wire.ScalarItemStacks.DyedColor;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class StockColorTest {
    private static final HexFormat HEX = HexFormat.of();
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();

    public static void main(String[] args) throws Exception {
        int count = 0;
        try (var fixture = Objects.requireNonNull(StockColorTest.class.getResourceAsStream("stock-color-native-26.4.1.tsv"))) {
            for (var row : new String(fixture.readAllBytes(), StandardCharsets.UTF_8).lines().toList()) {
                var f = row.split("\t", -1);
                if (f.length != 6) throw new AssertionError("bad stock color fixture");
                var name = f[0];
                var wire = List.of(HEX.parseHex(f[3]));
                var expected = (Map<?, ?>) JsonReader.parseDocument(f[5]);
                var hash = (Map<?, ?>) expected.get("hash");
                var additions = new TreeMap<String, Integer>();
                ((Map<?, ?>) hash.get("added")).forEach((key, value) -> additions.put((String) key, number(value)));
                var want = Map.of("empty", false, "hash", Map.of("item", hash.get("item"), "count", number(hash.get("count")),
                        "added", additions, "removed", hash.get("removed")));
                for (var source : List.of(f[1], "wire")) {
                    var data = source.equals("wire") ? wire : List.<byte[]>of();
                    payload(f[3], run(source, f[2], "wire", data), name);
                    payload(f[4], run(source, f[2], "nbt", data), name);
                    var actual = run(source, f[2], "hash", data);
                    equal(null, actual.unsupported(), name);
                    equal(want, actual.output(), name);
                    equal(List.of(), actual.data(), name);
                }
                var saved = new PacketReader(HEX.parseHex(f[4]));
                var tag = (CompoundTag) NbtCodec.readNetwork(saved, NbtCodec.DEFAULT_LIMITS);
                saved.finish();
                var restored = StockItemData.fromSaved(tag, true);
                equal(StockItemData.Read.DecodedStatus.OK, restored.status(), name);
                equal(f[4], HEX.formatHex(NbtCodec.writeNetwork(StockItemData.toSaved(restored.stack(), true))), name);
                count++;
            }
        }
        equal(13, count, "native stock color captures");
        equal(47, ITEMS.componentId(Component.DYE), "dye ID");
        equal(48, ITEMS.componentId(Component.DYED_COLOR), "dyed color ID");
        equal(76, ITEMS.componentId(Component.BASE_COLOR), "base color ID");
        for (var color : DyeColor.values()) {
            var dye = ITEMS.item(StockItemData.id("minecraft:" + color.saved() + "_dye"));
            equal(color, dye.defaults().get(Component.DYE), "pinned dye prototype");
        }
        var nbt = (CompoundTag) SnbtInspection.parse("{id:leather_helmet,components:{dyed_color:5b}}", false);
        equal(StockItemData.Read.DecodedStatus.UNSUPPORTED, StockItemData.fromSaved(nbt).status(), "ordinary saves unchanged");
        var detached = StockItemData.fromSaved(nbt, true).stack();
        equal(new DyedColor(5), detached.patch().getFirst().value(), "signed-color payload is a typed i32");
        rejects(() -> StockItemData.toSaved(detached));
        rejects(() -> ITEMS.stockBookCodec().write(new PacketWriter(), detached));
        rejects(() -> ITEMS.writeCreative((short) 0, detached));
        rejects(() -> StockItemData.fromClientboundStack(new PacketReader(HEX.parseHex("01c30801003000000005"))));
        var dye = run("json", "{\"id\":\"paper\",\"components\":{\"dye\":\"blue-ish\"}}", "wire", List.of());
        equal(Map.of("error", "Unknown element name: blue-ish missed input: {\"dye\":\"blue-ish\"}", "partial", true),
                dye.output(), "unknown dye is a typed native diagnostic");
        var outside = run("snbt", "{id:leather_helmet,components:{dyed_color:[0.2f,0.3f]}}", "wire", List.of());
        if (outside.unsupported() == null) throw new AssertionError("accepted wrong vector width");
        System.out.println("Stock colors: 13 exact Calx wire/NBT/hash captures; earlier views remain closed.");
    }

    private static ItemsStockOracle.Result run(String from, String value, String to, List<byte[]> input) throws Exception {
        return ItemsStockOracle.run(Map.of("from", from, "value", value, "to", to), input);
    }

    private static void payload(String want, ItemsStockOracle.Result got, String label) {
        equal(null, got.unsupported(), label);
        equal(Map.of("empty", false), got.output(), label);
        equal(1, got.data().size(), label);
        equal(want, HEX.formatHex(got.data().getFirst()), label);
    }

    private static int number(Object value) { return Integer.parseInt(((NumberToken) value).text()); }

    private interface Action { void run() throws Exception; }

    private static void rejects(Action action) throws Exception {
        try {
            action.run();
            throw new AssertionError("color accepted by an earlier codec");
        } catch (ProtocolException expected) {
        }
    }

    private static void equal(Object want, Object got, String label) {
        if (!Objects.equals(want, got)) throw new AssertionError(label + " expected " + want + ", got " + got);
    }
}
