package calcite.runtime;

import calcite.game.MobEffects.Kind;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayContainerPackets.HashedStack;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.StockItemData;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class StockStewCraftingTest {
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(), ITEMS.componentCount());
    private static final String EFFECTS = "minecraft:suspicious_stew_effects";
    private static final String EXACT_WIRE = "01ee0b010038010b3c";

    public static void main(String[] args) throws Exception {
        if (args.length == 0) { StandaloneSkip.missing("pinned stock bundle and registry export"); return; }
        if (args.length != 2) throw new IllegalArgumentException("stock bundle and registry export required");
        var registry = PinnedVanillaRegistrySnapshot.load(Path.of(args[1]));
        var catalog = StockCraftingRecipes.load(Path.of(args[0]), registry);
        var owner = new StockPlayInventoryOwner(null, 0, () -> true, catalog);
        owner.ingress().attach();
        var receipts = new ArrayList<StockPlayInventoryOwner.CraftReceipt>();
        owner.bindCraftReceipts(receipts::add);
        var inv = owner.inventory();
        var ingredients = List.of(stack("brown_mushroom"), stack("allium"), stack("bowl"), stack("red_mushroom"));
        for (int i = 0; i < ingredients.size(); i++) inv.setMenuSlot(i + 1, ingredients.get(i));
        var sent = new ArrayList<byte[]>();
        owner.broadcastCommandInventory(sent::add);
        var preview = inv.menuSlot(0);
        require(preview != null, "pinned allium stew did not appear in the crafting owner");
        require(receipts.isEmpty(), "preview emitted a craft receipt");
        require(catalog.recipes().stream().filter(r -> catalog.recipeId(r).startsWith("minecraft:suspicious_stew_from_"))
                .count() == 17, "all 17 pinned ordinary stew recipes belong to the catalog");
        for (int i = 0; i < ingredients.size(); i++)
            require(ingredients.get(i).equals(inv.menuSlot(i + 1)), "preview consumed an ingredient");
        var update = PlayContainerPackets.readSlot(sent.getFirst(), ITEMS.stockMapCodec());
        var reader = new PacketReader(sent.getFirst());
        reader.varInt(); reader.varInt(); reader.varInt();
        require(reader.i16() == 0 && preview.equals(update.stack())
                && Arrays.equals(HexFormat.of().parseHex(EXACT_WIRE), reader.rest(40)), "native allium result packet");
        require(StockItemData.hashVisiblePlay(preview).added().equals(
                Map.of(ITEMS.componentId(Component.SUSPICIOUS_STEW_EFFECTS), 415747403)), "native allium result hash");
        sent.clear();
        shift(owner, sent);
        for (int n = 0; n <= 4; n++) require(inv.menuSlot(n) == null, "take did not consume each ingredient once");
        require(preview.equals(inv.menuSlot(44)), "normal shift take must retain the stew effect");
        sent.clear();
        shift(owner, sent);
        require(sent.isEmpty() && receipts.equals(List.of(
                new StockPlayInventoryOwner.CraftReceipt("minecraft:suspicious_stew_from_allium", ingredients, false))),
                "only the accepted craft supplies the existing named recipe receipt");
        var persisted = StockPlayerSlots.write(new CompoundTag(Map.of()), inv, owner.selected());
        var reopened = new StockPlayInventoryOwner(persisted, 0, () -> true, catalog);
        var stew = reopened.inventory().menuSlot(44);
        require(preview.equals(stew), "stew effect must survive owner save and reopen");
        require(new LiveStockItemUseWorld(reopened, new StockPlayVitals(persisted), 1, ignored -> {}).consumable(stew) == null,
                "stew consumption remains unsupported");

        for (int i = 0; i < ingredients.size(); i++) inv.setMenuSlot(i + 1, ingredients.get(i));
        inv.setMenuSlot(2, stack("dirt"));
        owner.broadcastCommandInventory(ignored -> {});
        require(inv.menuSlot(0) == null, "unrelated ingredient accepted");

        var allium = new StewEffect(Kind.FIRE_RESISTANCE, 60);
        invalid(new StewEffects(List.of(allium, new StewEffect(Kind.REGENERATION, 140))), "nonstock list");
        invalid(new StewEffects(List.of(new StewEffect(Kind.FIRE_RESISTANCE, 61))), "nonstock duration");
        var pinned = new StewEffects(List.of(allium));
        require(StockItemData.fromSavedPlay(saved("bowl", pinned)).status() == StockItemData.Read.DecodedStatus.UNSUPPORTED,
                "other items may not receive these effects");
        require(StockItemData.fromSaved(saved("suspicious_stew", pinned)).status() == StockItemData.Read.DecodedStatus.UNSUPPORTED,
                "generic save projection must stay unchanged");
        refused(() -> ITEMS.writeCreative((short)36, preview), "stew recipe effect must stay out of creative");
    }

    private static void invalid(StewEffects effects, String reason) throws Exception {
        var raw = new Stack(StockItemData.id("minecraft:suspicious_stew"), 1,
                List.of(new Change(Component.SUSPICIOUS_STEW_EFFECTS, effects)));
        require(StockItemData.fromSavedPlay(saved("suspicious_stew", effects)).status()
                == StockItemData.Read.DecodedStatus.UNSUPPORTED, reason + " admitted on save");
        refused(() -> StockItemData.toSavedPlay(raw), reason + " emitted by live owner");
        var wire = new PacketWriter();
        ITEMS.stockModelCodec().write(wire, raw);
        refused(() -> ITEMS.stockMapCodec().read(new PacketReader(wire.toByteArray())), reason + " admitted on wire");
    }
    private static CompoundTag saved(String item, StewEffects effects) {
        return new CompoundTag(Map.of("id", new StringTag("minecraft:" + item), "components",
                new CompoundTag(Map.of(EFFECTS, StockItemData.savedComponent(effects)))));
    }
    private static void shift(StockPlayInventoryOwner owner, List<byte[]> sent) throws Exception {
        var h = new PlayContainerPackets.Header(0, owner.initialContent().state(), (short)0, (byte)0,
                PlayContainerPackets.Input.QUICK_MOVE.ordinal());
        var p = new PlayContainerPackets.Predictions(Map.of(), HashedStack.EMPTY);
        owner.ingress().receive(PlayContainerPackets.CLICK_ID, PlayContainerPackets.writeClick(h, p, BOUNDS), sent::add);
    }
    @FunctionalInterface private interface Check { void run() throws Exception; }
    private static void refused(Check check, String reason) throws Exception {
        try { check.run(); }
        catch (ProtocolException expected) { return; }
        throw new AssertionError(reason);
    }
    private static Stack stack(String name) { return new Stack(StockItemData.id("minecraft:" + name), 1, List.of()); }
    private static void require(boolean yes, String detail) { if (!yes) throw new AssertionError(detail); }
}
