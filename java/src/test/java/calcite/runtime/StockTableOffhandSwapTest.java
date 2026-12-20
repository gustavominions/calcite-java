package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class StockTableOffhandSwapTest {
    public static void main(String[] args) throws Exception {
        var owner = new StockPlayInventoryOwner(null,0,()->true);
        var inventory = owner.inventory();
        var packets = new ArrayList<byte[]>();
        var registry = ScalarItemStacks.builtin();
        var codec = registry.stockMapCodec();
        var paper = new Stack(StockItemData.id("minecraft:paper"),3,List.of());
        var stick = new Stack(StockItemData.id("minecraft:stick"),2,List.of());
        inventory.setMenuSlot(9,paper);
        inventory.setWorn(PlayerInventory.Equipment.OFFHAND,stick);
        owner.ingress().attach();
        owner.broadcastCommandInventory(packets::add);
        packets.clear();
        require(owner.openTable(()->true,packets::add) && packets.size()==2,"table open");
        var table = PlayContainerPackets.readContent(packets.getLast(),codec);
        require(table.slots().size()==46 && table.slots().get(10).equals(paper),"table view indexes");
        packets.clear();
        click(owner,registry,table.container(),table.state(),10,packets);
        require(inventory.worn(PlayerInventory.Equipment.OFFHAND)==paper && inventory.menuSlot(9)==stick,
                "visible storage exchanged with true player offhand");
        require(packets.size()==1 && PlayContainerPackets.readSlot(packets.getFirst(),codec)
                .equals(new PlayContainerPackets.SlotUpdate<>(table.container(),table.state()+1,(short)10,stick)),
                "only visible table slot repairs immediately");
        packets.clear();
        click(owner,registry,table.container(),table.state()+1,1,packets);
        require(inventory.worn(PlayerInventory.Equipment.OFFHAND)==null,"grid accepted the full hand stack");
        require(packets.size()==1 && PlayContainerPackets.readSlot(packets.getFirst(),codec)
                .equals(new PlayContainerPackets.SlotUpdate<>(table.container(),table.state()+2,(short)1,paper)),
                "one grid slot repaired, no invented table offhand");
        packets.clear();
        click(owner,registry,table.container(),table.state()+2,1,packets);
        var repaired = PlayContainerPackets.readSlot(packets.getFirst(),codec);
        require(inventory.worn(PlayerInventory.Equipment.OFFHAND)==paper && repaired.slot()==1 && repaired.stack()==null,
                "return grid stack back to empty offhand");
        packets.clear();
        click(owner,registry,table.container(),repaired.state(),0,packets);
        require(inventory.worn(PlayerInventory.Equipment.OFFHAND)==paper && inventory.menuSlot(9)==stick,
                "result slot outside projection still cannot move stock");
        packets.clear();
        owner.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(table.container()),packets::add);
        require(!owner.tableOpen(),"table closed");
        owner.broadcastCommandInventory(packets::add);
        require(packets.size()==1 && PlayContainerPackets.readSlot(packets.getFirst(),codec).slot()==45,
                "container zero repaired offhand and retained previously shown storage");
        require(PlayContainerPackets.readSlot(packets.getFirst(),codec).stack().equals(paper),"right repaired offhand");
    }

    private static void click(StockPlayInventoryOwner owner,ScalarItemStacks registry,int id,int state,int slot,
                              List<byte[]> packets)throws Exception {
        var action = new PlayContainerPackets.Header(id,state,(short)slot,(byte)40,PlayContainerPackets.Input.SWAP.ordinal());
        // Intentionally wrong prediction: the owner must exchange its own stacks, not trust the claim.
        var wrong = new PlayContainerPackets.HashedStack(StockItemData.id("minecraft:stone"),64,Map.of(),Set.of());
        var predictions = new PlayContainerPackets.Predictions(Map.of((short)slot,wrong),PlayContainerPackets.HashedStack.EMPTY);
        var bounds = new PlayContainerPackets.Bounds(registry.itemCount(),registry.componentCount());
        owner.receiveTable(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(action,predictions,bounds),
                packets::add);
    }

    private static void require(boolean pass,String detail) {
        if(!pass)throw new AssertionError(detail);
    }
}
