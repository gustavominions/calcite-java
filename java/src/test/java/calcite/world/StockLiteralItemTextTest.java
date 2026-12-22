package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.ItemLiteral;
import calcite.wire.ScalarItemStacks.ItemLore;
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

public final class StockLiteralItemTextTest {
    public static void main(String[] args) throws Exception {
        var registry = ScalarItemStacks.builtin();
        equal(6, registry.componentId(CUSTOM_NAME), "stock custom-label component ID");
        equal(11, registry.componentId(LORE), "stock lore component ID");
        int paper = StockItemData.id("minecraft:paper");
        var inputs = Map.of(
                "label", stack(paper, new Change(CUSTOM_NAME, new ItemLiteral("Hi"))),
                "empty-label", stack(paper, new Change(CUSTOM_NAME, new ItemLiteral(""))),
                "two-lines", stack(paper, new Change(LORE, new ItemLore(List.of("first", "segundo")))),
                "label-and-lore", stack(paper, new Change(CUSTOM_NAME, new ItemLiteral("Café")),
                        new Change(LORE, new ItemLore(List.of("linha 1", "")))),
                "remove-lore-default", stack(paper, new Change(LORE, null)),
                "elide-lore-default", stack(paper, new Change(LORE, ItemLore.EMPTY)));
        var fixtures = StockLiteralItemTextTest.class.getResourceAsStream("/calcite/world/stock-literal-item-text-native-26.4.1.tsv");
        var hex = HexFormat.of();
        int checked = 0;
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(fixtures), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                var f = line.split("\t", -1);
                var stack = Objects.requireNonNull(inputs.get(f[0]));
                var r = new PacketReader(hex.parseHex(f[1]));
                var decoded = StockItemData.fromClientboundStack(r);
                r.finish();
                equal(f[1], hex.formatHex(StockItemData.toClientboundStack(stack)), f[0] + " native wire bytes");
                equal(f[1], hex.formatHex(StockItemData.toClientboundStack(decoded)), f[0] + " wire round trip");
                equal(f[2], hex.formatHex(NbtCodec.writeNetwork(StockItemData.toSaved(stack))), f[0] + " canonical saved NBT");
                var hash = StockItemData.hashVisible(stack);
                equal(f[3], new TreeMap<>(hash.added()).toString(), f[0] + " native hashes");
                equal(f[4], new TreeSet<>(hash.removed()).toString(), f[0] + " native removed component IDs");
                equal(hash, StockItemData.hashVisible(decoded), f[0] + " decoded canonical hash");
                rejects(() -> registry.stockDisplayCodec().write(new PacketWriter(), stack), f[0] + " prior profile not broadened");
                rejects(() -> registry.writeCreative((short) 36, stack), f[0] + " text authority remains closed");
                checked++;
            }
        }
        equal(6, checked, "native vectors");
        rejects(() -> StockItemData.toClientboundStack(stack(paper, new Change(CUSTOM_NAME, new ItemLiteral("a".repeat(129))))),
                "stock plain label unit cap");
        rejects(() -> StockItemData.toClientboundStack(stack(paper, new Change(LORE, new ItemLore(Collections.nCopies(17, "a"))))),
                "stock lore list cap");
        var styled=ItemsStockOracle.run(Map.of("from","json","to","wire",
                "value","{\"id\":\"paper\",\"components\":{\"custom_name\":{\"text\":\"Hi\",\"bold\":true}}}"),List.of());
        equal(Map.of("empty",false),styled.output(),"passive styled label native result");
        equal("0191090100060a0800047465787400024869010004626f6c640100",
                HexFormat.of().formatHex(styled.data().getFirst()),"native passive styled label bytes");
        refuses("{\"translate\":\"item.minecraft.paper\"}");
        rejects(() -> registry.stockLiteralCodec().write(new PacketWriter(),
                stack(paper,new Change(CUSTOM_NAME,new ItemLiteral("Hi",List.of("more"))))),
                "prior literal codec must not accept siblings");
        refuses("{\"text\":\"Hi\",\"hover_event\":{\"action\":\"show_text\",\"value\":\"hidden\"}}");
        System.out.println("Stock literal item text: six native wire/NBT/hash vectors, bounded name and lore, complex text and creative paths closed.");
    }

    private static Stack stack(int id, Change... patch) { return new Stack(id, 1, List.of(patch)); }
    private static void refuses(String text) throws Exception {
        var input = "{\"id\":\"paper\",\"components\":{\"custom_name\":" + text + "}}";
        var r = ItemsStockOracle.run(Map.of("from", "json", "to", "wire", "value", input), List.of());
        if (r.unsupported() == null || !r.data().isEmpty()) throw new AssertionError("complex payload must not become a literal");
    }
    @FunctionalInterface private interface Probe { void run() throws Exception; }
    private static void rejects(Probe p, String why) throws Exception {
        try { p.run(); } catch (ProtocolException expected) { return; }
        throw new AssertionError(why);
    }
    private static void equal(Object want, Object got, String why) {
        if (!Objects.equals(want, got)) throw new AssertionError(why + ": expected " + want + ", got " + got);
    }
}
