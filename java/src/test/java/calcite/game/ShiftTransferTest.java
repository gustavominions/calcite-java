package calcite.game;

import calcite.game.InventoryMenu.ActionOutcome;
import calcite.game.InventoryMenu.Outcome;
import calcite.game.PlayerInventory.Equipment;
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

public final class ShiftTransferTest {
    private static final Bounds BOUNDS = new Bounds(1686, 123);
    private static final Predictions EMPTY = new Predictions(Map.of(), HashedStack.EMPTY);

    public static void main(String[] args) throws Exception {
        nativeCases();
        mergeAndPredictionOrder();
        ownerVetoAndDelegation();
        System.out.println("Shift transfer: 24 official 26.4.1 InventoryMenu cases.");
    }

    private static void nativeCases() throws Exception {
        var file = ShiftTransferTest.class.getResourceAsStream("/calcite/game/shift-transfer-native-26.4.1.tsv");
        int cases = 0;
        try (var lines = new BufferedReader(new InputStreamReader(Objects.requireNonNull(file), StandardCharsets.UTF_8))) {
            for (String line; (line = lines.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var c = line.split("\t");
                var w = new Owner();
                for (String initial : c[1].split(",")) {
                    var part = initial.split(":");
                    w.inv.setMenuSlot(Integer.parseInt(part[0]), stack(part[1]));
                }
                w.cursor = stack(c[2]);
                var m = new InventoryMenu<>(w, 0);
                var b = new PlayInventoryBinding<>(m, BOUNDS);
                m.initialize();
                equal(Outcome.CLICKED, click(b, m, Integer.parseInt(c[3]), Integer.parseInt(c[4]), EMPTY), c[0] + " outcome");
                List<String> compare = new ArrayList<>();
                compare.add(show(w.cursor));
                for (int n = 0; n < 46; n++) compare.add(show(w.slot(n)));
                compare.add(String.join(",", w.equip));
                equal(c[5], String.join(":", compare), c[0]);
                cases++;
            }
        }
        equal(24, cases, "native fixture count");
    }

    private static void mergeAndPredictionOrder() throws Exception {
        Owner w = new Owner();
        w.inv.setMenuSlot(20, stack("5"));
        w.inv.setMenuSlot(38, stack("61"));
        w.noPlace = Set.of(36, 38);
        w.mustSeeRemainder = true;
        var m = new InventoryMenu<>(w, 300);
        var b = new PlayInventoryBinding<>(m, BOUNDS);
        m.initialize();
        w.trace.clear();
        var matching = new Predictions(Map.of((short) 20, HashedStack.EMPTY, (short) 37, hash(stack("2")),
                (short) 38, hash(stack("64"))), HashedStack.EMPTY);
        equal(Outcome.CLICKED, click(b, m, 20, 0, matching), "known state prediction");
        equal(List.of("acted", "mark", "raw:38:64", "changed:38", "place:37:2", "changed:37",
                "place:20:0", "listen:20:0", "listen:37:2", "listen:38:64"), w.trace,
                "merge ignores empty placement veto; slot mutations then ordered listeners");
        equal(301, m.state(), "matching remote prediction needs no packet or state update");
    }

    private static void ownerVetoAndDelegation() throws Exception {
        Owner w = new Owner();
        w.inv.setMenuSlot(20, stack("1h"));
        w.noPlace = Set.of(5);
        var m = new InventoryMenu<>(w, 0);
        var b = new PlayInventoryBinding<>(m, BOUNDS);
        m.initialize();
        w.trace.clear();
        equal(Outcome.CLICKED, click(b, m, 20, 0, EMPTY), "equipment placement denied");
        equal(stack("1h"), w.slot(20), "no fallback after empty preferred slot refuses placement");
        equal(null, w.slot(36), "helmet not moved into selected range");
        equal(List.of("acted", "mark"), w.trace, "placement veto performs no world writes");
        w.noTake = Set.of(20);
        w.trace.clear();
        equal(Outcome.CLICKED, click(b, m, 20, 0, EMPTY), "pickup forbidden");
        equal(List.of("acted", "mark"), w.trace, "no transfer when owner denies pickup");

        w.inv.setMenuSlot(1, stack("4"));
        w.trace.clear();
        equal(Outcome.UNSUPPORTED, click(b, m, 1, 0, EMPTY), "nonordinary crafting source remains delegated");
        equal(stack("4"), w.slot(1), "unsupported operation did not mutate source");
        equal(List.of("acted", "mark", "special:QUICK_MOVE", "full:2"), w.trace, "safe correction on unsupported crafting action");
    }

    private static Outcome click(PlayInventoryBinding<Stack> b, InventoryMenu<Stack> m, int source, int button,
                                 Predictions predictions) throws Exception {
        Header h = new Header(0, m.state(), (short) source, (byte) button, Input.QUICK_MOVE.ordinal());
        return b.click(PlayContainerPackets.writeClick(h, predictions, BOUNDS));
    }

    private enum Item {
        STONE(1, 64, Equipment.MAINHAND), DIRT(28, 64, Equipment.MAINHAND), SNOW(200, 16, Equipment.MAINHAND),
        HELMET(301, 1, Equipment.HEAD), SHIELD(402, 1, Equipment.OFFHAND);

        final int id, max;
        final Equipment equip;
        Item(int id, int max, Equipment equip) { this.id = id; this.max = max; this.equip = equip; }
    }
    private record Stack(Item item, char patch, int count) {}

    private static HashedStack hash(Stack stack) {
        if (stack == null) return HashedStack.EMPTY;
        return new HashedStack(stack.item().id, stack.count(),
                stack.patch() == 0 ? Map.of() : Map.of(6, (int) stack.patch()), Set.of());
    }

    private static Stack stack(String value) {
        char end = value.charAt(value.length() - 1);
        boolean suffix = Character.isLetter(end);
        int n = Integer.parseInt(suffix ? value.substring(0, value.length() - 1) : value);
        if (n == 0) return null;
        Item item = switch (end) {
            case 's' -> Item.SNOW;
            case 'h' -> Item.HELMET;
            case 'q' -> Item.SHIELD;
            default -> n > 0 ? Item.STONE : Item.DIRT;
        };
        return new Stack(item, end == 'n' || end == 'z' ? end : 0, Math.abs(n));
    }

    private static String show(Stack stack) {
        if (stack == null) return "0";
        int n = stack.count();
        return switch (stack.item()) {
            case STONE -> n + (stack.patch() == 0 ? "" : String.valueOf(stack.patch()));
            case DIRT -> "-" + n;
            case SNOW -> n + "s";
            case HELMET -> n + "h";
            case SHIELD -> n + "q";
        };
    }

    private static void equal(Object wanted, Object got, String label) {
        if (!Objects.equals(wanted, got)) throw new AssertionError(label + ": expected " + wanted + ", got " + got);
    }

    private static final class Owner implements InventoryMenu.World<Stack> {
        final PlayerInventory<Stack> inv = new PlayerInventory<>();
        final List<String> trace = new ArrayList<>(), equip = new ArrayList<>();
        Stack cursor;
        boolean mustSeeRemainder;
        Set<Integer> noPlace = Set.of(), noTake = Set.of();
        @Override public boolean ready() { return true; }
        @Override public void acted() { trace.add("acted"); }
        @Override public Stack slot(int n) { return inv.menuSlot(n); }
        @Override public Stack carried() { return cursor; }
        @Override public void setSlot(int n, Stack stack) {
            if (n == 45 || n == 5) equip.add((n == 45 ? "offhand=" : "head=") + show(slot(n)) + ">" + show(stack));
            trace.add("place:" + n + ":" + show(stack));
            inv.setMenuSlot(n, stack);
        }
        @Override public void putSwapSource(int n, Stack s) {
            trace.add("raw:" + n + ":" + show(s));
            inv.setMenuSlot(n, s);
        }
        @Override public void setCarried(Stack stack) { cursor = stack; }
        @Override public Stack withCount(Stack s, int n) { return new Stack(s.item(), s.patch(), n); }
        @Override public int count(Stack s) { return s.count(); }
        @Override public boolean sameStack(Stack a, Stack b) { return Objects.equals(a, b); }
        @Override public boolean sameComponents(Stack a, Stack b) { return a.item() == b.item() && a.patch() == b.patch(); }
        @Override public boolean mayPickup(int n) { return !noTake.contains(n); }
        @Override public boolean mayPlace(int n, Stack s) {
            if (mustSeeRemainder && n == 37) equal(2, s.count(), "empty placement checks surviving stack");
            return !noPlace.contains(n);
        }
        @Override public int itemMaximum(Stack s) { return s.item().max; }
        @Override public int slotMaximum(int n, Stack s) { return n >= 5 && n <= 8 ? 1 : itemMaximum(s); }
        @Override public HashedStack hashVisible(Stack s) { return hash(s); }
        @Override public Equipment quickMoveEquipment(Stack s) { return s.item().equip; }
        @Override public boolean quickMoveStackable(Stack s) { return s.item().max > 1 && s.patch() != 'z'; }
        @Override public void markCarried() { trace.add("mark"); }
        @Override public void changed(int n) { trace.add("changed:" + n); }
        @Override public void inventoryChanged(int n, Stack s) { trace.add("listen:" + n + ":" + show(s)); }
        @Override public ActionOutcome specialClick(Header h) { trace.add("special:" + h.input()); return ActionOutcome.UNSUPPORTED; }
        @Override public void sendFull(int state, List<Stack> slots, Stack c) { trace.add("full:" + state); }
        @Override public void sendSlot(int state, int n, Stack s) { trace.add("send:" + n); }
        @Override public void sendCursor(Stack c) { trace.add("cursor"); }
    }
}
