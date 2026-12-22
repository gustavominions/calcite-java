package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PlayContainerPackets.HashedStack;
import calcite.wire.ScalarItemStacks.*;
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

public final class StockItemDataTest {
    public static void main(String[] args) throws Exception {
        int sword = StockItemData.id("minecraft:diamond_sword");
        int stone = StockItemData.id("minecraft:stone");
        var mixed = new Stack(sword, 1, List.of(new Change(GLINT_OVERRIDE, new FlagValue(false)),
                new Change(MAX_DAMAGE, new NumberValue(200)), new Change(MAX_STACK_SIZE, null),
                new Change(UNBREAKABLE, UnitValue.INSTANCE), new Change(WAXED, UnitValue.INSTANCE),
                new Change(DAMAGE, new NumberValue(199)), new Change(REPAIR_COST, new NumberValue(10))));
        var full = new Stack(stone, 99, List.of(new Change(GLINT_OVERRIDE, new FlagValue(true)),
                new Change(MAX_STACK_SIZE, new NumberValue(99)), new Change(DAMAGE, null)));
        var plain = new Stack(sword, 1, List.of());
        var cases = Map.of("mixed", mixed, "stack", full, "plain", plain);
        var vector = StockItemDataTest.class.getResourceAsStream("/calcite/world/stock-item-hash-vectors-26.4.1.tsv");
        int vectors = 0;
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(vector), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                String[] row = line.split("\t", -1);
                equal(5, row.length, "official hash shape");
                HashedStack hash = StockItemData.hashVisible(cases.get(row[0]));
                equal(row[1], hash.item().toString(), row[0] + " item ID");
                equal(row[2], Integer.toString(hash.count()), row[0] + " count");
                equal(row[3], new TreeMap<>(hash.added()).toString(), row[0] + " canonical CRC32C");
                equal(row[4], new TreeSet<>(hash.removed()).toString(), row[0] + " canonical removes");
                vectors++;
            }
        }
        equal(3, vectors, "unique native inventory predictions");
        equal(HashedStack.EMPTY, StockItemData.hashVisible(null), "empty has no item or hashes");

        // Round trip using network NBT and mounted saved data, not hashes echoed from a client.
        var saved = StockItemData.toSaved(mixed);
        var decoded = StockItemData.fromSaved((CompoundTag) NbtCodec.readNetwork(NbtCodec.writeNetwork(saved)));
        equal(StockItemData.Read.DecodedStatus.OK, decoded.status(), "saved stock item shape");
        equal(StockItemData.hashVisible(mixed), StockItemData.hashVisible(decoded.stack()), "trusted saved/wire hash agreement");
        var canonical = ItemsStockOracle.run(Map.of("from", "json", "to", "wire",
                "value", "{\"id\":\"stone\",\"count\":2.5,\"components\":{\"max_stack_size\":10}}"), List.of());
        equal(Map.of("empty", false), canonical.output(), "stock JSON representation");
        equal("02010100010a", HexFormat.of().formatHex(canonical.data().getFirst()), "canonical stock bytes");
        var refusal = ItemsStockOracle.run(Map.of("from", "snbt", "to", "wire",
                "value", "{id:stone,components:{creative_slot_lock:{}}}"), List.of());
        equal(Map.of("error","'minecraft:creative_slot_lock' is not a persistent component; 'minecraft:creative_slot_lock' is not a persistent component missed input: {creative_slot_lock:{}}",
                "partial",true),refusal.output(),"native saved wire-only component rejection");
        equal(List.of(),refusal.data(),"invalid persistent component produces no item bytes");
        var unknown = ItemsStockOracle.run(Map.of("from", "json", "value", "{\"id\":\"stone\"}"), List.of());
        if (unknown.unsupported() == null) throw new AssertionError("no implicit output format");
        System.out.println("Stock item persistence: 3 official prediction hashes, bounded saved round trip and opt-in oracle semantics.");
    }

    private static void equal(Object want, Object got, String why) {
        if (!Objects.equals(want, got)) throw new AssertionError(why + ": expected " + want + ", got " + got);
    }
}
