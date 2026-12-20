package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.StockItemData;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class StockRocketDefaultCraftTest {
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();
    private static final String FIREWORKS = "minecraft:fireworks";
    private static final int ROCKET = StockItemData.id("minecraft:firework_rocket");
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(), ITEMS.componentCount());

    public static void main(String[] args) throws Exception {
        if (args.length == 0) { StandaloneSkip.missing("pinned stock bundle and registry export"); return; }
        if (args.length != 2) throw new IllegalArgumentException("stock bundle and registry export required");
        var registry = PinnedVanillaRegistrySnapshot.load(Path.of(args[1]));
        var catalog = StockCraftingRecipes.load(Path.of(args[0]), registry);
        var flightTwo = new Fireworks(2, List.of());
        var decorated = new Fireworks(1, List.of(new FireworkExplosion(FireworkShape.STAR,
                List.of(16711680), List.of(), false, false)));
        var saved = new CompoundTag(Map.of("Inventory", new ListTag(10, List.of(
                row(8, Map.of(FIREWORKS, StockItemData.savedComponent(new Fireworks(1, List.of())))),
                row(7, Map.of(FIREWORKS, StockItemData.savedComponent(flightTwo))),
                row(6, Map.of("!" + FIREWORKS, new CompoundTag(Map.of()))),
                row(5, Map.of(FIREWORKS, StockItemData.savedComponent(decorated))),
                row(4, Map.of())))));
        var owner = new StockPlayInventoryOwner(saved, 0, () -> true, catalog);
        var receipts = new ArrayList<StockPlayInventoryOwner.CraftReceipt>();
        owner.bindCraftReceipts(receipts::add);
        owner.ingress().attach();
        var inv = owner.inventory();

        craft(owner, false);
        require(rockets(8).equals(inv.menuSlot(44)), "simple craft did not merge with the saved default rocket");
        require(rockets(5).equals(inv.menuSlot(40)) && receipts.size() == 1,
                "merge must use last compatible stock only and emit one craft receipt");
        craft(owner, true);
        require(rockets(11).equals(inv.menuSlot(44)) && receipts.size() == 2
                && receipts.getLast().recipe().equals("minecraft:firework_rocket"),
                "component-aware recipe must also merge its stock default output");

        var persisted = StockPlayerSlots.write(saved, inv, owner.selected());
        var reopened = new StockPlayInventoryOwner(persisted, 0, () -> true, catalog).inventory();
        require(rockets(11).equals(reopened.menuSlot(44))
                && wire(reopened.menuSlot(44)).equals("0b8a0b0000")
                && wire(reopened.menuSlot(40)).equals("058a0b0000"), "plain rocket must keep the native default wire");
        var removed = reopened.menuSlot(42);
        require(removed.patch().equals(List.of(new Change(Component.FIREWORKS, null)))
                && ITEMS.effective(removed, Component.FIREWORKS) == null
                && wire(removed).equals("058a0b000148"), "explicit removal must survive and stay distinct");
        require(new Fireworks(1, List.of()).equals(ITEMS.effective(reopened.menuSlot(44), Component.FIREWORKS))
                && flightTwo.equals(ITEMS.effective(reopened.menuSlot(43), Component.FIREWORKS))
                && decorated.equals(ITEMS.effective(reopened.menuSlot(41), Component.FIREWORKS))
                && reopened.menuSlot(43).count() == 5 && reopened.menuSlot(41).count() == 5,
                "the stock default must not erase distinct flight or decoration variants");

        var basic = new Stack(ROCKET, 1, List.of(new Change(Component.FIREWORKS, flightTwo)));
        try {
            ITEMS.writeCreative((short)36, basic);
            throw new AssertionError("creative firework projection widened");
        } catch (ProtocolException expected) {}
    }

    private static void craft(StockPlayInventoryOwner owner, boolean star) throws Exception {
        var inv = owner.inventory();
        inv.setMenuSlot(1, stack("paper"));
        inv.setMenuSlot(2, stack("gunpowder"));
        if (star) inv.setMenuSlot(3, stack("firework_star"));
        owner.broadcastCommandInventory(ignored -> {});
        var h = new PlayContainerPackets.Header(0, owner.initialContent().state(), (short)0, (byte)0,
                PlayContainerPackets.Input.QUICK_MOVE.ordinal());
        var p = new PlayContainerPackets.Predictions(Map.of(), PlayContainerPackets.HashedStack.EMPTY);
        owner.ingress().receive(PlayContainerPackets.CLICK_ID, PlayContainerPackets.writeClick(h, p, BOUNDS), ignored -> {});
        for (int n = 0; n <= 4; n++) require(inv.menuSlot(n) == null, "normal craft exhausted its input");
    }
    private static CompoundTag row(int slot, Map<String, Tag> patch) {
        if (patch.isEmpty()) return new CompoundTag(Map.of("Slot", new ByteTag((byte)slot),
                "id", new StringTag("minecraft:firework_rocket"), "count", new IntTag(5)));
        return new CompoundTag(Map.of("Slot", new ByteTag((byte)slot), "id", new StringTag("minecraft:firework_rocket"),
                "count", new IntTag(5), "components", new CompoundTag(patch)));
    }
    private static String wire(Stack stack) throws ProtocolException {
        var writer = new PacketWriter();
        ITEMS.stockMapCodec().write(writer, stack);
        return HexFormat.of().formatHex(writer.toByteArray());
    }
    private static Stack rockets(int count) { return new Stack(ROCKET, count, List.of()); }
    private static Stack stack(String name) { return new Stack(StockItemData.id("minecraft:" + name), 1, List.of()); }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
