package calcite.pack;

import calcite.data.JsonReader;
import calcite.registry.RegistryTagDeclarations;
import calcite.registry.RegistryTags;
import calcite.pack.PackResourceStacks.Entry;
import calcite.pack.PackResourceStacks.Id;
import calcite.pack.PackResourceStacks.Pack;
import calcite.world.LevelData;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipInputStream;

/**
 * A detached view of the selected world packs. Stock resources are supplied as a
 * lower layer by their respective owners. Files are captured while the world
 * lease is held and are never reopened by readers.
 */
public final class ServerDataPacks {
    private static final int META_LIMIT = 64 << 10;
    private static final int FILE_LIMIT = 32 << 20;
    private static final long TOTAL_LIMIT = 512L << 20;
    private static final int ENTRY_LIMIT = 100_000;
    private static final LinkOption NOFOLLOW = LinkOption.NOFOLLOW_LINKS;

    private record Discovered(PackOrder.Found descriptor, PackMetadata metadata,
                              Map<?, ?> fields, Map<String, byte[]> files) {}
    private final List<String> enabled;
    private final List<String> disabled;
    private final List<PackOrder.Line> logs;
    private final List<Pack<byte[]>> layers;
    private final Map<Id, byte[]> overrides;
    private final List<List<PackResourceStacks.Block>> filters;

    private ServerDataPacks(List<String> enabled, List<String> disabled, List<PackOrder.Line> logs,
                            List<Pack<byte[]>> layers, Map<Id, byte[]> overrides,
                            List<List<PackResourceStacks.Block>> filters) {
        this.enabled = List.copyOf(enabled);
        this.disabled = List.copyOf(disabled);
        this.logs = List.copyOf(logs);
        this.layers = List.copyOf(layers);
        this.overrides = Map.copyOf(overrides);
        this.filters = List.copyOf(filters);
    }

