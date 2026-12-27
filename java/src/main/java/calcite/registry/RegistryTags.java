package calcite.registry;

import calcite.pack.PackResourceStacks;
import calcite.pack.PackResourceStacks.Id;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntFunction;

/** Merges decoded declarations; does not read packs or bind a live registry. */
public final class RegistryTags {
    public record Entry(Id id, boolean tag, boolean required) {}
    public record Declaration(List<Entry> entries, boolean replace) {
        public Declaration { entries = List.copyOf(entries); }
    }
    public record Fragment(Id name, Declaration declaration, String source) {
        public Fragment(Id name, Declaration declaration) { this(name, declaration, "unknown"); }
    }

    public record BoundTag(Id name, List<Integer> values) {
        public BoundTag { values = List.copyOf(values); }
    }

    public record Binding(List<BoundTag> tags, List<Id> unbound, List<String> errors) {
        public Binding {
            tags = List.copyOf(tags);
            unbound = List.copyOf(unbound);
            errors = List.copyOf(errors);
        }
    }

    private record SourcedEntry(Entry entry, String source) {}

    private final Map<TagMapKey, List<SourcedEntry>> tags;

    private RegistryTags(Map<TagMapKey, List<SourcedEntry>> tags) {
        this.tags = tags;
    }

    /** Fragments are supplied in pack order, with higher packs last. */
    public static RegistryTags merge(List<Fragment> fragments) {
        var tags = new HashMap<TagMapKey, List<SourcedEntry>>();
        for (Fragment fragment : fragments) {
            var entries = tags.computeIfAbsent(new TagMapKey(fragment.name()), name -> new ArrayList<>());
            if (fragment.declaration().replace()) entries.clear();
            for (Entry entry : fragment.declaration().entries()) {
                entries.add(new SourcedEntry(entry, fragment.source()));
            }
        }
        tags.replaceAll((id, entries) -> List.copyOf(entries));
        return new RegistryTags(Collections.unmodifiableMap(tags));
    }

    /** Accepts resource stacks of decoded tag declarations, such as a listing for tags/block. */
    public static RegistryTags fromStacks(String group, List<PackResourceStacks.Stack<Declaration>> stacks) {
        return fromStacks(group, stacks, index -> "unknown");
    }

    public static RegistryTags fromStacks(String group, List<PackResourceStacks.Stack<Declaration>> stacks,
                                          IntFunction<String> packName) {
        var fragments = new ArrayList<Fragment>();
        for (var stack : stacks) {
            var name = stackName(group, stack.id());
            for (var layer : stack.resources()) {
                fragments.add(new Fragment(name, layer.reference(), packName.apply(layer.pack())));
            }
        }
        return merge(fragments);
    }

    static Id stackName(String group, Id id) {
        String prefix = group + "/", path = id.path();
        if (!path.startsWith(prefix) || !path.endsWith(".json") || path.length() < prefix.length() + 5)
            throw new IllegalArgumentException("stack is outside its registry tag group");
        return new Id(id.namespace(), path.substring(prefix.length(), path.length() - 5));
    }

    /** Read-only function completion projection of resolve's validity,
     * without allocating a flattened member list for every declared tag.
     * Very deep or expensive optional trees stay unadvertised too: a
     * suggestion must not make an unbounded recursion request out of a
     * previously inactive local pack. Actual tag execution is unchanged. */
    public List<Id> completionNames(Set<Id> present) {
        var names=tags.keySet().stream().map(TagMapKey::id).sorted().toList();
        var out=new ArrayList<Id>();
        var path=new HashSet<Id>();
        int[] budget={1_000_000};
        for(Id name:names){
            if(budget[0]==0)break;
            if(completionValid(name,present,path,budget)==CompletionValidity.VALID)out.add(name);
        }
        return List.copyOf(out);
    }
    private enum CompletionValidity { VALID, INVALID, UNBOUNDED }
    private CompletionValidity completionValid(Id name,Set<Id> present,Set<Id> path,int[] budget){
        if(budget[0]==0||path.size()>=128)return CompletionValidity.UNBOUNDED;
        budget[0]--;
        var entries=tags.get(new TagMapKey(name));
        if(entries==null||!path.add(name))return CompletionValidity.INVALID;
        try{
            for(var sourced:entries){
                if(budget[0]==0)return CompletionValidity.UNBOUNDED;
                budget[0]--;
                Entry entry=sourced.entry();
                var found=entry.tag()?completionValid(entry.id(),present,path,budget):
                        (present.contains(entry.id())?CompletionValidity.VALID:CompletionValidity.INVALID);
                if(found==CompletionValidity.UNBOUNDED||entry.required()&&found==CompletionValidity.INVALID)
                    return found;
            }
            return CompletionValidity.VALID;
        }finally{path.remove(name);}
    }

    /** Flattens declarations without checking that the registry holds their entries. */
    public Optional<List<Id>> entries(Id name) {
        if (!tags.containsKey(new TagMapKey(name))) return Optional.empty();
        var out = new LinkedHashSet<Id>();
        collect(name, out, new HashSet<>());
        return Optional.of(List.copyOf(out));
    }

