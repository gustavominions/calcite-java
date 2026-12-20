package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class StockPlayerGridQuickMoveTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());

    public static void main(String[] args) throws Exception {
        var owner=new StockPlayInventoryOwner(null,3,()->true);
        var sent=new ArrayList<byte[]>();
        var stats=new PlayerStatistics(false);
        var inventory=owner.inventory();
        owner.bindCraftStatistics(stats);
        for(int n=0;n<PlayerInventory.SLOTS;n++) inventory.setSlot(n,3,stack("dirt",64));
        inventory.setMenuSlot(9,stack("oak_log",62));
        inventory.setMenuSlot(39,stack("oak_log",63));
        inventory.setMenuSlot(1,stack("oak_log",5));
        owner.ingress().attach();
        owner.broadcastCommandInventory(sent::add);
        sent.clear();
        shift(owner,1,sent);
        require(inventory.menuSlot(1).equals(stack("oak_log",2)),"grid shift must retain only the unmerged remainder");
        require(inventory.menuSlot(9).equals(stack("oak_log",64))&&inventory.menuSlot(39).equals(stack("oak_log",64)),
                "merge into main then selected slot, to capacity");
        require(slots(sent).equals(List.of(1,9,39)),"ordinary dirty grid/main/hotbar packet order");
        require(stats.takeAward().stats().isEmpty()&&inventory.menuSlot(0).equals(stack("oak_planks",4)),
                "moving ingredient did not craft");
        sent.clear();shift(owner,1,sent);
        require(sent.isEmpty()&&inventory.menuSlot(1).count()==2,"full inventory retry is nonmutating");

        // Leave room for one item in the first ordinary storage slot as well as the selected stack.
        inventory.setMenuSlot(9,stack("oak_log",63));
        inventory.setMenuSlot(39,stack("oak_log",63));
        inventory.setMenuSlot(1,stack("oak_log",1));
        owner.broadcastCommandInventory(ignored->{});
        shift(owner,1,sent);
        require(inventory.menuSlot(9).count()==64&&inventory.menuSlot(39).count()==63,
                "lower menu destination outranks selected-stack merge");

        var armor=new StockPlayInventoryOwner(null,0,()->true);
        var worn=armor.inventory();
        int helmet=StockItemData.id("minecraft:diamond_helmet");
        int binding=StockEnchantmentRegistry.builtin().index("minecraft:binding_curse");
        var bound=new Stack(helmet,1,List.of(new ScalarItemStacks.Change(ScalarItemStacks.Component.ENCHANTMENTS,
                new ScalarItemStacks.EnchantmentValue(binding,1))));
        worn.setMenuSlot(5,bound);
        armor.ingress().attach();armor.broadcastCommandInventory(ignored->{});
        sent.clear();shift(armor,5,sent);
        require(sent.isEmpty()&&worn.menuSlot(5)==bound&&worn.menuSlot(9)==null,"binding-cursed armor still refuses");
        var plain=new Stack(helmet,1,List.of());
        worn.setMenuSlot(5,plain);
        armor.broadcastCommandInventory(ignored->{});
        shift(armor,5,sent);
        require(worn.menuSlot(5)==null&&worn.menuSlot(9).equals(plain)&&slots(sent).equals(List.of(5,9)),
                "ordinary armor clearance chose first main-inventory slot");
    }

    private static void shift(StockPlayInventoryOwner owner,int slot,List<byte[]> output)throws Exception {
        var h=new PlayContainerPackets.Header(0,owner.initialContent().state(),(short)slot,(byte)0,
                PlayContainerPackets.Input.QUICK_MOVE.ordinal());
        var p=new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY);
        owner.ingress().receive(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(h,p,BOUNDS),output::add);
    }

    private static List<Integer> slots(List<byte[]> bodies)throws Exception {
        var out=new ArrayList<Integer>();
        for(var body:bodies)out.add((int)PlayContainerPackets.readSlot(body,ITEMS.stockMapCodec()).slot());
        return out;
    }
    private static Stack stack(String name,int count) { return new Stack(StockItemData.id("minecraft:"+name),count,List.of()); }
    private static void require(boolean yes,String detail) { if(!yes)throw new AssertionError(detail); }
}
