package calcite.oracle;

// The Java collection probe is adapted from pinned Calcite’s MIT vanilla adapter.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.ArrayList;
import java.util.Arrays;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.PriorityQueue;
import java.util.SequencedMap;
import java.util.SequencedSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * `collections`: operations on one of the Java and fastutil collections whose order vanilla's
 * behaviour shows, with each result and the iteration order when asked (rig/PROTOCOL.md).
 */
final class CollectionsOracle {
    private CollectionsOracle() {}

    /** The key type: `Integer`, `Long` or `String` keys. */
    private enum Kind {
        INT, LONG, STRING;

        Object parse(String text, String what) {
            return switch (this) {
                case INT -> {
                    try {
                        yield Integer.parseInt(text);
                    } catch (NumberFormatException e) {
                        throw new CaseError(what + " must be a decimal 32-bit integer");
                    }
                }
                case LONG -> Args.parseLong(text, what);
                case STRING -> text;
            };
        }

        void write(DataOutputStream out, Object key) throws IOException {
            switch (this) {
                case INT -> out.writeInt((Integer) key);
                case LONG -> out.writeLong((Long) key);
                case STRING -> {
                    byte[] bytes = ((String) key).getBytes(StandardCharsets.UTF_8);
                    out.writeInt(bytes.length);
                    out.write(bytes);
                }
            }
        }

        /** `remove_iter`'s test: the key, or a string's length, is `r` modulo `m`. */
        boolean picks(Object key, int m, int r) {
            long v = switch (this) {
                case INT -> (Integer) key;
                case LONG -> (Long) key;
                case STRING -> ((String) key).length();
            };
            return Math.floorMod(v, (long) m) == r;
        }
    }

    /** One operation: its name and its arguments, read as keys and values. */
    private record Op(List<?> items, int index, Kind kind) {
        String name() {
            return Args.asString(items.get(0), "operation " + index + "'s name");
        }

        void expect(int n) {
            if (items.size() != n + 1) {
                throw new CaseError("operation " + index + ": `" + name() + "` takes " + n + " arguments, got " + (items.size() - 1));
            }
        }

        Object key(int i) {
            return kind.parse(Args.asString(items.get(i), "operation " + index + "'s key"), "operation " + index + "'s key");
        }

        int value(int i) {
            return Args.asInt(items.get(i), "operation " + index + "'s argument " + i);
        }
    }

    static byte[] run(Map<String, Object> input) throws IOException {
        String collection = Args.string(input, "collection");
        String keyName = Args.string(input, "key");
        Kind kind = switch (keyName) {
            case "int" -> Kind.INT;
            case "long" -> Kind.LONG;
            case "string" -> Kind.STRING;
            default -> throw new CaseError("unknown key type `" + keyName + "`");
        };
        Integer capacity = input.containsKey("capacity") ? Args.asInt(input.get("capacity"), "`capacity`") : null;
        if (capacity != null && !List.of("hash_map", "hash_set", "open_hash_map", "open_hash_set").contains(collection)) {
            throw new CaseError("`capacity` applies only to hash_map, hash_set, open_hash_map and open_hash_set");
        }
        if (capacity != null && capacity < 0) {
            throw new CaseError("`capacity` must not be negative");
        }
        List<?> ops = Args.array(input, "ops");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        Target target = create(collection, kind, capacity);
        for (int i = 0; i < ops.size(); i++) {
            if (!(ops.get(i) instanceof List<?> opArgs) || opArgs.isEmpty()) {
                throw new CaseError("operation " + i + " must be a non-empty array");
            }
            Op op = new Op(opArgs, i, kind);
            if (!target.apply(op, out)) {
                throw new CaseError("operation " + i + ": `" + op.name() + "` doesn't apply to " + collection);
            }
        }
        return bytes.toByteArray();
    }

    /** A collection that runs operations: false if it has no such operation. */
    private interface Target {
        boolean apply(Op op, DataOutputStream out) throws IOException;
    }

