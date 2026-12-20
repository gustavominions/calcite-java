package calcite.runtime;

import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayStatsPackets;
import calcite.wire.PacketRegistry;
import calcite.wire.PacketReader;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PlayContainerPackets.Header;
import calcite.wire.PlayContainerPackets.Input;
import calcite.wire.PlayContainerPackets.Predictions;
import calcite.wire.PlayContainerPackets.HashedStack;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class StockResultHotkeyTest {
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(), ITEMS.componentCount());
    private static final int CONTENT = PacketRegistry.id(MinecraftProtocol.State.PLAY,
            PacketRegistry.Direction.CLIENTBOUND, "container_set_content");
    private static final Stack PLANKS = stack("oak_planks", 4);
    private static final Stack PAPER = stack("paper", 3);

    public static void main(String[] args) throws Exception {
        var player = new Menu(false);
        var inv = player.owner.inventory();
        inv.setMenuSlot(1, stack("oak_log", 1));
        inv.setMenuSlot(37, PAPER);
        player.sync();
        require(PLANKS.equals(inv.menuSlot(0)), "missing preview before result key");
        player.click(0, 1, Input.SWAP, claimed(37));
        require(PAPER.equals(inv.menuSlot(37)) && PLANKS.equals(inv.menuSlot(0)) && player.count() == 0,
                "occupied hotbar must not take result or displace resident");
        require(player.stats.takeAward().stats().isEmpty(), "occupied hotbar must not dirty the ledger");
        player.click(0, 40, Input.SWAP, Map.of());
        require(inv.menuSlot(45) == null && PLANKS.equals(inv.menuSlot(0)) && player.count() == 0,
                "result offhand must stay out of scope");

        // Pinned menu.calx crafted_counts: one key writes four planks into menu slot 36 and counts four.
        var packets = player.click(0, 0, Input.SWAP, claimed(36));
        require(PLANKS.equals(inv.menuSlot(36)) && inv.menuSlot(1) == null && inv.menuSlot(0) == null
                && player.owner.initialContent().cursor() == null && player.count() == 4,
                "empty stock hotbar key did not commit and count the complete result");
        require(packets.stream().map(PlayContainerPackets.SlotUpdate::slot).toList()
                .equals(List.of((short)0, (short)1, (short)36)) && PLANKS.equals(packets.getLast().stack()),
                "authoritative result, ingredient, and hotbar deltas");
        require(player.stats.takeAward().stats().equals(List.of(crafted(4))), "one complete award");
        require(player.click(0, 2, Input.SWAP, Map.of()).isEmpty() && player.count() == 4
                && player.stats.takeAward().stats().isEmpty(), "exhausted input must not take again");

        var table = new Menu(true);
        var stock = table.owner.inventory();
        stock.setMenuSlot(36, stack("oak_log", 2));
        stock.setMenuSlot(43, PAPER);
        table.sync();
        table.click(2, 0, Input.SWAP, Map.of());
        table.click(0, 7, Input.SWAP, claimed(44));
        require(PAPER.equals(stock.menuSlot(43)) && table.count() == 0, "table occupied key must not craft");
        var first = table.click(0, 8, Input.SWAP, claimed(45));
        require(PLANKS.equals(stock.menuSlot(44)) && table.count() == 4
                && first.stream().anyMatch(p -> p.slot() == 2 && stack("oak_log", 1).equals(p.stack()))
                && first.stream().anyMatch(p -> p.slot() == 45 && PLANKS.equals(p.stack())),
                "table maps key to shared hotbar and consumes only one ingredient");
        require(table.stats.takeAward().stats().equals(List.of(crafted(4))), "first table award");
        table.click(0, 8, Input.SWAP, Map.of());
        require(table.count() == 4 && table.stats.takeAward().stats().isEmpty(), "occupied result hotkey must not rerun");
        table.click(0, 0, Input.SWAP, claimed(37));
        require(PLANKS.equals(stock.menuSlot(36)) && table.count() == 8
                && table.stats.takeAward().stats().equals(List.of(crafted(8))),
                "second eligible key transfers the second ordinary result");
    }

    private static final class Menu {
        final PlayerStatistics stats = new PlayerStatistics(false);
        final StockPlayInventoryOwner owner = new StockPlayInventoryOwner(null, 0, () -> true);
        final boolean table;
        final int id;
        int state;
        final ArrayList<byte[]> sent = new ArrayList<>();
        Menu(boolean table) throws Exception {
            this.table = table;
            owner.bindStatistics(stats);
            owner.ingress().attach();
            if (table) {
                require(owner.openTable(() -> true, sent::add), "open table");
                var opened = PlayContainerPackets.readContent(sent.getLast(), ITEMS.stockMapCodec());
                id = opened.container();
                state = opened.state();
            } else {
                id = 0;
                state = owner.initialContent().state();
            }
        }
        void sync() throws Exception {
            sent.clear();
            if (table) owner.broadcastTable(sent::add);
            else owner.broadcastCommandInventory(sent::add);
            updates();
        }
        List<PlayContainerPackets.SlotUpdate<Stack>> click(int slot, int button, Input input,
                                                          Map<Short, HashedStack> claims) throws Exception {
            sent.clear();
            var header = new Header(id, state, (short)slot, (byte)button, input.ordinal());
            var payload = PlayContainerPackets.writeClick(header, new Predictions(claims, HashedStack.EMPTY), BOUNDS);
            if (table) owner.receiveTable(PlayContainerPackets.CLICK_ID, payload, sent::add);
            else owner.ingress().receive(PlayContainerPackets.CLICK_ID, payload, sent::add);
            return updates();
        }
        List<PlayContainerPackets.SlotUpdate<Stack>> updates() throws Exception {
            var changes = new ArrayList<PlayContainerPackets.SlotUpdate<Stack>>();
            for (var body : sent) {
                var r = new PacketReader(body);
                int packet = r.varInt();
                if (packet == CONTENT) {
                    state = PlayContainerPackets.readContent(body, ITEMS.stockMapCodec()).state();
                } else {
                    var update = PlayContainerPackets.readSlot(body, ITEMS.stockMapCodec());
                    require(update.container() == id && update.state() == ((state + 1) & 32767), "menu state");
                    state = update.state();
                    changes.add(update);
                }
            }
            return changes;
        }
        int count() { return stats.value("minecraft:crafted", "minecraft:oak_planks"); }
    }

    private static PlayStatsPackets.Stat crafted(int count) {
        var id = StatisticRegistry.VANILLA_26_4_1.find("minecraft:crafted", "minecraft:oak_planks").orElseThrow();
        return new PlayStatsPackets.Stat(PlayStatsPackets.Kind.CRAFTED, id.value(), count);
    }

    private static Map<Short, HashedStack> claimed(int n) {
        return Map.of((short)n, new HashedStack(StockItemData.id("minecraft:dirt"), 64, Map.of(), Set.of()));
    }
    private static Stack stack(String name, int count) {
        return new Stack(StockItemData.id("minecraft:" + name), count, List.of());
    }
    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
