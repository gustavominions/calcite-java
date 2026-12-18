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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class QuickCraftTest {
    private static final Bounds BOUNDS = new Bounds(1686, 123);
    private static final Predictions EMPTY = new Predictions(Map.of(), HashedStack.EMPTY);

    public static void main(String[] args) throws Exception {
        checkNative();
        pluginCancellationAndPredictions();
        System.out.println("Quick craft: 19 official 26.4.1 InventoryMenu sequences, 85 checkpoints.");
    }

    private static void checkNative() throws Exception {
        var resource = QuickCraftTest.class.getResourceAsStream("/calcite/game/quickcraft-native-26.4.1.tsv");
        int scenarios = 0, checkpoints = 0;
        try (var input = new BufferedReader(new InputStreamReader(Objects.requireNonNull(resource), StandardCharsets.UTF_8))) {
            for (String line; (line = input.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var columns = line.split("\t");
                Owner w = new Owner(Boolean.parseBoolean(columns[1]));
                w.cursor = stack(Integer.parseInt(columns[2]));
                var starts = columns[3].split(",");
                for (int i = 0; i < starts.length; i++) w.setSlot(36 + i, stack(Integer.parseInt(starts[i])));
                var menu = new InventoryMenu<>(w, 0);
                var entry = new PlayInventoryBinding<>(menu, BOUNDS);
                menu.initialize();
                var actions = columns[4].split(",");
                var expected = columns[5].split(",");
                equal(actions.length, expected.length, columns[0] + " recorded step count");
                for (int i = 0; i < actions.length; i++) {
                    var a = actions[i].split(":");
                    Outcome result = Outcome.CLICKED;
                    switch (a[0]) {
                        case "s" -> w.setSlot(Integer.parseInt(a[1]), stack(Integer.parseInt(a[2])));
                        case "c" -> w.setCarried(stack(Integer.parseInt(a[1])));
                        case "q", "p" -> result = click(entry, menu, a[0].equals("q") ? Input.QUICK_CRAFT : Input.PICKUP,
                                Integer.parseInt(a[1]), Integer.parseInt(a[2]), EMPTY);
                        default -> throw new AssertionError(a[0]);
                    }
                    if (result != Outcome.CLICKED && result != Outcome.THREW) {
                        throw new AssertionError("Unexpected case outcome " + result);
                    }
                    equal(expected[i], snapshot(w, menu, result), columns[0] + " step " + i + ": " + actions[i]);
                    checkpoints++;
                }
                scenarios++;
            }
        }
        equal(19, scenarios, "fixture scenarios");
        equal(85, checkpoints, "fixture checkpoint count");
    }

    private static void pluginCancellationAndPredictions() throws Exception {
        Owner w = new Owner(false);
        w.cursor = stack(7);
        var menu = new InventoryMenu<>(w, 0);
        var binding = new PlayInventoryBinding<>(menu, BOUNDS);
        menu.initialize();
        var sameCursor = new Predictions(Map.of(), hash(w.cursor));
        click(binding, menu, Input.QUICK_CRAFT, 0, -999, sameCursor);
        click(binding, menu, Input.QUICK_CRAFT, 1, 36, sameCursor);
        equal(List.of(36), menu.quickCraftSnapshot().selected(), "prepared selection");
        w.cancel = true;
        equal(Outcome.CANCELLED, click(binding, menu, Input.QUICK_CRAFT, 1, 37, sameCursor), "cancelled while dragging");
        equal(List.of(), menu.quickCraftSnapshot().selected(), "owner plugin guard resets drag");
        w.cancel = false;
        click(binding, menu, Input.QUICK_CRAFT, 2, -999, sameCursor);
        equal(stack(7), w.cursor, "old commit after plugin cancel cannot mutate inventory");
        click(binding, menu, Input.QUICK_CRAFT, 0, -999, sameCursor);
        click(binding, menu, Input.QUICK_CRAFT, 1, 36, sameCursor);
        click(binding, menu, Input.QUICK_CRAFT, 1, 37, sameCursor);
        w.sent.clear();
        int state = menu.state();
        var commit = new Predictions(Map.of((short) 36, hash(stack(3)), (short) 37, hash(stack(3))), hash(stack(1)));
        equal(Outcome.CLICKED, click(binding, menu, Input.QUICK_CRAFT, 2, -999, commit), "known native allocation predictions");
        equal(List.of(), w.sent, "matches two client slots and cursor without corrective packets");
        equal(state, menu.state(), "no unnecessary state Id advancement for matching drag");
    }

    private static Outcome click(PlayInventoryBinding<Stack> entry, InventoryMenu<Stack> menu, Input type,
                                 int button, int slot, Predictions predictions) throws Exception {
        var header = new Header(0, menu.state(), (short) slot, (byte) button, type.ordinal());
        return entry.click(PlayContainerPackets.writeClick(header, predictions, BOUNDS));
    }

    private static String snapshot(Owner w, InventoryMenu<Stack> menu, Outcome result) {
        var q = menu.quickCraftSnapshot();
        return (result == Outcome.THREW ? "x" : "ok") + ":" + show(w.cursor) + ":" + show(w.slot(36))
                + ":" + show(w.slot(37)) + ":" + show(w.slot(38)) + ":" + show(w.slot(39))
                + ":" + q.status() + ":" + q.type() + ":" + q.selected().size();
    }

    private record Stack(int item, int count) {}
    private static Stack stack(int n) { return n == 0 ? null : new Stack(n > 0 ? 1 : 28, Math.abs(n)); }
    private static int show(Stack s) { return s == null ? 0 : s.item() == 1 ? s.count() : -s.count(); }
    private static HashedStack hash(Stack s) {
        return s == null ? HashedStack.EMPTY : new HashedStack(s.item(), s.count(), Map.of(), Set.of());
    }

    private static void equal(Object wanted, Object got, String what) {
        if (!Objects.equals(wanted, got)) throw new AssertionError(what + ": expected " + wanted + ", got " + got);
    }

    private static final class Owner implements InventoryMenu.World<Stack> {
        final boolean creative;
        final PlayerInventory<Stack> inventory = new PlayerInventory<>();
        final List<String> sent = new ArrayList<>();
        Stack cursor;
        boolean cancel;

        Owner(boolean creative) { this.creative = creative; }
        @Override public boolean infiniteMaterials() { return creative; }
        @Override public boolean ready() { return true; }
        @Override public void acted() {}
        @Override public Stack slot(int n) { return inventory.menuSlot(n); }
        @Override public Stack carried() { return cursor; }
        @Override public void setSlot(int n, Stack stack) { inventory.setMenuSlot(n, stack); }
        @Override public void setCarried(Stack stack) { cursor = stack; }
        @Override public Stack withCount(Stack s, int count) { return new Stack(s.item(), count); }
        @Override public int count(Stack s) { return s.count(); }
        @Override public boolean sameStack(Stack a, Stack b) { return Objects.equals(a, b); }
        @Override public boolean sameComponents(Stack a, Stack b) { return a.item() == b.item(); }
        @Override public boolean mayPickup(int n) { return true; }
        @Override public boolean mayPlace(int n, Stack stack) { return true; }
        @Override public int itemMaximum(Stack stack) { return 64; }
        @Override public int slotMaximum(int n, Stack stack) { return 64; }
        @Override public HashedStack hashVisible(Stack s) { return hash(s); }
        @Override public void sendFull(int state, List<Stack> slots, Stack cursor) { sent.add("full"); }
        @Override public void sendSlot(int state, int n, Stack stack) { sent.add("slot:" + n); }
        @Override public void sendCursor(Stack cursor) { sent.add("cursor"); }
        @Override public boolean listensForClick() { return cancel; }
        @Override public boolean inventoryClickCancelled(Header h, List<Stack> slots) { return cancel; }
    }
}