    private static Target create(String collection, Kind kind, Integer capacity) {
        return switch (collection) {
            case "hash_map" -> new JavaMap(capacity == null ? new HashMap<>() : new HashMap<>(capacity), kind);
            case "linked_hash_map" -> new JavaMap(new LinkedHashMap<>(), kind);
            case "tree_map" -> new JavaMap(new TreeMap<>(), kind);
            case "hash_set" -> new JavaSet(capacity == null ? new HashSet<>() : new HashSet<>(capacity), kind);
            case "linked_hash_set" -> new JavaSet(new LinkedHashSet<>(), kind);
            case "tree_set" -> new JavaSet(new TreeSet<>(), kind);
            case "open_hash_map", "open_hash_set" -> new OpenTable(kind, capacity == null ? 16 : capacity,
                    collection.equals("open_hash_map"));
            case "priority_queue" -> new Queue(new PriorityQueue<>(), kind);
            case "array_deque" -> new Deque(new ArrayDeque<>(), kind);
            default -> throw new CaseError("unknown collection `" + collection + "`");
        };
    }

    // --- writing results ------------------------------------------------------------------------

    private static void bool(DataOutputStream out, boolean b) throws IOException {
        out.writeByte(b ? 1 : 0);
    }

    private static void maybeValue(DataOutputStream out, Integer v) throws IOException {
        if (v == null) {
            out.writeByte(0);
        } else {
            out.writeByte(1);
            out.writeInt(v);
        }
    }

    private static void maybeKey(DataOutputStream out, Kind kind, Object k) throws IOException {
        if (k == null) {
            out.writeByte(0);
        } else {
            out.writeByte(1);
            kind.write(out, k);
        }
    }

    private static void maybeEntry(DataOutputStream out, Kind kind, Map.Entry<Object, Integer> e) throws IOException {
        if (e == null) {
            out.writeByte(0);
        } else {
            out.writeByte(1);
            kind.write(out, e.getKey());
            out.writeInt(e.getValue());
        }
    }

    @SuppressWarnings("unchecked")
    private static int compare(Object a, Object b) {
        return ((Comparable<Object>) a).compareTo(b);
    }

    /** The keys from `a` up to but not including `b`, which mustn't come before `a`. */
    private static void range(DataOutputStream out, Op op, Kind kind, java.util.function.BiFunction<Object, Object, Iterable<Object>> keys)
            throws IOException {
        op.expect(2);
        Object a = op.key(1);
        Object b = op.key(2);
        if (compare(a, b) > 0) {
            throw new CaseError("operation " + op.index() + ": the range ends before it starts");
        }
        java.util.ArrayList<Object> found = new java.util.ArrayList<>();
        for (Object k : keys.apply(a, b)) {
            found.add(k);
        }
        out.writeInt(found.size());
        for (Object k : found) {
            kind.write(out, k);
        }
    }

    // --- java.util maps -------------------------------------------------------------------------

    private record JavaMap(Map<Object, Integer> map, Kind kind) implements Target {
        @Override
        public boolean apply(Op op, DataOutputStream out) throws IOException {
            switch (op.name()) {
                case "put" -> {
                    op.expect(2);
                    maybeValue(out, map.put(op.key(1), op.value(2)));
                }
                case "get" -> {
                    op.expect(1);
                    maybeValue(out, map.get(op.key(1)));
                }
                case "remove" -> {
                    op.expect(1);
                    maybeValue(out, map.remove(op.key(1)));
                }
                case "contains" -> {
                    op.expect(1);
                    bool(out, map.containsKey(op.key(1)));
                }
                case "size" -> {
                    op.expect(0);
                    out.writeInt(map.size());
                }
                case "clear" -> {
                    op.expect(0);
                    map.clear();
                }
                case "iter" -> {
                    op.expect(0);
                    out.writeInt(map.size());
                    for (Map.Entry<Object, Integer> e : map.entrySet()) {
                        kind.write(out, e.getKey());
                        out.writeInt(e.getValue());
                    }
                }
                default -> {
                    return sequenced(op, out);
                }
            }
            return true;
        }

