package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.function.Consumer;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.List;

/** Running saved stopwatches, using the server's last monotonic handoff (CAL-170, CAL-1086). */
final class SavedStopwatches {
    private final CompoundTag template;
    private record Watch(long created,long counted){
        long elapsed(long now){return counted+(now-created);}
    }
    private Map<String,Watch> saved=new HashMap<>();
    private boolean started,dirty;
    private long dirtyEpoch,ackEpoch;
    long dirtyEpoch(){return dirtyEpoch;}
    long ackEpoch(){return ackEpoch;}
    private void markDirty(){dirty=true;dirtyEpoch++;}

    private long handedAt;

    private SavedStopwatches(CompoundTag template,boolean dirty){this.template=template;this.dirty=dirty;}

    static SavedStopwatches load(Optional<CompoundTag> saved){
        return load(saved,message->System.getLogger(SavedStopwatches.class.getName())
                .log(System.Logger.Level.WARNING,message));
    }
    private static String render(Tag tag){return ChunkSidecarNbt.render(tag,false);}

    // CAL-1424: the saved Codec.unboundedMap(Identifier.CODEC, Codec.LONG)
    // keeps valid rows, including the first canonical alias in native
    // JavaHashMap order. A partial result is not itself a dirty mutation.
    static SavedStopwatches load(Optional<CompoundTag> saved,Consumer<String> log){
        var result=new SavedStopwatches(saved.orElseGet(()->new CompoundTag(Map.of())),saved.isEmpty());
        if(saved.isEmpty())return result;
        var source=result.template.children().get("stopwatches");
        String prefix="Failed to parse saved data for 'SavedDataType[minecraft:stopwatches]': ";
        if(!(source instanceof CompoundTag rows)){
            result.dirty=true;
            log.accept(prefix+(source==null?"No key stopwatches in MapLike["+render(result.template)+"]":
                    "Not a map: "+render(source)));
            return result;
        }
        var sourceRows=new HashMap<String,Tag>();
        rows.children().forEach(sourceRows::put);
        var missed=new HashMap<String,Tag>();
        var errors=new ArrayList<String>();
        for(var row:sourceRows.entrySet()){
            String id=null,error=null;
            try{id=SavedIdentifierCodec.decode(row.getKey());}
            catch(IllegalArgumentException invalid){error=invalid.getMessage();}
            var value=ChunkSidecarNbt.number(row.getValue());
            if(value==null){
                String valError="Not a number: "+render(row.getValue());
                error=error==null?valError:valError+"; "+error;
            } else if(id!=null&&result.saved.putIfAbsent(id,new Watch(0,value.longValue()))!=null)
                error="Duplicate entry for key: '"+id+"'";
            if(error!=null){errors.add(error);missed.put(row.getKey(),row.getValue());}
        }
        if(!errors.isEmpty())log.accept(prefix+String.join("; ",errors.reversed())+" missed input: "+render(new CompoundTag(missed)));
        return result;
    }

    static String canonical(String raw){
        int colon=raw.indexOf(':');
        String namespace=colon<=0?"minecraft":raw.substring(0,colon);
        String path=colon<0?raw:raw.substring(colon+1);
        if(namespace.equals("..")||!namespace.matches("[a-z0-9_.-]+")||!path.matches("[a-z0-9/_.-]*"))
            throw new IllegalArgumentException("invalid saved stopwatch ID");
        return namespace+":"+path;
    }

    /** Load and checkpoint do not sample a wall clock or count time between processes. */
    void handedMillis(long now){
        if(!started){
            started=true;
            var begun=new HashMap<String,Watch>();
            saved.forEach((id,watch)->begun.put(id,new Watch(now,watch.counted())));
            saved=begun;
        }
        handedAt=now;
    }
    boolean started(){return started;}
    OptionalLong elapsedMillis(String id){
        var watch=saved.get(canonical(id));
        return watch==null?OptionalLong.empty():OptionalLong.of(watch.elapsed(handedAt));
    }
    List<String> ids(){return List.copyOf(saved.keySet());}
    boolean create(String id){
        if(saved.putIfAbsent(canonical(id),new Watch(handedAt,0))!=null)return false;
        markDirty();return true;
    }
    boolean restart(String id){
        if(saved.replace(canonical(id),new Watch(handedAt,0))==null)return false;
        markDirty();return true;
    }
    boolean remove(String id){
        if(saved.remove(canonical(id))==null)return false;
        markDirty();return true;
    }
    boolean needsSave(){return dirty||!saved.isEmpty();}
    void checkpointRefused(){dirty=true;}
    void checkpointed(){dirty=false;ackEpoch++;}
    CompoundTag packed(){
        var rows=new HashMap<String,Tag>();
        saved.forEach((id,watch)->rows.put(id,new LongTag(started?watch.elapsed(handedAt):watch.counted())));
        var fields=new LinkedHashMap<>(template.children());
        fields.put("stopwatches",new CompoundTag(rows));
        return new CompoundTag(fields);
    }
}
