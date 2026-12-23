package calcite.runtime;

import calcite.game.Vec3;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Owner-only result receipt: per-recipe physical XP, then the player's recipe book. */
final class StockFurnaceAwards {
    @FunctionalInterface interface Publish { void spawned()throws IOException; }
    @FunctionalInterface interface Grant { void recipes(List<String> keys)throws IOException; }
    private StockFurnaceAwards(){}
    static void complete(StockStationMenu.Cooked receipt,LiveItemEntities items,Vec3 feet,Publish publish,Grant grant)throws IOException{
        // Each recipe has its own orb denomination split; do not sum the amounts.
        var staged=new ArrayList<Runnable>();
        for(int amount:receipt.experience())staged.add(items.prepareExperience(feet,amount));
        for(var award:staged)award.run();
        if(!staged.isEmpty())publish.spawned();
        if(!receipt.recipes().isEmpty())grant.recipes(List.copyOf(receipt.recipes().keySet()));
    }
}