        /** What a `LinkedHashMap` and a `TreeMap` do at their ends, and a `TreeMap` between keys. */
        private boolean sequenced(Op op, DataOutputStream out) throws IOException {
            if (map instanceof HashMap<?, ?> && !(map instanceof LinkedHashMap<?, ?>)) {
                return false;
            }
            SequencedMap<Object, Integer> s = (SequencedMap<Object, Integer>) map;
            switch (op.name()) {
                case "first" -> {
                    op.expect(0);
                    Map.Entry<Object, Integer> e = s.firstEntry();
                    maybeKey(out, kind, e == null ? null : e.getKey());
                    return true;
                }
                case "last" -> {
                    op.expect(0);
                    Map.Entry<Object, Integer> e = s.lastEntry();
                    maybeKey(out, kind, e == null ? null : e.getKey());
                    return true;
                }
                case "poll_first" -> {
                    op.expect(0);
                    maybeEntry(out, kind, s.pollFirstEntry());
                    return true;
                }
                case "poll_last" -> {
                    op.expect(0);
                    maybeEntry(out, kind, s.pollLastEntry());
                    return true;
                }
                default -> {}
            }
            if (map instanceof LinkedHashMap<Object, Integer> linked) {
                switch (op.name()) {
                    case "put_first" -> {
                        op.expect(2);
                        maybeValue(out, linked.putFirst(op.key(1), op.value(2)));
                        return true;
                    }
                    case "put_last" -> {
                        op.expect(2);
                        maybeValue(out, linked.putLast(op.key(1), op.value(2)));
                        return true;
                    }
                    default -> {
                        return false;
                    }
                }
            }
            NavigableMap<Object, Integer> tree = (NavigableMap<Object, Integer>) map;
            switch (op.name()) {
                case "floor" -> {
                    op.expect(1);
                    maybeKey(out, kind, tree.floorKey(op.key(1)));
                }
                case "ceiling" -> {
                    op.expect(1);
                    maybeKey(out, kind, tree.ceilingKey(op.key(1)));
                }
                case "lower" -> {
                    op.expect(1);
                    maybeKey(out, kind, tree.lowerKey(op.key(1)));
                }
                case "higher" -> {
                    op.expect(1);
                    maybeKey(out, kind, tree.higherKey(op.key(1)));
                }
                case "range" -> range(out, op, kind, (a, b) -> tree.subMap(a, true, b, false).keySet());
                default -> {
                    return false;
                }
            }
            return true;
        }
    }

    // --- java.util sets -------------------------------------------------------------------------

    private record JavaSet(Set<Object> set, Kind kind) implements Target {
        @Override
        public boolean apply(Op op, DataOutputStream out) throws IOException {
            switch (op.name()) {
                case "add" -> {
                    op.expect(1);
                    bool(out, set.add(op.key(1)));
                }
                case "remove" -> {
                    op.expect(1);
                    bool(out, set.remove(op.key(1)));
                }
                case "contains" -> {
                    op.expect(1);
                    bool(out, set.contains(op.key(1)));
                }
                case "size" -> {
                    op.expect(0);
                    out.writeInt(set.size());
                }
                case "clear" -> {
                    op.expect(0);
                    set.clear();
                }
                case "iter" -> {
                    op.expect(0);
                    out.writeInt(set.size());
                    for (Object k : set) {
                        kind.write(out, k);
                    }
                }
                default -> {
                    return sequenced(op, out);
                }
            }
            return true;
        }

