package calcite.game;

import calcite.game.InventoryMenu.ActionOutcome;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class InventoryThrowTest {
    private static final Bounds BOUNDS = new Bounds(1686, 123);
    private static final Predictions EMPTY = new Predictions(Map.of(), HashedStack.EMPTY);

    public static void main(String[] args) throws Exception {
        bothReferences();
        originalOwnerGuards();
        predictionsAndOrder();
        System.out.println("Inventory throw: 21 exact cases against original Calcite and official Minecraft 26.4.1.");
    }

    private static void bothReferences() throws Exception {
        Map<String, String> original = expected("inventory-throw-calcite.tsv");
        Map<String, String> vanilla = expected("inventory-throw-native-26.4.1.tsv");
        equal(vanilla, original, "natively matching references");
        int n = 0;
        try (var rows = resource("inventory-throw-inputs.tsv")) {
            for (String line; (line = rows.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var r = line.split("\t");
                var w = new Owner();
                w.inv.setMenuSlot(20, stack(r[4]));
                w.inv.setMenuSlot(36, stack(r[5]));
                w.inv.setMenuSlot(45, stack(r[6]));
                w.cursor = stack(r[7]);
                var menu = new InventoryMenu<>(w, 0);
                var binding = new PlayInventoryBinding<>(menu, BOUNDS);
                menu.initialize();
                Input action = switch (r[1]) {
                    case "T" -> Input.THROW;
                    case "P" -> Input.PICKUP;
                    case "M" -> Input.QUICK_MOVE;
                    default -> throw new AssertionError(r[1]);
                };
                equal(Outcome.CLICKED, click(binding, menu, action, Integer.parseInt(r[2]), Integer.parseInt(r[3]), EMPTY),
                        r[0] + " click outcome");
                String seen = String.join(":", show(w.cursor), show(w.slot(20)), show(w.slot(36)), show(w.slot(45)),
                        String.join(",", w.effects));
                equal(original.get(r[0]), seen, "actual reference state and effects/ " + r[0]);
                n++;
            }
        }
        equal(21, n, "shared input fixtures");
        equal(n, vanilla.size(), "native cases covered exactly");
        equal(n, original.size(), "Calcite cases covered exactly");
    }

    private static void originalOwnerGuards() throws Exception {
        var w = new Owner();
        w.inv.setMenuSlot(20, stack("5"));
        var menu = new InventoryMenu<>(w, 0);
        var binding = new PlayInventoryBinding<>(menu, BOUNDS);
        menu.initialize();
        w.trace.clear();
        w.fits = false;
        equal(Outcome.CLICKED, click(binding, menu, Input.THROW, 20, 1, EMPTY), "entity save-depth veto");
        equal(List.of("acted", "mark"), w.trace, "save-depth guard runs before all extraction or effects");
        equal(stack("5"), w.slot(20), "unsafe to save item remains in source");
        w.trace.clear();
        w.fits = true;
        w.allowTake = false;
        equal(Outcome.CLICKED, click(binding, menu, Input.THROW, 20, 0, EMPTY), "pickup denied");
        equal(List.of("acted", "mark"), w.trace, "disallowed pickup does not spawn a drop or shrink stack");
        w.allowTake = true;
        w.inv.setMenuSlot(1, stack("3"));
        w.trace.clear();
        equal(Outcome.UNSUPPORTED, click(binding, menu, Input.THROW, 1, 0, EMPTY), "special crafting slot delegated");
        equal(stack("3"), w.slot(1), "special slot unchanged on unsupported action");
        equal(List.of("acted", "mark", "special:THROW", "full:2"), w.trace, "known repair instead of predicting unsupported behavior");
    }

    private static void predictionsAndOrder() throws Exception {
        var w = new Owner();
        w.inv.setMenuSlot(45, stack("5n"));
        var menu = new InventoryMenu<>(w, 2);
        var binding = new PlayInventoryBinding<>(menu, BOUNDS);
        menu.initialize();
        w.trace.clear();
        w.cancel = true;
        equal(Outcome.CANCELLED, click(binding, menu, Input.THROW, 45, 0, EMPTY), "plugin cancelled before owner effects");
        equal(List.of("acted", "plugin", "full:4"), w.trace, "cancelled throw does not touch source");
        w.cancel = false;
        w.trace.clear();
        var falsePrediction = new Predictions(Map.of((short) 45, HashedStack.EMPTY), HashedStack.EMPTY);
        equal(Outcome.CLICKED, click(binding, menu, Input.THROW, 45, 0, falsePrediction), "server checks claimed empty slot");
        equal(List.of("acted", "mark", "partial:45:4n", "taken:45:1n", "throw:45:1n",
                "listen:45:4n", "slot:5:45:4n"), w.trace,
                "source split, onTake, drop and correction order, with no equip on partial");
        w.trace.clear();
        var exactWhole = new Predictions(Map.of((short) 45, HashedStack.EMPTY), HashedStack.EMPTY);
        equal(Outcome.CLICKED, click(binding, menu, Input.THROW, 45, 1, exactWhole), "matching entire stack prediction");
        equal(List.of("acted", "mark", "place:45:0", "taken:45:4n", "throw:45:4n", "listen:45:0"),
                w.trace, "full clear and drop without any redundant packet");
        equal(List.of("drop=1n", "offhand=4n>0", "drop=4n"), w.effects, "only a complete clear invokes equipment mutation");
        equal(5, menu.state(), "no state advancement for exact prediction");
    }

    private static BufferedReader resource(String path) {
        var stream = InventoryThrowTest.class.getResourceAsStream("/calcite/game/" + path);
        return new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream, path), StandardCharsets.UTF_8));
    }

    private static Map<String, String> expected(String path) throws Exception {
        var map = new LinkedHashMap<String, String>();
        try (var lines = resource(path)) {
            for (String line; (line = lines.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var fields = line.split("\t", 2);
                if (map.putIfAbsent(fields[0], fields[1]) != null) throw new AssertionError("duplicate " + fields[0]);
            }
        }
        return map;
    }

    private static Outcome click(PlayInventoryBinding<Stack> b, InventoryMenu<Stack> m, Input type, int slot, int button,
                                 Predictions p) throws Exception {
        return b.click(PlayContainerPackets.writeClick(new Header(0, m.state(), (short) slot, (byte) button, type.ordinal()),
                p, BOUNDS));
    }

    private record Stack(int item, boolean named, int count) {}
    private static Stack stack(String text) {
        boolean named = text.endsWith("n");
        int c = Integer.parseInt(named ? text.substring(0, text.length() - 1) : text);
        return c == 0 ? null : new Stack(c > 0 ? 1 : 28, named, Math.abs(c));
    }
    private static String show(Stack s) {
        return s == null ? "0" : (s.item() == 28 ? "-" : "") + s.count() + (s.named() ? "n" : "");
    }
    private static void equal(Object wanted, Object got, String context) {
        if (!Objects.equals(wanted, got)) throw new AssertionError(context + ": expected " + wanted + ", got " + got);
    }

    private static final class Owner implements InventoryMenu.World<Stack> {
        final PlayerInventory<Stack> inv = new PlayerInventory<>();
        final List<String> effects = new ArrayList<>(), trace = new ArrayList<>();
        Stack cursor;
        boolean fits = true, allowTake = true, cancel;
        @Override public boolean ready() { return true; }
        @Override public void acted() { trace.add("acted"); }
        @Override public Stack slot(int n) { return inv.menuSlot(n); }
        @Override public Stack carried() { return cursor; }
        @Override public void setSlot(int n, Stack s) {
            if (n == 45) effects.add("offhand=" + show(slot(n)) + ">" + show(s));
            trace.add("place:" + n + ":" + show(s));
            inv.setMenuSlot(n, s);
        }
        @Override public void putSwapSource(int n, Stack s) {
            trace.add("partial:" + n + ":" + show(s));
            inv.setMenuSlot(n, s);
        }
        @Override public void setCarried(Stack s) { cursor = s; }
        @Override public Stack withCount(Stack s, int n) { return new Stack(s.item(), s.named(), n); }
        @Override public int count(Stack s) { return s.count(); }
        @Override public boolean sameStack(Stack a, Stack b) { return Objects.equals(a, b); }
        @Override public boolean sameComponents(Stack a, Stack b) { return a.item() == b.item() && a.named() == b.named(); }
        @Override public boolean mayPickup(int n) { return allowTake; }
        @Override public boolean mayPlace(int n, Stack s) { return true; }
        @Override public int itemMaximum(Stack s) { return 64; }
        @Override public int slotMaximum(int n, Stack s) { return 64; }
        @Override public HashedStack hashVisible(Stack s) {
            return new HashedStack(s.item(), s.count(), s.named() ? Map.of(6, 410) : Map.of(), Set.of());
        }
        @Override public void markCarried() { trace.add("mark"); }
        @Override public boolean fitsItemEntity(Stack s) { return fits; }
        @Override public void taken(int n, Stack s) { trace.add("taken:" + n + ":" + show(s)); }
        @Override public void throwFromSlot(int n, Stack s) {
            trace.add("throw:" + n + ":" + show(s));
            effects.add("drop=" + show(s));
        }
        @Override public void throwFromCursor(Stack s) { effects.add("drop=" + show(s)); }
        @Override public boolean listensForClick() { return cancel; }
        @Override public boolean inventoryClickCancelled(Header h, List<Stack> slots) { trace.add("plugin"); return cancel; }
        @Override public ActionOutcome specialClick(Header h) { trace.add("special:" + h.input()); return ActionOutcome.UNSUPPORTED; }
        @Override public void inventoryChanged(int n, Stack s) { trace.add("listen:" + n + ":" + show(s)); }
        @Override public void sendFull(int state, List<Stack> slots, Stack cursor) { trace.add("full:" + state); }
        @Override public void sendSlot(int state, int n, Stack s) { trace.add("slot:" + state + ":" + n + ":" + show(s)); }
        @Override public void sendCursor(Stack c) { trace.add("cursor:" + show(c)); }
    }
}
