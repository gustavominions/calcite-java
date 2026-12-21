package calcite.runtime;

import calcite.world.ChunkPos;
import java.util.ArrayList;
import java.util.Collections;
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
    private record Section(ChunkPos column,int y) {}
    private record Placement<T>(T resident,Section section) {}

    private final LinkedHashSet<UUID> order=new LinkedHashSet<>();
    private final Map<UUID,Placement<T>> placed=new HashMap<>();
    private final Map<Section,LinkedHashSet<UUID>> occupants=new HashMap<>();

    List<T> snapshot(Map<UUID,T> residents,List<ChunkPos> relisted,Function<T,ChunkPos> column,ToIntFunction<T> section) {
        var entries=placed.entrySet().iterator();
        while(entries.hasNext()) {
            var entry=entries.next();
            var id=entry.getKey();
            if(residents.get(id)!=entry.getValue().resident()) {
                leave(id,entry.getValue().section());order.remove(id);entries.remove();
            }
        }
        // Read the previous turn's motion before applying this turn's promotions.
        for(var id:order) {
            var old=placed.get(id);
            var resident=old.resident();
            var columnNow=column.apply(resident);
            int sectionNow=section.applyAsInt(resident);
            if(!old.section().column().equals(columnNow)||old.section().y()!=sectionNow) {
                leave(id,old.section());
                enter(id,resident,new Section(columnNow,sectionNow));
            }
        }
        residents.forEach((id,resident)->{
            if(!placed.containsKey(id)) {
                order.add(id);
                enter(id,resident,new Section(column.apply(resident),section.applyAsInt(resident)));
            }
        });
        if(!relisted.isEmpty()) {
            var moved=new HashMap<ChunkPos,TreeMap<Integer,LinkedHashSet<UUID>>>();
            for(var at:relisted)moved.put(at,new TreeMap<>());
            occupants.forEach((at,ids)->{
                var groups=moved.get(at.column());
                if(groups!=null)groups.put(at.y(),ids);
            });
            for(var at:relisted)for(var group:moved.get(at).values())for(var id:group) {
                order.remove(id);order.add(id);
            }
        }
        var turn=new ArrayList<T>(order.size());
        for(var id:order)turn.add(residents.get(id));
        return Collections.unmodifiableList(turn);
    }

    private void enter(UUID id,T resident,Section at) {
        occupants.computeIfAbsent(at,ignored->new LinkedHashSet<>()).add(id);
        placed.put(id,new Placement<>(resident,at));
    }

    private void leave(UUID id,Section at) {
        var group=occupants.get(at);
        group.remove(id);
        if(group.isEmpty())occupants.remove(at);
    }

    static int section(double y){return (((int)Math.floor(y))>>4)&0xfffff;}
}
