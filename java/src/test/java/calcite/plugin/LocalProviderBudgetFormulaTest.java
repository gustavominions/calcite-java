package calcite.plugin;

import calcite.config.LocalStorageBudgetSettings;
import calcite.config.OrderedProperties;
import java.util.Map;

/** Source projection of storage_instance.calx:
 * CALL_CLOCK_NS=10_000_000_000 and RECOVERY_CALL_MS=30_000. */
public final class LocalProviderBudgetFormulaTest {
    static void eq(long actual,long expected){if(actual!=expected)throw new AssertionError(actual+" != "+expected);}
    public static void main(String... args){
        // milliseconds in source; exact integer nanosecond conversion.
        int[] budget={1,12,13,100,500,2499,2500,2501,30_000,30_001,60_000,600_000};
        long[] healthy={10000,10000,10000,10000,10000,10000,10000,10004,120000,120004,240000,2400000};
        long[] recover={30000,30000,30000,30000,30000,30000,30000,30000,30000,30001,60000,600000};
        for(int i=0;i<budget.length;i++){
            var ordinary=LocalProviderCallLane.Limit.ordinary(budget[i],false);
            var after=LocalProviderCallLane.Limit.ordinary(budget[i],true);
            var cold=LocalProviderCallLane.Limit.recovery(budget[i]);
            eq(ordinary.cpu(),budget[i]*1_000_000L);eq(ordinary.wall(),healthy[i]*1_000_000L);
            eq(after.cpu(),ordinary.cpu());eq(after.wall(),Math.max(50_000_000L,4*ordinary.cpu()));
            eq(cold.cpu(),recover[i]*1_000_000L);eq(cold.wall(),4*cold.cpu());
        }
        var defaults=LocalStorageBudgetSettings.load(OrderedProperties.parse("plugin-worldgen-budget-ms=not_an_int\n"));
        eq(defaults.worldgenMillis(),500);eq(defaults.faultWindowSeconds(),60);
        var lower=LocalStorageBudgetSettings.load(OrderedProperties.parse("plugin-worldgen-budget-ms=0\nplugin-fault-window-seconds=-20"));
        eq(lower.worldgenMillis(),1);eq(lower.faultWindowSeconds(),1);
        var upper=LocalStorageBudgetSettings.load(OrderedProperties.parse("plugin-worldgen-budget-ms=60001\nplugin-fault-window-seconds=86401"));
        eq(upper.worldgenMillis(),60000);eq(upper.faultWindowSeconds(),86400);
        var overridden=new LocalStorageBudgetSettings(500,60,Map.of("trusted",600000));
        eq(overridden.forPlugin("trusted"),600000);eq(overridden.forPlugin("other"),500);
        System.out.println("native storage timing: 72 exact configured CPU/wall words and parser bounds");
    }
}
