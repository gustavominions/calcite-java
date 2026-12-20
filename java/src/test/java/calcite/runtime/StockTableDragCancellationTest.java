package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class StockTableDragCancellationTest {
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();
    private static final PlayContainerPackets.Bounds BOUNDS =
            new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());

    public static void main(String[] args) throws Exception {
        var owner = new StockPlayInventoryOwner(null,0,()->true);
        var sent = new ArrayList<byte[]>();
        var inventory = owner.inventory();
        var cursor = stock("paper",5);
        var clicked = stock("dirt",4);
        var offhand = stock("stick",3);
        inventory.setMenuSlot(9,cursor);
        inventory.setMenuSlot(10,clicked);
        inventory.setWorn(PlayerInventory.Equipment.OFFHAND,offhand);
        owner.ingress().attach();
        require(owner.openTable(()->true,sent::add),"cannot open table");
        var codec = ITEMS.stockMapCodec();
        var table = PlayContainerPackets.readContent(sent.getLast(),codec);
        int id=table.container(),state=table.state();
        sent.clear();
        var carried = StockItemData.hashVisiblePlay(cursor);
        click(owner,id,state,10,0,PlayContainerPackets.Input.PICKUP,
                Map.of((short)10,PlayContainerPackets.HashedStack.EMPTY),carried,sent);
        require(sent.isEmpty()&&inventory.menuSlot(9)==null,"predicted pickup put stack on cursor");
        click(owner,id,state,-999,0,PlayContainerPackets.Input.QUICK_CRAFT,Map.of(),carried,sent);
        click(owner,id,state,3,1,PlayContainerPackets.Input.QUICK_CRAFT,Map.of(),carried,sent);
        require(sent.isEmpty(),"starting drag shouldn't change stock");
        click(owner,id,state,11,40,PlayContainerPackets.Input.SWAP,Map.of(),carried,sent);
        require(sent.isEmpty()&&inventory.menuSlot(10)==clicked
                &&inventory.worn(PlayerInventory.Equipment.OFFHAND)==offhand,"first hotkey must only cancel drag");
        click(owner,id,state,11,40,PlayContainerPackets.Input.SWAP,Map.of(),carried,sent);
        require(inventory.menuSlot(10)==offhand&&inventory.worn(PlayerInventory.Equipment.OFFHAND)==clicked,
                "next hotkey must exchange exactly once");
        require(sent.size()==1&&PlayContainerPackets.readSlot(sent.getFirst(),codec)
                .equals(new PlayContainerPackets.SlotUpdate<>(id,state+1,(short)11,offhand)),"next action broadcasts one slot");
        sent.clear();
        click(owner,id,state+1,-999,2,PlayContainerPackets.Input.QUICK_CRAFT,Map.of(),carried,sent);
        require(sent.isEmpty(),"ending the cancelled drag must not place on its former grid slot");
        owner.broadcastTable(sent::add);
        require(sent.isEmpty(),"repeat broadcast must be quiet");
    }

    private static Stack stock(String name,int count) {
        return new Stack(StockItemData.id("minecraft:"+name),count,List.of());
    }

    private static void click(StockPlayInventoryOwner owner,int id,int state,int slot,int button,
                              PlayContainerPackets.Input input,Map<Short,PlayContainerPackets.HashedStack> slots,
                              PlayContainerPackets.HashedStack carried,List<byte[]> sent)throws Exception {
        var header = new PlayContainerPackets.Header(id,state,(short)slot,(byte)button,input.ordinal());
        var prediction = new PlayContainerPackets.Predictions(slots,carried);
        owner.receiveTable(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(header,prediction,BOUNDS),sent::add);
    }

    private static void require(boolean pass,String reason) {
        if(!pass)throw new AssertionError(reason);
    }
}