        private boolean sequenced(Op op, DataOutputStream out) throws IOException {
            if (set instanceof HashSet<?> && !(set instanceof LinkedHashSet<?>)) {
                return false;
            }
            SequencedSet<Object> s = (SequencedSet<Object>) set;
            switch (op.name()) {
                case "first" -> {
                    op.expect(0);
                    maybeKey(out, kind, s.isEmpty() ? null : s.getFirst());
                    return true;
                }
                case "last" -> {
                    op.expect(0);
                    maybeKey(out, kind, s.isEmpty() ? null : s.getLast());
                    return true;
                }
                case "poll_first" -> {
                    op.expect(0);
                    maybeKey(out, kind, s.isEmpty() ? null : s.removeFirst());
                    return true;
                }
                case "poll_last" -> {
                    op.expect(0);
                    maybeKey(out, kind, s.isEmpty() ? null : s.removeLast());
                    return true;
                }
                default -> {}
            }
            if (set instanceof LinkedHashSet<Object> linked) {
                switch (op.name()) {
                    case "add_first" -> {
                        op.expect(1);
                        linked.addFirst(op.key(1));
                        return true;
                    }
                    case "add_last" -> {
                        op.expect(1);
                        linked.addLast(op.key(1));
                        return true;
                    }
                    default -> {
                        return false;
                    }
                }
            }
            NavigableSet<Object> tree = (NavigableSet<Object>) set;
            switch (op.name()) {
                case "floor" -> {
                    op.expect(1);
                    maybeKey(out, kind, tree.floor(op.key(1)));
                }
                case "ceiling" -> {
                    op.expect(1);
                    maybeKey(out, kind, tree.ceiling(op.key(1)));
                }
                case "lower" -> {
                    op.expect(1);
                    maybeKey(out, kind, tree.lower(op.key(1)));
                }
                case "higher" -> {
                    op.expect(1);
                    maybeKey(out, kind, tree.higher(op.key(1)));
                }
                case "range" -> range(out, op, kind, (a, b) -> tree.subSet(a, true, b, false));
                default -> {
                    return false;
                }
            }
            return true;
        }
    }

    // --- open-addressed compatibility table --------------------------------------------------

    private static final class OpenTable implements Target {
        private static final int MAX_SLOTS = 1 << 22;
        private final Kind kind;
        private final boolean map;
        private final int minimum;
        private Object[] keys;
        private int[] values;
        private Object zeroKey;
        private int zeroValue;
        private int size;

        OpenTable(Kind kind, int capacity, boolean map) {
            this.kind = kind;
            this.map = map;
            minimum = Math.max(2, fit(capacity));
            keys = new Object[minimum];
            values = new int[minimum];
        }

        /** Power-of-two size at a 3/4 load factor. */
        private static int fit(int expected) {
            long required = ((long) expected * 4 + 2) / 3;
            if (required > MAX_SLOTS) throw new CaseError("open table capacity exceeds oracle limit");
            return required <= 1 ? 1 : Integer.highestOneBit((int) required - 1) << 1;
        }

        private static int maxFill(int slots) {
            return Math.min(slots - 1, (int) ((slots * 3L + 3) / 4));
        }

        private boolean sentinel(Object key) {
            return switch (kind) {
                case INT -> ((Integer) key) == 0;
                case LONG -> ((Long) key) == 0;
                case STRING -> false;
            };
        }

        private int hash(Object key) {
            if (kind == Kind.LONG) {
                long h = (Long) key * 0x9E3779B97F4A7C15L;
                h ^= h >>> 32;
                return (int) (h ^ (h >>> 16));
            }
            int h = key.hashCode() * 0x9E3779B9;
            return h ^ (h >>> 16);
        }

        /** A position, or the bitwise complement of an empty slot. */
        private int find(Object key) {
            if (sentinel(key)) return zeroKey == null ? ~keys.length : keys.length;
            int mask = keys.length - 1;
            int at = hash(key) & mask;
            while (keys[at] != null) {
                if (keys[at].equals(key)) return at;
                at = (at + 1) & mask;
            }
            return ~at;
        }

        private Integer get(int at) {
            return at < 0 ? null : at == keys.length ? zeroValue : values[at];
        }

        private Integer insert(Object key, int value) {
            int at = find(key);
            if (at >= 0) {
                int old = get(at);
                if (map) {
                    if (at == keys.length) zeroValue = value;
                    else values[at] = value;
                }
                return old;
            }
            at = ~at;
            if (at == keys.length) {
                zeroKey = key;
                zeroValue = value;
            } else {
                keys[at] = key;
                values[at] = value;
            }
            if (size++ >= maxFill(keys.length)) rehash(Math.max(2, fit(size + 1)));
            return null;
        }

        private Integer remove(Object key) {
            int at = find(key);
            if (at < 0) return null;
            int old = get(at);
            if (at == keys.length) zeroKey = null;
            else shift(at, null);
            size--;
            int n = keys.length;
            if (n > minimum && n > 16 && size < maxFill(n) / 4) rehash(n / 2);
            return old;
        }

