package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayContainerPackets.Header;
import calcite.wire.PlayContainerPackets.HashedStack;
import calcite.wire.PlayContainerPackets.Input;
import calcite.wire.PlayContainerPackets.Predictions;
import calcite.wire.PlayStatsPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class StockCraftRemainderOrderTest {
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(), ITEMS.componentCount());
    private static final int SLOT = id("container_set_slot"), CONTENT = id("container_set_content"), CURSOR = id("set_cursor_item");
    private static final Stack HONEY = stack("honey_bottle", 2), BLOCK = stack("honey_block", 1);
    private static final int SELECTED = 5;

    public static void main(String[] args) throws Exception {
        var player = new Menu(false);
        var inv = player.owner.inventory();
        seedPriority(inv);
        for (int n = 1; n <= 4; n++) inv.setMenuSlot(n, HONEY);
        player.sync();
        player.click(0, 0, Input.PICKUP);
        priority(inv);
        require(BLOCK.equals(player.owner.initialContent().cursor()), "normal result did not move to cursor");
        for (int n = 1; n <= 4; n++) require(stack("honey_bottle", 1).equals(inv.menuSlot(n)), "one bottle consumed");
        require(player.stats.takeAward().stats().equals(List.of(crafted())), "exactly one normal craft");

        oneConflict(false);
        oneConflict(true);

        var empty = new Menu(false);
        var bare = empty.owner.inventory();
        for (int n = 1; n <= 4; n++) bare.setMenuSlot(n, HONEY);
        empty.sync();
        empty.click(0, 0, Input.PICKUP);
        require(bare.menuSlot(45) == null && bare.menuSlot(36).equals(stack("glass_bottle", 4))
                && bare.menuSlot(9) == null, "empty offhand must not fill; first physical slot must receive all");

        var blocked = new Menu(false);
        var full = blocked.owner.inventory();
        for (int physical = 0; physical < PlayerInventory.SLOTS; physical++)
            full.setSlot(physical, SELECTED, stack("dirt", 64));
        full.setMenuSlot(36 + SELECTED, stack("glass_bottle", 63)); // only one of four remainders fits
        for (int n = 1; n <= 4; n++) full.setMenuSlot(n, HONEY);
        blocked.sync();
        var before = full.snapshot(SELECTED);
        var contents = blocked.owner.initialContent();
        require(blocked.click(0, 0, Input.PICKUP).isEmpty() && before.equals(full.snapshot(SELECTED))
                && contents.equals(blocked.owner.initialContent()) && blocked.stats.takeAward().stats().isEmpty(),
                "failed preflight changed a slot, cursor, offhand, or craft ledger");

        var bench = new Menu(true);
        var shared = bench.owner.inventory();
        seedPriority(shared);
        for (int n = 1; n <= 4; n++) shared.setMenuSlot(36 + n, HONEY);
        bench.sync();
        for (int n = 1; n <= 4; n++) bench.click(n <= 2 ? n : n + 1, n, Input.SWAP);
        var tableTake = bench.click(0, 0, Input.PICKUP);
        priority(shared);
        require(BLOCK.equals(bench.owner.initialContent().cursor())
                && bench.stats.takeAward().stats().equals(List.of(crafted())), "table craft and ledger match player owner");
        require(tableTake.stream().allMatch(body -> id(body) == SLOT || id(body) == CURSOR),
                "table remainder must not invent an inventory or slot-40 packet");
        require(tableTake.stream().filter(body -> id(body) == SLOT).map(StockCraftRemainderOrderTest::slot)
                .noneMatch(update -> update.slot() == 45), "hidden offhand must not occupy a table slot");
        bench.owner.receiveTable(PlayContainerPackets.CLOSE_ID, PlayContainerPackets.writeClose(bench.container), ignored -> {});
        bench.owner.broadcastCommandInventory(bench.sent::add);
        require(!bench.owner.tableOpen() && bench.sent.stream().filter(body -> id(body) == SLOT)
                .map(StockCraftRemainderOrderTest::slot).anyMatch(update -> update.container() == 0
                        && update.slot() == 45 && stack("glass_bottle", 64).equals(update.stack())),
                "existing container-zero follow-up must send the offhand");
    }

    private static void oneConflict(boolean selectedFull) throws Exception {
        var player = new Menu(false);
        var stock = player.owner.inventory();
        seedPriority(stock);
        stock.setMenuSlot(36 + SELECTED, stack("glass_bottle", selectedFull ? 64 : 63));
        stock.setMenuSlot(1, HONEY);
        for (int n = 2; n <= 4; n++) stock.setMenuSlot(n, stack("honey_bottle", 1));
        player.sync();
        player.click(0, 0, Input.PICKUP);
        require(stack("glass_bottle", 64).equals(stock.menuSlot(36 + SELECTED))
                && stack("glass_bottle", selectedFull ? 63 : 62).equals(stock.menuSlot(45))
                && stack("glass_bottle", 63).equals(stock.menuSlot(36))
                && stack("glass_bottle", 60).equals(stock.menuSlot(9)),
                "one remainder goes to selected first, or to occupied offhand when selected is full");
        for (int n = 2; n <= 4; n++) require(stack("glass_bottle", 1).equals(stock.menuSlot(n)),
                "normal in-grid remainder must not enter inventory");
    }

    private static void seedPriority(PlayerInventory<Stack> inv) {
        inv.setMenuSlot(36 + SELECTED, stack("glass_bottle", 63));
        inv.setMenuSlot(45, stack("glass_bottle", 62));
        inv.setMenuSlot(36, stack("glass_bottle", 63));
        inv.setMenuSlot(9, stack("glass_bottle", 60));
    }

    private static void priority(PlayerInventory<Stack> inv) {
        var full = stack("glass_bottle", 64);
        require(full.equals(inv.menuSlot(36 + SELECTED)) && full.equals(inv.menuSlot(45))
                && full.equals(inv.menuSlot(36)) && stack("glass_bottle", 60).equals(inv.menuSlot(9)),
                "remainders must fill selected, then occupied offhand, then physical order");
    }

    private static final class Menu {
        final StockPlayInventoryOwner owner = new StockPlayInventoryOwner(null, SELECTED, () -> true);
        final PlayerStatistics stats = new PlayerStatistics(false);
        final ArrayList<byte[]> sent = new ArrayList<>();
        final boolean table;
        final int container;
        int state;
        Menu(boolean table) throws Exception {
            this.table = table;
            owner.bindStatistics(stats);
            owner.ingress().attach();
            if (table) {
                require(owner.openTable(() -> true, sent::add), "open table");
                var opened = PlayContainerPackets.readContent(sent.getLast(), ITEMS.stockMapCodec());
                container = opened.container();
                state = opened.state();
            } else {
                container = 0;
                state = owner.initialContent().state();
            }
        }
        void sync() throws Exception {
            sent.clear();
            if (table) owner.broadcastTable(sent::add);
            else owner.broadcastCommandInventory(sent::add);
            read();
        }
        List<byte[]> click(int slot, int button, Input input) throws Exception {
            sent.clear();
            var h = new Header(container, state, (short)slot, (byte)button, input.ordinal());
            var packet = PlayContainerPackets.writeClick(h, new Predictions(Map.of(), HashedStack.EMPTY), BOUNDS);
            if (table) owner.receiveTable(PlayContainerPackets.CLICK_ID, packet, sent::add);
            else owner.ingress().receive(PlayContainerPackets.CLICK_ID, packet, sent::add);
            read();
            return List.copyOf(sent);
        }
        private void read() throws Exception {
            for (var body : sent) {
                if (id(body) == SLOT) state = slot(body).state();
                else if (id(body) == CONTENT) state = PlayContainerPackets.readContent(body, ITEMS.stockMapCodec()).state();
                else require(id(body) == CURSOR, "unexpected stock packet");
            }
        }
    }

    private static PlayContainerPackets.SlotUpdate<Stack> slot(byte[] body) {
        try { return PlayContainerPackets.readSlot(body, ITEMS.stockMapCodec()); }
        catch (Exception invalid) { throw new AssertionError(invalid); }
    }
    private static int id(byte[] body) {
        try { return new PacketReader(body).varInt(); }
        catch (Exception invalid) { throw new AssertionError(invalid); }
    }
    private static int id(String name) {
        return PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND, name);
    }
    private static PlayStatsPackets.Stat crafted() {
        int id = StatisticRegistry.VANILLA_26_4_1.find("minecraft:crafted", "minecraft:honey_block").orElseThrow().value();
        return new PlayStatsPackets.Stat(PlayStatsPackets.Kind.CRAFTED, id, 1);
    }
    private static Stack stack(String name, int count) {
        return new Stack(StockItemData.id("minecraft:" + name), count, List.of());
    }
    private static void require(boolean yes, String detail) { if (!yes) throw new AssertionError(detail); }
}
