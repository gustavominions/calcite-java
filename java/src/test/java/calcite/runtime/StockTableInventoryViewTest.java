package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class StockTableInventoryViewTest {
    public static void main(String[] args)throws Exception {
        var owner=new StockPlayInventoryOwner(null,0,()->true);
        owner.ingress().attach();
        var valid=new AtomicBoolean(true);
        var sent=new ArrayList<byte[]>();
        var stack=new ScalarItemStacks.Stack(StockItemData.id("minecraft:cobblestone"),3,List.of());
        var inventory=owner.inventory();
        var codec=ScalarItemStacks.builtin().stockMapCodec();

        require(owner.openTable(valid::get,sent::add),"table did not open");
        sent.clear();
        inventory.setSlot(0,0,stack);
        inventory.setSlot(9,0,stack);
        owner.broadcastCommandInventory(sent::add);
        require(sent.size()==2,"table must show both shared storage changes");
        require(PlayContainerPackets.readSlot(sent.get(0),codec).slot()==10,"table main inventory slot");
        require(PlayContainerPackets.readSlot(sent.get(1),codec).slot()==37,"table hotbar slot");

        sent.clear();
        valid.set(false);
        owner.broadcastCommandInventory(sent::add);
        require(sent.size()==1&&PlayContainerPackets.readClientboundClose(sent.getFirst())==1,"table close");
        sent.clear();
        owner.broadcastCommandInventory(sent::add);
        require(sent.isEmpty(),"inventory repeated slots already shown by the table");

        inventory.setSlot(8,0,stack);
        inventory.setWorn(PlayerInventory.Equipment.OFFHAND,stack);
        owner.broadcastCommandInventory(sent::add);
        require(sent.size()==2,"must still show new hotbar/offhand changes");
        require(PlayContainerPackets.readSlot(sent.get(0),codec)
                .equals(new PlayContainerPackets.SlotUpdate<>(0,2,(short)44,stack)),"inventory hotbar change or state");
        require(PlayContainerPackets.readSlot(sent.get(1),codec)
                .equals(new PlayContainerPackets.SlotUpdate<>(0,3,(short)45,stack)),"inventory offhand change or state");
        System.out.println("Stock table: seen storage carries over; new hotbar and offhand updates retain inventory state");
    }

    private static void require(boolean ok,String detail) {
        if(!ok)throw new AssertionError(detail);
    }
}
