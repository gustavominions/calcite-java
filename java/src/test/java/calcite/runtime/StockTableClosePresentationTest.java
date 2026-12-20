package calcite.runtime;

import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayStatsPackets;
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
import java.util.Optional;
import java.util.Set;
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

        var stats=new PlayerStatistics(true);
        inventory.bindStatistics(stats);
        stats.set("minecraft:custom","minecraft:deaths",3);
        stats.set("minecraft:custom","minecraft:time_since_death",920);
        stats.set("minecraft:custom","minecraft:time_since_rest",810);
        stats.set("minecraft:custom","minecraft:play_time",2048);
        stats.takeAward();
        var rejected=inventory.prepareDeath(true);
        inventory.inventory().setSlot(0,0,null);
        mustRefuse(()->rejected.commit(ignored->{}),"stale death plan");
        mustRefuse(rejected::completeProgress,"rejected death plan cannot finish");
        require(stats.takeAward().stats().isEmpty()&&stats.takeScored().isEmpty(),"reject has no ledger side effect");
        inventory.inventory().setSlot(0,0,stock);

        sent.clear();
        require(inventory.openTable(()->true,sent::add),"open second table");
        require(PlayContainerPackets.readOpenScreen(sent.getFirst()).container()==2,"second container");
        sent.clear();
        var death=inventory.prepareDeath(true);
        mustRefuse(death::completeProgress,"precommit progression");
        death.commit(sent::add);
        require(stats.takeAward().stats().isEmpty()&&stats.takeScored().isEmpty(),"inventory alone does not count a death");
        require(!inventory.tableOpen()&&sent.size()==2,"death closes before inventory refresh");
        require(Arrays.equals(sent.getFirst(),nativeBodies.get(8)),"wrong native close for death");
        var repaired=PlayContainerPackets.readContent(sent.get(1),ScalarItemStacks.builtin().stockMapCodec());
        require(repaired.container()==0&&stock.equals(repaired.slots().get(36)),"death inventory lost stock");
        death.completeProgress();
        verifyDeath(stats,4);
        death.completeProgress();
        require(stats.takeAward().stats().isEmpty()&&stats.takeScored().isEmpty(),"settled death cannot replay");
        require(stats.value("minecraft:custom","minecraft:play_time")==2048,"unrelated counter is untouched");

        var second=inventory.prepareDeath(false);
        require(second.drops().equals(List.of(stock)),"new ordinary death hands stock to the drop owner");
        second.commit(ignored->{});
        require(inventory.held()==null,"second death inventory really changed");
        second.completeProgress();
        verifyDeath(stats,5);
        System.out.println("Stock death: native table close plus exactly one ordered deaths/reset/reset transaction per commit.");
    }

    private static void verifyDeath(PlayerStatistics stats,int deaths){
        require(Set.copyOf(stats.takeAward().stats()).equals(Set.of(custom("deaths",deaths),
                custom("time_since_death",0),custom("time_since_rest",0))),"death awards and both time resets");
        require(stats.takeScored().equals(List.of(
                new PlayerStatistics.ScoreChange("minecraft.custom:minecraft.deaths",Optional.of(1)),
                new PlayerStatistics.ScoreChange("minecraft.custom:minecraft.time_since_death",Optional.empty()),
                new PlayerStatistics.ScoreChange("minecraft.custom:minecraft.time_since_rest",Optional.empty()))),
                "native ordered deaths and resets");
    }
    private static PlayStatsPackets.Stat custom(String path,int count){
        var entry=StatisticRegistry.VANILLA_26_4_1.find("minecraft:custom","minecraft:"+path).orElseThrow();
        return new PlayStatsPackets.Stat(PlayStatsPackets.Kind.CUSTOM,entry.value(),count);
    }
    private static void mustRefuse(Runnable action,String label){
        try{action.run();throw new AssertionError(label+" was accepted");}
        catch(IllegalStateException expected){}
    }

    private static void require(boolean ok,String message) {
        if(!ok)throw new AssertionError(message);
    }
}
