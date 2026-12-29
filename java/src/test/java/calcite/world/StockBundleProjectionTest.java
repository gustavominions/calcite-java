package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.BundleValue;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import static calcite.wire.ScalarItemStacks.Component.*;

public final class StockBundleProjectionTest {
    public static void main(String[] args) throws Exception {
        var registry = ScalarItemStacks.builtin();
        equal(53, registry.componentId(BUNDLE_CONTENTS), "stock bundle type ID");
        int bundle = StockItemData.id("minecraft:bundle");
        int pearl = StockItemData.id("minecraft:ender_pearl");
        int stone = StockItemData.id("minecraft:stone");
        int sword = StockItemData.id("minecraft:diamond_sword");
        var cases = Map.of(
                "ordinary-full", bundle(bundle, item(stone, 32), item(pearl, 8)),
                "ordinary-overweight", bundle(bundle, item(stone, 64), item(pearl, 16)),
                "nested", bundle(bundle, bundle(bundle, item(stone, 4)), item(stone, 1)),
                "template-patched", bundle(bundle, new Stack(sword, 1, List.of(new Change(DAMAGE, new NumberValue(30)))), item(pearl, 1)),
                "remove-default", new Stack(bundle, 1, List.of(new Change(BUNDLE_CONTENTS, null))),
                "elide-default", bundle(bundle),
                "explicit-empty", new Stack(stone, 1, List.of(new Change(BUNDLE_CONTENTS, BundleValue.EMPTY))));
        var stream = StockBundleProjectionTest.class.getResourceAsStream("/calcite/world/stock-bundle-items-native-26.4.1.tsv");
        var hex = HexFormat.of();
        int casesChecked = 0;
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                var field = line.split("\t", -1);
                var stack = Objects.requireNonNull(cases.get(field[0]));
                var r = new PacketReader(hex.parseHex(field[1]));
                var decoded = StockItemData.fromClientboundStack(r);
                r.finish();
                equal(field[1], hex.formatHex(StockItemData.toClientboundStack(stack)), field[0] + " native item/template order");
                equal(field[2], hex.formatHex(NbtCodec.writeNetwork(StockItemData.toSaved(stack))), field[0] + " native saved template shape");
                var hash = StockItemData.hashVisible(stack);
                equal(field[3], new TreeMap<>(hash.added()).toString(), field[0] + " native hash");
                equal(field[4], new TreeSet<>(hash.removed()).toString(), field[0] + " native removed components");
                equal(hash, StockItemData.hashVisible(decoded), field[0] + " decoded canonical hash");
                rejects(() -> registry.stockEnchantmentCodec().write(new PacketWriter(), stack), field[0] + " earlier profile unchanged");
                rejects(() -> registry.writeCreative((short) 36, stack), field[0] + " bundle cannot enter creative slot");
                casesChecked++;
            }
        }
        equal(7, casesChecked, "all official cases");
        rejects(() -> StockItemData.toClientboundStack(bundle(bundle, bundle(bundle, bundle(bundle, item(stone, 1))))),
                "deeper than two nested templates");
        var manyChildren = bundle(bundle, Collections.nCopies(16, item(stone, 1)).toArray(Stack[]::new));
        rejects(() -> StockItemData.toClientboundStack(bundle(bundle, Collections.nCopies(16, manyChildren).toArray(Stack[]::new))),
                "non-amplifiable global tree budget");
        var outside = ItemsStockOracle.run(Map.of("from", "json", "to", "nbt", "value",
                "{\"id\":\"bundle\",\"components\":{\"bundle_contents\":[{\"id\":\"stone\",\"components\":{\"creative_slot_lock\":{}}}]}}"), List.of());
        // Require the exact native nonpersistent-child error; a lossy
        // success or any projected bytes are still a test failure.
        StockNestedItemDiagnosticsTest.requireExact("bundle-transient",outside);
        System.out.println("Stock bundles: seven native wire/NBT/hash vectors, bounded template tree, unsupported and creative paths closed.");
    }

    private static Stack bundle(int id, Stack... contents) {
        return new Stack(id, 1, List.of(new Change(BUNDLE_CONTENTS, new BundleValue(List.of(contents)))));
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
