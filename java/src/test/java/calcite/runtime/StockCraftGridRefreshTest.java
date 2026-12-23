package calcite.runtime;

import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayContainerPackets.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.*;

public final class StockCraftGridRefreshTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Bounds BOUNDS=new Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final Stack LOGS=stack("oak_log",2), PLANKS=stack("oak_planks",4);
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}

    public static void main(String[] args)throws Exception {
        var owner=new StockPlayInventoryOwner(null,0,()->true);
        owner.inventory().setMenuSlot(37,LOGS);
        owner.ingress().attach();
        owner.ingress().repair(ignored->{});
        assert owner.initialContent().slots().getFirst()==null;
        player(owner,4);
        var content=owner.initialContent();
        assert PLANKS.equals(content.slots().getFirst()) && LOGS.equals(content.slots().get(4));
        assert content.slots().get(37)==null && content.cursor()==null;
        player(owner,4);
        content=owner.initialContent();
        assert content.slots().getFirst()==null && content.slots().get(4)==null;
        assert LOGS.equals(content.slots().get(37)) && content.cursor()==null;

        // First occupied cell is slot 9, preceded by eight empty cells.
        // Check that menu result is generated and cleared through the stock table's actual click route.
        var sent=new ArrayList<byte[]>();
        assert owner.openTable(()->true,sent::add);
        var opened=PlayContainerPackets.readContent(sent.getLast(),ITEMS.stockMapCodec());
        int container=opened.container(),state=opened.state();
        assert opened.slots().getFirst()==null;
        state=table(owner,sent,container,state,PLANKS,LOGS);
        assert owner.inventory().menuSlot(37)==null;
        table(owner,sent,container,state,null,null);
        assert LOGS.equals(owner.inventory().menuSlot(37)) && owner.initialContent().cursor()==null;
        System.out.println("stock craft preview: late occupied player/table cell, exact refresh and clear");
    }
    private static byte[] swap(int container,int state,int slot)throws Exception {
        return PlayContainerPackets.writeClick(new Header(container,state,(short)slot,(byte)1,Input.SWAP.ordinal()),
                new Predictions(Map.of(),HashedStack.EMPTY),BOUNDS);
    }
    private static void player(StockPlayInventoryOwner owner,int slot)throws Exception {
        owner.ingress().receive(PlayContainerPackets.CLICK_ID,swap(0,owner.initialContent().state(),slot),ignored->{});
    }
    private static int table(StockPlayInventoryOwner owner,List<byte[]> sent,int id,int state,Stack result,Stack grid)throws Exception {
        sent.clear();owner.receiveTable(PlayContainerPackets.CLICK_ID,swap(id,state,9),sent::add);
        boolean resultChanged=false, gridChanged=false;
        for(var packet:sent){
            var update=PlayContainerPackets.readSlot(packet,ITEMS.stockMapCodec());
            assert update.container()==id && update.state()==((state+1)&0x7fff);
            state=update.state();
            if(update.slot()==0){assert Objects.equals(result,update.stack());resultChanged=true;}
            if(update.slot()==9){assert Objects.equals(grid,update.stack());gridChanged=true;}
        }
        assert resultChanged && gridChanged;
        return state;
    }
}
