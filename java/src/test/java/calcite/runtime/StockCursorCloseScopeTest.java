package calcite.runtime;

import calcite.game.InventoryMenu;
import calcite.wire.PacketWriter;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayStockInventoryReturns;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

public final class StockCursorCloseScopeTest {
    private static final Stack PAPER = new Stack(1169, 1, List.of());
    private static final PlayContainerPackets.Bounds BOUNDS = new PlayContainerPackets.Bounds(1686, 123);

    public static void main(String[] args) throws Exception {
        byte[] nativeShape = PlayStockInventoryReturns.write(new PlayStockInventoryReturns.Placed(5, PAPER));
        var ordinary = new Fixture(nativeShape);
        var refused = ordinary.attach(false);
        var observed = new ArrayList<byte[]>();
        reject(() -> refused.receive(PlayContainerPackets.CLOSE_ID, PlayContainerPackets.writeClose(0), observed::add));
        if (!observed.isEmpty()) throw new AssertionError("ordinary default leaked a stock return");

        var stock = new Fixture(nativeShape);
        var scope = stock.attach(true);
        scope.receive(PlayContainerPackets.CLOSE_ID, PlayContainerPackets.writeClose(0), observed::add);
        if (observed.size() != 1 || !Arrays.equals(observed.getFirst(), nativeShape)) throw new AssertionError("close owner output");
        observed.clear();
        stock.change = PAPER;
        reject(() -> scope.broadcast(observed::add));
        if (!observed.isEmpty()) throw new AssertionError("physical body leaked outside close dispatch");

        var wrong = new PacketWriter().varInt(PlayStockInventoryReturns.UPDATE).varInt(40);
        ScalarItemStacks.builtin().stockLiteralCodec().write(wrong, PAPER);
        var invalid = new Fixture(wrong.toByteArray()).attach(true);
        reject(() -> invalid.receive(PlayContainerPackets.CLOSE_ID, PlayContainerPackets.writeClose(0), observed::add));
        if (!observed.isEmpty()) throw new AssertionError("ordinary close leaked an equipment slot");
        System.out.println("Stock close capability: default, out-of-scope and equipment output rejected; explicit ordinary close accepted.");
    }

    private static final class Fixture implements InventoryMenu.World<Stack> {
        final byte[] placed;
        Stack change;
        Consumer<byte[]> output;
        Fixture(byte[] placed) { this.placed = placed; }
        PlayInventoryIngress attach(boolean allow) {
            var menu = new InventoryMenu<>(this, 0);
            menu.initialize();
            var route = new PlayInventoryIngress(sink -> { output = sink; return menu; }, BOUNDS, allow);
            route.attach();
            return route;
        }
        public boolean ready() { return true; }
        public void acted() {}
        public Stack slot(int n) { return n == 36 ? change : null; }
        public Stack carried() { return null; }
        public void setSlot(int n, Stack v) { throw new AssertionError("not a permitted input"); }
        public void setCarried(Stack v) { throw new AssertionError("not a permitted input"); }
        public Stack withCount(Stack v, int n) { return new Stack(v.item(), n, v.patch()); }
        public int count(Stack v) { return v.count(); }
        public boolean sameStack(Stack a, Stack b) { return Objects.equals(a,b); }
        public boolean sameComponents(Stack a, Stack b) { return Objects.equals(a.patch(),b.patch()); }
        public boolean mayPickup(int n) { return false; }
        public boolean mayPlace(int n, Stack v) { return false; }
        public int itemMaximum(Stack s) { return 64; }
        public int slotMaximum(int n, Stack s) { return 64; }
        public PlayContainerPackets.HashedStack hashVisible(Stack s) { throw new AssertionError("no predictions"); }
        public void sendFull(int state, List<Stack> slots, Stack cursor) {}
        public void sendSlot(int state, int slot, Stack value) { output.accept(placed); }
        public void sendCursor(Stack value) { throw new AssertionError("no cursor expected"); }
        public void closeInventory() { output.accept(placed); }
    }

    @FunctionalInterface private interface Probe { void run() throws Exception; }
    private static void reject(Probe p) throws Exception {
        try { p.run(); } catch (IllegalStateException denied) { return; }
        throw new AssertionError("unauthorized stock placement unexpectedly passed scope");
    }
}
