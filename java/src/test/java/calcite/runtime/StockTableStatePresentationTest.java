package calcite.runtime;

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

public final class StockTableStatePresentationTest {
    public static void main(String[] args)throws Exception {
        List<byte[]> nativeBodies;
        try(var input=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockTableStatePresentationTest.class.getResourceAsStream("/wire/crafting-table-state-779.hex")),
                StandardCharsets.US_ASCII))) {
            nativeBodies=input.lines().map(HexFormat.of()::parseHex).toList();
        }
        var inventory=new StockPlayInventoryOwner(null,0,()->true);
        var present=new AtomicBoolean(true);
        var sent=new ArrayList<byte[]>();
        require(inventory.openTable(present::get,sent::add),"first table did not open");
        require(sent.size()==2,"open must precede one initial content packet");
        exact(sent.get(0),nativeBodies.get(0),"first screen");
        exact(sent.get(1),nativeBodies.get(1),"first content state");

        sent.clear();
        inventory.inventory().setSlot(0,0,new ScalarItemStacks.Stack(StockItemData.id("minecraft:cobblestone"),3,List.of()));
        inventory.broadcastTable(sent::add);
        require(sent.size()==1,"ordinary stock update must send one slot");
        exact(sent.getFirst(),nativeBodies.get(2),"first repaired slot state");

        present.set(false);
        inventory.broadcastTable(ignored->{});
        sent.clear();
        require(inventory.openTable(()->true,sent::add),"second table did not open");
        require(sent.size()==2,"second open must precede its own content");
        exact(sent.get(0),nativeBodies.get(3),"second screen");
        exact(sent.get(1),nativeBodies.get(4),"second container resets the state");
        System.out.println("Stock table: 5 native bodies, open then state 1, next slot state 2, reopen state 1");
    }

    private static void exact(byte[] actual,byte[] expected,String name) {
        require(Arrays.equals(actual,expected),"wrong native "+name);
    }

    private static void require(boolean ok,String message) {
        if(!ok)throw new AssertionError(message);
    }
}
