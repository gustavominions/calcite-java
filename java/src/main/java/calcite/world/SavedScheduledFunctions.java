package calcite.world;

// Timer queue from pinned Calcite world/scheduled.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Owner-confined saved timer queue. Callbacks are function references, not executable code. */
public final class SavedScheduledFunctions {
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern PATH = Pattern.compile("[a-z0-9/_.-]*");

    public enum Kind { FUNCTION, FUNCTION_TAG }
    public record Callback(Kind kind, String id) {
        public Callback {
            Objects.requireNonNull(kind);
            id = identifier(id);
        }
    }

    private record Event(long time, long order, String name, Callback callback) {}

    private static final Comparator<Event> ORDER = Comparator.comparingLong(Event::time)
            .thenComparing((a, b) -> Long.compareUnsigned(a.order(), b.order()));
    private final PriorityQueue<Event> queue = new PriorityQueue<>(ORDER);
    private final Map<String, Set<Long>> names = new HashMap<>();
    private long nextOrder;
    private boolean dirty;

    private SavedScheduledFunctions(boolean dirty) { this.dirty = dirty; }

    /** Native TimerQueue.Packed's resultOrPartial, bounded to existing saved references. */
    public static SavedScheduledFunctions load(Optional<CompoundTag> data) {
        return load(data,message->System.getLogger(SavedScheduledFunctions.class.getName())
                .log(System.Logger.Level.WARNING,message),false);
    }

    // The pose-only preview cannot run functions. Its existing admission
    // refusal must not turn malformed schedules into a seemingly empty queue.
    static SavedScheduledFunctions loadStrict(Optional<CompoundTag> data){
        return load(data,ignored->{},true);
    }

    static SavedScheduledFunctions load(Optional<CompoundTag> data,Consumer<String> log){
        return load(data,log,false);
    }

    private static SavedScheduledFunctions load(Optional<CompoundTag> data,Consumer<String> log,boolean strict){
        if(data.isEmpty())return new SavedScheduledFunctions(true);
        var fields=data.orElseThrow();
        var tag=fields.children().get("events");
        if(!(tag instanceof ListTag events)){
            problem(tag==null?missing(fields,"events"):"Not a list: "+render(tag),log,strict);
            return new SavedScheduledFunctions(true);
        }
        var out=new SavedScheduledFunctions(false);
        var errors=new ArrayList<String>();
        for(int i=0;i<events.elements().size();i++){
            try{
                var event=readEvent(ChunkSidecarNbt.item(events,i));
                // Loaded valid events run through schedule: duplicate name/time
                // retains the first, and a nonempty queue is dirty for the next save.
                out.schedule(event.name(),event.time(),event.callback());
            }catch(IllegalArgumentException badEvent){errors.add(badEvent.getMessage());}
        }
        if(!errors.isEmpty())problem(String.join("; ",errors.reversed()),log,strict);
        return out;
    }

    private static String render(Tag value){return ChunkSidecarNbt.render(value,false);}
    private static String missing(CompoundTag fields,String key){
        return "No key "+key+" in MapLike["+render(fields)+"]";
    }
    private static void problem(String error,Consumer<String> log,boolean strict){
        if(strict)throw new IllegalArgumentException(error);
        log.accept("Failed to parse saved data for 'SavedDataType[minecraft:scheduled_events]': "+error);
    }
    private record Loaded(long time,String name,Callback callback){}

    private static Loaded readEvent(Tag value){
        if(!(value instanceof CompoundTag fields))
            throw new IllegalArgumentException("Not a map: "+render(value));
        var errors=new ArrayList<String>(3);
        var time=ChunkSidecarNbt.number(fields.children().get("trigger_time"));
        if(time==null)errors.add(fields.children().containsKey("trigger_time")?"Not a number":missing(fields,"trigger_time"));
        String name=null;
        try{name=text(fields,"id");}catch(IllegalArgumentException bad){errors.add(bad.getMessage());}
        Callback callback=null;
        if(!fields.children().containsKey("callback"))errors.add(missing(fields,"callback"));
        else try{callback=readCallback(fields.children().get("callback"));}
        catch(IllegalArgumentException bad){errors.add(bad.getMessage());}
        if(!errors.isEmpty())throw new IllegalArgumentException(String.join("; ",errors.reversed()));
        return new Loaded(time.longValue(),name,callback);
    }
    private static Callback readCallback(Tag value){
        if(!(value instanceof CompoundTag fields))
            throw new IllegalArgumentException("Not a map: "+render(value));
        var kindName=SavedIdentifierCodec.parse(text(fields,"type"));
        var kind=switch(kindName){
            case "minecraft:function" -> Kind.FUNCTION;
            case "minecraft:function_tag" -> Kind.FUNCTION_TAG;
            default -> throw new IllegalArgumentException("Unknown element id: "+kindName);
        };
        return new Callback(kind,SavedIdentifierCodec.parse(text(fields,"id")));
    }

    public boolean dirty() { return dirty; }
    public Set<String> ids() { return Set.copyOf(names.keySet()); }

    public void schedule(String name, long time, Callback callback) {
        Objects.requireNonNull(name);
        Objects.requireNonNull(callback);
        if (names.computeIfAbsent(name, ignored -> new HashSet<>()).add(time)) {
            queue.add(new Event(time, ++nextOrder, name, callback));
            dirty = true;
        }
    }

    public int remove(String name) {
        dirty = true;
        var times = names.remove(name);
        if (times == null) return 0;
        queue.removeIf(event -> event.name().equals(name) && times.contains(event.time()));
        return times.size();
    }

    public void runDue(long now, Consumer<Callback> run) {
        for (Event event; (event = queue.peek()) != null && event.time() <= now;) {
            queue.remove();
            var times = names.get(event.name());
            if (times != null) {
                // Vanilla removes the current time, so the name of an overdue event can linger.
                times.remove(now);
                if (times.isEmpty()) names.remove(event.name());
            }
            dirty = true;
            run.accept(event.callback());
        }
    }

    public CompoundTag pack() {
        dirty = false;
        return packed();
    }

    public CompoundTag packed() {
        List<Tag> events = queue.stream().sorted(ORDER).<Tag>map(SavedScheduledFunctions::pack).toList();
        return new CompoundTag(Map.of("events", new ListTag(events.isEmpty() ? 0 : 10, events)));
    }

    private static CompoundTag pack(Event event) {
        var callback = new HashMap<String, Tag>();
        callback.put("id", new StringTag(event.callback().id()));
        callback.put("type", new StringTag(event.callback().kind() == Kind.FUNCTION
                ? "minecraft:function" : "minecraft:function_tag"));
        var fields = new HashMap<String, Tag>();
        fields.put("trigger_time", new LongTag(event.time()));
        fields.put("id", new StringTag(event.name()));
        fields.put("callback", new CompoundTag(callback));
        return new CompoundTag(fields);
    }

    private static String text(CompoundTag data,String key){
        var value=data.children().get(key);
        if(value instanceof StringTag n)return n.value();
        throw new IllegalArgumentException(value==null?missing(data,key):"Not a string");
    }

    private static String identifier(String value) {
        int colon = value.indexOf(':');
        String ns = colon <= 0 ? "minecraft" : value.substring(0, colon);
        String path = value.substring(colon + 1);
        if (ns.equals("..") || !NAMESPACE.matcher(ns).matches() || !PATH.matcher(path).matches()) {
            throw new IllegalArgumentException("invalid scheduled identifier: " + value);
        }
        return ns + ":" + path;
    }
}
