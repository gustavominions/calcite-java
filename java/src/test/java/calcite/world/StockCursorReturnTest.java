package calcite.world;

import calcite.game.PlayerInventory;
import calcite.game.PlayerInventory.Equipment;
import calcite.runtime.StockCursorReturn;
import calcite.wire.PlayStockInventoryReturns;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.ItemLiteral;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import static calcite.wire.ScalarItemStacks.Component.*;

public final class StockCursorReturnTest {
    public static void main(String[] args) throws Exception {
        var official = rows("native");
        var original = rows("calcite");
        var nativeInputs = rows("cases");
        equal(5, nativeInputs.size(), "all original cursor cases");
        equal(official.keySet(), original.keySet(), "same references");
        equal(nativeInputs.keySet(), original.keySet(), "all shared scenarios");
        var hex = HexFormat.of();
        for (var condition : nativeInputs.entrySet()) {
            var name = condition.getKey();
            var f = condition.getValue();
            int selected = Integer.parseInt(f[1]);
            var inv = new PlayerInventory<Stack>();
            for (String prior : f[2].split(",")) {
                var kv = prior.split("=", -1);
                inv.setSlot(Integer.parseInt(kv[0]), selected, stack(kv[1]));
            }
            var cursor = stack(f[3]);
            var planned = StockCursorReturn.plan(inv, selected, cursor).orElseThrow();
            var observations = new ArrayList<String>();
            var frames = new ArrayList<String>();
            for (var placed : planned.placements()) {
                observations.add(placed.slot() + "=" + placed.resultingStack().count());
                var update = new PlayStockInventoryReturns.Placed(placed.slot(), placed.resultingStack());
                var bytes = PlayStockInventoryReturns.write(update);
                frames.add(hex.formatHex(bytes));
                equal(update, PlayStockInventoryReturns.read(bytes), name + " native wire round trip");
            }
            equal(official.get(name)[1], String.join(",", observations), name + " exact official order and counts");
            equal(original.get(name)[1], String.join(",", observations), name + " exact original Calcite order and counts");
            equal(official.get(name)[2], String.join(",", frames), name + " exact native physical-slot bodies");
            require(planned.apply(inv, selected, cursor), name + " first authoritative owner commit");
            require(!planned.apply(inv, selected, cursor), name + " stale plan must not apply a second time");
            for (var placed : planned.placements()) {
                equal(placed.resultingStack(), inv.slot(placed.slot(), selected), name + " committed physical inventory");
            }
        }
        var tight = new PlayerInventory<Stack>();
        for (int slot = 0; slot < PlayerInventory.SLOTS; slot++) tight.setSlot(slot, 0, stack(slot == 5 ? "n63" : "x64"));
        var before = tight.snapshot(5);
        require(StockCursorReturn.plan(tight, 5, stack("n3")).isEmpty(), "drop-capable remainder is not supported here");
        equal(before, tight.snapshot(5), "capacity failure is atomic without partial insertion");
        var fresh = new PlayerInventory<Stack>();
        var stale = StockCursorReturn.plan(fresh, 0, stack("n3")).orElseThrow();
        fresh.setSlot(1, 0, stack("x1"));
        require(!stale.apply(fresh, 0, stack("n3")) && fresh.slot(0, 0) == null, "intervening owner change fences the whole plan");
        fresh.setWorn(Equipment.OFFHAND, stack("n1"));
        var ordinary = StockCursorReturn.plan(fresh, 0, stack("n3")).orElseThrow();
        require(ordinary.placements().size()==1 && ordinary.placements().getFirst().slot()==0
                        && ordinary.apply(fresh,0,stack("n3")),
                "ordinary return still plans only physical storage in the presence of offhand");
        equal(stack("n1"),fresh.worn(Equipment.OFFHAND),"ordinary return leaves offhand untouched");
        rejects(() -> PlayStockInventoryReturns.write(new PlayStockInventoryReturns.Placed(40, stack("n1"))),
                "offhand physical ID is outside ordinary return wire capability");
        System.out.println("Stock cursor return: five official/native differential cases, nine physical slot packet bytes and atomic no-drop boundaries.");
    }

    private static Map<String, String[]> rows(String name) throws Exception {
        var input = StockCursorReturnTest.class.getResourceAsStream("/calcite/world/stock-cursor-return-" + name + "-26.4.1.tsv");
        var out = new LinkedHashMap<String, String[]>();
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null;) {
                if (line.startsWith("#") || line.isBlank()) continue;
                var pieces = line.split("\t", -1);
                if (out.putIfAbsent(pieces[0], pieces) != null) throw new AssertionError("duplicate reference case");
            }
        }
        return out;
    }
    private static Stack stack(String row) {
        int count = Integer.parseInt(row.substring(1));
        char kind = row.charAt(0);
        if (kind == 'd') return new Stack(StockItemData.id("minecraft:diamond_sword"), count,
                java.util.List.of(new Change(DAMAGE, new NumberValue(13))));
        var patch = new ArrayList<Change>();
        patch.add(new Change(CUSTOM_NAME, new ItemLiteral(kind == 'x' ? "Other" : "Owner")));
        if (kind == 'p') patch.add(new Change(MAX_STACK_SIZE, new NumberValue(10)));
        return new Stack(StockItemData.id("minecraft:paper"), count, patch);
    }

    @FunctionalInterface private interface Probe { void run() throws Exception; }
    private static void rejects(Probe probe, String detail) throws Exception {
        try { probe.run(); } catch (ProtocolException expected) { return; }
        throw new AssertionError(detail);
    }
    private static void equal(Object expected, Object observed, String detail) {
        if (!Objects.equals(expected, observed)) throw new AssertionError(detail + ": expected " + expected + " got " + observed);
    }
    private static void require(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
