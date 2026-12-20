package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.world.StockItemData;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class StockShieldDecorationPreviewTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final String WIRE="01bf0b040003070608000553617665644b01270b4c0e";

    public static void main(String[] args)throws Exception {
        if(args.length==0){StandaloneSkip.missing("pinned stock bundle and registry export");return;}
        if(args.length!=2)throw new IllegalArgumentException("stock bundle and registry export required");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[1]));
        var catalog=StockCraftingRecipes.load(Path.of(args[0]),registry);
        var shieldPatch=new LinkedHashMap<String,Tag>();
        shieldPatch.put("minecraft:damage",new IntTag(7));
        shieldPatch.put("minecraft:custom_name",new StringTag("Saved"));
        var patterns=new ListTag(10,List.of(new CompoundTag(Map.of(
                "pattern",new StringTag("minecraft:stripe_top"),"color",new StringTag("blue")))));
        var bannerPatch=Map.<String,Tag>of("minecraft:banner_patterns",patterns);
        // First exercise unadorned banner input, so the negative baseline reaches the actual recipe.
        var plain=owner(catalog,shieldPatch,Map.of());
        var blankUpdates=new ArrayList<byte[]>();
        click(plain,36,blankUpdates);click(plain,1,blankUpdates);
        click(plain,37,blankUpdates);click(plain,2,blankUpdates);
        require(plain.inventory().menuSlot(0)!=null,"verified shield decoration recipe did not preview");

        var owner=owner(catalog,shieldPatch,bannerPatch);
        var inv=owner.inventory();
        var sent=new ArrayList<byte[]>();
        click(owner,36,sent);click(owner,1,sent);
        click(owner,37,sent);
        sent.clear();
        click(owner,2,sent);
        require(inv.menuSlot(1).count()==1&&inv.menuSlot(2).count()==1
                &&owner.initialContent().cursor()==null,"preview consumed or fabricated ingredients");
        var first=PlayContainerPackets.readSlot(sent.getFirst(),ITEMS.stockMapCodec());
        require(first.slot()==0&&first.stack()!=null,"first result preview slot is zero");
        var r=new PacketReader(sent.getFirst());
        r.varInt();r.varInt();r.varInt();r.i16();
        require(Arrays.equals(r.rest(60),HexFormat.of().parseHex(WIRE)),"shield preview differs from native item bytes");
        var saved=StockItemData.toSavedPlay(first.stack());
        var patch=(CompoundTag)saved.children().get("components");
        require(patch.children().get("minecraft:damage").equals(new IntTag(7))
                &&patch.children().get("minecraft:custom_name").equals(new StringTag("Saved"))
                &&patch.children().get("minecraft:base_color").equals(new StringTag("red"))
                &&patch.children().get("minecraft:banner_patterns").equals(patterns),"preview lost shield or banner fields");
        inv.setMenuSlot(3,new ScalarItemStacks.Stack(StockItemData.id("minecraft:paper"),1,List.of()));
        owner.broadcastCommandInventory(ignored->{});
        require(inv.menuSlot(0)==null,"extra input allowed a preview");
        inv.setMenuSlot(3,null);
        inv.setMenuSlot(1,first.stack());
        owner.broadcastCommandInventory(ignored->{});
        require(inv.menuSlot(0)==null,"patterned shield could be decorated again");

        var inline = new ListTag(10,List.of(new CompoundTag(Map.of("pattern",
                new CompoundTag(Map.of("asset_id",new StringTag("example:pattern"),
                        "translation_key",new StringTag("item.example.pattern"))),"color",new StringTag("blue")))));
        var unknown = new ListTag(10,List.of(new CompoundTag(Map.of("pattern",new StringTag("example:missing"),
                "color",new StringTag("blue")))));
        for (var outside:List.of(inline,unknown)) try {
            owner(catalog,shieldPatch,Map.of("minecraft:banner_patterns",outside));
            throw new AssertionError("inline or unknown banner pattern loaded into a live saved slot");
        } catch (ProtocolException expected) { }
        try {
            ITEMS.writeCreative((short)36,first.stack());
            throw new AssertionError("creative field admission changed");
        } catch (ProtocolException expected) { }
    }

    private static StockPlayInventoryOwner owner(StockCraftingRecipes catalog,Map<String,Tag> shield,Map<String,Tag> banner)
            throws ProtocolException {
        var slots = new ListTag(10,List.of(saved("shield",0,shield),saved("red_banner",1,banner)));
        var owner=new StockPlayInventoryOwner(new CompoundTag(Map.of("Inventory",slots)),0,()->true,catalog);
        owner.ingress().attach();
        return owner;
    }

    private static CompoundTag saved(String item,int slot,Map<String,Tag> components) {
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+item),"Slot",new ByteTag((byte)slot),
                "components",new CompoundTag(components)));
    }

    private static void click(StockPlayInventoryOwner owner,int slot,List<byte[]> sent)throws Exception {
        var h=new PlayContainerPackets.Header(0,owner.initialContent().state(),(short)slot,(byte)0,
                PlayContainerPackets.Input.PICKUP.ordinal());
        var p=new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY);
        owner.ingress().receive(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(h,p,BOUNDS),sent::add);
    }

    private static void require(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
}