    private void collect(Id name, Set<Id> out, Set<Id> seen) {
        var entries = tags.get(new TagMapKey(name));
        if (entries == null || !seen.add(name)) return;
        for (var sourced : entries) {
            Entry entry = sourced.entry();
            if (entry.tag()) collect(entry.id(), out, seen);
            else out.add(entry.id());
        }
    }

    /** A missing required entry or tag prevents resolution; optional misses are skipped. */
    public Optional<List<Id>> resolve(Id name, Set<Id> present) {
        return resolve(name, present, new HashSet<>());
    }

    private Optional<List<Id>> resolve(Id name, Set<Id> present, Set<Id> path) {
        var entries = tags.get(new TagMapKey(name));
        if (entries == null || !path.add(name)) return Optional.empty();
        var out = new LinkedHashSet<Id>();
        boolean built = true;
        for (var sourced : entries) {
            Entry entry = sourced.entry();
            if (entry.tag()) {
                var held = resolve(entry.id(), present, path);
                if (held.isPresent()) out.addAll(held.get());
                else if (entry.required()) built = false;
            } else if (present.contains(entry.id())) {
                out.add(entry.id());
            } else if (entry.required()) {
                built = false;
            }
        }
        path.remove(name);
        return built ? Optional.of(List.copyOf(out)) : Optional.empty();
    }


    /** Builds a detached numeric snapshot, using the supplied registry entry positions as IDs. */
    public Binding bind(List<Id> registered, boolean synced) {
        var numbers = new HashMap<Id, Integer>();
        for (int i = 0; i < registered.size(); i++) numbers.put(registered.get(i), i);

        // Pinned Calcite copies the builder hash table before dependency sorting.
        var contents = new HashMap<TagMapKey, List<SourcedEntry>>();
        tags.forEach(contents::put);
        var dependencies = new HashMap<TagMapKey, Set<TagMapKey>>(17);
        for (boolean required : new boolean[]{true, false}) {
            for (var item : contents.entrySet()) {
                for (var sourced : item.getValue()) {
                    Entry entry = sourced.entry();
                    var target = new TagMapKey(entry.id());
                    if (entry.tag() && entry.required() == required
                            && !cyclic(dependencies, item.getKey(), target, new HashSet<>())) {
                        dependencies.computeIfAbsent(item.getKey(), ignored -> new HashSet<>(3)).add(target);
                    }
                }
            }
        }

        var binding = new Binder(contents, dependencies, numbers, synced);
        for (TagMapKey name : contents.keySet()) binding.visit(name);
        var ordered = binding.built.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(e -> new BoundTag(e.getKey(), e.getValue())).toList();
        return new Binding(ordered, binding.unbound, binding.errors);
    }

    private static boolean cyclic(Map<TagMapKey, Set<TagMapKey>> dependencies, TagMapKey from, TagMapKey to, Set<TagMapKey> seen) {
        var edges = dependencies.get(to);
        if (edges == null) return false;
        if (edges.contains(from)) return true;
        if (!seen.add(to)) return false;
        for (TagMapKey target : edges) {
            if (cyclic(dependencies, from, target, seen)) return true;
        }
        return false;
    }

    private static final class Binder {
        private final Map<TagMapKey, List<SourcedEntry>> contents;
        private final Map<TagMapKey, Set<TagMapKey>> dependencies;
        private final Map<Id, Integer> numbers;
        private final boolean synced;
        private final Set<Id> visited = new HashSet<>();
        private final Map<Id, List<Integer>> built = new HashMap<>();
        private final List<Id> unbound = new ArrayList<>();
        private final List<String> errors = new ArrayList<>();

        private Binder(Map<TagMapKey, List<SourcedEntry>> contents, Map<TagMapKey, Set<TagMapKey>> dependencies,
                       Map<Id, Integer> numbers, boolean synced) {
            this.contents = contents;
            this.dependencies = dependencies;
            this.numbers = numbers;
            this.synced = synced;
        }

        private void visit(TagMapKey key) {
            Id name = key.id();
            if (!visited.add(name)) return;
            for (TagMapKey dependency : dependencies.getOrDefault(key, Set.of())) visit(dependency);
            var entries = contents.get(key);
            if (entries == null) return;

            var values = new LinkedHashSet<Integer>();
            var missing = new ArrayList<String>();
            for (var sourced : entries) {
                var entry = sourced.entry();
                if (entry.tag()) {
                    var child = built.get(entry.id());
                    if (child != null) {
                        values.addAll(child);
                        continue;
                    }
                } else {
                    Integer number = numbers.get(entry.id());
                    if (number != null) {
                        values.add(number);
                        continue;
                    }
                    if (entry.required() && synced) {
                        unbound.add(entry.id());
                        continue;
                    }
                }
                if (entry.required()) {
                    missing.add((entry.tag() ? "#" : "") + text(entry.id()) + " (from " + sourced.source() + ")");
                }
            }
            if (missing.isEmpty()) built.put(name, List.copyOf(values));
            else errors.add("Couldn't load tag " + text(name) + " as it is missing following references: "
                    + String.join(", ", missing));
        }
    }

    private static String text(Id id) { return id.namespace() + ":" + id.path(); }
}