    public static ServerDataPacks open(Path world, Optional<LevelData.DataPacks> saved, int features)
            throws IOException {
        var found = new ArrayList<Discovered>();
        found.add(new Discovered(new PackOrder.Found("vanilla", PackOrder.Source.BUILT_IN, 1),
                new PackMetadata("", PackFormat.Compatibility.COMPATIBLE, 1, List.of()), Map.of(), Map.of()));
        var logs = new ArrayList<PackOrder.Line>();
        Path dir = world.resolve("datapacks");
        var budget = new Budget();
        try {
            var attrs = Files.readAttributes(dir, BasicFileAttributes.class, NOFOLLOW);
            if (!attrs.isDirectory()) throw new IOException("datapacks is not a real directory");
            List<Path> candidates;
            try (var paths = Files.list(dir)) {
                candidates = paths.sorted((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString())).toList();
            }
            if (candidates.size() > ENTRY_LIMIT) throw new IOException("too many datapacks");
            for (Path path : candidates) {
                var a = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW);
                String name = path.getFileName().toString();
                if (a.isSymbolicLink()) throw new IOException("symbolic link in datapacks: " + path);
                if (!a.isDirectory() && !(a.isRegularFile() && name.endsWith(".zip"))) continue;
                String id = "file/" + name;
                Map<String, byte[]> files = a.isDirectory() ? directory(path, budget) : archive(path, budget);
                byte[] raw = files.get("pack.mcmeta");
                if (raw != null && raw.length > META_LIMIT) throw new IOException("oversized pack metadata: " + id);
                String json = raw == null ? null : new String(raw, StandardCharsets.UTF_8);
                var result = PackMetadata.decode(id, json);
                logs.addAll(result.logs());
                if (result.metadata().isEmpty()) continue;
                Map<?, ?> fields = Map.of();
                try {
                    Object tree = JsonReader.parseDocument(json);
                    if (tree instanceof Map<?, ?> map) fields = map;
                } catch (IllegalArgumentException invalid) {
                    throw new IOException("cannot read pack metadata " + id, invalid);
                }
                var meta = result.metadata().orElseThrow();
                found.add(new Discovered(new PackOrder.Found(id, PackOrder.Source.WORLD, meta.features()), meta, fields, files));
            }
        } catch (NoSuchFileException absent) {
            if (!absent.getFile().equals(dir.toString())) throw absent;
        }
        var config = saved.orElseGet(() -> new LevelData.DataPacks(List.of("vanilla"), List.of()));
        var selection = PackOrder.select(found.stream().map(Discovered::descriptor).toList(),
                new PackOrder.BootOptions(config.enabled(), config.disabled(), features, saved.isEmpty(), false));
        logs.addAll(selection.logs());
        var layers = new ArrayList<Pack<byte[]>>();
        var filters = new ArrayList<List<PackResourceStacks.Block>>();
        var overrides = new LinkedHashMap<Id, byte[]>();
        for (int index : selection.order()) {
            var pack = found.get(index);
            var filter = PackFilterSection.read(pack.descriptor().id(), pack.fields());
            logs.addAll(filter.logs());
            filters.add(filter.blocks());
            // A filter also hides lower layers when the filtering pack has no resource of its own.
            overrides.keySet().removeIf(id -> PackResourceStacks.matchesFilter(filter.blocks(), id));
            var base = entries(pack.files(), "");
            var overlays = new HashMap<String, List<Entry<byte[]>>>();
            for (String overlay : pack.metadata().overlays()) overlays.put(overlay, entries(pack.files(), overlay + "/"));
            var layer = PackResourceStacks.index(pack.metadata(), base, overlays, filter.blocks());
            layers.add(layer);
            for (var entry : base) overrides.put(entry.id(), entry.reference());
            for (String overlay : pack.metadata().overlays())
                for (var entry : overlays.getOrDefault(overlay, List.of())) overrides.put(entry.id(), entry.reference());
        }
        return new ServerDataPacks(selection.enabled(), selection.disabled(), logs, layers, overrides, filters);
    }

    public List<String> enabled() { return enabled; }
    public List<String> disabled() { return disabled; }
    public List<PackOrder.Line> logs() { return logs; }
    public boolean hasWorldChanges() {
        return !overrides.isEmpty() || filters.stream().anyMatch(rules -> !rules.isEmpty());
    }

    /** These captured resource kinds cannot change entity registry, dimensions,
     * geometry, or selector type membership. A separate read-only command lens
     * may use the complete existing physical item owner; no constructor/tick
     * owner or ordinary-stock admission gate is relaxed. */
    public boolean stockCommandEntityLensOnly() {
        if(filters.stream().anyMatch(rules->!rules.isEmpty()))return false;
        return overrides.keySet().stream().allMatch(id->{
            String path=id.path();
            return path.startsWith("function/")||path.startsWith("predicate/")||
                    path.startsWith("tags/function/")||path.startsWith("loot_table/blocks/");
        });
    }

    /** Whether a resource from a lower stock layer survives every selected pack filter. */
    public boolean includesStock(String namespace, String path) {
        var id = new Id(namespace, path);
        return filters.stream().noneMatch(rules -> PackResourceStacks.matchesFilter(rules, id));
    }

    /** The winning resource from world packs, if any. */
    public Optional<byte[]> resource(String namespace, String path) {
        byte[] bytes = overrides.get(new Id(namespace, path));
        return bytes == null ? Optional.empty() : Optional.of(bytes.clone());
    }

    /** Winning world resources immediately or recursively beneath a registry directory. */
    public Map<String, byte[]> resources(String directory, String suffix) {
        String prefix = directory + "/";
        var out = new LinkedHashMap<String, byte[]>();
        overrides.forEach((id, bytes) -> {
            if (id.path().startsWith(prefix) && id.path().endsWith(suffix)) {
                String path = id.path().substring(prefix.length(), id.path().length() - suffix.length());
                out.put(id.namespace() + ":" + path, bytes.clone());
            }
        });
        return Map.copyOf(out);
    }

    /** Metadata for a bounded named predicate catalogue. Only the
     * already captured winning selected resources are considered; no
     * bytes are cloned or files opened to enumerate names. */
    public Optional<List<String>> selectedPredicateNames(int maxNames,long maxBytes) {
        return selectedNames("predicate/",maxNames,maxBytes);
    }

    /** Exact captured selected item_modifier resources; independent of
     * predicate lookup and not a generic registry enumerator. */
    public Optional<List<String>> selectedItemModifierNames(int maxNames,long maxBytes) {
        return selectedNames("item_modifier/",maxNames,maxBytes);
    }

    /** The admitted detached enchant/smelt modifier facts are pinned stock
     * facts, never a fabricated interpretation of selected custom data. */
    public boolean stockItemModifierFactsUnchanged(){
        return filters.stream().allMatch(List::isEmpty)&&overrides.keySet().stream().noneMatch(id->{
            String p=id.path();
            return p.startsWith("recipe/")||p.startsWith("enchantment/")||p.startsWith("tags/item/")
                    ||p.startsWith("tags/enchantment/");
        });
    }

    private Optional<List<String>> selectedNames(String prefix,int maxNames,long maxBytes) {
        if(maxNames<0||maxBytes<0)throw new IllegalArgumentException("selected catalogue bounds");
        var names=new ArrayList<String>();long bytes=0;
        String suffix=".json";
        for(var entry:overrides.entrySet()){
            var id=entry.getKey();String path=id.path();
            if(!path.startsWith(prefix)||!path.endsWith(suffix))continue;
            if(names.size()>=maxNames||entry.getValue().length>maxBytes-bytes)return Optional.empty();
            bytes+=entry.getValue().length;
            names.add(id.namespace()+":"+path.substring(prefix.length(),path.length()-suffix.length()));
        }
        names.sort(String::compareTo);return Optional.of(List.copyOf(names));
    }

    /** Lists tag declarations in pack order, including any caller-supplied stock layers. */
    public RegistryTagDeclarations.Collected tags(String group, List<Pack<byte[]>> stock) {
        var packs = new ArrayList<>(stock);
        packs.addAll(layers);
        String folder = "tags/" + group;
        return RegistryTagDeclarations.collect(folder,
                PackResourceStacks.stacks(packs, folder, ".json"),
                i -> i < stock.size() ? "vanilla" : enabled.get(i - stock.size()));
    }

    /** Decoded tag layers in their original pack order. */
    public List<RegistryTags.Fragment> tagFragments(String group) {
        var fragments = new ArrayList<RegistryTags.Fragment>();
        for (var stack : PackResourceStacks.stacks(layers, "tags/" + group, ".json")) {
            String prefix = "tags/" + group + "/";
            var name = new Id(stack.id().namespace(),
                    stack.id().path().substring(prefix.length(), stack.id().path().length() - 5));
            for (var resource : stack.resources()) {
                var decoded = RegistryTagDeclarations.decode(resource.reference());
                if (decoded.state() == RegistryTagDeclarations.State.INVALID_JSON) continue;
                var declaration = decoded.declaration().orElseGet(() -> new RegistryTags.Declaration(List.of(), false));
                fragments.add(new RegistryTags.Fragment(name, declaration, enabled.get(resource.pack())));
            }
        }
        return List.copyOf(fragments);
    }

    private static List<Entry<byte[]>> entries(Map<String, byte[]> files, String prefix) {
        var out = new ArrayList<Entry<byte[]>>();
        String start = prefix + "data/";
        files.forEach((path, bytes) -> {
            if (!path.startsWith(start)) return;
            int slash = path.indexOf('/', start.length());
            if (slash < 0) return;
            String ns = path.substring(start.length(), slash), rel = path.substring(slash + 1);
            if (valid(ns, rel)) out.add(new Entry<>(new Id(ns, rel), bytes));
        });
        return out;
    }

    private static boolean valid(String ns, String path) {
        if (!ns.matches("[a-z0-9_.-]+") || ns.equals("..") || !path.matches("[a-z0-9/._-]+")) return false;
        for (String part : path.split("/", -1))
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        return true;
    }

    private static final class Budget {
        long bytes;
        int entries;
        void entry() throws IOException {
            if (++entries > ENTRY_LIMIT) throw new IOException("too many datapack entries");
        }
        byte[] read(InputStream in) throws IOException {
            var out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1;) {
                if ((long)out.size() + n > FILE_LIMIT || (bytes += n) > TOTAL_LIMIT)
                    throw new IOException("datapack size limit exceeded");
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static Map<String, byte[]> directory(Path root, Budget budget) throws IOException {
        var files = new LinkedHashMap<String, byte[]>();
        walk(root, root, budget, files, 0);
        return files;
    }

    private static void walk(Path root, Path dir, Budget budget, Map<String, byte[]> files, int depth) throws IOException {
        if (depth > 64) throw new IOException("datapack directory is too deep");
        List<Path> children;
        try (var paths = Files.list(dir)) { children = paths.sorted().toList(); }
        for (Path child : children) {
            budget.entry();
            var attrs = Files.readAttributes(child, BasicFileAttributes.class, NOFOLLOW);
            if (attrs.isSymbolicLink()) throw new IOException("symbolic link in datapack: " + child);
            if (attrs.isDirectory()) walk(root, child, budget, files, depth + 1);
            else if (attrs.isRegularFile()) {
                String key = root.relativize(child).toString().replace('\\', '/');
                if (!key.equals("pack.mcmeta") && !key.contains("data/")) continue;
                try (var in = Files.newInputStream(child, NOFOLLOW)) { files.put(key, budget.read(in)); }
            }
        }
    }

    private static Map<String, byte[]> archive(Path path, Budget budget) throws IOException {
        var files = new LinkedHashMap<String, byte[]>();
        try (var in = Files.newInputStream(path, NOFOLLOW); var zip = new ZipInputStream(in)) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                budget.entry();
                String key = entry.getName();
                if (entry.isDirectory()) continue;
                if (key.startsWith("/") || key.contains("\\") || key.contains(":")
                        || List.of(key.split("/", -1)).contains(".."))
                    throw new IOException("unsafe datapack archive entry: " + key);
                // Drain every entry through the budget, including ignored entries.
                byte[] bytes = budget.read(zip);
                if (key.equals("pack.mcmeta") || key.contains("data/")) files.put(key, bytes);
            }
        }
        return files;
    }
}