        /** Record keys shifted from an unvisited low slot into an already scanned high slot. */
        private void shift(int hole, List<Object> wrapped) {
            int mask = keys.length - 1;
            int at = hole;
            for (;;) {
                int prev = at;
                Object key;
                for (;;) {
                    at = (at + 1) & mask;
                    key = keys[at];
                    if (key == null) {
                        keys[prev] = null;
                        return;
                    }
                    int home = hash(key) & mask;
                    if (prev <= at ? prev >= home || home > at : prev >= home && home > at) break;
                }
                if (wrapped != null && at < prev) wrapped.add(key);
                keys[prev] = key;
                values[prev] = values[at];
            }
        }

        private void rehash(int capacity) {
            int mask = capacity - 1;
            Object[] nextKeys = new Object[capacity];
            int[] nextValues = new int[capacity];
            for (int i = keys.length - 1; i >= 0; i--) {
                Object key = keys[i];
                if (key == null) continue;
                int at = hash(key) & mask;
                while (nextKeys[at] != null) at = (at + 1) & mask;
                nextKeys[at] = key;
                nextValues[at] = values[i];
            }
            keys = nextKeys;
            values = nextValues;
        }

        private void emit(DataOutputStream out, Object key, int value) throws IOException {
            kind.write(out, key);
            if (map) out.writeInt(value);
        }

        private void iterate(DataOutputStream out) throws IOException {
            out.writeInt(size);
            if (zeroKey != null) emit(out, zeroKey, zeroValue);
            for (int i = keys.length - 1; i >= 0; i--) {
                if (keys[i] != null) emit(out, keys[i], values[i]);
            }
        }

        private void removePicked(DataOutputStream out, int modulus, int remainder) throws IOException {
            int remaining = size;
            out.writeInt(size);
            if (zeroKey != null) {
                kind.write(out, zeroKey);
                if (kind.picks(zeroKey, modulus, remainder)) {
                    zeroKey = null;
                    size--;
                }
                remaining--;
            }
            var wrapped = new ArrayList<Object>();
            for (int i = keys.length - 1; i >= 0 && remaining > 0; i--) {
                Object key = keys[i];
                if (key == null) continue;
                kind.write(out, key);
                remaining--;
                if (kind.picks(key, modulus, remainder)) {
                    shift(i, wrapped);
                    size--;
                }
            }
            for (int i = 0; remaining > 0; i++, remaining--) {
                Object key = wrapped.get(i);
                kind.write(out, key);
                if (kind.picks(key, modulus, remainder)) remove(key);
            }
        }

        @Override
        public boolean apply(Op op, DataOutputStream out) throws IOException {
            switch (op.name()) {
                case "put" -> { if (!map) return false; op.expect(2); maybeValue(out, insert(op.key(1), op.value(2))); }
                case "get" -> { if (!map) return false; op.expect(1); maybeValue(out, get(find(op.key(1)))); }
                case "add" -> { if (map) return false; op.expect(1); bool(out, insert(op.key(1), 0) == null); }
                case "remove" -> {
                    op.expect(1);
                    var old = remove(op.key(1));
                    if (map) maybeValue(out, old); else bool(out, old != null);
                }
                case "contains" -> { op.expect(1); bool(out, find(op.key(1)) >= 0); }
                case "size" -> { op.expect(0); out.writeInt(size); }
                case "clear" -> {
                    op.expect(0);
                    Arrays.fill(keys, null);
                    zeroKey = null;
                    size = 0;
                }
                case "trim" -> {
                    op.expect(0);
                    int target = fit(size);
                    if (target < keys.length && size <= maxFill(target)) rehash(target);
                }
                case "iter" -> { op.expect(0); iterate(out); }
                case "remove_iter" -> {
                    op.expect(2);
                    int modulus = op.value(1);
                    if (modulus <= 0) throw new CaseError("operation " + op.index() + ": the modulus must be positive");
                    removePicked(out, modulus, op.value(2));
                }
                default -> { return false; }
            }
            return true;
        }
    }

    // --- queues ---------------------------------------------------------------------------------

