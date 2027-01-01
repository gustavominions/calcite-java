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

    // The native names table and physical heap intentionally differ for overdue events:
    // next_due(now) removes the *now* key, so a stale key without a physical event and an
    // event without a key can both exist. Keep both, never use a key as the heap identity.
    private static final class NameRow {
        final String name;
        final Set<Long> times = new HashSet<>();
        Event head;
        NameRow(String name) { this.name = name; }
    }
    private static final class Event {
        final long time, order;
        final NameRow row;
        final Callback callback;
        int index;
        Event previous, next;
        Event(long time, long order, NameRow row, Callback callback) {
            this.time = time; this.order = order; this.row = row; this.callback = callback;
        }
    }
    private static final Comparator<Event> ORDER = (a,b) -> a.time != b.time
            ? Long.compare(a.time,b.time) : Long.compareUnsigned(a.order,b.order);
    /** Indexed min heap. Exact event identity and one intrusive row link permit selective
     * clear/replace without traversing unrelated timers or adding tombstones. */
    private final ArrayList<Event> queue = new ArrayList<>();
    private final Map<String,NameRow> names = new HashMap<>();
    private long nextOrder;
    private boolean dirty;
    private long dirtyEpoch,ackEpoch;
    long dirtyEpoch(){return dirtyEpoch;}
    long ackEpoch(){return ackEpoch;}
    private void markDirty(){dirty=true;dirtyEpoch++;}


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
    public Set<String> ids() {
        var active = new HashSet<String>();
        for (var row : names.values()) if (!row.times.isEmpty()) active.add(row.name);
        return Set.copyOf(active);
    }

    public void schedule(String name, long time, Callback callback) {
        Objects.requireNonNull(name);
        Objects.requireNonNull(callback);
        var row=names.computeIfAbsent(name,NameRow::new);
        if (row.times.add(time)) {
            var event=new Event(time,++nextOrder,row,callback);
            event.next=row.head;
            if(row.head!=null)row.head.previous=event;
            row.head=event;
            int at=queue.size();
            queue.add(event);
            siftUp(at,event);
            markDirty();
        }
    }

    public int remove(String name) {
        markDirty();
        var row=names.get(name);
        if(row==null||row.times.isEmpty())return 0;
        int count=row.times.size();
        // Physical duplicates can exist if an earlier overdue event removed a future
        // event's name/time key. Every matching physical event, not just one, is removed.
        for(Event event=row.head;event!=null;){
            Event next=event.next;
            if(row.times.contains(event.time))removeEvent(event);
            event=next;
        }
        row.times.clear();
        retire(row);
        return count;
    }

    public void runDue(long now, Consumer<Callback> run) {
        while(!queue.isEmpty()){
            Event event=queue.getFirst();
            if(event.time>now)return;
            // Vanilla removes the current time, so the name of an overdue event can linger.
            event.row.times.remove(now);
            removeEvent(event);
            retire(event.row);
            markDirty();
            run.accept(event.callback);
        }
    }

    private void retire(NameRow row){
        if(row.head==null&&row.times.isEmpty())names.remove(row.name);
    }
    private void removeEvent(Event event){
        if(event.previous==null)event.row.head=event.next;
        else event.previous.next=event.next;
        if(event.next!=null)event.next.previous=event.previous;
        event.previous=event.next=null;
        int at=event.index;
        Event last=queue.removeLast();
        if(at<queue.size()){
            if(at>0&&ORDER.compare(last,queue.get((at-1)>>>1))<0)siftUp(at,last);
            else siftDown(at,last);
        }
        event.index=-1;
    }
    private void put(int at,Event event){queue.set(at,event);event.index=at;}
    private void siftUp(int at,Event event){
        while(at>0){
            int parent=(at-1)>>>1;
            Event above=queue.get(parent);
            if(ORDER.compare(above,event)<=0)break;
            put(at,above);at=parent;
        }
        put(at,event);
    }
    private void siftDown(int at,Event event){
        int half=queue.size()>>>1;
        while(at<half){
            int child=(at<<1)+1;
            Event below=queue.get(child);
            int right=child+1;
            if(right<queue.size()&&ORDER.compare(below,queue.get(right))>0){
                below=queue.get(right);child=right;
            }
            if(ORDER.compare(event,below)<=0)break;
            put(at,below);at=child;
        }
        put(at,event);
    }

    void checkpointed(){dirty=false;ackEpoch++;}
    void checkpointRefused(){dirty=true;}

    public CompoundTag pack() {
        checkpointed();
        return packed();
    }

    public CompoundTag packed() {
        List<Tag> events = queue.stream().sorted(ORDER).<Tag>map(SavedScheduledFunctions::pack).toList();
        return new CompoundTag(Map.of("events", new ListTag(events.isEmpty() ? 0 : 10, events)));
    }

    private static CompoundTag pack(Event event) {
        var callback = new HashMap<String, Tag>();
        callback.put("id", new StringTag(event.callback.id()));
        callback.put("type", new StringTag(event.callback.kind() == Kind.FUNCTION
                ? "minecraft:function" : "minecraft:function_tag"));
        var fields = new HashMap<String, Tag>();
        fields.put("trigger_time", new LongTag(event.time));
        fields.put("id", new StringTag(event.row.name));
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
