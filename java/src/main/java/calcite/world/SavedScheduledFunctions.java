package calcite.world;

// Timer queue from pinned Calcite world/scheduled.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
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

    /** Read a valid decoded `data` payload, preserving same-time order and ignoring duplicate names/times. */
    public static SavedScheduledFunctions load(Optional<CompoundTag> data) {
        if (data.isEmpty()) return new SavedScheduledFunctions(true);
        var out = new SavedScheduledFunctions(false);
        if (!(data.orElseThrow().children().get("events") instanceof ListTag events)) {
            throw new IllegalArgumentException("scheduled events must be a list");
        }
        for (int i = 0; i < events.elements().size(); i++) {
            var fields = compound(ChunkSidecarNbt.item(events, i));
            var time = ChunkSidecarNbt.number(fields.children().get("trigger_time"));
            if (time == null) throw new IllegalArgumentException("missing scheduled time");
            String name = text(fields, "id");
            var callback = compound(fields.children().get("callback"));
            var kind = switch (identifier(text(callback, "type"))) {
                case "minecraft:function" -> Kind.FUNCTION;
                case "minecraft:function_tag" -> Kind.FUNCTION_TAG;
                default -> throw new IllegalArgumentException("unknown scheduled function type");
            };
            out.schedule(name, time.longValue(), new Callback(kind, text(callback, "id")));
        }
        out.dirty=false;
        return out;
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

    private static CompoundTag compound(Tag value) {
        if (value instanceof CompoundTag c) return c;
        throw new IllegalArgumentException("scheduled event or callback must be a compound");
    }

    private static String text(CompoundTag data, String key) {
        if (data.children().get(key) instanceof StringTag n) return n.value();
        throw new IllegalArgumentException("missing scheduled " + key);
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
