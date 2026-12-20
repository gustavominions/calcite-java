package calcite.runtime;

import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.StockItemData;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public final class StockTableClosePresentationTest {
    public static void main(String[] args)throws Exception {
        List<byte[]> nativeBodies;
        try(var input=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockTableClosePresentationTest.class.getResourceAsStream("/wire/menu-presentation-779.hex")),
                StandardCharsets.US_ASCII))) {
            nativeBodies=input.lines().map(HexFormat.of()::parseHex).toList();
        }
        var inventory=new StockPlayInventoryOwner(null,0,()->true);
        var present=new AtomicBoolean(true);
        var sent=new ArrayList<byte[]>();
        var stock=new ScalarItemStacks.Stack(StockItemData.id("minecraft:cobblestone"),3,List.of());
        inventory.inventory().setSlot(0,0,stock);

        require(inventory.openTable(present::get,sent::add),"open first table");
        require(PlayContainerPackets.readOpenScreen(sent.getFirst()).container()==1,"first container");
        sent.clear();
        present.set(false);
        inventory.broadcastTable(sent::add);
        require(!inventory.tableOpen()&&sent.size()==1,"invalid table closed once");
        require(Arrays.equals(sent.getFirst(),nativeBodies.get(7)),"wrong native close for invalid table");
        inventory.broadcastTable(sent::add);
        require(sent.size()==1,"repeated table close");
        require(stock.equals(inventory.held()),"closed table lost stock");

        sent.clear();
        require(inventory.openTable(()->true,sent::add),"open second table");
        require(PlayContainerPackets.readOpenScreen(sent.getFirst()).container()==2,"second container");
        sent.clear();
        inventory.prepareDeath(true).commit(sent::add);
        require(!inventory.tableOpen()&&sent.size()==2,"death closes before inventory refresh");
        require(Arrays.equals(sent.getFirst(),nativeBodies.get(8)),"wrong native close for death");
        var repaired=PlayContainerPackets.readContent(sent.get(1),ScalarItemStacks.builtin().stockMapCodec());
        require(repaired.container()==0&&stock.equals(repaired.slots().get(36)),"death inventory lost stock");
        System.out.println("Stock table: native server closes after invalidation and death, inventory retained");
    }

    private static void require(boolean ok,String message) {
        if(!ok)throw new AssertionError(message);
    }
}
