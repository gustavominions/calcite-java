package calcite.runtime;

import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayContainerPackets.Bounds;
import calcite.wire.PlayContainerPackets.Header;
import calcite.wire.PlayContainerPackets.Input;
import calcite.wire.PlayContainerPackets.Predictions;
import calcite.wire.PlayStatsPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;

import java.util.List;
import java.util.Map;

public final class StockCraftStatisticsTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Bounds BOUNDS=new Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static final Predictions NO_PREDICTIONS=new Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY);
    private static final String CRAFTED="minecraft:crafted";

    public static void main(String[] args)throws Exception {
        var stats=new PlayerStatistics(false);
        var inventory=new StockPlayInventoryOwner(null,0,()->true);
        inventory.bindCraftStatistics(stats);
        inventory.ingress().attach();
        inventory.inventory().setMenuSlot(1,stack("oak_log",2));
        player(inventory,0,1,Input.PICKUP);
        // Pinned Calcite test/menu.calx crafted_counts: all four planks, two counted.
        require(stats.value(CRAFTED,"minecraft:oak_planks")==2 && inventory.inventory().menuSlot(1).count()==1,
                "empty-cursor right-click counts two but commits a full craft");
        require(stats.takeAward().stats().equals(List.of(stat("oak_planks",2))),"native crafted ID and count");
        player(inventory,0,1,Input.PICKUP);
        require(stats.takeAward().stats().equals(List.of(stat("oak_planks",6)))
                && inventory.inventory().menuSlot(1)==null,"occupied matching cursor counts all four");
        player(inventory,0,0,Input.PICKUP);
        require(stats.takeAward().stats().isEmpty(),"empty result cannot award anything");

        inventory.inventory().setMenuSlot(1,stack("birch_log",1));
        player(inventory,0,0,Input.PICKUP);
        require(stats.takeAward().stats().isEmpty() && inventory.inventory().menuSlot(1).equals(stack("birch_log",1)),
                "incompatible cursor leaves resources and statistics untouched");

        var benchStats=new PlayerStatistics(false);
        var bench=new StockPlayInventoryOwner(null,0,()->true);
        bench.bindCraftStatistics(benchStats);
        bench.inventory().setMenuSlot(36,stack("birch_log",3));
        require(bench.openTable(()->true,ignored->{}),"open table");
        table(bench,37,0,Input.PICKUP);
        table(bench,2,0,Input.PICKUP);
        // Pinned Calcite test/menu.calx: each of three birch log crafts counts four.
        table(bench,0,0,Input.QUICK_MOVE);
        require(benchStats.takeAward().stats().equals(List.of(stat("birch_planks",12))),
                "table shift-click counts each committed result");
        require(bench.inventory().menuSlot(44).equals(stack("birch_planks",12)),"same stock moved to the last hotbar slot");
        table(bench,0,0,Input.QUICK_MOVE);
        require(benchStats.takeAward().stats().isEmpty(),"repeated result take has no dirty count");

        var rejected=new StockPlayInventoryOwner(null,0,()->false);
        var rejectedStats=new PlayerStatistics(false);
        rejected.bindCraftStatistics(rejectedStats);
        rejected.ingress().attach();
        rejected.inventory().setMenuSlot(1,stack("oak_log",1));
        player(rejected,0,0,Input.QUICK_MOVE);
        require(rejectedStats.takeAward().stats().isEmpty(),"unready input cannot award anything");
        System.out.println("Stock crafted statistics: native result counts, table repeat, and refused/no-op requests");
    }

    private static void player(StockPlayInventoryOwner owner,int slot,int button,Input input)throws Exception {
        owner.ingress().receive(PlayContainerPackets.CLICK_ID,click(0,slot,button,input),ignored->{});
    }

    private static void table(StockPlayInventoryOwner owner,int slot,int button,Input input)throws Exception {
        owner.receiveTable(PlayContainerPackets.CLICK_ID,click(1,slot,button,input),ignored->{});
    }

    private static byte[] click(int container,int slot,int button,Input input)throws Exception {
        return PlayContainerPackets.writeClick(new Header(container,1,(short)slot,(byte)button,input.ordinal()),
                NO_PREDICTIONS,BOUNDS);
    }

    private static Stack stack(String item,int count) {
        return new Stack(StockItemData.id("minecraft:"+item),count,List.of());
    }

    private static PlayStatsPackets.Stat stat(String item,int count) {
        var id=StatisticRegistry.VANILLA_26_4_1.find(CRAFTED,"minecraft:"+item).orElseThrow();
        return new PlayStatsPackets.Stat(PlayStatsPackets.Kind.CRAFTED,id.value(),count);
    }

    private static void require(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }
}
