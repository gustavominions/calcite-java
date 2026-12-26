package calcite.runtime;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.ScalarItemStacks;
import calcite.wire.StockItemWorldData;
import java.util.OptionalInt;
import java.util.random.RandomGenerator;

/** The five authenticated ordinary stock 26.4.1 compost providers. */
final class StockCompostProvider {
    private StockCompostProvider(){}
    static OptionalInt threshold(ScalarItemStacks.Stack stack){
        if(stack==null||!stack.patch().isEmpty())return OptionalInt.empty();
        if(!(ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.COMPOSTABLE)
                instanceof StockItemWorldData.Fuel fuel)||fuel.kind()!=StockItemWorldData.FuelKind.COMPOST
                ||!(fuel.amount() instanceof StringTag name))return OptionalInt.empty();
        int weight=switch(name.value()){
            case "minecraft:compostable/always_add_one" -> 100;
            case "minecraft:compostable/low" -> 30;
            case "minecraft:compostable/low_medium" -> 50;
            case "minecraft:compostable/medium" -> 65;
            case "minecraft:compostable/medium_high" -> 85;
            default -> -1;
        };
        return weight<0?OptionalInt.empty():OptionalInt.of(weight);
    }
    static boolean rises(int threshold,int fill,RandomGenerator random){
        // Native number_dispatcher succeeds at the empty block. Otherwise
        // weighted_list draws nextInt of the sum, in distribution order.
        return threshold==100||fill==0||random.nextInt(100)<threshold;
    }
}
