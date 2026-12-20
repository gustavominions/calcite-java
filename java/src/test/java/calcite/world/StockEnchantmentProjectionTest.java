package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.EnchantmentValue;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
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

public final class StockEnchantmentProjectionTest {
    public static void main(String[] args) throws Exception {
        var registry = ScalarItemStacks.builtin();
        var enchant = StockEnchantmentRegistry.builtin();
        equal(43, enchant.size(), "stock enchantment registry size");
        equal(13, registry.componentId(ENCHANTMENTS), "normal enchantment type ID");
        equal(46, registry.componentId(STORED_ENCHANTMENTS), "stored enchantment type ID");
        equal(33, enchant.index("minecraft:sharpness"), "sharpness network ID");
        equal(23, enchant.index("minecraft:mending"), "mending network ID");
        int sword = StockItemData.id("minecraft:diamond_sword");
        var cases = Map.of(
                "damaged-sharpness", new Stack(sword, 1, List.of(new Change(DAMAGE, new NumberValue(30)),
                        new Change(ENCHANTMENTS, new EnchantmentValue(33, 2)))),
                "stored-mending", new Stack(StockItemData.id("minecraft:enchanted_book"), 1,
                        List.of(new Change(STORED_ENCHANTMENTS, new EnchantmentValue(23, 1)))),
                "maximum-level", new Stack(sword, 1, List.of(new Change(ENCHANTMENTS, new EnchantmentValue(33, 255)))),
                "remove-default", new Stack(sword, 1, List.of(new Change(ENCHANTMENTS, null))),
                "elide-default", new Stack(sword, 1, List.of(new Change(ENCHANTMENTS, EnchantmentValue.EMPTY))),
                "stored-explicit-empty", new Stack(StockItemData.id("minecraft:stone"), 1,
                        List.of(new Change(STORED_ENCHANTMENTS, EnchantmentValue.EMPTY))));
        var data = StockEnchantmentProjectionTest.class.getResourceAsStream("/calcite/world/stock-enchantment-items-native-26.4.1.tsv");
        int count = 0;
        var h = HexFormat.of();
        try (var read = new BufferedReader(new InputStreamReader(Objects.requireNonNull(data), StandardCharsets.UTF_8))) {
            for (String line; (line = read.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                var fields = line.split("\t", -1);
                var item = Objects.requireNonNull(cases.get(fields[0]));
                byte[] wire = h.parseHex(fields[1]);
                var r = new PacketReader(wire);
                var decoded = StockItemData.fromClientboundStack(r);
                r.finish();
                equal(fields[1], h.formatHex(StockItemData.toClientboundStack(item)), fields[0] + " official wire bytes");
                equal(fields[2], h.formatHex(NbtCodec.writeNetwork(StockItemData.toSaved(item))), fields[0] + " official named patch bytes");
                var hash = StockItemData.hashVisible(item);
                equal(fields[3], new TreeMap<>(hash.added()).toString(), fields[0] + " official added component hashes");
                equal(fields[4], new TreeSet<>(hash.removed()).toString(), fields[0] + " official removed components");
                equal(hash, StockItemData.hashVisible(decoded), fields[0] + " matched reconstruction");
                rejects(() -> registry.writeCreative((short) 36, item), fields[0] + " never enable creative edits");
                rejects(() -> registry.extendedClientboundCodec().write(new PacketWriter(), item),
                        fields[0] + " previous scalar-only codec remains closed");
                count++;
            }
        }
        equal(6, count, "official vectors");
        for (String component : List.of("enchantments", "stored_enchantments")) {
            var plain = metadata(component, "{\"sharpness\":2,\"unbreaking\":1}");
            var shorthand = metadata(component, "{\":sharpness\":2,\"minecraft:unbreaking\":1}");
            equal(null, plain.unsupported(), component + " allows multiple stock entries");
            equal(plain.output(), shorthand.output(), component + " canonical shorthand");
            var duplicate = metadata(component, "{\"sharpness\":2,\":sharpness\":1}");
            equal(null, duplicate.unsupported(), component + " duplicate is a codec error");
            equal(true, duplicate.output().get("partial"), component + " duplicate leaves a partial map");
            if (!duplicate.output().get("error").toString().startsWith("Duplicate entry for key: 'minecraft:sharpness'"))
                throw new AssertionError(component + " silently replaced a duplicate name");
            var invalid = metadata(component, "{\"w:missing\":0,\"unbreaking\":256}");
            if (!invalid.output().get("error").toString().startsWith("Value 256 outside of range [1:255]; "
                    + "Value 0 outside of range [1:255]; Failed to get element w:missing from registry minecraft:enchantment"))
                throw new AssertionError(component + " lost a registry or level error");
            var stored = ItemsStockOracle.run(Map.of("from", "json", "to", "nbt", "value",
                    "{\"id\":\"paper\",\"components\":{\"" + component
                            + "\":{\"mending\":2,\"efficiency\":4,\"sharpness\":1}}}"), List.of());
            var tag = (NbtCodec.CompoundTag) NbtCodec.readNetwork(
                    new PacketReader(stored.data().getFirst()), NbtCodec.DEFAULT_LIMITS);
            var components = (NbtCodec.CompoundTag) tag.children().get("components");
            var levels = (NbtCodec.CompoundTag) components.children().get("minecraft:" + component);
            equal(List.of("minecraft:sharpness", "minecraft:mending", "minecraft:efficiency"),
                    List.copyOf(levels.children().keySet()), component + " native saved map order");
        }
        rejects(() -> StockItemData.toClientboundStack(new Stack(sword, 1,
                List.of(new Change(ENCHANTMENTS, new EnchantmentValue(43, 1))))), "unknown stock enchantment ID");
        rejects(() -> StockItemData.toClientboundStack(new Stack(sword, 1,
                List.of(new Change(ENCHANTMENTS, new EnchantmentValue(33, 256))))), "stock enchantment level above codec range");
        System.out.println("Stock enchantments: six official wire/NBT/hash vectors with 43 registry keys; previous allowlists closed.");
    }

    private static ItemsStockOracle.Result metadata(String component, String entries) throws Exception {
        return ItemsStockOracle.run(Map.of("from", "json", "to", "hash", "value",
                "{\"id\":\"diamond_sword\",\"components\":{\"" + component + "\":" + entries + "}}"), List.of());
    }

    @FunctionalInterface private interface Probe { void run() throws Exception; }
    private static void rejects(Probe probe, String why) throws Exception {
        try { probe.run(); } catch (ProtocolException expected) { return; }
        throw new AssertionError(why);
    }
    private static void equal(Object want, Object got, String why) {
        if (!Objects.equals(want, got)) throw new AssertionError(why + ": expected " + want + ", got " + got);
    }
}
