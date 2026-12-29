package calcite.runtime;

import calcite.world.ChunkPos;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** Tick-list order is independent of the resident index used for saves and views.
 * Like the native tick_list/tick_place, retain the order between turns; native
 * chunk_sections and section arrival order determine only the relisted tail. */
final class ResidentTurns<T> {
    private static final class Placement<T> {
        final T resident;
        ChunkPos column;
        int y;
        Placement(T resident,ChunkPos column,int y){this.resident=resident;this.column=column;this.y=y;}
    }

    private final LinkedHashMap<UUID,Placement<T>> ordered=new LinkedHashMap<>();
    private final Map<ChunkPos,TreeMap<Integer,LinkedHashSet<UUID>>> occupants=new HashMap<>();
    private List<T> captured=List.of();

    List<T> snapshot(Map<UUID,T> residents,List<ChunkPos> relisted,Function<T,ChunkPos> column,ToIntFunction<T> section) {
        boolean changed=false;
        // Remove replaced identities and register last turn's section moves in
        // the old tick order. Neither section motion nor a map's replacement
        // order alone reorders an existing scheduled entry.
        for(var entries=ordered.entrySet().iterator();entries.hasNext();){
            var entry=entries.next();
            var id=entry.getKey();var old=entry.getValue();
            if(residents.get(id)!=old.resident){
                leave(id,old);
                entries.remove();changed=true;continue;
            }
            var nowColumn=column.apply(old.resident);
            int y=section.applyAsInt(old.resident);
            if(old.y!=y||!old.column.equals(nowColumn)){
                leave(id,old);
                old.column=nowColumn;old.y=y;
                enter(id,old);
            }
        }
        // ordered is now an identity-checked subset; equal cardinality means
        // no unseen residents. A steady turn has no insertion scan.
        if(ordered.size()!=residents.size()){
            for(var entry:residents.entrySet()){
                var id=entry.getKey();var resident=entry.getValue();
                if(ordered.containsKey(id))continue;
                var at=new Placement<>(resident,column.apply(resident),section.applyAsInt(resident));
                ordered.put(id,at);enter(id,at);changed=true;
            }
        }
        for(var at:relisted){
            var groups=occupants.get(at);
            if(groups==null)continue;
            // Native startTicking appends the actual section-ordered occupants,
            // not the old tick order or the independent save map's order.
            for(var group:groups.values())for(var id:group){
                ordered.putLast(id,ordered.get(id));
                changed=true;
            }
        }
        if(changed){
            var list=new ArrayList<T>(ordered.size());
            for(var at:ordered.values())list.add(at.resident);
            // Keep prior cuts immutable while members move, retire or appear.
            captured=List.copyOf(list);
        }
        return captured;
    }

    private void enter(UUID id,Placement<T> at) {
        occupants.computeIfAbsent(at.column,ignored->new TreeMap<>())
                .computeIfAbsent(at.y,ignored->new LinkedHashSet<>()).add(id);
    }

    private void leave(UUID id,Placement<T> at) {
        var sections=occupants.get(at.column);
        var group=sections.get(at.y);
        group.remove(id);
        if(group.isEmpty())sections.remove(at.y);
        if(sections.isEmpty())occupants.remove(at.column);
    }

    static int section(double y){return (((int)Math.floor(y))>>4)&0xfffff;}
}
