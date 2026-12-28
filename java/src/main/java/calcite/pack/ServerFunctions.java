package calcite.pack;

import calcite.world.CommandSnbtPrefix;
import calcite.pack.PackResourceStacks.Id;
import calcite.registry.RegistryTags;
import calcite.wire.NbtCodec.*;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Immutable function files and merged function tags from the selected world packs. */
public final class ServerFunctions {
    private static final int MAX_LINE = 2_000_000;
    private record Line(String text, boolean macro) {}
    public static final class Function {
        private final String id,sourceSha256;
        private final List<Line> lines;
        private final Set<String> parameters;
        private Function(String id, List<Line> lines, Set<String> parameters,String sourceSha256) {
            this.id = id;
            this.sourceSha256=sourceSha256;
            this.lines = List.copyOf(lines);
            this.parameters = java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(parameters));
        }
        public String id() { return id; }
        public String sourceSha256(){return sourceSha256;}
        public boolean macro() { return !parameters.isEmpty(); }

        /** Expand a macro with a compound; plain functions need no arguments. */
        public List<String> instantiate(Optional<CompoundTag> arguments) {
            if (!parameters.isEmpty() && arguments.isEmpty())
                throw new IllegalArgumentException("missing arguments for " + id);
            var values = new HashMap<String, String>();
            for (String name : parameters) {
                Tag value = arguments.orElseThrow().children().get(name);
                if (value == null) throw new IllegalArgumentException("missing argument " + name + " for " + id);
                values.put(name, macroValue(value));
            }
            var commands = new ArrayList<String>();
            for (Line line : lines) {
                String text = line.text();
                if (line.macro()) {
                    var result = new StringBuilder();
                    int start = 0;
                    for (int at; (at = text.indexOf("$(", start)) >= 0;) {
                        int end = text.indexOf(')', at + 2);
                        result.append(text, start, at).append(values.get(text.substring(at + 2, end)));
                        if (result.length() > MAX_LINE) throw new IllegalArgumentException("expanded function line too long");
                        start = end + 1;
                    }
                    result.append(text, start, text.length());
                    text = result.toString();
                }
                if (text.length() > MAX_LINE) throw new IllegalArgumentException("expanded function line too long");
                commands.add(text);
            }
            return List.copyOf(commands);
        }
    }

    private final Map<Id, Function> functions;
    private final RegistryTags tags;
    private final Set<String> held;
    private ServerFunctions(Map<Id, Function> functions, RegistryTags tags) {
        this(functions,tags,Set.of());
    }
    private ServerFunctions(Map<Id,Function> functions,RegistryTags tags,Set<String> held){
        this.functions=Map.copyOf(functions);this.tags=tags;this.held=Set.copyOf(held);
    }

    public static ServerFunctions load(ServerDataPacks packs) {
        return read(packs.resources("function", ".mcfunction"), packs.tags("function", List.of()).tags());
    }

    static ServerFunctions read(Map<String, byte[]> files, RegistryTags tags) {
        var functions = new HashMap<Id, Function>();
        files.forEach((name, bytes) -> {
            try {
                Id id = id(name);
                functions.put(id, parse(name, new String(bytes, StandardCharsets.UTF_8),sha256(bytes)));
            } catch (IllegalArgumentException invalid) {
                // A malformed function is unavailable as a whole.
            }
        });
        return new ServerFunctions(functions, tags);
    }

    public boolean matches(String name,String digest){
        if(name.startsWith("#"))return false;
        return resolve(name).filter(f->f.size()==1&&f.getFirst().id().equals(name)
                &&f.getFirst().sourceSha256().equals(digest)).isPresent();
    }
    public ServerFunctions withExactHolds(Map<String,String> receipts){
        var matched=new java.util.HashSet<String>();
        receipts.forEach((name,digest)->{if(matches(name,digest))matched.add(name);});
        return new ServerFunctions(functions,tags,matched);
    }
    public boolean held(Function function){return held.contains(function.id());}

    /** Resolve a function or a #tag in declaration order, skipping no required members. */
    public Optional<List<Function>> resolve(String name) {
        boolean tag = name.startsWith("#");
        Id key;
        try { key = id(tag ? name.substring(1) : name); }
        catch (IllegalArgumentException invalid) { return Optional.empty(); }
        if (!tag) return Optional.ofNullable(functions.get(key)).map(List::of);
        return tags.resolve(key, functions.keySet()).map(ids -> ids.stream().map(functions::get).toList());
    }

    private List<String> completionNames;

    /** Loaded function IDs and only the tags this selected catalog can resolve.
     * No pack read, execution or reload at suggestion time. Immutable result
     * belongs to this catalog, which is replaced rather than mutated on reload. */
    public synchronized List<String> completionNames() {
        if (completionNames == null) {
            var names = new ArrayList<String>();
            for (Id tag : tags.completionNames(functions.keySet()))
                names.add("#" + tag.namespace() + ":" + tag.path());
            for (Id function : functions.keySet())
                names.add(function.namespace() + ":" + function.path());
            names.sort(String::compareTo);
            completionNames = List.copyOf(names);
        }
        return completionNames;
    }

    public static String canonical(String name) {
        Id id=id(name.startsWith("#")?name.substring(1):name);
        return (name.startsWith("#")?"#":"")+id.namespace()+":"+id.path();
    }

    private static String sha256(byte[] bytes){
        try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static Function parse(String id, String source,String sourceSha256) {
        String[] physical = source.split("\\r\\n|\\r|\\n", -1);
        var lines = new ArrayList<Line>();
        var parameters = new LinkedHashMap<String, Boolean>();
        for (int i = 0; i < physical.length; i++) {
            String line = physical[i].trim();
            while (line.endsWith("\\")) {
                if (++i >= physical.length || i == physical.length - 1 && physical[i].isEmpty())
                    throw new IllegalArgumentException("line continuation at end of file");
                line = line.substring(0, line.length() - 1) + physical[i].trim();
                if (line.length() > MAX_LINE) throw new IllegalArgumentException("function line too long");
            }
            if (line.length() > MAX_LINE || line.startsWith("/")) throw new IllegalArgumentException("invalid function line");
            if (line.isEmpty() || line.startsWith("#")) continue;
            boolean macro = line.startsWith("$");
            if (macro) {
                line = line.substring(1);
                boolean found = false;
                for (int at = 0; (at = line.indexOf("$(", at)) >= 0;) {
                    int end = line.indexOf(')', at + 2);
                    if (end < 0) throw new IllegalArgumentException("unterminated macro");
                    String name = line.substring(at + 2, end);
                    if (!name.chars().allMatch(c -> c == '_' || Character.isLetterOrDigit(c)))
                        throw new IllegalArgumentException("invalid macro name");
                    parameters.put(name, true);
                    found = true;
                    at = end + 1;
                }
                if (!found) throw new IllegalArgumentException("macro without variables");
            }
            lines.add(new Line(line, macro));
        }
        return new Function(id, lines, parameters.keySet(),sourceSha256);
    }

    private static String macroValue(Tag tag) {
        if (tag instanceof StringTag s) return s.value();
        if (tag instanceof ByteTag n) return Byte.toString(n.value());
        if (tag instanceof ShortTag n) return Short.toString(n.value());
        if (tag instanceof LongTag n) return Long.toString(n.value());
        if (tag instanceof FloatTag n) return decimal((double)n.value());
        if (tag instanceof DoubleTag n) return decimal(n.value());
        return CommandSnbtPrefix.print(tag);
    }

    private static String decimal(double value) {
        var format = new DecimalFormat("0.###############", DecimalFormatSymbols.getInstance(Locale.ROOT));
        format.setGroupingUsed(false);
        return format.format(value);
    }

    private static Id id(String name) {
        int colon = name.indexOf(':');
        String namespace = colon <= 0 ? "minecraft" : name.substring(0, colon);
        String path = name.substring(colon + 1);
        if (!namespace.matches("[a-z0-9_.-]+") || namespace.equals("..")
                || !path.matches("[a-z0-9/_.-]+")) throw new IllegalArgumentException("invalid function id");
        return new Id(namespace, path);
    }
}
