package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.ItemLiteral;
import calcite.wire.ScalarItemStacks.ItemRarity;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class StockMenuComponentOrderTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final int PAPER = StockItemData.id("minecraft:paper");
    private static final Change LABEL = new Change(Component.CUSTOM_NAME,new ItemLiteral("Label"));
    private static final Change RARE = new Change(Component.RARITY,ItemRarity.RARE);
    private static final Change EPIC = new Change(Component.RARITY,ItemRarity.EPIC);

    public static void main(String[] args) throws Exception {
        var owner = new StockPlayInventoryOwner(null,0,()->true);
        var inv = owner.inventory();
        var sent = new ArrayList<byte[]>();
        var source = new Stack(PAPER,2,List.of(LABEL,RARE));
        var target = new Stack(PAPER,1,List.of(RARE,LABEL));
        var other = new Stack(PAPER,1,List.of(EPIC,LABEL));
        inv.setMenuSlot(36,source);
        inv.setMenuSlot(9,target);
        inv.setMenuSlot(10,other);
        owner.ingress().attach();
        owner.broadcastCommandInventory(ignored->{});
        click(owner,36,sent);
        sent.clear();
        click(owner,9,sent);
        var merged = new Stack(PAPER,3,target.patch());
        require(inv.menuSlot(9).equals(merged)&&owner.initialContent().cursor()==null,
                "existing menu must merge unordered equal patches");
        require(sent.size()==1&&PlayContainerPackets.readSlot(sent.getFirst(),ITEMS.stockMapCodec()).stack().equals(merged),
                "one repair with destination patch byte order unchanged");
        sent.clear();
        var sameDifferentOrder = new Stack(PAPER,3,source.patch());
        inv.setMenuSlot(9,sameDifferentOrder);
        owner.broadcastCommandInventory(sent::add);
        require(sent.isEmpty()&&inv.menuSlot(9)==sameDifferentOrder,
                "order-only server storage change does not rewrite or resend the stack");
        click(owner,9,sent);
        sent.clear();
        click(owner,10,sent);
        require(sameDifferentOrder.equals(inv.menuSlot(10))&&other.equals(owner.initialContent().cursor()),
                "changing a value still swaps; it cannot merge");

        var removalOwner = new StockPlayInventoryOwner(null,0,()->true);
        var removalInventory = removalOwner.inventory();
        var present = new Stack(PAPER,2,List.of(LABEL));
        var removed = new Stack(PAPER,1,List.of(LABEL,new Change(Component.ITEM_MODEL,null)));
        removalInventory.setMenuSlot(36,present);
        removalInventory.setMenuSlot(9,removed);
        removalOwner.ingress().attach();removalOwner.broadcastCommandInventory(ignored->{});
        click(removalOwner,36,sent);
        click(removalOwner,9,sent);
        require(present.equals(removalInventory.menuSlot(9))&&removed.equals(removalOwner.initialContent().cursor()),
                "absence and explicit removal are not equivalent");
        refuses(Map.of("minecraft:custom_name",new StringTag("Label"),"custom_name",new StringTag("Label")));
        refuses(Map.of("minecraft:rarity",new IntTag(2)));
    }

    private static void click(StockPlayInventoryOwner owner,int slot,List<byte[]> out) throws Exception {
        var h=new PlayContainerPackets.Header(0,owner.initialContent().state(),(short)slot,(byte)0,
                PlayContainerPackets.Input.PICKUP.ordinal());
        var incorrect=new PlayContainerPackets.HashedStack(StockItemData.id("minecraft:stone"),64,Map.of(),java.util.Set.of());
        var p=new PlayContainerPackets.Predictions(Map.of((short)slot,incorrect),PlayContainerPackets.HashedStack.EMPTY);
        owner.ingress().receive(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(h,p,BOUNDS),out::add);
    }

    private static void refuses(Map<String,Tag> entries) throws Exception {
        var slot=new CompoundTag(Map.of("Slot",new ByteTag((byte)0),"id",new StringTag("minecraft:paper"),
                "components",new CompoundTag(entries)));
        var data=new CompoundTag(Map.of("Inventory",new ListTag(10,List.of(slot))));
        try {
            new StockPlayInventoryOwner(data,0,()->true);
            throw new AssertionError("duplicate or malformed saved components unexpectedly accepted");
        } catch (ProtocolException expected) { }
    }

    private static void require(boolean yes,String message) {if(!yes)throw new AssertionError(message);}
}
