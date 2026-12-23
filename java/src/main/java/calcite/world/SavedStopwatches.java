package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Running saved stopwatches, using the server's last monotonic handoff (CAL-170, CAL-1086). */
final class SavedStopwatches {
    private final CompoundTag template;
    private final Map<String,Long> saved=new LinkedHashMap<>();
    private boolean started,dirty;
    private long startedAt,handedAt;

    private SavedStopwatches(CompoundTag template,boolean dirty){this.template=template;this.dirty=dirty;}

    static SavedStopwatches load(Optional<CompoundTag> saved){
        var result=new SavedStopwatches(saved.orElseGet(()->new CompoundTag(Map.of())),saved.isEmpty());
        if(saved.isEmpty())return result;
        if(!(result.template.children().get("stopwatches") instanceof CompoundTag rows))
            throw new IllegalArgumentException("missing saved stopwatches map");
        for(var row:rows.children().entrySet()){
            String id=canonical(row.getKey());
            long elapsed=switch(row.getValue()){
                case ByteTag n->n.value();
                case ShortTag n->n.value();
                case IntTag n->n.value();
                case LongTag n->n.value();
                case FloatTag n->(long)n.value();
                case DoubleTag n->(long)n.value();
                default->throw new IllegalArgumentException("unsupported saved stopwatch duration");
            };
            if(result.saved.putIfAbsent(id,elapsed)!=null)
                throw new IllegalArgumentException("duplicate saved stopwatch");
        }
        return result;
    }

    private static String canonical(String raw){
        int colon=raw.indexOf(':');
        String namespace=colon<=0?"minecraft":raw.substring(0,colon);
        String path=colon<0?raw:raw.substring(colon+1);
        if(namespace.equals("..")||!namespace.matches("[a-z0-9_.-]+")||!path.matches("[a-z0-9/_.-]*"))
            throw new IllegalArgumentException("invalid saved stopwatch ID");
        return namespace+":"+path;
    }

    /** Load and checkpoint do not sample a wall clock or count time between processes. */
    void handedMillis(long now){
        if(!started){started=true;startedAt=now;}
        handedAt=now;
    }
    boolean needsSave(){return dirty||!saved.isEmpty();}
    void checkpointed(){dirty=false;}
    CompoundTag packed(){
        long elapsed=started?handedAt-startedAt:0;
        var rows=new LinkedHashMap<String,Tag>();
        saved.forEach((id,counted)->rows.put(id,new LongTag(counted+elapsed)));
        var fields=new LinkedHashMap<>(template.children());
        fields.put("stopwatches",new CompoundTag(rows));
        return new CompoundTag(fields);
    }
}
