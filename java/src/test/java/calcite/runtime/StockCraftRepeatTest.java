package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayContainerPackets.Header;
import calcite.wire.PlayContainerPackets.Input;
import calcite.wire.PlayContainerPackets.Predictions;
import calcite.wire.PlayContainerPackets.HashedStack;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Fireworks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class StockCraftRepeatTest {
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(), ITEMS.componentCount());

    public static void main(String[] args) throws Exception {
        if (args.length == 0) { StandaloneSkip.missing("pinned stock bundle and registry export"); return; }
        if (args.length != 2) throw new IllegalArgumentException("stock bundle and registry export required");
        var registry = PinnedVanillaRegistrySnapshot.load(Path.of(args[1]));
        var catalog = StockCraftingRecipes.load(Path.of(args[0]), registry);
        var campfire = new Table(catalog, List.of(stack("stick", 1), stack("stick", 1), stack("coal", 1),
                stack("stick", 1), stack("oak_log", 2), stack("oak_log", 1), stack("oak_log", 1)));
        campfire.fill(2, 4, 5, 6, 7, 8, 9);
        require(stack("campfire", 1).equals(campfire.slots[0]), "pinned campfire preview");
        campfire.click(0, 0, Input.QUICK_MOVE);
        var stock = campfire.owner.inventory();
        require(stack("oak_log", 1).equals(campfire.slots[7])
                && stack("oak_planks", 4).equals(campfire.slots[0]), "shift-take crossed into a different recipe result");
        require(stack("campfire", 1).equals(stock.menuSlot(44)) && stock.menuSlot(43) == null
                && campfire.crafted("campfire") == 1 && campfire.crafted("oak_planks") == 0,
                "only the original result may enter inventory or statistics");
        campfire.click(0, 0, Input.QUICK_MOVE);
        require(stack("oak_planks", 4).equals(stock.menuSlot(43)) && campfire.slots[0] == null
                && campfire.slots[7] == null && campfire.crafted("oak_planks") == 4,
                "a new click can take the planks");

        var rockets = new Table(catalog, List.of(stack("paper", 2), stack("gunpowder", 2),
                stack("gunpowder", 2), stack("gunpowder", 1)));
        rockets.fill(1, 2, 3, 4);
        rockets.click(0, 0, Input.QUICK_MOVE);
        var stores = rockets.owner.inventory();
        require(flight(stores.menuSlot(44)) == 3 && flight(stores.menuSlot(43)) == 2 && rockets.slots[0] == null
                && rockets.crafted("firework_rocket") == 6, "same result item must repeat even when its component changes");
    }

    private static final class Table {
        final StockPlayInventoryOwner owner;
        final PlayerStatistics stats = new PlayerStatistics(false);
        final Stack[] slots = new Stack[46];
        final ArrayList<byte[]> sent = new ArrayList<>();
        final int id;
        int state;
        Table(StockCraftingRecipes recipes, List<Stack> stock) throws Exception {
            owner = new StockPlayInventoryOwner(null, 0, () -> true, recipes);
            owner.bindStatistics(stats);
            owner.ingress().attach();
            for (int i = 0; i < stock.size(); i++) owner.inventory().setMenuSlot(36 + i, stock.get(i));
            require(owner.openTable(() -> true, sent::add), "open table");
            var opened = PlayContainerPackets.readContent(sent.getLast(), ITEMS.stockMapCodec());
            id = opened.container();
            state = opened.state();
            opened.slots().toArray(slots);
        }
        void fill(int... grid) throws Exception {
            for (int i = 0; i < grid.length; i++) click(grid[i], i, Input.SWAP);
        }
        void click(int slot, int button, Input input) throws Exception {
            sent.clear();
            var h = new Header(id, state, (short)slot, (byte)button, input.ordinal());
            var click = PlayContainerPackets.writeClick(h, new Predictions(Map.of(), HashedStack.EMPTY), BOUNDS);
            owner.receiveTable(PlayContainerPackets.CLICK_ID, click, sent::add);
            for (var body : sent) {
                var update = PlayContainerPackets.readSlot(body, ITEMS.stockMapCodec());
                require(update.container() == id && update.state() == ((state + 1) & 32767), "crafting table state");
                state = update.state();
                slots[update.slot()] = update.stack();
            }
        }
        int crafted(String item) { return stats.value("minecraft:crafted", "minecraft:" + item); }
    }
    private static int flight(Stack stack) {
        require(stack != null && stack.count() == 3, "rocket stack size");
        var value = ITEMS.effective(stack, Component.FIREWORKS);
        require(value instanceof Fireworks, "missing rocket flight component");
        return ((Fireworks)value).flight();
    }
    private static Stack stack(String name, int count) {
        return new Stack(StockItemData.id("minecraft:" + name), count, List.of());
    }
    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
