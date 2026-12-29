package calcite.runtime;

// Port of pinned Calcite's MIT world.stats and its JSON codec.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PlayStatsPackets;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/** One player's base-game statistics. The session owner serializes access and sends dirty entries. */
public final class PlayerStatistics {
    private final StatisticRegistry registry = StatisticRegistry.VANILLA_26_4_1;
    private final OpenCounts counts = new OpenCounts();
    private final HashSet<String> dirty = new HashSet<>();
    private final ArrayList<ScoreChange> scored = new ArrayList<>();
    private final boolean scoring;

    public PlayerStatistics(boolean scoring) { this.scoring = scoring; }

    public record Count(String type, String value, int count) {
        public String name() { return StatisticRegistry.name(type, value); }
    }
    public record ScoreChange(String stat, Optional<Integer> increment) {}
    public record Loaded(PlayerStatistics stats, List<String> diagnostics) {}
    private record Decoded(Map<String, Count> values, String error) {}

    public int value(String type, String value) {
        var key=registry.stockKey(type,value);
        // Read of an unfamiliar/aliased textual key retains the previous name lookup.
        var existing=counts.get(key==null?StatisticRegistry.name(type,value):key.name());
        return existing==null?0:existing.count;
    }

    public void set(String type, String value, int count) {
        store(requireStat(type,value),count);
    }

    public void award(String type, String value, int increment) {
        award(requireStat(type,value),increment);
    }
    private void award(StatisticRegistry.StatKey key,int increment){
        var cell=counts.cell(key);
        long sum=(long)cell.count+increment;
        // Like the native Counted cell, upper saturation and signed low wrapping.
        cell.count=(int)Math.min(sum,Integer.MAX_VALUE);
        if(scoring)scored.add(new ScoreChange(key.name(),Optional.of(increment)));
        dirty.add(key.name());
    }

    public void awardCustom(String path, int increment) { award(registry.customKey(path),increment); }

    public void resetCustom(String path) {
        var key=registry.customKey(path);
        if(scoring)scored.add(new ScoreChange(key.name(),Optional.empty()));
        store(key,0);
    }

    public List<ScoreChange> takeScored() {
        var out = List.copyOf(scored);
        scored.clear();
        return out;
    }

    private StatisticRegistry.StatKey requireStat(String type,String value){
        var key=registry.stockKey(type,value);
        if(key==null)throw new IllegalArgumentException("no stat `" + type + "` `" + value + "`");
        return key;
    }
    private void store(StatisticRegistry.StatKey key,int count){
        counts.cell(key).count=count;
        dirty.add(key.name());
    }
    public void markAllDirty(){counts.visit(true,c->dirty.add(c.key.name()));}

    public List<Count> takeDirty() {
        var copied = new HashSet<String>((Math.max(12, dirty.size()) * 4 + 2) / 3);
        copied.addAll(dirty);
        dirty.clear();
        var sent = new OpenCounts();
        for (String stat : copied) sent.put(stat, Objects.requireNonNull(counts.get(stat)));
        var output = new ArrayList<Count>();
        sent.visit(true,c->output.add(c.snapshot()));
        return List.copyOf(output);
    }

    PlayStatsPackets.Award takeAward() {
        var sent = new ArrayList<PlayStatsPackets.Stat>();
        for (Count c : takeDirty()) {
            var key=Objects.requireNonNull(registry.stockKey(c.type(),c.value()));
            sent.add(new PlayStatsPackets.Stat(PlayStatsPackets.Kind.values()[key.typeId()],key.valueId(),c.count()));
        }
        return new PlayStatsPackets.Award(sent);
    }

    /** Deterministic Calcite statistics JSON: registry-ordered groups, Java buckets within one group. */
    public String saveJson() {
        var buckets = new HashMap<String,HashMap<String,Cell>>();
        counts.visit(false,c->buckets.computeIfAbsent(c.key.type(),ignored->new HashMap<>()).put(c.key.name(),c));
        var types = new LinkedHashMap<String,Object>();
        for (String type : registry.types()) {
            var group = buckets.get(type);
            if (group == null) continue;
            var values = new LinkedHashMap<String,Integer>();
            for(Cell c:group.values())values.put(c.key.value(),c.count);
            types.put(type, values);
        }
        var root = new LinkedHashMap<String,Object>();
        root.put("stats", types);
        root.put("DataVersion", MinecraftProtocol.DATA_VERSION);
        return format(root, true);
    }

