package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.ContainerValue;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import static calcite.wire.ScalarItemStacks.Component.*;

public final class StockContainerProjectionTest {
    public static void main(String[] args) throws Exception {
        var registry = ScalarItemStacks.builtin();
        equal(78, registry.componentId(CONTAINER), "stock container type ID");
        int box = StockItemData.id("minecraft:shulker_box");
        int pearl = StockItemData.id("minecraft:ender_pearl");
        int stone = StockItemData.id("minecraft:stone");
        int sword = StockItemData.id("minecraft:diamond_sword");
        var cases = Map.of(
                "ordinary-container", slot(box, 1, Map.of(0, item(stone, 64))),
                "sparse", slot(box, 4, Map.of(1, item(pearl, 4), 3, item(sword, 2))),
                "template-patched", slot(box, 1, Map.of(0, new Stack(sword, 1, List.of(new Change(DAMAGE, new NumberValue(30)))))),
                "nested", slot(box, 2, Map.of(1, slot(box, 1, Map.of(0, item(stone, 7))))),
                "remove-default", new Stack(box, 1, List.of(new Change(CONTAINER, null))),
                "elide-default", slot(box, 0, Map.of()),
                "explicit-empty", slot(stone, 0, Map.of()),
                "trailing-empty-slots", slot(box, 3, Map.of(0, item(stone, 1))));
        var stream = StockContainerProjectionTest.class.getResourceAsStream("/calcite/world/stock-container-items-native-26.4.1.tsv");
        var hex = HexFormat.of();
        int casesChecked = 0;
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                var f = line.split("\t", -1);
                var stack = Objects.requireNonNull(cases.get(f[0]));
                var r = new PacketReader(hex.parseHex(f[1]));
                var decoded = StockItemData.fromClientboundStack(r);
                r.finish();
                equal(f[1], hex.formatHex(StockItemData.toClientboundStack(stack)), f[0] + " native optional template lanes");
                equal(f[1], hex.formatHex(StockItemData.toClientboundStack(decoded)), f[0] + " native wire rebuild");
                equal(f[2], hex.formatHex(NbtCodec.writeNetwork(StockItemData.toSaved(stack))), f[0] + " native sparse saved slots");
                var hash = StockItemData.hashVisible(stack);
                equal(f[3], new TreeMap<>(hash.added()).toString(), f[0] + " native hash");
                equal(f[4], new TreeSet<>(hash.removed()).toString(), f[0] + " native removed components");
                equal(hash, StockItemData.hashVisible(decoded), f[0] + " exact decoded canonical hash");
                rejects(() -> registry.stockBundleCodec().write(new PacketWriter(), stack), f[0] + " earlier profile unchanged");
                rejects(() -> registry.writeCreative((short) 36, stack), f[0] + " container cannot enter creative slot");
                casesChecked++;
            }
        }
        equal(8, casesChecked, "all native cases");
        var reordered = ItemsStockOracle.run(Map.of("from", "json", "to", "wire", "value",
                "{\"id\":\"shulker_box\",\"components\":{\"container\":[{\"slot\":3,\"item\":{\"id\":\"diamond_sword\",\"count\":2}},"
                        + "{\"slot\":1,\"item\":{\"id\":\"stone\"}},{\"slot\":1,\"item\":{\"id\":\"ender_pearl\",\"count\":4}}]}}"), List.of());
        equal(hex.formatHex(StockItemData.toClientboundStack(cases.get("sparse"))), hex.formatHex(reordered.data().getFirst()),
                "slot order canonicalizes and last duplicate wins");
        rejects(() -> StockItemData.toClientboundStack(slot(box, 1, Map.of(0, slot(box, 1, Map.of(0, slot(box, 1, Map.of(0, item(stone, 1)))))))),
                "shared stock tree depth");
        var unsupported = ItemsStockOracle.run(Map.of("from", "json", "to", "hash", "value",
                "{\"id\":\"shulker_box\",\"components\":{\"container\":[{\"slot\":256,\"item\":{\"id\":\"stone\"}}]}}"), List.of());
        // Native's newer detached probe classifies this as a precise
        // partial diagnostic with no output bytes, not an unimplemented case.
        StockNestedItemDiagnosticsTest.requireExact("container-slot",unsupported);
        System.out.println("Stock containers: eight native wire/NBT/hash vectors, sparse and trailing holes, previous profiles closed.");
    }

    private static Stack slot(int id, int width, Map<Integer, Stack> occupied) {
        return new Stack(id, 1, List.of(new Change(CONTAINER, new ContainerValue(width, occupied))));
    }
    private static Stack item(int id, int count) { return new Stack(id, count, List.of()); }
    @FunctionalInterface private interface Probe { void run() throws Exception; }
    private static void rejects(Probe p, String why) throws Exception {
        try { p.run(); } catch (ProtocolException expected) { return; }
        throw new AssertionError(why);
    }
    private static void equal(Object want, Object got, String why) {
        if (!Objects.equals(want, got)) throw new AssertionError(why + ": expected " + want + ", got " + got);
    }
}
