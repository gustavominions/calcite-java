package calcite.plugin;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stable channel indices follow successful load and registration order. */
public final class CalciteV1ConfigurationChannels {
    public record Route(String plugin,int index) {}
    static final Set<String> RESERVED=Set.of("minecraft:register","minecraft:unregister","minecraft:brand","velocity:player_info");
    private final Map<String,Route> routes;
    private final List<String> names;
    private final int payloadBytes;
    public CalciteV1ConfigurationChannels(){this(new LinkedHashMap<>(),0);}
    private CalciteV1ConfigurationChannels(LinkedHashMap<String,Route> routes,int payloadBytes){
        this.routes=Collections.unmodifiableMap(routes);this.names=List.copyOf(routes.keySet());this.payloadBytes=payloadBytes;
    }
    public List<String> names(){return names;}
    public Route find(String name){return routes.get(name);}
    int payloadBytes(){return payloadBytes;}
    public CalciteV1ConfigurationChannels with(CalciteV1EventRegistration.Plan plan){
        if(plan.configChannels().isEmpty())return this;
        var copy=new LinkedHashMap<>(routes);
        int bytes=payloadBytes;
        for(var name:plan.configChannels()){
            bytes+=name.length()+(copy.isEmpty()?0:1);
            if(copy.putIfAbsent(name,new Route(plan.plugin(),copy.size()))!=null)
                throw new IllegalStateException("channel owner changed during load");
        }
        return new CalciteV1ConfigurationChannels(copy,bytes);
    }
}
