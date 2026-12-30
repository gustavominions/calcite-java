package calcite.runtime;

import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.StockItemData;

/** Already admitted nonexplosive authored stock rocket, not arbitrary projectile input. */
final class StockGroundRocket {
    static int flight(Stack held){
        if(held==null||held.count()<1||held.count()>64||!StockItemData.name(held.item()).equals("minecraft:firework_rocket"))return -1;
        if(!held.patch().isEmpty()&&(held.patch().size()!=1||held.patch().getFirst().component()!=Component.FIREWORKS||
                !(held.patch().getFirst().value() instanceof Fireworks)))return -1;
        var f=ScalarItemStacks.builtin().effective(held,Component.FIREWORKS);
        return f instanceof Fireworks rocket&&rocket.explosions().isEmpty()&&rocket.flight()>=1&&rocket.flight()<=3?rocket.flight():-1;
    }
    private StockGroundRocket(){}
}
