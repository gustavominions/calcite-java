package calcite.game;

import calcite.game.InventoryMenu.Outcome;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayContainerPackets.Bounds;
import calcite.wire.PlayContainerPackets.HashedStack;
import calcite.wire.PlayContainerPackets.Header;
import calcite.wire.PlayContainerPackets.Input;
import calcite.wire.PlayContainerPackets.Predictions;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class PickupAllTest {
    private static final int[] OBSERVE = {0, 9, 20, 21, 22, 23, 24, 30, 36, 37, 38, 44, 45};
    private static final int STONE = 1, DIRT = 28, SNOW = 929;
    private static final Bounds BOUNDS = new Bounds(1686, 123);
    private static final Predictions EMPTY = new Predictions(Map.of(), HashedStack.EMPTY);

    public static void main(String[] args) throws Exception {
        nativeCases();
        permissions();
        predictionOrdering();
        System.out.println("Pickup-all: 22 official 26.4.1 InventoryMenu cases.");
    }

    private static void nativeCases() throws Exception {
        var fixture = PickupAllTest.class.getResourceAsStream("/calcite/game/pickup-all-native-26.4.1.tsv");
        int count = 0;
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(fixture), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var row = line.split("\t");
                var w = new Owner();
                for (String stack : row[1].split(",")) {
                    var pair = stack.split(":");
                    w.inv.setMenuSlot(Integer.parseInt(pair[0]), parse(pair[1]));
                }
                w.cursor = parse(row[2]);
                var m = new InventoryMenu<>(w, 0);
                var b = new PlayInventoryBinding<>(m, BOUNDS);
                m.initialize();
                equal(Outcome.CLICKED, click(b, m, Input.PICKUP_ALL, Integer.parseInt(row[3]), Integer.parseInt(row[4]), EMPTY),
                        row[0] + " outcome");
                List<String> after = new ArrayList<>();
                after.add(show(w.cursor));
                for (int n : OBSERVE) after.add(show(w.slot(n)));
                after.add(String.join(",", w.equips));
                equal(row[5], String.join(":", after), row[0]);
                count++;
            }
        }
        equal(22, count, "native fixture count");
    }

    private static void permissions() throws Exception {
        Owner w = new Owner();
        w.inv.setMenuSlot(20, parse("-2"));
        w.inv.setMenuSlot(21, parse("6"));
        w.inv.setMenuSlot(22, parse("2"));
        w.inv.setMenuSlot(23, parse("1"));
        w.inv.setMenuSlot(24, parse("1"));
        w.cursor = parse("61");
        w.noTake.add(20);
        w.noPlace.add(21);
        w.noPlace.add(22);
        w.noCollect.add(23);
        w.noTake.add(24);
        var m = new InventoryMenu<>(w, 0);
        var b = new PlayInventoryBinding<>(m, BOUNDS);
        m.initialize();
        equal(Outcome.CLICKED, click(b, m, Input.PICKUP_ALL, 20, 0, EMPTY),
                "occupied but unpickable target permits the double-click scan");
        equal(parse("-2"), w.slot(20), "unclickable source untouched");
        equal(parse("6"), w.slot(21), "nonmodifiable donor cannot be partially split into the cursor");
        equal(null, w.slot(22), "nonmodifiable donor can be taken whole");
        equal(parse("1"), w.slot(23), "owner's menu rule can disallow an otherwise matching donor");
        equal(parse("1"), w.slot(24), "donor pickup permission enforced");
        equal(parse("63"), w.cursor, "only permitted stack transferred");
    }

    private static void predictionOrdering() throws Exception {
        Owner w = new Owner();
        w.inv.setMenuSlot(20, parse("4"));
        w.inv.setMenuSlot(44, parse("64"));
        w.cursor = parse("57");
        var m = new InventoryMenu<>(w, 127);
        var b = new PlayInventoryBinding<>(m, BOUNDS);
        m.initialize();
        w.trace.clear();
        var matching = new Predictions(Map.of((short) 20, HashedStack.EMPTY, (short) 44, hash(parse("61"))), hash(parse("64")));
        equal(Outcome.CLICKED, click(b, m, Input.PICKUP_ALL, 25, 1, matching), "native-style matching predictions");
        equal(List.of("acted", "mark", "place:20:0", "carried:61", "take:20:4", "partial:44:61",
                "carried:64", "take:44:3", "listen:20:0", "listen:44:61"), w.trace,
                "low stack then full; raw partial shrink; listeners get final values without duplicate corrective frames");
        equal(128, m.state(), "matched collection keeps state ID");

        w.cursor = parse("1");
        w.trace.clear();
        var knownCursor = new Predictions(Map.of(), hash(parse("1")));
        click(b, m, Input.QUICK_CRAFT, -999, 0, knownCursor);
        click(b, m, Input.QUICK_CRAFT, 37, 1, knownCursor);
        equal(List.of(37), m.quickCraftSnapshot().selected(), "drag started");
        equal(Outcome.CLICKED, click(b, m, Input.PICKUP_ALL, 25, 0, knownCursor), "interrupting collection");
        equal(parse("1"), w.cursor, "first other action ends drag without collecting");
        equal(List.of(), m.quickCraftSnapshot().selected(), "drag ended");
    }

    private static Outcome click(PlayInventoryBinding<Stack> b, InventoryMenu<Stack> m, Input input, int slot,
                                 int button, Predictions predicts) throws Exception {
        Header h = new Header(0, m.state(), (short) slot, (byte) button, input.ordinal());
        return b.click(PlayContainerPackets.writeClick(h, predicts, BOUNDS));
    }

    private record Stack(int item, boolean named, int count) {}

    private static Stack parse(String value) {
        boolean named = value.endsWith("n"), snow = value.endsWith("s");
        int n = Integer.parseInt(named || snow ? value.substring(0, value.length() - 1) : value);
        return n == 0 ? null : new Stack(snow ? SNOW : n > 0 ? STONE : DIRT, named, Math.abs(n));
    }

    private static String show(Stack s) {
        if (s == null) return "0";
        return (s.item() == DIRT ? "-" : "") + s.count() + (s.named() ? "n" : s.item() == SNOW ? "s" : "");
    }

    private static HashedStack hash(Stack s) {
        return s == null ? HashedStack.EMPTY : new HashedStack(s.item(), s.count(),
                s.named() ? Map.of(6, 15676) : Map.of(), Set.of());
    }

    private static void equal(Object expected, Object got, String label) {
        if (!Objects.equals(expected, got)) throw new AssertionError(label + ": expected " + expected + ", got " + got);
    }

    private static final class Owner implements InventoryMenu.World<Stack> {
        final PlayerInventory<Stack> inv = new PlayerInventory<>();
        final List<String> equips = new ArrayList<>(), trace = new ArrayList<>();
        final Set<Integer> noTake = new HashSet<>(), noPlace = new HashSet<>(), noCollect = new HashSet<>();
        Stack cursor;
        @Override public boolean ready() { return true; }
        @Override public void acted() { trace.add("acted"); }
        @Override public Stack slot(int n) { return inv.menuSlot(n); }
        @Override public Stack carried() { return cursor; }
        @Override public void setSlot(int n, Stack s) {
            if (n == 45) equips.add(show(slot(n)) + ">" + show(s));
            trace.add("place:" + n + ":" + show(s));
            inv.setMenuSlot(n, s);
        }
        @Override public void putSwapSource(int n, Stack s) {
            trace.add("partial:" + n + ":" + show(s));
            inv.setMenuSlot(n, s);
        }
        @Override public void setCarried(Stack s) { trace.add("carried:" + show(s)); cursor = s; }
        @Override public Stack withCount(Stack s, int n) { return new Stack(s.item(), s.named(), n); }
        @Override public int count(Stack s) { return s.count(); }
        @Override public boolean sameStack(Stack a, Stack b) { return Objects.equals(a, b); }
        @Override public boolean sameComponents(Stack a, Stack b) { return a.item() == b.item() && a.named() == b.named(); }
        @Override public boolean mayPickup(int n) { return !noTake.contains(n); }
        @Override public boolean mayPlace(int n, Stack s) { return !noPlace.contains(n); }
        @Override public boolean mayCollectIntoCursor(int n, Stack cursor, Stack donor) { return !noCollect.contains(n); }
        @Override public int itemMaximum(Stack s) { return s.item() == SNOW ? 16 : 64; }
        @Override public int slotMaximum(int n, Stack s) { return itemMaximum(s); }
        @Override public HashedStack hashVisible(Stack s) { return hash(s); }
        @Override public void markCarried() { trace.add("mark"); }
        @Override public void taken(int n, Stack s) { trace.add("take:" + n + ":" + show(s)); }
        @Override public void inventoryChanged(int n, Stack s) { trace.add("listen:" + n + ":" + show(s)); }
        @Override public void sendFull(int state, List<Stack> slots, Stack s) { trace.add("full:" + state); }
        @Override public void sendSlot(int state, int n, Stack s) { trace.add("send:" + n); }
        @Override public void sendCursor(Stack cursor) { trace.add("cursor"); }
    }
}
