package calcite.runtime;

import calcite.world.ChunkPos;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** Tick-list order is independent of the resident index used for saves and views. */
final class ResidentTurns<T> {
    private final LinkedHashSet<UUID> order=new LinkedHashSet<>();
    private final Map<UUID,T> previous=new HashMap<>();

    List<T> snapshot(Map<UUID,T> residents,List<ChunkPos> relisted,Function<T,ChunkPos> column,ToIntFunction<T> section) {
        order.retainAll(residents.keySet());
        previous.keySet().retainAll(residents.keySet());
        residents.forEach((id,resident)->{
            if(previous.put(id,resident)!=resident){order.remove(id);order.add(id);}
        });
        if(!relisted.isEmpty()) {
            var moved=new HashMap<ChunkPos,TreeMap<Integer,List<UUID>>>();
            for(var at:relisted)moved.put(at,new TreeMap<>());
            for(var id:order) {
                var resident=residents.get(id);
                var group=moved.get(column.apply(resident));
                if(group!=null)group.computeIfAbsent(section.applyAsInt(resident),ignored->new ArrayList<>()).add(id);
            }
            for(var at:relisted)for(var group:moved.get(at).values())for(var id:group) {
                order.remove(id);order.add(id);
            }
        }
        return order.stream().map(residents::get).toList();
    }

    static int section(double y){return (((int)Math.floor(y))>>4)&0xfffff;}
}
