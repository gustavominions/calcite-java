package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class StockMenuCloseOffhandTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());

    public static void main(String[] args) throws Exception {
        var player=filled();
        var inv=player.inventory();
        inv.setSlot(0,3,paper(62));
        inv.setMenuSlot(1,paper(2));
        var sent=new ArrayList<byte[]>();
        player.ingress().attach();
        player.broadcastCommandInventory(ignored->{});
        player.ingress().receive(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(0),sent::add);
        require(sent.isEmpty(),"current trusted close emits no new physical update family");
        require(inv.menuSlot(1)==null&&inv.menuSlot(39).equals(paper(64))
                &&inv.menuSlot(45).equals(paper(63))&&inv.slot(0,3).equals(paper(62)),
                "selected then compatible occupied offhand must outrank other stacks");
        player.broadcastCommandInventory(sent::add);
        require(sent.size()==3&&slot(sent.getLast())==45,"existing offhand repair emitted in container zero only");

        var empty=filled();
        var storage=empty.inventory();
        storage.setMenuSlot(45,null);
        storage.setSlot(1,3,null);
        storage.setMenuSlot(1,paper(2));
        empty.ingress().attach();
        empty.ingress().receive(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(0),ignored->{});
        require(storage.menuSlot(39).equals(paper(64))&&storage.slot(1,3).equals(paper(1))
                &&storage.menuSlot(45)==null,"empty offhand is not a storage destination");

        table(3,true);
        table(4,false);

        var fenced=filled().inventory();
        var plan=StockCursorReturn.planMenuClose(fenced,3,paper(3)).orElseThrow();
        fenced.setMenuSlot(45,paper(61));
        require(!plan.apply(fenced,3,paper(3))&&fenced.menuSlot(39).equals(paper(63)),
                "changed offhand invalidates a staged plan before any trusted move");
    }

    private static void table(int count,boolean closes) throws Exception {
        var owner=filled();
        var inventory=owner.inventory();
        owner.ingress().attach();
        var sent=new ArrayList<byte[]>();
        require(owner.openTable(()->true,sent::add),"table open");
        var opened=PlayContainerPackets.readContent(sent.getLast(),ITEMS.stockMapCodec());
        int id=opened.container();
        sent.clear();
        inventory.setMenuSlot(45,paper(count));
        var h=new PlayContainerPackets.Header(id,opened.state(),(short)1,(byte)40,
                PlayContainerPackets.Input.SWAP.ordinal());
        var p=new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY);
        owner.receiveTable(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(h,p,BOUNDS),sent::add);
        require(sent.size()==1&&slot(sent.getFirst())==1&&inventory.menuSlot(45)==null,"setup authorized table grid");
        inventory.setMenuSlot(45,paper(62));
        var before=inventory.snapshot(3);
        sent.clear();
        owner.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(id),sent::add);
        if (closes) {
            require(!owner.tableOpen()&&inventory.menuSlot(39).equals(paper(64))&&inventory.menuSlot(45).equals(paper(64)),
                    "table can close when offhand accommodates every remaining item");
        } else {
            require(owner.tableOpen()&&before.equals(inventory.snapshot(3)),
                    "real overflow must neither partially move stock nor close the underlying table");
            var correction=PlayContainerPackets.readContent(sent.getLast(),ITEMS.stockMapCodec());
            require(correction.slots().get(1).equals(paper(count)),"original grid stock retained on refusal");
        }
    }

    private static StockPlayInventoryOwner filled() throws Exception {
        var owner=new StockPlayInventoryOwner(null,3,()->true);
        for(int n=0;n<PlayerInventory.SLOTS;n++)
            owner.inventory().setSlot(n,3,new Stack(StockItemData.id("minecraft:dirt"),64,List.of()));
        owner.inventory().setMenuSlot(39,paper(63));
        owner.inventory().setMenuSlot(45,paper(62));
        return owner;
    }

    private static Stack paper(int count) { return new Stack(StockItemData.id("minecraft:paper"),count,List.of()); }
    private static int slot(byte[] body) throws Exception {return PlayContainerPackets.readSlot(body,ITEMS.stockMapCodec()).slot();}
    private static void require(boolean yes,String message) {if(!yes)throw new AssertionError(message);}
}