    /** Decode the statistics tree without applying past-version data fixes; the probe uses this. */
    public static Loaded decode(String text, String label, boolean scoring) {
        return fromTree(text == null ? null : JsonReader.parseDocument(text), label, scoring);
    }

    static Loaded fromTree(Object root, String label, boolean scoring) {
        var stats = new PlayerStatistics(scoring);
        if (!(root instanceof Map<?,?> top) || !top.containsKey("stats")) return new Loaded(stats, List.of());
        Object given = top.get("stats");
        if (!(given instanceof Map<?,?> groups)) return new Loaded(stats,
                List.of("ERROR Failed to parse statistics for " + label + ": Not a JSON object: " + format(given, false)));
        var all = new HashMap<String, Count>();
        var seen = new HashSet<String>();
        var failed = new LinkedHashMap<String, Object>();
        var errors = new ArrayDeque<String>();
        for (var member : groups.entrySet()) {
            String rawType = (String) member.getKey();
            String type;
            try {
                type = stats.registry.requireCodecKey("stat_type", rawType);
            } catch (IllegalArgumentException ex) {
                failed.put(rawType, member.getValue());
                errors.addFirst(ex.getMessage() + "; " + ex.getMessage());
                continue;
            }
            var decoded = stats.decodeValues(type, member.getValue());
            if (decoded.values != null) {
                if (!seen.add(type)) {
                    failed.put(rawType, member.getValue());
                    errors.addFirst("Duplicate entry for key: '" + type + "'");
                    continue;
                }
                all.putAll(decoded.values);
            }
            if (decoded.error != null) {
                failed.put(rawType, member.getValue());
                errors.addFirst(decoded.error);
            }
        }
        stats.counts.reserve(all.size());
        all.forEach((name,count)->stats.counts.put(name,
                new Cell(stats.requireStat(count.type,count.value),count.count)));
        String error = missed(errors, failed);
        return new Loaded(stats, error == null ? List.of() : List.of("ERROR Failed to parse statistics for " + label + ": " + error));
    }

    private Decoded decodeValues(String type, Object submitted) {
        if (!(submitted instanceof Map<?, ?> group)) return new Decoded(null, "Not a JSON object: " + format(submitted, false));
        String registryName = registry.registryOf(type);
        var values = new LinkedHashMap<String, Count>();
        var failed = new LinkedHashMap<String, Object>();
        var errors = new ArrayDeque<String>();
        for (var leaf : group.entrySet()) {
            String key = (String) leaf.getKey();
            String value = null;
            String keyError = null;
            String valueError = null;
            int count = 0;
            try {
                value = registry.requireCodecKey(registryName, key);
            } catch (IllegalArgumentException ex) {
                keyError = ex.getMessage();
            }
            if (leaf.getValue() instanceof NumberToken token) count = intValue(token);
            else valueError = "Not a number: " + format(leaf.getValue(), false);
            if (keyError != null || valueError != null) {
                failed.put(key, leaf.getValue());
                errors.addFirst(valueError == null ? keyError : keyError == null ? valueError : valueError + "; " + keyError);
                continue;
            }
            var item = new Count(type, value, count);
            String name = item.name();
            if (values.putIfAbsent(name, item) != null) {
                failed.put(key, leaf.getValue());
                errors.addFirst("Duplicate entry for key: '" + name + "'");
            }
        }
        return new Decoded(values, missed(errors, failed));
    }

    private static String missed(ArrayDeque<String> errors, Map<String, Object> failed) {
        return errors.isEmpty() ? null : String.join("; ", errors) + " missed input: " + format(failed, false);
    }

    /** Gson's lazy-number int semantics: decimal truncation and the low 32 bits. */
    private static int intValue(NumberToken token) {
        try {
            return (int) Long.parseLong(token.text());
        } catch (NumberFormatException nonLong) {
            try {
                var large = new BigDecimal(token.text());
                return Math.abs((long) large.scale()) >= 10_000 ? 0 : large.intValue();
            } catch (NumberFormatException impossibleScale) {
                return 0;
            }
        }
    }

    static Integer dataVersion(Object parsed) {
        if (!(parsed instanceof Map<?,?> object) || !(object.get("DataVersion") instanceof NumberToken token)) return null;
        try {
            return new BigDecimal(token.text()).intValueExact();
        } catch (NumberFormatException | ArithmeticException malformed) {
            return null;
        }
    }

