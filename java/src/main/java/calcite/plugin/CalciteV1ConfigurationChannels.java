package calcite.plugin;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stable channel indices follow successful load and registration order. */
public final class CalciteV1ConfigurationChannels {
    public record Route(String plugin,int index,int states) {
        public boolean open(int state){return (state==3||state==4)&&(states&(1<<state))!=0;}
    }
    static final Set<String> RESERVED=Set.of("minecraft:register","minecraft:unregister","minecraft:brand","velocity:player_info");
    private final Map<String,Route> routes;
    private final List<String> names,playNames;
    private final int configBytes,playBytes;
    public CalciteV1ConfigurationChannels(){this(new LinkedHashMap<>());}
    private CalciteV1ConfigurationChannels(LinkedHashMap<String,Route> routes){
        this.routes=Collections.unmodifiableMap(routes);this.names=namesIn(routes,3);this.playNames=namesIn(routes,4);
        this.configBytes=payloadBytes(names);this.playBytes=payloadBytes(playNames);
    }
    private static List<String> namesIn(Map<String,Route> routes,int state){
        return routes.entrySet().stream().filter(e->e.getValue().open(state)).map(Map.Entry::getKey).toList();
    }
    public List<String> playNames(){return playNames;}
    public List<String> names(){return names;}
    public Route find(String name){return routes.get(name);}
    private static int payloadBytes(List<String> names){
        return names.stream().mapToInt(String::length).sum()+Math.max(0,names.size()-1);
    }
    int payloadBytes(int state){return state==3?configBytes:playBytes;}
    public CalciteV1ConfigurationChannels with(CalciteV1EventRegistration.Plan plan){
        if(plan.channels().isEmpty())return this;
        var copy=new LinkedHashMap<>(routes);
        for(var entry:plan.channels().entrySet()){
            String name=entry.getKey();
            if(copy.putIfAbsent(name,new Route(plan.plugin(),copy.size(),entry.getValue()))!=null)
                throw new IllegalStateException("channel owner changed during load");
        }
        return new CalciteV1ConfigurationChannels(copy);
    }
}
