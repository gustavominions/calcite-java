package calcite.config;

import java.util.Map;
import java.util.Objects;

/** D2669 storage call CPU budget from the operator's existing configuration.
 * Explicit per-plugin overrides are supplied only by the trusted host
 * constructor, not by a plugin manifest, entry point or guest request. */
public record LocalStorageBudgetSettings(int worldgenMillis,int faultWindowSeconds,Map<String,Integer> operatorOverrides) {
    public LocalStorageBudgetSettings {
        if(worldgenMillis<1||worldgenMillis>60_000||faultWindowSeconds<1||faultWindowSeconds>86_400)
            throw new IllegalArgumentException("invalid operator storage budget settings");
        operatorOverrides=Map.copyOf(operatorOverrides);
        for(var budget:operatorOverrides.values())if(budget<1||budget>600_000)
            throw new IllegalArgumentException("invalid operator storage budget override");
    }
    public static LocalStorageBudgetSettings defaults(){
        return new LocalStorageBudgetSettings(500,60,Map.of());
    }
    public static LocalStorageBudgetSettings load(OrderedProperties properties){
        Objects.requireNonNull(properties);
        return new LocalStorageBudgetSettings(Math.clamp(integer(properties,"plugin-worldgen-budget-ms",500),1,60_000),
                Math.clamp(integer(properties,"plugin-fault-window-seconds",60),1,86_400),Map.of());
    }
    public int forPlugin(String id){return operatorOverrides.getOrDefault(id,worldgenMillis);}
    private static int integer(OrderedProperties properties,String key,int fallback){
        String raw=properties.get(key);
        if(raw!=null)try{return Integer.parseInt(raw.trim());}
        catch(NumberFormatException ignored){}
        return fallback;
    }
}