    private static String format(Object node, boolean pretty) {
        var out = new StringBuilder();
        write(out, node, pretty, 0);
        return out.toString();
    }

    private static void write(StringBuilder out, Object node, boolean pretty, int depth) {
        if (node instanceof Map<?,?> object) {
            out.append('{');
            boolean comma = false;
            for (var entry : object.entrySet()) {
                if (pretty && entry.getValue() == null) continue;
                if (comma) out.append(',');
                if (pretty) line(out, depth + 1);
                quoted(out, (String) entry.getKey(), pretty);
                out.append(':');
                if (pretty) out.append(' ');
                write(out, entry.getValue(), pretty, depth + 1);
                comma = true;
            }
            if (comma && pretty) line(out, depth);
            out.append('}');
        } else if (node instanceof List<?> array) {
            out.append('[');
            boolean comma = false;
            for (Object item : array) {
                if (comma) out.append(',');
                if (pretty) line(out, depth + 1);
                write(out, item, pretty, depth + 1);
                comma = true;
            }
            if (comma && pretty) line(out, depth);
            out.append(']');
        } else if (node instanceof String text) quoted(out, text, pretty);
        else if (node instanceof NumberToken numeric) out.append(numeric.text());
        else if (node == null || node instanceof Boolean || node instanceof Integer) out.append(node);
        else throw new IllegalStateException("unknown statistics JSON tree node");
    }

    private static void line(StringBuilder out, int depth) { out.append('\n').append("  ".repeat(depth)); }

    private static void quoted(StringBuilder out, String text, boolean html) {
        out.append('"');
        String hex = "0123456789abcdef";
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 32 || c == 0x2028 || c == 0x2029 || (html && "<>&='".indexOf(c) >= 0)) {
                        out.append("\\u");
                        for (int j = 12; j >= 0; j -= 4) out.append(hex.charAt((c >> j) & 15));
                    } else out.append(c);
                }
            }
        }
        out.append('"');
    }

    /** Mutable cells never escape the session owner. Count remains an immutable public
     * snapshot so a later award cannot overwrite a queued packet or prior observed result. */
    private static final class Cell {
        final StatisticRegistry.StatKey key;
        int count;
        Cell(StatisticRegistry.StatKey key,int count){this.key=key;this.count=count;}
        Count snapshot(){return new Count(key.type(),key.value(),count);}
    }
    /** Stats never delete keys; preserve the open table's iterator, spliterator and resize order. */
    private static final class OpenCounts {
        private String[] keys = new String[32];
        private Cell[] values = new Cell[32];
        private int size;

        private static int slot(String name, String[] entries) {
            int mixed = name.hashCode() * 0x9e3779b9;
            int mask = entries.length - 1;
            int index = (mixed ^ (mixed >>> 16)) & mask;
            while (entries[index] != null && !entries[index].equals(name)) index = (index + 1) & mask;
            return index;
        }

        Cell get(String name){return values[slot(name,keys)];}
        Cell cell(StatisticRegistry.StatKey key){
            int i=slot(key.name(),keys);
            var found=values[i];
            if(found!=null)return found;
            var made=new Cell(key,0);
            keys[i]=key.name();values[i]=made;
            if(size++>=keys.length*3/4)reserve(size+1);
            return made;
        }

        void put(String name,Cell count){
            int index = slot(name, keys);
            boolean fresh = keys[index] == null;
            keys[index] = name;
            values[index] = count;
            if (fresh && size++ >= keys.length * 3 / 4) reserve(size + 1);
        }

        void reserve(int capacity) {
            int slots = keys.length;
            while (capacity > slots * 3 / 4) slots <<= 1;
            if (slots == keys.length) return;
            var nextKeys = new String[slots];
            var nextValues = new Cell[slots];
            for (int i = keys.length - 1; i >= 0; i--) {
                if (keys[i] == null) continue;
                int to = slot(keys[i], nextKeys);
                nextKeys[to] = keys[i];
                nextValues[to] = values[i];
            }
            keys = nextKeys;
            values = nextValues;
        }

        void visit(boolean descending, Consumer<Cell> visitor) {
            for (int i = 0; i < keys.length; i++) {
                int slot = descending ? keys.length - i - 1 : i;
                if (values[slot] != null) visitor.accept(values[slot]);
            }
        }
    }
}
