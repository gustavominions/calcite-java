package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.DisplayProfile;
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
import java.util.UUID;
import static calcite.wire.ScalarItemStacks.Component.PROFILE;

public final class StockDisplayProfileTest {
    public static void main(String[] args) throws Exception {
        var registry = ScalarItemStacks.builtin();
        equal(73, registry.componentId(PROFILE), "stock item display profile component ID");
        int head = StockItemData.id("minecraft:player_head");
        var uuid = new UUID(0x0000000100000002L, 0x0000000300000004L);
        var cases = Map.of(
                "name-only", pile(head, "Fixture", null, false),
                "id-only", pile(head, null, uuid, false),
                "full", pile(head, "Fixture", uuid, true),
                "partial-both", pile(head, "Fixture", uuid, false),
                "sixteen-units", pile(head, "1234567890abcdef", null, false));
        var stream = StockDisplayProfileTest.class.getResourceAsStream("/calcite/world/stock-display-profile-native-26.4.1.tsv");
        var hex = HexFormat.of();
        int size = 0;
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                var f = line.split("\t", -1);
                var stack = Objects.requireNonNull(cases.get(f[0]));
                var r = new PacketReader(hex.parseHex(f[1]));
                var decoded = StockItemData.fromClientboundStack(r);
                r.finish();
                equal(f[1], hex.formatHex(StockItemData.toClientboundStack(stack)), f[0] + " native display profile wire form");
                equal(f[1], hex.formatHex(StockItemData.toClientboundStack(decoded)), f[0] + " full/partial discriminator remains intact");
                equal(f[2], hex.formatHex(NbtCodec.writeNetwork(StockItemData.toSaved(stack))), f[0] + " native display metadata NBT");
                var hash = StockItemData.hashVisible(stack);
                equal(f[3], new TreeMap<>(hash.added()).toString(), f[0] + " native hash");
                equal(f[4], new TreeSet<>(hash.removed()).toString(), f[0] + " native removed components");
                equal(hash, StockItemData.hashVisible(decoded), f[0] + " native round trip");
                rejects(() -> registry.stockContainerCodec().write(new PacketWriter(), stack), f[0] + " prior allowlist unchanged");
                rejects(() -> registry.writeCreative((short) 36, stack), f[0] + " display data is never authoritatively injected");
                size++;
            }
        }
        equal(5, size, "all synthetic native vectors");
        rejects(() -> StockItemData.toClientboundStack(pile(head, "LongerThan16Units", null, false)), "display name unit bound");
        rejects(() -> StockItemData.toClientboundStack(pile(head, "has space", null, false)), "stock display characters");
        refuses("{\"id\":\"player_head\",\"components\":{\"profile\":{\"name\":\"Fixture\",\"texture\":\"minecraft:sample\"}}}");
        refuses("{\"id\":\"player_head\",\"components\":{\"profile\":{\"name\":\"Fixture\",\"properties\":[{\"name\":\"marker\",\"value\":\"synthetic\"}]}}}");
        refuses("{\"id\":\"player_head\",\"components\":{\"profile\":{\"id\":[1,2,3,4294967296]}}}");
        System.out.println("Stock display profiles: five synthetic native wire/NBT/hash vectors, preserved full/partial form, no properties or skin endpoints.");
    }

    private static Stack pile(int id, String name, UUID uuid, boolean full) {
        return new Stack(id, 1, List.of(new Change(PROFILE, new DisplayProfile(name, uuid, full))));
    }
    private static void refuses(String input) throws Exception {
        var r = ItemsStockOracle.run(Map.of("from", "json", "to", "wire", "value", input), List.of());
        if (r.unsupported() == null || !r.data().isEmpty()) throw new AssertionError("unsupported payload must not be stripped into an accepted profile");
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
