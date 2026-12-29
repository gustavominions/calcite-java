package calcite.pack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.function.Consumer;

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
        // Native Pack.files is an immutable flat index sorted by path, then
        // namespace. A directory query enters its contiguous prefix range.
        private final List<Entry<T>> entries;
        private final List<Block> filter;

        private Pack(List<Entry<T>> entries, List<Block> filter) {
            this.entries = entries;
            this.filter = List.copyOf(filter);
        }

        Pack<T> withFilter(List<Block> blocks) {
            return new Pack<>(entries, blocks);
        }

        private int firstAtLeast(String prefix) {
            int low=0,high=entries.size();
            while(low<high){
                int mid=low+((high-low)>>>1);
                if(entries.get(mid).id().path().compareTo(prefix)<0)low=mid+1;
                else high=mid;
            }
            return low;
        }

        private boolean blocks(Id id) {
            return matchesFilter(filter,id);
        }
    }

    /** Native resources.calx::first_at_least; sorting is by path first. */
    static int firstAtLeastIds(List<Id> sorted,String prefix){
        int low=0,high=sorted.size();
        while(low<high){
            int mid=low+((high-low)>>>1);
            if(sorted.get(mid).path().compareTo(prefix)<0)low=mid+1;
            else high=mid;
        }
        return low;
    }

    static boolean matchesFilter(List<Block> bindings,Id id){
        boolean namespace = false, path = false;
        for (Block rule : bindings) {
            if(!namespace)namespace=rule.namespace()==null||rule.namespace().matcher(id.namespace()).find();
            if(!path)path=rule.path()==null||rule.path().matcher(id.path()).find();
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
        // TreeMap handles the existing last-wins overlay semantics during
        // capture only. The retained read index has no per-entry tree nodes.
        var sorted=files.entrySet().stream().map(e->new Entry<>(e.getKey(),e.getValue())).toList();
        return new Pack<>(sorted,filter);
    }

    /** Packs and the entries in each returned resource stack are low to high. */
    public static <T> List<Stack<T>> stacks(List<Pack<T>> packs, String group, String suffix) {
        var stacks = new TreeMap<Id, List<Resource<T>>>();
        visitVisible(packs,group,suffix,r->stacks.computeIfAbsent(r.id(),k->new ArrayList<>()).add(r));
        return stacks.entrySet().stream().map(e -> new Stack<>(e.getKey(), e.getValue())).toList();
    }

    private static <T> void visitVisible(List<Pack<T>> packs,String group,String suffix,Consumer<Resource<T>> accept){
        String prefix = group + "/";
        for (int i = 0; i < packs.size(); i++) {
            var pack=packs.get(i);
            for(int at=pack.firstAtLeast(prefix),n=pack.entries.size();at<n;at++){
                var entry=pack.entries.get(at);Id id=entry.id();
                String path=id.path();
                if(!path.startsWith(prefix))break;
                if(path.endsWith(suffix)&&!path.endsWith(".mcmeta")&&!hidden(packs,i,id))
                    accept.accept(new Resource<>(id,i,entry.reference()));
            }
        }
    }

    private static <T> boolean hidden(List<Pack<T>> packs, int pack, Id id) {
        // Each higher pack tests namespace and path separately against its own rule list.
        for (int i = pack + 1; i < packs.size(); i++) {
            if (packs.get(i).blocks(id)) return true;
        }
        return false;
    }

    public static <T> List<Resource<T>> list(List<Pack<T>> packs, String group, String suffix) {
        // The native winner is the last visible layer of each sorted stack.
        // A winner-only query needn't retain all lower layer lists.
        var winners=new TreeMap<Id,Resource<T>>();
        visitVisible(packs,group,suffix,r->winners.put(r.id(),r));
        return List.copyOf(winners.values());
    }
}