    private record Queue(PriorityQueue<Object> queue, Kind kind) implements Target {
        @Override
        public boolean apply(Op op, DataOutputStream out) throws IOException {
            switch (op.name()) {
                case "add" -> {
                    op.expect(1);
                    bool(out, queue.add(op.key(1)));
                }
                case "poll" -> {
                    op.expect(0);
                    maybeKey(out, kind, queue.poll());
                }
                case "peek" -> {
                    op.expect(0);
                    maybeKey(out, kind, queue.peek());
                }
                case "remove" -> {
                    op.expect(1);
                    bool(out, queue.remove(op.key(1)));
                }
                case "contains" -> {
                    op.expect(1);
                    bool(out, queue.contains(op.key(1)));
                }
                case "size" -> {
                    op.expect(0);
                    out.writeInt(queue.size());
                }
                case "clear" -> {
                    op.expect(0);
                    queue.clear();
                }
                case "iter" -> {
                    op.expect(0);
                    out.writeInt(queue.size());
                    for (Object k : queue) {
                        kind.write(out, k);
                    }
                }
                case "remove_iter" -> {
                    // As vanilla's LevelChunkTicks.removeIf: a loop that removes with the
                    // iterator, which isn't what PriorityQueue.removeIf does.
                    op.expect(2);
                    int m = op.value(1);
                    int r = op.value(2);
                    if (m <= 0) {
                        throw new CaseError("operation " + op.index() + ": the modulus must be positive");
                    }
                    for (Iterator<Object> it = queue.iterator(); it.hasNext(); ) {
                        if (kind.picks(it.next(), m, r)) {
                            it.remove();
                        }
                    }
                }
                default -> {
                    return false;
                }
            }
            return true;
        }
    }

    private record Deque(ArrayDeque<Object> deque, Kind kind) implements Target {
        @Override
        public boolean apply(Op op, DataOutputStream out) throws IOException {
            switch (op.name()) {
                case "add_first" -> {
                    op.expect(1);
                    deque.addFirst(op.key(1));
                }
                case "add_last" -> {
                    op.expect(1);
                    deque.addLast(op.key(1));
                }
                case "poll_first" -> {
                    op.expect(0);
                    maybeKey(out, kind, deque.pollFirst());
                }
                case "poll_last" -> {
                    op.expect(0);
                    maybeKey(out, kind, deque.pollLast());
                }
                case "first" -> {
                    op.expect(0);
                    maybeKey(out, kind, deque.peekFirst());
                }
                case "last" -> {
                    op.expect(0);
                    maybeKey(out, kind, deque.peekLast());
                }
                case "contains" -> {
                    op.expect(1);
                    bool(out, deque.contains(op.key(1)));
                }
                case "size" -> {
                    op.expect(0);
                    out.writeInt(deque.size());
                }
                case "clear" -> {
                    op.expect(0);
                    deque.clear();
                }
                case "iter" -> {
                    op.expect(0);
                    out.writeInt(deque.size());
                    for (Object k : deque) {
                        kind.write(out, k);
                    }
                }
                default -> {
                    return false;
                }
            }
            return true;
        }
    }

    private static final class CaseError extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        CaseError(String message) { super(message); }
    }

    private static final class Args {
        private Args() {}
        static String string(Map<String, Object> input, String field) {
            return asString(input.get(field), field);
        }
        static String asString(Object value, String field) {
            if (!(value instanceof String text)) throw new CaseError(field + " must be a string");
            return text;
        }
        static int asInt(Object value, String field) {
            if (!(value instanceof Long n) || n < Integer.MIN_VALUE || n > Integer.MAX_VALUE) {
                throw new CaseError(field + " must be a 32-bit integer");
            }
            return n.intValue();
        }
        static long parseLong(String value, String field) {
            try { return Long.parseLong(value); }
            catch (NumberFormatException e) { throw new CaseError(field + " must be a decimal 64-bit integer"); }
        }
        static List<?> array(Map<String, Object> input, String field) {
            if (!(input.get(field) instanceof List<?> items)) throw new CaseError(field + " must be an array");
            return items;
        }
    }
}
