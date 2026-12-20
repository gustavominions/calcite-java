package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.StockItemContents.Pot;
import calcite.world.StockItemData;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class StockDecoratedPotTest {
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(), ITEMS.componentCount());
    private static final String WIRE = "01940301004d01db0c010000018e0901000001ef0c01000001e80c010000";

    public static void main(String[] args) throws Exception {
        if (args.length == 0) { StandaloneSkip.missing("pinned stock bundle and registry export"); return; }
        if (args.length != 2) throw new IllegalArgumentException("stock bundle and registry export required");
        var registry = PinnedVanillaRegistrySnapshot.load(Path.of(args[1]));
        var catalog = StockCraftingRecipes.load(Path.of(args[0]), registry);
        var bench = new Bench(catalog, false);
        var fourth = bench.cross();
        var preview = bench.slots[0];
        require(preview != null, "named stock sherds did not preview a decorated pot");
        require(bench.receipts.isEmpty(),"computed preview cannot publish crafting progress");
        require(bench.slots[2].equals(stack("archer_pottery_sherd", 2))
                && bench.slots[4].equals(stack("brick", 1))
                && bench.slots[6].equals(stack("skull_pottery_sherd", 1))
                && bench.slots[8].equals(stack("miner_pottery_sherd", 1)), "preview consumed ingredients");
        var reader = new PacketReader(fourth.getFirst());
        reader.varInt(); reader.varInt(); reader.varInt();
        require(reader.i16() == 0 && Arrays.equals(HexFormat.of().parseHex(WIRE), reader.rest(60)),
                "decorated pot preview wire differs from native");
        int component = ITEMS.componentId(Component.POT_DECORATIONS);
        require(StockItemData.hashVisiblePlay(preview).added().equals(Map.of(component, -229488540)),
                "decorated pot preview hash differs from native");

        bench.click(0, 0, PlayContainerPackets.Input.QUICK_MOVE);
        require(bench.slots[0] == null && bench.slots[2].equals(stack("archer_pottery_sherd", 1))
                && bench.slots[4] == null && bench.slots[6] == null && bench.slots[8] == null
                && preview.equals(bench.owner.inventory().menuSlot(44)), "result must consume one of each and keep the sherd order");
        require(bench.click(0, 0, PlayContainerPackets.Input.QUICK_MOVE).isEmpty(), "empty result took twice");
        require(bench.receipts.equals(List.of(new StockPlayInventoryOwner.CraftReceipt("minecraft:decorated_pot",
                Arrays.asList(null,stack("archer_pottery_sherd",2),null,stack("brick",1),null,
                        stack("skull_pottery_sherd",1),null,stack("miner_pottery_sherd",1),null),true))),
                "one special pot receipt with exact original stock grid");
        bench.owner.receiveTable(PlayContainerPackets.CLOSE_ID, PlayContainerPackets.writeClose(bench.id), ignored -> {});
        var saved = StockPlayerSlots.write(new CompoundTag(Map.of()), bench.owner.inventory(), 0);
        var restored = new StockPlayInventoryOwner(saved, 0, () -> true, catalog);
        require(preview.equals(restored.inventory().menuSlot(44)), "decorated pot must survive owner save and reopen");

        var bricks = new Bench(catalog, false, true);
        bricks.cross();
        require(bricks.slots[0].equals(stack("decorated_pot", 1)),
                "all-brick pot must omit the default decoration patch");
        bricks.click(0,0,PlayContainerPackets.Input.QUICK_MOVE);
        require(bricks.receipts.size()==1&&!bricks.receipts.getFirst().special()
                &&bricks.receipts.getFirst().recipe().equals("minecraft:decorated_pot_simple"),
                "ordinary all-brick result keeps its different, non-special identity");
        var blocked = new Bench(catalog, false);
        blocked.click(5, 4, PlayContainerPackets.Input.SWAP);
        blocked.cross();
        require(blocked.slots[0] == null, "extra center item must not craft");
        blocked.click(0,0,PlayContainerPackets.Input.QUICK_MOVE);
        require(blocked.receipts.isEmpty(),"refused computed recipe cannot publish a receipt");
        var named = new Bench(catalog, true);
        named.cross();
        require(named.slots[0] == null, "nested sherd patch must not enter the recipe");

        var namedSherd = named.slots[2];
        var plain = stack("brick", 1);
        var unsupported = new Stack(preview.item(), 1,
                List.of(new Change(Component.POT_DECORATIONS, new Pot(
                        new Stack(namedSherd.item(), 1, namedSherd.patch()), plain, plain, plain))));
        refused(() -> StockItemData.toSavedPlay(unsupported), "nested patch on live save");
        var detached = new PacketWriter();
        ITEMS.stockModelCodec().write(detached, unsupported);
        refused(() -> ITEMS.stockMapCodec().read(new PacketReader(detached.toByteArray())), "nested patch on live wire");
        require(StockItemData.fromSavedPlay(new CompoundTag(Map.of("id", new StringTag("minecraft:decorated_pot"),
                "components", new CompoundTag(Map.of("minecraft:pot_decorations",
                StockItemData.savedComponent(unsupported.patch().getFirst().value())))))).status()
                == StockItemData.Read.DecodedStatus.UNSUPPORTED, "nested patch on live reopen");
        refused(() -> ITEMS.writeCreative((short)36, preview), "pot decorations must stay out of creative admission");
    }

    private static final class Bench {
        final StockPlayInventoryOwner owner;
        final ArrayList<byte[]> output = new ArrayList<>();
        final ArrayList<StockPlayInventoryOwner.CraftReceipt> receipts = new ArrayList<>();
        final Stack[] slots = new Stack[46];
        final int id;
        int state;
        Bench(StockCraftingRecipes catalog, boolean named) throws Exception { this(catalog, named, false); }
        Bench(StockCraftingRecipes catalog, boolean named, boolean bricks) throws Exception {
            owner = new StockPlayInventoryOwner(null, 0, () -> true, catalog);
            owner.bindCraftReceipts(receipts::add);
            owner.ingress().attach();
            var stock = owner.inventory();
            var archer = stack(bricks ? "brick" : "archer_pottery_sherd", 2);
            stock.setMenuSlot(36, named ? new Stack(archer.item(), archer.count(),
                    List.of(new Change(Component.CUSTOM_NAME, new ItemLiteral("Keeper")))) : archer);
            stock.setMenuSlot(37, stack("brick", 1));
            stock.setMenuSlot(38, stack(bricks ? "brick" : "skull_pottery_sherd", 1));
            stock.setMenuSlot(39, stack(bricks ? "brick" : "miner_pottery_sherd", 1));
            stock.setMenuSlot(40, stack("dirt", 1));
            require(owner.openTable(() -> true, output::add), "open table");
            var content = PlayContainerPackets.readContent(output.getLast(), ITEMS.stockMapCodec());
            id = content.container();
            state = content.state();
            content.slots().toArray(slots);
        }
        List<byte[]> cross() throws Exception {
            click(2, 0, PlayContainerPackets.Input.SWAP);
            click(4, 1, PlayContainerPackets.Input.SWAP);
            click(6, 2, PlayContainerPackets.Input.SWAP);
            return click(8, 3, PlayContainerPackets.Input.SWAP);
        }
        List<byte[]> click(int slot, int button, PlayContainerPackets.Input input) throws Exception {
            output.clear();
            var header = new PlayContainerPackets.Header(id, state, (short)slot, (byte)button, input.ordinal());
            var claims = new PlayContainerPackets.Predictions(Map.of(), PlayContainerPackets.HashedStack.EMPTY);
            owner.receiveTable(PlayContainerPackets.CLICK_ID, PlayContainerPackets.writeClick(header, claims, BOUNDS), output::add);
            for (var body : output) {
                var update = PlayContainerPackets.readSlot(body, ITEMS.stockMapCodec());
                require(update.container() == id && update.state() == ((state + 1) & 32767), "table state");
                slots[update.slot()] = update.stack();
                state = update.state();
            }
            return List.copyOf(output);
        }
    }

    @FunctionalInterface private interface Check { void run() throws Exception; }
    private static void refused(Check check, String detail) throws Exception {
        try { check.run(); }
        catch (ProtocolException expected) { return; }
        throw new AssertionError(detail);
    }
    private static Stack stack(String name, int count) {
        return new Stack(StockItemData.id("minecraft:" + name), count, List.of());
    }
    private static void require(boolean result, String detail) { if (!result) throw new AssertionError(detail); }
}
