package calcite.plugin;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** A detached event value. Attachments are opaque bytes and are defensively copied. */
public record PluginEvent(String name, Scope scope, boolean cancellable, boolean cancelled,
                          Map<String, byte[]> fields, Set<String> mutableFields) {
    public enum Scope { REGION, GLOBAL, WORLDGEN, NET, STORAGE }

    static final int MAX_EVENT_BYTES = 1_048_576;

    public PluginEvent {
        checkName(name);
        Objects.requireNonNull(scope);
        Objects.requireNonNull(fields);
        mutableFields = Set.copyOf(mutableFields);
        if (cancelled && !cancellable) throw new IllegalArgumentException("event is not cancellable");
        if (!fields.keySet().containsAll(mutableFields))
            throw new IllegalArgumentException("mutable field is missing from the event");
        fields = copyFields(fields);
    }

    public PluginEvent(String name, Scope scope, boolean cancellable, Map<String, byte[]> fields,
                       Set<String> mutableFields) {
        this(name, scope, cancellable, false, fields, mutableFields);
    }

    @Override
    public Map<String, byte[]> fields() {
        return copyFields(fields);
    }

    @Override
    public boolean equals(Object object) {
        if (!(object instanceof PluginEvent other)) return false;
        if (!name.equals(other.name) || scope != other.scope || cancellable != other.cancellable
                || cancelled != other.cancelled || !mutableFields.equals(other.mutableFields)
                || fields.size() != other.fields.size()) return false;
        for (var entry : fields.entrySet())
            if (!Arrays.equals(entry.getValue(), other.fields.get(entry.getKey()))) return false;
        return true;
    }

    @Override
    public int hashCode() {
        int hash = Objects.hash(name, scope, cancellable, cancelled, mutableFields);
        for (var entry : fields.entrySet())
            hash += entry.getKey().hashCode() ^ Arrays.hashCode(entry.getValue());
        return hash;
    }

    static void checkName(String name) {
        if (name == null || !name.matches("[a-z][a-z0-9_:-]{0,127}"))
            throw new IllegalArgumentException("invalid event or field name: " + name);
    }

    private static Map<String, byte[]> copyFields(Map<String, byte[]> fields) {
        TreeMap<String, byte[]> result = new TreeMap<>();
        if (fields.size() > 256) throw new IllegalArgumentException("too many event fields");
        long total = 0;
        for (var entry : fields.entrySet()) {
            checkName(entry.getKey());
            byte[] bytes = Objects.requireNonNull(entry.getValue());
            total += bytes.length;
            if (total > MAX_EVENT_BYTES) throw new IllegalArgumentException("event exceeds 1 MiB");
            result.put(entry.getKey(), bytes.clone());
        }
        return Collections.unmodifiableMap(result);
    }
}
