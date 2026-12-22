package calcite.plugin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Read-only publication of world names and open states, with per-callback permission visibility. */
public final class CalciteV1WorldView {
    record NameResult(int status, String name) {}
    static final int WORLD_KIND = 3, STALE = -3, PENDING = -18, IO_ERROR = -17;

    public record Entry(int slot, long raw, String key) {
        public Entry {
            if (slot < 0) throw new IllegalArgumentException("negative world slot");
            if (raw != 0 && !new CalciteV1.Handle(raw).isKind(WORLD_KIND))
                throw new IllegalArgumentException("not a world handle");
            Objects.requireNonNull(key);
        }
    }

    /** Wire state values of extant generation-2 requests, including requests in the current call. */
    public enum Open {
        PENDING(0), READY(1), FAILED(2);
        final int wire;
        Open(int wire) { this.wire = wire; }
    }

    /** While voting on permissions, upstream reveals only the subject's own world. */
    public record Subject(long locationWorld, String dimension) {
        public Subject { Objects.requireNonNull(dimension); }
    }

    private final List<Entry> entries;
    private final Map<Long, Entry> dynamicByHandle;
    private final Map<Integer, Entry> bySlot;
    private final Map<Long, Open> opens;
    private final boolean published;
    private final Subject subject;

    /** A null entries list represents unavailable directory, rather than an empty published one. */
    public CalciteV1WorldView(List<Entry> entries, Map<Long, Open> opens, Subject subject) {
        this.published = entries != null;
        this.entries = published ? List.copyOf(entries) : List.of();
        var dynamic = new HashMap<Long, Entry>();
        var slots = new HashMap<Integer, Entry>();
        for (var item : this.entries) {
            if (slots.putIfAbsent(item.slot(), item) != null)
                throw new IllegalArgumentException("duplicate world slot");
            if (new CalciteV1.Handle(item.raw()).generation() == 2) dynamic.putIfAbsent(item.raw(), item);
        }
        this.dynamicByHandle = Map.copyOf(dynamic);
        this.bySlot = Map.copyOf(slots);
        this.opens = Map.copyOf(opens);
        this.subject = subject;
        for (long raw : this.opens.keySet()) {
            var handle = new CalciteV1.Handle(raw);
            if (!handle.isKind(WORLD_KIND) || handle.generation() != 2 || handle.index() == 0)
                throw new IllegalArgumentException("not a live world-open request handle");
        }
    }

    boolean directoryAvailable() { return published && subject == null; }

    long findByName(String key) {
        for (var entry : entries)
            if (entry.raw() != 0 && entry.key().equals(key)) return entry.raw();
        return 0;
    }

    Open open(CalciteV1.Handle handle) { return opens.get(handle.raw()); }

    NameResult name(CalciteV1.Handle handle) {
        // A permission vote uses the call's trusted subject, not dynamic-world lookup.
        if (subject != null)
            return subject.locationWorld() == handle.raw() ? new NameResult(0, subject.dimension()) : fail(STALE);
        if (handle.generation() == 2) {
            var state = open(handle);
            if (state == null) return fail(STALE);
            if (state == Open.PENDING) return fail(PENDING);
            if (state == Open.FAILED) return fail(IO_ERROR);
        }
        if (!published) return fail(CalciteV1.WRONG_PHASE);
        var entry = publishedEntry(handle);
        return entry == null ? fail(STALE) : new NameResult(CalciteV1.OK, entry.key());
    }

    /** The respawn setter consults the published world vector, not world-open request status. */
    boolean eventWorldKnown(CalciteV1.Handle handle) {
        return directoryAvailable() && handle.isKind(WORLD_KIND) && publishedEntry(handle) != null;
    }

    String publishedName(CalciteV1.Handle handle) {
        var entry=directoryAvailable()&&handle.isKind(WORLD_KIND)?publishedEntry(handle):null;
        return entry==null?null:entry.key();
    }

    private Entry publishedEntry(CalciteV1.Handle handle) {
        var entry = handle.generation() == 2 ? dynamicByHandle.get(handle.raw())
                : handle.index() <= Integer.MAX_VALUE ? bySlot.get((int) handle.index()) : null;
        return entry != null && entry.raw() == handle.raw() ? entry : null;
    }

    private static NameResult fail(int status) { return new NameResult(status, ""); }
}
