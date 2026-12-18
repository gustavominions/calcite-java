package calcite.registry;

import calcite.pack.PackResourceStacks;
import calcite.pack.PackResourceStacks.Id;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Merges decoded declarations; does not read packs or bind a live registry. */
public final class RegistryTags {
    public record Entry(Id id, boolean tag, boolean required) {}
    public record Declaration(List<Entry> entries, boolean replace) {
        public Declaration { entries = List.copyOf(entries); }
    }
    public record Fragment(Id name, Declaration declaration) {}

    private final Map<Id, List<Entry>> tags;

    private RegistryTags(Map<Id, List<Entry>> tags) {
        this.tags = tags;
    }

    /** Fragments are supplied in pack order, with higher packs last. */
    public static RegistryTags merge(List<Fragment> fragments) {
        var tags = new LinkedHashMap<Id, List<Entry>>();
        for (Fragment fragment : fragments) {
            var entries = tags.computeIfAbsent(fragment.name(), name -> new ArrayList<>());
            if (fragment.declaration().replace()) entries.clear();
            entries.addAll(fragment.declaration().entries());
        }
        tags.replaceAll((id, entries) -> List.copyOf(entries));
        return new RegistryTags(Map.copyOf(tags));
    }

    /** Accepts resource stacks of decoded tag declarations, such as a listing for tags/block. */
    public static RegistryTags fromStacks(String group, List<PackResourceStacks.Stack<Declaration>> stacks) {
        var fragments = new ArrayList<Fragment>();
        String prefix = group + "/";
        for (var stack : stacks) {
            String path = stack.id().path();
            if (!path.startsWith(prefix) || !path.endsWith(".json") || path.length() < prefix.length() + 5)
                throw new IllegalArgumentException("stack is outside its registry tag group");
            var name = new Id(stack.id().namespace(), path.substring(prefix.length(), path.length() - 5));
            for (var layer : stack.resources()) fragments.add(new Fragment(name, layer.reference()));
        }
        return merge(fragments);
    }

    /** Flattens declarations without checking that the registry holds their entries. */
    public Optional<List<Id>> entries(Id name) {
        if (!tags.containsKey(name)) return Optional.empty();
        var out = new LinkedHashSet<Id>();
        collect(name, out, new HashSet<>());
        return Optional.of(List.copyOf(out));
    }

    private void collect(Id name, Set<Id> out, Set<Id> seen) {
        var entries = tags.get(name);
        if (entries == null || !seen.add(name)) return;
        for (Entry entry : entries) {
            if (entry.tag()) collect(entry.id(), out, seen);
            else out.add(entry.id());
        }
    }

    /** A missing required entry or tag prevents resolution; optional misses are skipped. */
    public Optional<List<Id>> resolve(Id name, Set<Id> present) {
        return resolve(name, present, new HashSet<>());
    }

    private Optional<List<Id>> resolve(Id name, Set<Id> present, Set<Id> path) {
        var entries = tags.get(name);
        if (entries == null || !path.add(name)) return Optional.empty();
        var out = new LinkedHashSet<Id>();
        boolean built = true;
        for (Entry entry : entries) {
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
}
