package calcite.pack;

import calcite.wire.NbtCodec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Native Timeline.validateRegistry over the ordered, effective decoded timeline table. */
final class TimelineMarkerValidation {
    private TimelineMarkerValidation(){}
    private record Key(String clock,String marker){}
    record Conflict(PackResourceStacks.Id timeline,String marker,String clock){
        String exception(){
            return "java.lang.IllegalStateException: ResourceKey[minecraft:clock_time_marker / "+marker+
                    "] was defined multiple times in "+clock;
        }
        String element(){return timeline.namespace()+":"+timeline.path();}
    }

    /** Entries must be in registry order (path, then namespace). Native reads
     * each network NBT compound into its default JavaHashMap, then keeps the
     * last duplicated marker of each offending timeline as its problem. */
    static List<Conflict> check(Map<PackResourceStacks.Id,NbtCodec.Tag> entries){
        var seen=new HashSet<Key>();var conflicts=new ArrayList<Conflict>();
        for(var entry:entries.entrySet()){
            if(!(entry.getValue() instanceof NbtCodec.CompoundTag compound)
                    ||!(compound.children().get("time_markers") instanceof NbtCodec.CompoundTag markers))continue;
            String clock=compound.children().get("clock") instanceof NbtCodec.StringTag id?id.value():"[unregistered]";
            var nativeOrder=new HashMap<String,NbtCodec.Tag>();
            markers.children().forEach(nativeOrder::put);
            String duplicate=null;
            for(var marker:nativeOrder.keySet())if(!seen.add(new Key(clock,marker)))duplicate=marker;
            if(duplicate!=null)conflicts.add(new Conflict(entry.getKey(),duplicate,clock));
        }
        return List.copyOf(conflicts);
    }

    static String diagnostic(List<Conflict> conflicts){
        var text=new StringBuilder("Registry loading errors:\n> Errors in registry minecraft:timeline:\n");
        for(var conflict:conflicts)text.append(">> Errors in element ").append(conflict.element()).append(":\n")
                .append(conflict.exception()).append('\n');
        return text.toString();
    }
}
