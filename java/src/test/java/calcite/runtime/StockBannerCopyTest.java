package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class StockBannerCopyTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final String WIRE="01b00b0200060800064b65657065724b01270b";

    public static void main(String[] args)throws Exception {
        if(args.length==0){StandaloneSkip.missing("pinned stock bundle and registry export");return;}
        if(args.length!=2)throw new IllegalArgumentException("stock bundle and registry export required");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[1]));
        var catalog=StockCraftingRecipes.load(Path.of(args[0]),registry);
        var owner=owner(catalog,1,"red_banner",false);
        var inv=owner.inventory();
        var sent=new ArrayList<byte[]>();
        Stack original=inv.menuSlot(36), blank=inv.menuSlot(37);
        click(owner,36,sent);click(owner,1,sent);click(owner,37,sent);sent.clear();click(owner,2,sent);
        require(original.equals(inv.menuSlot(1))&&blank.equals(inv.menuSlot(2)),
                "preview changed source or blank");
        var preview=inv.menuSlot(0);
        require(preview!=null&&preview.equals(original),"stock banner copy recipe did not preview the original pattern");
        var update=PlayContainerPackets.readSlot(sent.getFirst(),ITEMS.stockMapCodec());
        require(update.slot()==0&&preview.equals(update.stack()),"menu didn't send preview first");
        var reader=new PacketReader(sent.getFirst());
        reader.varInt();reader.varInt();reader.varInt();reader.i16();
        require(Arrays.equals(HexFormat.of().parseHex(WIRE),reader.rest(60)),"copy preview wire differs from native");

        sent.clear();click(owner,0,sent);
        require(original.equals(inv.menuSlot(1))&&inv.menuSlot(2)==null&&inv.menuSlot(0)==null
                &&original.equals(owner.initialContent().cursor()),"only the blank is consumed; original is returned whole");
        sent.clear();click(owner,0,sent,StockItemData.hashVisiblePlay(original));
        require(sent.isEmpty()&&original.equals(inv.menuSlot(1))&&original.equals(owner.initialContent().cursor()),
                "repeat cannot create a second copy with the blank used");
        click(owner,9,sent);
        owner.ingress().receive(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(0),ignored->{});
        var persisted=StockPlayerSlots.write(new CompoundTag(Map.of()),inv,owner.selected());
        var reopened=new StockPlayInventoryOwner(persisted,owner.selected(),()->true,catalog);
        var stock=reopened.inventory().snapshot(owner.selected()).items();
        require(stock.size()==1&&stock.getFirst().stack().equals(new Stack(original.item(),2,original.patch())),
                "saved stock contains exactly the original and its copy");

        require(!hasPreview(owner(catalog,1,"green_banner",false)),"wrong color must not copy");
        require(!hasPreview(owner(catalog,1,"red_banner",true)),"both patterned must not copy");
        require(hasPreview(owner(catalog,6,"red_banner",false)),"six patterns must copy");
        require(!hasPreview(owner(catalog,7,"red_banner",false)),"seven patterns must not copy");
    }

    private static boolean hasPreview(StockPlayInventoryOwner owner)throws Exception {
        var sent=new ArrayList<byte[]>();
        click(owner,36,sent);click(owner,1,sent);click(owner,37,sent);click(owner,2,sent);
        return owner.inventory().menuSlot(0)!=null;
    }

    private static StockPlayInventoryOwner owner(StockCraftingRecipes recipes,int layers,String color,boolean secondPatterned)
            throws ProtocolException {
        var slots=new ListTag(10,List.of(banner("red_banner",0,"Keeper",layers),
                banner(color,1,"Blank",secondPatterned?1:0)));
        var owner=new StockPlayInventoryOwner(new CompoundTag(Map.of("Inventory",slots)),0,()->true,recipes);
        owner.ingress().attach();
        return owner;
    }

    private static CompoundTag banner(String name,int slot,String label,int layers) {
        var patch=new LinkedHashMap<String,Tag>();
        patch.put("minecraft:custom_name",new StringTag(label));
        if(layers>0) {
            var stripe=new CompoundTag(Map.of("pattern",new StringTag("minecraft:stripe_top"),"color",new StringTag("blue")));
            patch.put("minecraft:banner_patterns",new ListTag(10,java.util.Collections.nCopies(layers,stripe)));
        }
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"Slot",new ByteTag((byte)slot),
                "components",new CompoundTag(patch)));
    }

    private static void click(StockPlayInventoryOwner owner,int slot,List<byte[]> sent)throws Exception {
        click(owner,slot,sent,PlayContainerPackets.HashedStack.EMPTY);
    }
    private static void click(StockPlayInventoryOwner owner,int slot,List<byte[]> sent,
                              PlayContainerPackets.HashedStack carried)throws Exception {
        var h=new PlayContainerPackets.Header(0,owner.initialContent().state(),(short)slot,(byte)0,
                PlayContainerPackets.Input.PICKUP.ordinal());
        var p=new PlayContainerPackets.Predictions(Map.of(),carried);
        owner.ingress().receive(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(h,p,BOUNDS),sent::add);
    }

    private static void require(boolean yes,String detail) {if(!yes)throw new AssertionError(detail);}
}
