package calcite.pack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Overlay and pack precedence for already indexed resource identifiers and opaque references. */
public final class PackResourceStacks {
    private PackResourceStacks() {}

    public record Id(String namespace, String path) implements Comparable<Id> {
        @Override public int hashCode() { return 31 * namespace.hashCode() + path.hashCode(); }

        @Override public int compareTo(Id other) {
            int byPath = path.compareTo(other.path);
            return byPath == 0 ? namespace.compareTo(other.namespace) : byPath;
        }
    }

    public record Entry<T>(Id id, T reference) {}
    public record Block(Pattern namespace, Pattern path) {}
    public record Resource<T>(Id id, int pack, T reference) {}
    public record Stack<T>(Id id, List<Resource<T>> resources) {
        public Stack { resources = List.copyOf(resources); }
    }

    public static final class Pack<T> {
        private final Map<Id, T> entries;
        private final List<Block> filter;

        private Pack(Map<Id, T> entries, List<Block> filter) {
            this.entries = entries;
            this.filter = List.copyOf(filter);
        }

        Pack<T> withFilter(List<Block> blocks) {
            return new Pack<>(entries, blocks);
        }

        private boolean blocks(Id id) {
            return matchesFilter(filter,id);
        }
    }

    static boolean matchesFilter(List<Block> bindings,Id id){
        boolean namespace = false, path = false;
        for (Block rule : bindings) {
            namespace |= rule.namespace() == null || rule.namespace().matcher(id.namespace()).find();
            path |= rule.path() == null || rule.path().matcher(id.path()).find();
            if (namespace && path) return true;
        }
        return false;
    }

    /** Uses only the already active named overlays from metadata, in declaration order. */
    public static <T> Pack<T> index(PackMetadata metadata, List<Entry<T>> base,
                                    Map<String, List<Entry<T>>> overlays, List<Block> filter) {
        var active = metadata.overlays().stream().map(name -> overlays.getOrDefault(name, List.of())).toList();
        return index(base, active, filter);
    }

    /** Indexed overlays are low to high. The last reference in a winning layer wins a duplicate. */
    public static <T> Pack<T> index(List<Entry<T>> base, List<List<Entry<T>>> overlays, List<Block> filter) {
        var files = new TreeMap<Id, T>();
        for (var entry : base) files.put(entry.id(), entry.reference());
        for (var layer : overlays) {
            for (var entry : layer) files.put(entry.id(), entry.reference());
        }
        return new Pack<>(files, filter);
    }

    /** Packs and the entries in each returned resource stack are low to high. */
    public static <T> List<Stack<T>> stacks(List<Pack<T>> packs, String group, String suffix) {
        var stacks = new TreeMap<Id, List<Resource<T>>>();
        String prefix = group + "/";
        for (int i = 0; i < packs.size(); i++) {
            for (var entry : packs.get(i).entries.entrySet()) {
                Id id = entry.getKey();
                if (id.path().startsWith(prefix) && id.path().endsWith(suffix) && !id.path().endsWith(".mcmeta")
                        && !hidden(packs, i, id)) {
                    stacks.computeIfAbsent(id, k -> new ArrayList<>()).add(new Resource<>(id, i, entry.getValue()));
                }
            }
        }
        return stacks.entrySet().stream().map(e -> new Stack<>(e.getKey(), e.getValue())).toList();
    }

    private static <T> boolean hidden(List<Pack<T>> packs, int pack, Id id) {
        // Each higher pack tests namespace and path separately against its own rule list.
        for (int i = pack + 1; i < packs.size(); i++) {
            if (packs.get(i).blocks(id)) return true;
        }
        return false;
    }

    public static <T> List<Resource<T>> list(List<Pack<T>> packs, String group, String suffix) {
        return stacks(packs, group, suffix).stream().map(s -> s.resources().getLast()).toList();
    }
}
