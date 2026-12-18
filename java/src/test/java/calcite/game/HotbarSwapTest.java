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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class HotbarSwapTest {
    private static final Bounds BOUNDS = new Bounds(1686, 123);
    private static final Predictions EMPTY = new Predictions(Map.of(), HashedStack.EMPTY);
    private static final int[] OBSERVE = {20, 21, 22, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45};

    public static void main(String[] args) throws Exception {
        nativeCases();
        predictionsAndPluginGuard();
        occupiedOverflowDelegation();
        System.out.println("Hotbar swap: 20 official 26.4.1 inventory menu cases.");
    }

    private static void nativeCases() throws Exception {
        var file = HotbarSwapTest.class.getResourceAsStream("/calcite/game/hotbar-swap-native-26.4.1.tsv");
        int count = 0;
        try (var lines = new BufferedReader(new InputStreamReader(Objects.requireNonNull(file), StandardCharsets.UTF_8))) {
            for (String line; (line = lines.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var row = line.split("\t");
                var w = new Owner();
                if (!row[1].isEmpty()) {
                    for (String init : row[1].split(",")) {
                        var pair = init.split(":");
                        w.inv.setMenuSlot(Integer.parseInt(pair[0]), stack(Integer.parseInt(pair[1])));
                    }
                }
                w.cursor = stack(Integer.parseInt(row[2]));
                var m = new InventoryMenu<>(w, 0);
                var b = new PlayInventoryBinding<>(m, BOUNDS);
                m.initialize();
                Outcome action = swap(b, m, Integer.parseInt(row[3]), Integer.parseInt(row[4]), EMPTY);
                if (action != Outcome.THREW && action != Outcome.CLICKED) throw new AssertionError("Unexpected " + action);
                List<String> after = new ArrayList<>();
                after.add(action == Outcome.THREW ? "x" : "ok");
                after.add(Integer.toString(show(w.cursor)));
                for (int n : OBSERVE) after.add(Integer.toString(show(w.slot(n))));
                after.add(String.join(",", w.equips));
                equal(row[5], String.join(":", after), row[0]);
                count++;
            }
        }
        equal(20, count, "official fixture length");
    }

    private static void predictionsAndPluginGuard() throws Exception {
        Owner w = new Owner();
        w.inv.setMenuSlot(20, stack(-4));
        w.inv.setMenuSlot(36, stack(7));
        w.cursor = stack(3);
        var m = new InventoryMenu<>(w, 40);
        var b = new PlayInventoryBinding<>(m, BOUNDS);
        m.initialize();
        w.trace.clear();
        w.cancel = true;
        equal(Outcome.CANCELLED, swap(b, m, 20, 0, EMPTY), "plugin cancels");
        equal(List.of("acted", "plugin", "full:42"), w.trace, "cancel precedes hand moving, mutation, or click effects");
        equal(stack(-4), w.slot(20), "cancelled target unchanged");
        equal(stack(7), w.slot(36), "cancelled source unchanged");
        w.cancel = false;
        w.trace.clear();
        var known = new Predictions(Map.of((short) 20, hash(stack(7)), (short) 36, hash(stack(-4))), hash(stack(3)));
        equal(Outcome.CLICKED, swap(b, m, 20, 0, known), "exact prediction matches");
        equal(List.of("acted", "moving", "mark", "raw:36:-4", "place:20:7", "taken:20:-4", "finish:DONE",
                "listen:20:7", "listen:36:-4"), w.trace, "native swap writes source first and invokes onTake, without corrective frames");
        equal(42, m.state(), "unchanged client view preserves authoritative state ID");
        equal(stack(3), w.cursor, "swap comparator leaves carried alone");
    }

    private static void occupiedOverflowDelegation() throws Exception {
        Owner w = new Owner();
        w.inv.setMenuSlot(20, stack(-2));
        w.inv.setMenuSlot(36, stack(71));
        var m = new InventoryMenu<>(w, 0);
        var b = new PlayInventoryBinding<>(m, BOUNDS);
        m.initialize();
        w.trace.clear();
        equal(Outcome.UNSUPPORTED, swap(b, m, 20, 0, EMPTY), "occupied overflow requires owner reinsertion");
        equal(stack(-2), w.slot(20), "unimplemented reinsertion leaves clicked item intact");
        equal(stack(71), w.slot(36), "unimplemented reinsertion leaves key source intact");
        equal(List.of("acted", "moving", "mark", "special:SWAP", "finish:UNSUPPORTED", "full:2"), w.trace,
                "unsupported action does not accept client predictions");
        w.trace.clear();
        w.fits = false;
        equal(Outcome.CLICKED, swap(b, m, 20, 0, EMPTY), "exact owner depth veto isn't unsupported");
        equal(List.of("acted", "moving", "mark", "finish:DONE"), w.trace, "depth veto mutates neither slot");
    }

    private static Outcome swap(PlayInventoryBinding<Stack> b, InventoryMenu<Stack> m, int target,
                                int button, Predictions predictions) throws Exception {
        Header h = new Header(0, m.state(), (short) target, (byte) button, Input.SWAP.ordinal());
        return b.click(PlayContainerPackets.writeClick(h, predictions, BOUNDS));
    }
    private record Stack(int item, int count) {}
    private static Stack stack(int n) { return n == 0 ? null : new Stack(n > 0 ? 1 : 28, Math.abs(n)); }
    private static int show(Stack s) { return s == null ? 0 : s.item() == 1 ? s.count() : -s.count(); }
    private static HashedStack hash(Stack s) {
        return s == null ? HashedStack.EMPTY : new HashedStack(s.item(), s.count(), Map.of(), Set.of());
    }

    private static void equal(Object want, Object got, String context) {
        if (!Objects.equals(want, got)) throw new AssertionError(context + ": expected " + want + ", got " + got);
    }

    private static final class Owner implements InventoryMenu.World<Stack> {
        final PlayerInventory<Stack> inv = new PlayerInventory<>();
        final List<String> trace = new ArrayList<>(), equips = new ArrayList<>();
        Stack cursor;
        boolean cancel, fits = true;
        @Override public boolean ready() { return true; }
        @Override public void acted() { trace.add("acted"); }
        @Override public Stack slot(int n) { return inv.menuSlot(n); }
        @Override public Stack carried() { return cursor; }
        @Override public void setSlot(int n, Stack stack) {
            if (n == 45) equips.add(show(slot(n)) + ">" + show(stack));
            trace.add("place:" + n + ":" + show(stack));
            inv.setMenuSlot(n, stack);
        }
        @Override public void putSwapSource(int n, Stack stack) {
            trace.add("raw:" + n + ":" + show(stack));
            inv.setMenuSlot(n, stack);
        }
        @Override public void setCarried(Stack stack) { cursor = stack; }
        @Override public Stack withCount(Stack stack, int n) { return new Stack(stack.item(), n); }
        @Override public int count(Stack stack) { return stack.count(); }
        @Override public boolean sameStack(Stack a, Stack b) { return Objects.equals(a, b); }
        @Override public boolean sameComponents(Stack a, Stack b) { return a.item() == b.item(); }
        @Override public boolean mayPickup(int n) { return true; }
        @Override public boolean mayPlace(int n, Stack s) { return true; }
        @Override public int itemMaximum(Stack s) { return 64; }
        @Override public int slotMaximum(int n, Stack s) { return 64; }
        @Override public HashedStack hashVisible(Stack stack) { return hash(stack); }
        @Override public boolean listensForClick() { return cancel; }
        @Override public boolean inventoryClickCancelled(Header h, List<Stack> stacks) { trace.add("plugin"); return cancel; }
        @Override public void handMoving() { trace.add("moving"); }
        @Override public void markCarried() { trace.add("mark"); }
        @Override public boolean fitsItemEntity(Stack s) { return fits; }
        @Override public void taken(int n, Stack stack) { trace.add("taken:" + n + ":" + show(stack)); }
        @Override public ActionOutcome specialClick(Header h) { trace.add("special:" + h.input()); return ActionOutcome.UNSUPPORTED; }
        @Override public void finishClick(Header h, ActionOutcome result) { trace.add("finish:" + result); }
        @Override public void inventoryChanged(int n, Stack stack) { trace.add("listen:" + n + ":" + show(stack)); }
        @Override public void sendFull(int state, List<Stack> slots, Stack stack) { trace.add("full:" + state); }
        @Override public void sendSlot(int state, int n, Stack stack) { trace.add("send:" + n); }
        @Override public void sendCursor(Stack stack) { trace.add("cursor"); }
    }
}
