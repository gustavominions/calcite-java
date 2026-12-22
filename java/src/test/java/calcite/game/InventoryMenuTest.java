package calcite.game;

import calcite.game.InventoryMenu.ActionOutcome;
import calcite.game.InventoryMenu.Open;
import calcite.game.InventoryMenu.Outcome;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayContainerPackets.Bounds;
import calcite.wire.PlayContainerPackets.HashedStack;
import calcite.wire.PlayContainerPackets.Header;
import calcite.wire.PlayContainerPackets.Input;
import calcite.wire.PlayContainerPackets.Predictions;
import calcite.wire.PlayContainerPackets.SlotUpdate;
import calcite.wire.ProtocolException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class InventoryMenuTest {
    private static final Bounds BOUNDS = new Bounds(2048, 512);
    private static final int STONE = 1, DIRT = 2;
    private static final HashedStack UNKNOWN = HashedStack.EMPTY;
    private static final Predictions EMPTY = new Predictions(Map.of(), UNKNOWN);

    public static void main(String[] args) throws Exception {
        nativePackets();
        malformedAndRegistryGates();
        ordinaryPickup();
        stillSlots();
        correctionOrder();
        menuGuardsAndErrorRetention();
        System.out.println("Inventory: 16 native packet bodies, ordinary pickup and authoritative prediction reconciliation verified.");
    }

    private static void stillSlots() {
        var w=new Owner();
        var m=new InventoryMenu<>(w,0);
        var stack=new Stack(STONE,3);
        w.inv.setMenuSlot(9,stack);m.seedInitialContent();
        equal(true,m.broadcastIfStill(),"quiet menu");
        equal(false,m.still(-1,null),"negative slot");
        equal(false,m.still(46,null),"past end");
        w.events.clear();w.cursor=stack;
        equal(true,m.broadcastIfStill(),"cursor-only change");
        equal(List.of("cursor:"+stack),w.events,"cursor stays separate");
        w.inv.setMenuSlot(9,new Stack(STONE,4));
        equal(false,m.broadcastIfStill(),"changed stack needs normal listener and slot pass");
        m.broadcast();
        equal(true,m.broadcastIfStill(),"repaired menu");
    }

    private static void nativePackets() throws Exception {
        var f = InventoryMenuTest.class.getResourceAsStream("/calcite/game/inventory-native-26.4.1.tsv");
        int count = 0, stone = -1, type = -1, removed = -1;
        Bounds bounds = null;
        try (var lines = new BufferedReader(new InputStreamReader(Objects.requireNonNull(f), StandardCharsets.UTF_8))) {
            for (String line; (line = lines.readLine()) != null; ) {
                if (line.startsWith("# registry ")) {
                    var parts = line.substring(11).split(" ");
                    stone = Integer.parseInt(parts[0]);
                    type = Integer.parseInt(parts[1]);
                    removed = Integer.parseInt(parts[2]);
                    bounds = new Bounds(Integer.parseInt(parts[3]), Integer.parseInt(parts[4]));
                }
                if (line.isBlank() || line.startsWith("#")) continue;
                var row = line.split("\t");
                var label = row[0].split(":");
                int n = Integer.parseInt(label[1]);
                byte[] body = HexFormat.of().parseHex(row[1]);
                byte[] encoded;
                switch (label[0]) {
                    case "click" -> {
                        var changed = new LinkedHashMap<Short, HashedStack>();
                        if (n % 2 == 0) changed.put((short) 39, UNKNOWN);
                        if (n % 3 == 0) changed.put((short) 40, new HashedStack(stone, n + 1, Map.of(type, 0xC0123456), Set.of(removed)));
                        var predictions = new Predictions(changed, n % 2 == 0 ? new HashedStack(stone, 64, Map.of(), Set.of()) : UNKNOWN);
                        var header = new Header(n == 3 ? 42 : 0, 126 + n, (short) (n == 4 ? -999 : 36 + n), (byte) (n - 2), n);
                        var incoming = PlayContainerPackets.readHeader(body);
                        equal(header, incoming.header(), "native click header");
                        equal(predictions, PlayContainerPackets.readPredictions(incoming.payload(), bounds), "native hashed changed slots and cursor");
                        encoded = PlayContainerPackets.writeClick(header, predictions, bounds);
                    }
                    case "close" -> {
                        equal(n, PlayContainerPackets.readClose(body), "native close");
                        encoded = PlayContainerPackets.writeClose(n);
                    }
                    case "slot" -> {
                        var packet = new SlotUpdate<>(0, 32760 + n % 8, (short) (36 + n % 9), n == 0 ? null : new Stack(stone, n));
                        equal(packet, PlayContainerPackets.readSlot(body, SIMPLE_STACKS), "native incremental slot");
                        encoded = PlayContainerPackets.writeSlot(packet, SIMPLE_STACKS);
                    }
                    case "cursor" -> {
                        Stack wanted = n == 0 ? null : new Stack(stone, n);
                        equal(wanted, PlayContainerPackets.readCursor(body, SIMPLE_STACKS), "native cursor");
                        encoded = PlayContainerPackets.writeCursor(wanted, SIMPLE_STACKS);
                    }
                    default -> throw new AssertionError(label[0]);
                }
                equal(row[1], HexFormat.of().formatHex(encoded), "native encode " + row[0]);
                count++;
            }
        }
        equal(16, count, "wire fixture count");
    }

    private static void malformedAndRegistryGates() throws Exception {
        var valid = PlayContainerPackets.writeClick(header(7, 0, -2, 0, 11), EMPTY, BOUNDS);
        var w = new Owner();
        var b = new PlayInventoryBinding<>(new InventoryMenu<>(w, 0), BOUNDS);
        equal(Input.PICKUP, PlayContainerPackets.readHeader(valid).header().input(), "unknown input normalizes to pickup");
        byte[] longBody = Arrays.copyOf(valid, valid.length + 1);
        fails(() -> b.click(longBody), "extra prediction payload");
        fails(() -> b.click(Arrays.copyOf(valid, valid.length - 1)), "missing cursor");
        equal(List.of("acted", "acted"), w.events, "activity occurs first, even if the container ID will not match");
        w.ready = false;
        w.events.clear();
        equal(Outcome.UNREADY, b.click(longBody), "registry dependent rest is skipped if not ready");
        equal(List.of("acted"), w.events, "world and menu not touched");
        fails(() -> PlayContainerPackets.readPredictions(new PacketWriter().varInt(129).toByteArray(), BOUNDS), "128 changed slots cap");
        fails(() -> PlayContainerPackets.readPredictions(new PacketWriter().varInt(-1).toByteArray(), BOUNDS), "negative changed slots");
        fails(() -> PlayContainerPackets.readPredictions(new PacketWriter().varInt(0).bool(true).varInt(2048).toByteArray(), BOUNDS), "unknown item");
        fails(() -> PlayContainerPackets.readPredictions(new PacketWriter().varInt(0).bool(true).varInt(1).varInt(1).varInt(257).toByteArray(), BOUNDS), "256 hashes cap");
        fails(() -> PlayContainerPackets.readPredictions(new PacketWriter().varInt(0).bool(true).varInt(1).varInt(1).varInt(1).varInt(512).toByteArray(), BOUNDS), "unknown component");

        var duplicate = new PacketWriter().varInt(2).i16((short) 4).bool(false)
                .i16((short) 4).bool(true).varInt(1).varInt(2).varInt(2).varInt(3).i32(999).varInt(3).i32(123)
                .varInt(2).varInt(7).varInt(7).bool(false).toByteArray();
        equal(new Predictions(Map.of((short) 4, new HashedStack(1, 2, Map.of(3, 123), Set.of(7))), UNKNOWN),
                PlayContainerPackets.readPredictions(duplicate, BOUNDS), "last duplicate slot/hash wins; removed components are a set");
    }

    // Core carried-stack sequence from src/test/menu.calx.
    private static void ordinaryPickup() {
        Owner w = new Owner();
        var m = new InventoryMenu<>(w, 0);
        w.inv.setMenuSlot(36, new Stack(STONE, 5));
        doClick(m, 36, 0);
        equal(new Stack(STONE, 5), w.cursor, "whole stack picked up");
        equal(null, w.slot(36), "picked slot empty");
        doClick(m, 37, 0);
        equal(new Stack(STONE, 5), w.slot(37), "whole stack placed");
        equal(null, w.cursor, "nothing carried");
        doClick(m, 37, 1);
        equal(new Stack(STONE, 3), w.cursor, "round odd halves up");
        equal(new Stack(STONE, 2), w.slot(37), "smaller half left");
        doClick(m, 38, 1);
        equal(new Stack(STONE, 1), w.slot(38), "right click places one");
        equal(new Stack(STONE, 2), w.cursor, "remaining cursor count");
        w.cursor = new Stack(STONE, 63);
        doClick(m, 37, 0);
        equal(new Stack(STONE, 64), w.slot(37), "merge to stack limit");
        equal(new Stack(STONE, 1), w.cursor, "what did not fit remains");
        w.cursor = new Stack(DIRT, 4);
        doClick(m, 38, 0);
        equal(new Stack(DIRT, 4), w.slot(38), "different stack swapped in");
        equal(new Stack(STONE, 1), w.cursor, "original stack swapped out");
        w.cursor = new Stack(STONE, 3);
        doClick(m, InventoryMenu.OUTSIDE, 1);
        doClick(m, InventoryMenu.OUTSIDE, 0);
        equal(List.of(new Stack(STONE, 1), new Stack(STONE, 2)), w.thrown, "one and then whole cursor thrown");
        equal(null, w.cursor, "cursor empty after drop");
        w.fits = false;
        w.cursor = new Stack(STONE, 3);
        doClick(m, InventoryMenu.OUTSIDE, 0);
        equal(3, w.cursor.count(), "save-depth veto preserves cursor");
        w.fits = true;
        w.inv.setMenuSlot(40, new Stack(STONE, 7));
        w.placement = false;
        w.cursor = new Stack(STONE, 60);
        doClick(m, 40, 0);
        equal(new Stack(STONE, 7), w.slot(40), "nonmodifiable slot cannot be partially removed into cursor");
        w.cursor = new Stack(STONE, 55);
        doClick(m, 40, 0);
        equal(new Stack(STONE, 62), w.cursor, "nonmodifiable slot can be taken whole into matching cursor");
        equal(null, w.slot(40), "emptied nonmodifiable slot");
    }

    private static void correctionOrder() throws Exception {
        Owner w = new Owner();
        w.inv.setMenuSlot(36, new Stack(STONE, 5));
        var menu = new InventoryMenu<>(w, 32766);
        var binding = new PlayInventoryBinding<>(menu, BOUNDS);
        menu.initialize();
        equal(List.of("listener:36:1/5", "full:32767"), w.events, "initial listeners before full content");
        w.events.clear();
        var match = new Predictions(Map.of((short) 36, hash(STONE, 2)), hash(STONE, 3));
        equal(Outcome.CLICKED, binding.click(PlayContainerPackets.writeClick(header(0, 32767, 36, 1, 0), match, BOUNDS)), "matching predicted right click");
        equal(List.of("acted", "mark", "slot:36:1/2", "carried:1/3", "taken:36:1/3", "changed:36", "finish:DONE",
                "listener:36:1/2"), w.events, "prediction match sends no corrections but still notifies listener");
        equal(32767, menu.state(), "matching predictions don't advance state");
        w.events.clear();
        var wrong = new Predictions(Map.of((short) 37, hash(DIRT, 64), (short) -5, hash(DIRT, 64)), hash(STONE, 3));
        equal(Outcome.CLICKED, binding.click(PlayContainerPackets.writeClick(header(0, 32767, 37, 1, 0), wrong, BOUNDS)), "incorrect prediction handled");
        equal(List.of("acted", "mark", "slot:37:1/1", "carried:1/2", "changed:37", "finish:DONE",
                "listener:37:1/1", "send:0:37:1/1", "cursor:1/2"), w.events, "server corrects real slot with wraparound state before cursor");
        equal(0, menu.state(), "slot repair alone advanced state");
        w.events.clear();
        equal(Outcome.CORRECTED, binding.click(PlayContainerPackets.writeClick(header(0, 32766, 37, 0, 0), EMPTY, BOUNDS)), "stale prediction state");
        equal(List.of("acted", "mark", "slot:37:1/3", "carried:null", "changed:37", "finish:DONE",
                "listener:37:1/3", "full:1"), w.events, "stale request still executes, then listener and full data");
    }

    private static void menuGuardsAndErrorRetention() throws Exception {
        Owner w = new Owner();
        var m = new InventoryMenu<>(w, 7);
        m.sendAll();
        w.events.clear();
        w.health = Float.NaN;
        equal(Outcome.CORRECTED, m.click(header(0, 99, 123, 0, 0), EMPTY), "dead/dying guard precedes invalid slot");
        equal(List.of("full:9"), w.events, "dead click full repair does not invoke listeners");
        w.health = 20;
        w.events.clear();
        w.listens = true;
        w.cancelled = true;
        equal(Outcome.CANCELLED, m.click(header(0, 9, -8, 0, 0), EMPTY), "negative non-outside slot is allowed to reach plugin");
        equal(List.of("plugin:-8", "reset-drag", "full:10"), w.events, "cancel clears drag and corrects owner's inventory");
        w.events.clear();
        w.switchMenu = true;
        equal(Outcome.IGNORED, m.click(header(0, 10, 36, 0, 0), EMPTY), "plugin opened a new menu");
        equal(List.of("plugin:36"), w.events, "no stale inventory resync before new menu");
        equal(false, m.close(19), "wrong close ID cannot close virtual menu");
        equal(true, m.close(12), "correct virtual ID closes");
        w.open = new Open(12, false);
        equal(true, m.close(19), "normal open menu closes even with wrong ID");
        equal(true, m.close(12), "container zero close path routed with no open menu");
        equal(List.of("plugin:36", "close-open", "close-open", "close-inventory"), w.events, "close ordering");
        w.events.clear();
        w.listens = false;
        equal(Outcome.THREW, m.click(header(0, 10, -1, 0, Input.SWAP.ordinal()), EMPTY), "native-style click exception");
        equal(List.of("moving", "mark", "finish:THREW", "suppressed-error"), w.events, "exception runs local effects then logs");
        equal(true, m.remoteSuppressed(), "exception leaves remote held");
        w.events.clear();
        w.inv.setMenuSlot(36, new Stack(STONE, 1));
        m.broadcast();
        equal(List.of("listener:36:1/1"), w.events, "local listeners run while remote updates held");
        w.events.clear();
        equal(Outcome.CLICKED, m.click(header(0, 10, -1, 0, 0), EMPTY), "following normal click releases remote");
        equal(false, m.remoteSuppressed(), "successful click resumes");
        equal(List.of("mark", "finish:DONE", "send:11:36:1/1"), w.events, "held updates are now sent");
    }

    private static void doClick(InventoryMenu<Stack> menu, int slot, int button) {
        equal(Outcome.CLICKED, menu.click(header(0, menu.state(), slot, button, 0), EMPTY), "click completes");
    }

    private static Header header(int cid, int state, int slot, int report, int input) {
        return new Header(cid, state, (short) slot, (byte) report, input);
    }
    private static HashedStack hash(int item, int count) { return new HashedStack(item, count, Map.of(), Set.of()); }

    // Deliberately scoped to unpatched item fixtures; full stack serialization belongs to a registry adapter.
    private static final PlayContainerPackets.StackCodec<Stack> SIMPLE_STACKS = new PlayContainerPackets.StackCodec<>() {
        @Override public Stack read(PacketReader r) throws ProtocolException {
            int quantity = r.varInt();
            if (quantity == 0) return null;
            int item = r.varInt();
            if (r.varInt() != 0 || r.varInt() != 0) throw new ProtocolException("not an unpatched fixture");
            return new Stack(item, quantity);
        }
        @Override public void write(PacketWriter w, Stack stack) {
            w.varInt(stack != null ? stack.count() : 0);
            if (stack != null) w.varInt(stack.item()).varInt(0).varInt(0);
        }
    };

    private record Stack(int item, int count) {
        @Override public String toString() { return item + "/" + count; }
    }
    private interface Probe { void run() throws ProtocolException; }
    private static void fails(Probe p, String reason) {
        try { p.run(); }
        catch (ProtocolException expected) { return; }
        throw new AssertionError("expected reject: " + reason);
    }
    private static void equal(Object want, Object got, String what) {
        if (!Objects.equals(want, got)) throw new AssertionError(what + ": expected " + want + ", got " + got);
    }

    private static final class Owner implements InventoryMenu.World<Stack> {
        final PlayerInventory<Stack> inv = new PlayerInventory<>();
        final List<String> events = new ArrayList<>();
        final List<Stack> thrown = new ArrayList<>();
        boolean ready = true, listens, cancelled, switchMenu, placement = true, fits = true;
        float health = 20;
        Stack cursor;
        Open open;
        @Override public boolean ready() { return ready; }
        @Override public void acted() { events.add("acted"); }
        @Override public Stack slot(int n) { return inv.menuSlot(n); }
        @Override public Stack carried() { return cursor; }
        @Override public void setSlot(int n, Stack stack) { events.add("slot:" + n + ":" + stack); inv.setMenuSlot(n, stack); }
        @Override public void setCarried(Stack stack) { events.add("carried:" + stack); cursor = stack; }
        @Override public Stack withCount(Stack stack, int quantity) { return new Stack(stack.item(), quantity); }
        @Override public int count(Stack stack) { return stack.count(); }
        @Override public boolean sameStack(Stack a, Stack b) { return Objects.equals(a, b); }
        @Override public boolean sameComponents(Stack a, Stack b) { return a.item() == b.item(); }
        @Override public boolean mayPickup(int n) { return true; }
        @Override public boolean mayPlace(int n, Stack stack) { return placement; }
        @Override public int itemMaximum(Stack stack) { return 64; }
        @Override public int slotMaximum(int n, Stack stack) { return 64; }
        @Override public HashedStack hashVisible(Stack stack) { return hash(stack.item(), stack.count()); }
        @Override public void sendFull(int state, List<Stack> slots, Stack cursor) {
            equal(46, slots.size(), "full player inventory has 46 menu slots");
            events.add("full:" + state);
        }
        @Override public void sendSlot(int state, int n, Stack stack) { events.add("send:" + state + ":" + n + ":" + stack); }
        @Override public void sendCursor(Stack stack) { events.add("cursor:" + stack); }
        @Override public Open open() { return open; }
        @Override public float health() { return health; }
        @Override public boolean listensForClick() { return listens; }
        @Override public boolean inventoryClickCancelled(Header h, List<Stack> contents) {
            events.add("plugin:" + h.slot());
            if (switchMenu) open = new Open(12, true);
            return cancelled;
        }
        @Override public void resetQuickCraft() { events.add("reset-drag"); }
        @Override public void handMoving() { events.add("moving"); }
        @Override public void markCarried() { events.add("mark"); }
        @Override public boolean fitsItemEntity(Stack stack) { return fits; }
        @Override public void throwFromCursor(Stack stack) { thrown.add(stack); }
        @Override public void taken(int n, Stack stack) { events.add("taken:" + n + ":" + stack); }
        @Override public void changed(int n) { events.add("changed:" + n); }
        @Override public void finishClick(Header h, ActionOutcome action) { events.add("finish:" + action); }
        @Override public void suppressClickError(Header h, Predictions p) { events.add("suppressed-error"); }
        @Override public void inventoryChanged(int n, Stack stack) { events.add("listener:" + n + ":" + stack); }
        @Override public ActionOutcome specialClick(Header h) { events.add("special:" + h.input()); return ActionOutcome.UNSUPPORTED; }
        @Override public void closeOpenContainer() { events.add("close-open"); open = null; }
        @Override public void closeInventory() { events.add("close-inventory"); }
    }
}
