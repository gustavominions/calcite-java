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
        return StockContextProviders.compostWeight(name.value());
    }
    static boolean rises(int threshold,int fill,RandomGenerator random){
        // Native number_dispatcher succeeds at the empty block. Otherwise
        // weighted_list draws nextInt of the sum, in distribution order.
        return threshold==100||fill==0||random.nextInt(100)<threshold;
    }
}
