package calcite.pack;

import calcite.data.JsonReader;
import calcite.registry.RegistryTagDeclarations;
import calcite.registry.RegistryTags;
import calcite.wire.NbtCodec;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.RegistrySnapshotOracle;
import calcite.world.VanillaWorldRegistries;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.Collectors;
import java.util.zip.ZipInputStream;

/** The stock packs witness for captured directories and stock resource listings. */
public final class DirectoryPackProbe {
    private static final String DATA = "data/";
    private static final Set<String> GROUPS = Set.of("dimension_type", "worldgen");
    private static final List<String> TAG_GROUPS = List.of("block", "worldgen/biome", "painting_variant", "timeline",
            "worldgen/carver", "worldgen/placed_feature", "worldgen/structure");
    private static final List<String> WORLD_NAMES = List.of("worldgen/carver", "worldgen/placed_feature", "worldgen/structure");
    private static final Set<String> NAMED_ONLY = Set.of("worldgen/placed_feature");
    private static final String PAINTINGS = "minecraft:painting_variant";
    private static final PackResourceStacks.Id ROOT = new PackResourceStacks.Id("minecraft","root");
    private static final String BUNDLED = "data/minecraft/datapacks/";
    private static final String META = "pack.mcmeta";
    private static final String NESTED = "META-INF/versions/26.4.1/server-26.4.1.jar";
    private static final String BUNDLE_SHA = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96";
    private static final String SERVER_SHA = "806f583879ef42ce53b9f2bc27d4af5334168e1d1a6ce39112cfa5c9421aca5f";
    private static final int BUNDLE_SIZE = 64_187_408, MAX_NESTED = 32 << 20, MAX_META = 64 << 10;
    private static final String DATAPACKS = "datapacks";
    private static final String UNIVERSE = "<folder>";
    private static final int MAX_TRANSCRIPT = 4 << 20;
    private static final boolean WINDOWS = File.separatorChar == '\\';
    private final List<Found> builtins;
    private final Set<String> changesSynced;
    private final PackResourceStacks.Pack<byte[]> stockTags;

    private record MetadataDocument(PackMetadata.Result decoded, Map<?, ?> fields) {}
    private record InvalidPath(String namespace, String path, boolean archive) {}
    private record RegistrySource(String pack,byte[] bytes,int order) {}
    private record RegistryProblem(PackResourceStacks.Id group,PackResourceStacks.Id element,String error) {}

    private record Found(String id, PackOrder.Source source, PackMetadata meta, PackResourceStacks.Pack<byte[]> resources,
                         List<PackOrder.Line> namespaceWarnings, List<InvalidPath> invalidPaths, Map<?, ?> fields) {
        PackOrder.Found descriptor() { return new PackOrder.Found(id, source, meta.features()); }
    }

    private DirectoryPackProbe(List<Found> builtins,Set<String> changesSynced,PackResourceStacks.Pack<byte[]> stockTags) {
        this.builtins=List.copyOf(builtins);
        this.changesSynced=Set.copyOf(changesSynced);
        this.stockTags=stockTags;
    }

    /** No JAR is loaded as executable code. Parse the exact bytes that were checked. */
    public static DirectoryPackProbe openStock(Path externalBundle) throws IOException {
        byte[] outer;
        try (var in = Files.newInputStream(externalBundle)) { outer = bounded(in, BUNDLE_SIZE); }
        if (outer.length != BUNDLE_SIZE || !BUNDLE_SHA.equals(sha(outer)))
            throw new IOException("pack witness requires the pinned 26.4.1 bundle");
        byte[] nested = null;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(outer))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals(NESTED)) {
                    nested = bounded(zip, MAX_NESTED);
                    break;
                }
            }
        }
        if (nested == null || !SERVER_SHA.equals(sha(nested))) throw new IOException("pack witness nested JAR differs from pin");
        var normal = new LinkedHashMap<String, byte[]>();
        var bundles = new TreeMap<String, Map<String, byte[]>>();
        var changesSynced=new HashSet<String>();
        var tags=new ArrayList<PackResourceStacks.Entry<byte[]>>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(nested))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.isDirectory()) continue;
                var name = entry.getName();
                if (name.startsWith(BUNDLED)) {
                    var relative = name.substring(BUNDLED.length());
                    int slash = relative.indexOf('/');
                    if (slash < 0) continue;
                    var pack=relative.substring(0,slash);
                    var file = relative.substring(slash + 1);
                    if(syncedEntry(file))changesSynced.add(pack);
                    if (file.equals(META) || listedResource(file))
                        bundles.computeIfAbsent(pack, ignored -> new LinkedHashMap<>())
                                .put(file, bounded(zip, MAX_META));
                } else if (listedResource(name)) normal.put(name, bounded(zip, MAX_META));
                else if(name.startsWith(DATA)&&name.endsWith(".json")){
                    int slash=name.indexOf('/',DATA.length());
                    if(slash>0&&tagGroup(name.substring(slash+1))!=null)
                        tags.add(new PackResourceStacks.Entry<>(new PackResourceStacks.Id(
                                name.substring(DATA.length(),slash),name.substring(slash+1)),bounded(zip,MAX_META)));
                }
            }
        }
        if (normal.size() != 1_199 || bundles.size() != Integer.bitCount(PackFeatures.ALL) - 1)
            throw new IOException("pack witness JAR data does not have the pinned layout");
        var found = new ArrayList<Found>();
        found.add(new Found("vanilla", PackOrder.Source.BUILT_IN,
                new PackMetadata("{\"translate\":\"dataPack.vanilla.description\"}",
                        PackFormat.Compatibility.COMPATIBLE, 1, List.of()), resources(normal), List.of(), List.of(), Map.of()));
        for (var bundle : bundles.entrySet()) {
            var id = bundle.getKey();
            var raw = bundle.getValue().get(META);
            if (raw == null) throw new IOException("bundled pack has no metadata: " + id);
            var document = metadata(id, raw);
            var result = document.decoded;
            if (!result.logs().isEmpty() || result.metadata().isEmpty())
                throw new IOException("cannot decode pinned bundled pack " + id);
            var meta = result.metadata().orElseThrow();
            if (!meta.overlays().isEmpty()) throw new IOException("pinned bundled pack has an overlay: " + id);
            if(document.fields.containsKey("filter"))changesSynced.add(id);
            found.add(new Found(id, PackOrder.Source.FEATURE, meta, resources(bundle.getValue()), List.of(), List.of(), document.fields));
        }
        return new DirectoryPackProbe(found,changesSynced,PackResourceStacks.index(tags,List.of(),List.of()));
    }

    /** The captured fixture is virtual. None of its names are ever resolved on the host filesystem. */
    public byte[] run(Map<String, Object> input, List<byte[]> blobs) throws IOException {
        return run(input,blobs,null);
    }

    /** Resolve stock network registries with a bounded slice of captured directory overrides. */
    public byte[] run(Map<String, Object> input,List<byte[]> blobs,RegistrySnapshotOracle registries)throws IOException {
        if (!(input.get("ops") instanceof List<?> ops) || ops.isEmpty() || ops.size() > 64)
            throw outside("operation list");
        long captured = 0;
        var world = new Snapshot();
        var transcript = new ByteArrayOutputStream();
        var out = new DataOutputStream(transcript);
        List<Found> found = null;
        PackOrder.Selection selection = null;
        List<PackResourceStacks.Pack<byte[]>> opened = null;
        boolean loaded=false;
        for (Object op : ops) {
            if (!(op instanceof List<?> words) || words.isEmpty() || !(words.getFirst() instanceof String name))
                throw outside("malformed operation");
            switch (name) {
                case "put", "dir" -> {
                    if (found != null || words.size() != (name.equals("put") ? 3 : 2))
                        throw outside("write after pick, or malformed capture");
                    var path = path(words.get(1));
                    if (name.equals("dir")) world.directory(path);
                    else {
                        if (!(words.get(2) instanceof Long offset) || offset < 0 || offset >= blobs.size())
                            throw outside("missing blob");
                        var value = blobs.get(offset.intValue());
                        captured += value.length;
                        if (captured > 1 << 20) throw outside("capture size");
                        world.file(path, value);
                    }
                    out.writeInt(0);
                }
                case "link" -> {
                    if (WINDOWS || found != null || words.size() != 3 || !(words.get(2) instanceof String target)
                            || !target.startsWith(UNIVERSE)) throw outside("nonordinary virtual link");
                    String location = path(words.get(1));
                    var destination = path(target.substring(UNIVERSE.length()));
                    world.link(location, destination);
                    out.writeInt(0);
                }
                case "allow" -> {
                    if (WINDOWS || found != null || words.size() != 2 || world.allow != null
                            || !(words.get(1) instanceof Long offset) || offset < 0 || offset >= blobs.size())
                        throw outside("virtual link allow list");
                    var data = blobs.get(offset.intValue());
                    captured += data.length;
                    if (captured > 1 << 20 || data.length > MAX_META) throw outside("capture size");
                    world.allow = allowPrefixes(data);
                    out.writeInt(0);
                }
                case "pick" -> {
                    if (found != null || words.size() != 2 || !(words.get(1) instanceof Map<?, ?> setup))
                        throw outside("malformed or repeated pick");
                    var logs = new ArrayList<PackOrder.Line>();
                    found = discover(world, logs);
                    selection = PackOrder.select(found.stream().map(Found::descriptor).toList(), boot(setup));
                    logs.addAll(selection.logs());
                    lines(out, logs);
                    out.writeInt(found.size());
                    for (var p : found) {
                        text(out, p.id);
                        out.writeByte(p.source.ordinal());
                        out.writeByte(p.meta.compatibility().ordinal());
                        names(out, p.meta.features());
                        text(out, p.meta.descriptionJson());
                    }
                    strings(out, selection.enabled());
                    strings(out, selection.disabled());
                    names(out, selection.features());
                }
                case "list" -> {
                    if (found == null || words.size() != 3 || !(words.get(1) instanceof String group) || !GROUPS.contains(group)
                            || !(words.get(2) instanceof String suffix) || !suffix.matches("[.a-z]*"))
                        throw outside("unsupported resource listing");
                    var selected = new ArrayList<Found>();
                    for (int i : selection.order()) selected.add(found.get(i));
                    var logs = new ArrayList<PackOrder.Line>();
                    if (opened == null) {
                        opened = new ArrayList<>();
                        for (var p : selected) logs.addAll(p.namespaceWarnings());
                        for (var p : selected) {
                            var filter = PackFilterSection.read(p.id(), p.fields());
                            logs.addAll(filter.logs());
                            logs.addAll(p.namespaceWarnings());
                            opened.add(p.resources().withFilter(filter.blocks()));
                        }
                    }
                    var invalid = selected.stream().flatMap(p -> p.invalidPaths().stream())
                            .filter(path -> path.path().startsWith(group + "/")).toList();
                    if (!WINDOWS && (invalid.stream().filter(bad -> !bad.archive()).count() > 1
                            || invalid.stream().map(InvalidPath::namespace).distinct().count() > 1))
                        throw outside("filesystem-dependent invalid resource order");
                    for (var bad : invalid) {
                        if (bad.archive()) logs.add(new PackOrder.Line(PackOrder.Level.WARN,
                                "Invalid path in datapack: " + bad.namespace() + ":" + bad.path() + ", ignoring"));
                        else logs.add(new PackOrder.Line(PackOrder.Level.ERROR,
                                "Invalid path in pack: " + bad.namespace() + ":" + bad.path() + ", ignoring"));
                    }
                    var listed = PackResourceStacks.list(opened, group, suffix);
                    lines(out, logs);
                    out.writeInt(listed.size());
                    for (var resource : listed) {
                        if ((long) transcript.size() + resource.reference().length > MAX_TRANSCRIPT)
                            throw outside("resource transcript size");
                        text(out, resource.id().namespace() + ":" + resource.id().path());
                        text(out, selected.get(resource.pack()).id);
                        out.writeInt(resource.reference().length);
                        out.write(resource.reference());
                    }
                }
                case "load" -> {
                    if(words.size()!=1||loaded||found==null||registries==null)
                        throw outside("registry load needs the verified stock registry export");
                    loaded=true;
                    loadRegistries(out,world,found,selection,registries);
                }
                default -> throw outside(name);
            }
        }
        if (found == null) throw outside("missing pick");
        if (transcript.size() > MAX_TRANSCRIPT) throw outside("resource transcript size");
        return transcript.toByteArray();
    }

    private void loadRegistries(DataOutputStream out,Snapshot world,List<Found> found,PackOrder.Selection selection,
                                RegistrySnapshotOracle stock)throws IOException {
        var files=new TreeMap<String,TreeMap<PackResourceStacks.Id,RegistrySource>>();
        var names=new ArrayList<String>();
        var tags=new ArrayList<PackResourceStacks.Pack<byte[]>>();
        var changedTags=new HashSet<String>();
        var hiddenStockPaintings=new HashSet<PackResourceStacks.Id>();
        int vanilla=-1, order=0;
        for(int i:selection.order()){
            var pack=found.get(i);
            if(pack.source()==PackOrder.Source.BUILT_IN&&pack.id().equals("vanilla")){
                if(vanilla>=0)throw outside("registry load needs one stock pack");
                vanilla=order;
                tags.add(stockTags);
            }else if(pack.source()==PackOrder.Source.WORLD){
                var filters=paintingFilters(pack);
                if(!filters.isEmpty()){
                    changedTags.add("painting_variant");
                    for(var group:files.entrySet())
                        group.getValue().keySet().removeIf(id->blocksRegistry(filters,group.getKey(),id));
                    if(vanilla>=0)for(var raw:stock.entryNames(PAINTINGS)){
                        var id=key(raw);
                        if(blocksRegistry(filters,"painting_variant",id))hiddenStockPaintings.add(id);
                    }
                }
                tags.add(registryFiles(world,pack,order,files,changedTags).withFilter(filters));
            }else if(pack.source()!=PackOrder.Source.FEATURE||changesSynced.contains(pack.id())){
                throw outside("registry load with an unsupported selected pack");
            }else tags.add(PackResourceStacks.index(List.of(),List.of(),List.of()));
            names.add(pack.id());
            order++;
        }
        if(vanilla<0)throw outside("registry load needs one stock pack");
        var overrides=new LinkedHashMap<String,Map<PackResourceStacks.Id,byte[]>>();
        var rejected=new LinkedHashMap<String,Set<PackResourceStacks.Id>>();
        var logs=new ArrayList<PackOrder.Line>();
        var problems=new ArrayList<RegistryProblem>();
        var unboundValues=new LinkedHashMap<String,Set<PackResourceStacks.Id>>();
        var unboundTags=new LinkedHashMap<String,Set<PackResourceStacks.Id>>();
        var deferred=new ArrayList<SavedDimensions.Reference>();
        var boundTags=new LinkedHashMap<String,Set<String>>();
        Set<String> blocks=Set.of();
        if(changedTags.contains("block")||files.containsKey("dimension_type")||files.containsKey("dialog")){
            var builtin=VanillaWorldRegistries.v26_4_1();
            var ids=IntStream.range(0,builtin.blockTypeCount()).mapToObj(i->key(builtin.blockName(i))).toList();
            var binding=bindTags("block",tags,names,ids,logs);
            boundTags.put("block",boundNames(binding));
            blocks=ids.stream().map(DirectoryPackProbe::idText).collect(Collectors.toUnmodifiableSet());
        }
        var bindings=new SavedDimensions.Bindings(boundTags.getOrDefault("block",Set.of())::contains,blocks,deferred);
        for(var group:files.entrySet()){
            var decoded=new LinkedHashMap<PackResourceStacks.Id,byte[]>();
            var registry=new PackResourceStacks.Id("minecraft",group.getKey());
            boolean namesOnly=NAMED_ONLY.contains(group.getKey());
            for(var entry:group.getValue().entrySet()){
                var source=entry.getValue();
                var id=entry.getKey();
                String element=id.namespace()+":"+id.path();
                if(namesOnly){
                    // The native registry synchronization pass indexes these files by name.
                    decoded.put(id,null);
                    continue;
                }
                if(source.order()<vanilla&&stock.entryNames("minecraft:"+group.getKey()).contains(element))continue;
                var result=OrdinaryRegistryCodec.read(group.getKey(),source.bytes(),stock,bindings);
                if(result.error()==null){decoded.put(id,result.packet());continue;}
                rejected.computeIfAbsent(group.getKey(),ignored->new HashSet<>()).add(id);
                problems.add(new RegistryProblem(registry,id,"java.lang.IllegalStateException: Failed to parse "+element
                        +" from pack "+source.pack()+"\nCaused by: "+result.error()));
            }
            overrides.put("minecraft:"+group.getKey(),decoded);
        }
        for(String group:TAG_GROUPS){
            if(group.equals("block")||!changedTags.contains(group)
                    &&!(WORLD_NAMES.contains(group)&&deferred.stream().anyMatch(r->r.tag()&&r.registry().equals(group))))continue;
            var registered=List.copyOf(registryMembers(group,stock,overrides,rejected,hiddenStockPaintings));
            var binding=bindTags(group,tags,names,registered,logs);
            boundTags.put(group,boundNames(binding));
            if(!binding.unbound().isEmpty())unboundValues.put(group,new TreeSet<>(binding.unbound()));
        }
        var members=new LinkedHashMap<String,Set<PackResourceStacks.Id>>();
        for(var ref:deferred){
            if(ref.tag()){
                var namesForGroup=boundTags.get(ref.registry());
                boolean present=namesForGroup!=null?namesForGroup.contains(ref.id()):stock.containsTag("minecraft:"+ref.registry(),ref.id());
                if(!present)unboundTags.computeIfAbsent(ref.registry(),ignored->new TreeSet<>()).add(key(ref.id()));
            }else if(!members.computeIfAbsent(ref.registry(),group->registryMembers(group,stock,overrides,rejected,hiddenStockPaintings))
                    .contains(key(ref.id()))){
                unboundValues.computeIfAbsent(ref.registry(),ignored->new TreeSet<>()).add(key(ref.id()));
            }
        }
        for(var missing:unboundValues.entrySet())problems.add(unboundProblem(missing.getKey(),"values",missing.getValue()));
        for(var missing:unboundTags.entrySet())
            if(!unboundValues.containsKey(missing.getKey()))problems.add(unboundProblem(missing.getKey(),"tags",missing.getValue()));
        if(problems.isEmpty()&&registryMembers("painting_variant",stock,overrides,rejected,hiddenStockPaintings).isEmpty())
            problems.add(new RegistryProblem(ROOT,key(PAINTINGS),"java.lang.IllegalStateException: Registry must be non-empty: "+PAINTINGS));
        if(problems.isEmpty()&&overrides.containsKey("minecraft:timeline"))
            checkClockMarkers(stock,overrides.get("minecraft:timeline"),problems);
        if(!problems.isEmpty()){
            problems.sort(Comparator.comparing(RegistryProblem::group).thenComparing(RegistryProblem::element));
            var errors=new StringBuilder("Registry loading errors:\n");
            PackResourceStacks.Id previous=null;
            for(var problem:problems){
                if(!problem.group().equals(previous)){
                    errors.append("> Errors in registry ").append(idText(problem.group())).append(":\n");
                    previous=problem.group();
                }
                errors.append(">> Errors in element ").append(idText(problem.element())).append(":\n")
                        .append(problem.error()).append('\n');
                if(errors.length()>MAX_TRANSCRIPT/2)throw outside("registry error transcript size");
            }
            logs.add(new PackOrder.Line(PackOrder.Level.ERROR,errors.toString()));
            lines(out,logs);
            out.writeByte(0);
            return;
        }
        lines(out,logs);
        out.writeByte(1);
        for(var table:stock.knownRegistries()){
            text(out,table.name());
            var custom=overrides.get(table.name());
            boolean filtered=table.name().equals(PAINTINGS)&&!hiddenStockPaintings.isEmpty();
            if(!filtered&&(custom==null||custom.isEmpty())){
                out.writeInt(table.entries().size());
                for(var id:table.entries()){text(out,id);out.writeByte(0);}
                continue;
            }
            var entries=new TreeMap<PackResourceStacks.Id,byte[]>();
            for(var raw:table.entries()){
                var id=key(raw);
                if(!filtered||!hiddenStockPaintings.contains(id))entries.put(id,null);
            }
            if(custom!=null)entries.putAll(custom);
            out.writeInt(entries.size());
            for(var entry:entries.entrySet()){
                var id=entry.getKey();
                text(out,id.namespace()+":"+id.path());
                byte[] body=entry.getValue();
                out.writeByte(body==null?0:1);
                if(body!=null){out.writeInt(body.length);out.write(body);}
            }
        }
    }

    private TreeSet<PackResourceStacks.Id> registryMembers(String group,RegistrySnapshotOracle stock,
            Map<String,Map<PackResourceStacks.Id,byte[]>> overrides,Map<String,Set<PackResourceStacks.Id>> rejected,
            Set<PackResourceStacks.Id> hiddenStockPaintings){
        String full="minecraft:"+group;
        var members=new TreeSet<PackResourceStacks.Id>();
        if(WORLD_NAMES.contains(group)){
            for(var e:PackResourceStacks.list(List.of(builtins.getFirst().resources()),group,".json"))
                members.add(new PackResourceStacks.Id(e.id().namespace(),
                        e.id().path().substring(group.length()+1,e.id().path().length()-5)));
        }else stock.entryNames(full).stream().map(DirectoryPackProbe::key).forEach(members::add);
        if(full.equals(PAINTINGS))members.removeAll(hiddenStockPaintings);
        members.addAll(overrides.getOrDefault(full,Map.of()).keySet());
        members.removeAll(rejected.getOrDefault(group,Set.of()));
        return members;
    }

    private static List<PackResourceStacks.Block> paintingFilters(Found pack){
        if(!pack.fields().containsKey("filter"))return List.of();
        var result=PackFilterSection.read(pack.id(),pack.fields());
        if(!result.logs().isEmpty())throw outside("malformed registry pack filter");
        for(var filter:result.blocks()){
            String path=filter.path()==null?"":filter.path().pattern();
            if(path.startsWith("^"))path=path.substring(1);
            if(path.startsWith("(tags/)?"))path=path.substring("(tags/)?".length());
            else if(path.startsWith("tags/"))path=path.substring("tags/".length());
            if(!path.startsWith("painting_variant/"))throw outside("nonpainting registry pack filter");
        }
        return result.blocks();
    }

    private static boolean blocksRegistry(List<PackResourceStacks.Block> filters,String group,PackResourceStacks.Id id){
        return PackResourceStacks.matchesFilter(filters,new PackResourceStacks.Id(id.namespace(),group+"/"+id.path()+".json"));
    }

    private static Set<String> boundNames(RegistryTags.Binding binding){
        return binding.tags().stream().map(t->idText(t.name())).collect(Collectors.toUnmodifiableSet());
    }

    private static RegistryProblem unboundProblem(String group,String type,Set<PackResourceStacks.Id> missing){
        String name="minecraft:"+group;
        return new RegistryProblem(ROOT,key(name),"java.lang.IllegalStateException: Unbound "+type
                +" in registry ResourceKey[minecraft:root / "+name+"]: "+missing.stream().map(DirectoryPackProbe::idText).toList());
    }

    private static void checkClockMarkers(RegistrySnapshotOracle stock,Map<PackResourceStacks.Id,byte[]> custom,
            List<RegistryProblem> problems)throws IOException{
        var entries=new TreeMap<PackResourceStacks.Id,NbtCodec.Tag>();
        stock.entryData("minecraft:timeline").forEach((id,tag)->entries.put(key(id),tag));
        for(var entry:custom.entrySet())entries.put(entry.getKey(),NbtCodec.readNetwork(entry.getValue()));
        var seen=new HashSet<List<String>>();
        for(var entry:entries.entrySet()){
            if(!(entry.getValue() instanceof NbtCodec.CompoundTag compound)
                    ||!(compound.children().get("clock") instanceof NbtCodec.StringTag clock)
                    ||!(compound.children().get("time_markers") instanceof NbtCodec.CompoundTag markers))continue;
            String duplicate=null;
            for(var marker:markers.children().keySet())
                if(!seen.add(List.of(clock.value(),marker)))duplicate=marker;
            if(duplicate!=null)problems.add(new RegistryProblem(key("timeline"),entry.getKey(),
                    "java.lang.IllegalStateException: ResourceKey[minecraft:clock_time_marker / "+duplicate
                            +"] was defined multiple times in "+clock.value()));
        }
    }

    private static RegistryTags.Binding bindTags(String group,List<PackResourceStacks.Pack<byte[]>> packs,
            List<String> names,List<PackResourceStacks.Id> entries,List<PackOrder.Line> logs){
        String folder="tags/"+group;
        var collected=RegistryTagDeclarations.collect(folder,PackResourceStacks.stacks(packs,folder,".json"),names::get);
        var binding=collected.tags().bind(entries,!group.equals("block"));
        for(String error:collected.errors())logs.add(new PackOrder.Line(PackOrder.Level.ERROR,error));
        for(String error:binding.errors())logs.add(new PackOrder.Line(PackOrder.Level.ERROR,error));
        return binding;
    }

    private static PackResourceStacks.Id key(String id){
        int colon=id.indexOf(':');
        return colon<0?new PackResourceStacks.Id("minecraft",id):
                new PackResourceStacks.Id(id.substring(0,colon),id.substring(colon+1));
    }

    private static String idText(PackResourceStacks.Id id){return id.namespace()+":"+id.path();}

    private static String tagGroup(String path){
        for(String group:TAG_GROUPS)
            if(path.startsWith("tags/"+group+"/")&&path.length()>group.length()+11)return group;
        return null;
    }

    private static PackResourceStacks.Pack<byte[]> registryFiles(Snapshot world,Found pack,int order,
            Map<String,TreeMap<PackResourceStacks.Id,RegistrySource>> files,Set<String> changedTags){
        String root=DATAPACKS+"/"+pack.id().substring("file/".length());
        if(!Boolean.TRUE.equals(world.paths.get(root))||!world.links.isEmpty()||
                !pack.meta().overlays().isEmpty()||!pack.namespaceWarnings().isEmpty())
            throw outside("ordinary directory registry load");
        var tags=new ArrayList<PackResourceStacks.Entry<byte[]>>();
        for(var entry:world.files.entrySet()){
            String name=entry.getKey();
            if(!name.startsWith(root+"/"))continue;
            String file=name.substring(root.length()+1);
            if(file.equals(META))continue;
            if(!file.startsWith(DATA)||!file.endsWith(".json"))throw outside("ordinary registry resource");
            int namespaceEnd=file.indexOf('/',DATA.length());
            if(namespaceEnd<0)throw outside("missing registry namespace");
            int groupEnd=file.indexOf('/',namespaceEnd+1);
            if(groupEnd<0)throw outside("missing registry name");
            String namespace=file.substring(DATA.length(),namespaceEnd);
            String resource=file.substring(namespaceEnd+1);
            if(!namespace.matches("[a-z0-9_.-]+")||!resource.matches("[a-z0-9_./-]+"))
                throw outside("invalid custom registry entry name");
            String tagGroup=tagGroup(resource);
            if(tagGroup!=null){
                changedTags.add(tagGroup);
                tags.add(new PackResourceStacks.Entry<>(new PackResourceStacks.Id(namespace,resource),entry.getValue()));
                continue;
            }
            String group=file.substring(namespaceEnd+1,groupEnd);
            if(group.equals("worldgen")){
                groupEnd=file.indexOf('/',groupEnd+1);
                if(groupEnd<0)throw outside("missing worldgen registry name");
                group=file.substring(namespaceEnd+1,groupEnd);
            }
            if((!OrdinaryRegistryCodec.supports(group)&&!NAMED_ONLY.contains(group))||groupEnd>=file.length()-5)
                throw outside("custom registry "+group);
            String path=file.substring(groupEnd+1,file.length()-5);
            files.computeIfAbsent(group,ignored->new TreeMap<>()).put(new PackResourceStacks.Id(namespace,path),
                    new RegistrySource(pack.id(),entry.getValue(),order));
        }
        return PackResourceStacks.index(tags,List.of(),List.of());
    }

    private static boolean syncedEntry(String file){
        if(!file.startsWith(DATA)||!file.endsWith(".json"))return false;
        int slash=file.indexOf('/',DATA.length());
        if(slash<0)return false;
        for(var id:PinnedVanillaRegistrySnapshot.REGISTRY_ORDER){
            var group=id.substring(id.indexOf(':')+1);
            if(file.startsWith(group+"/",slash+1))return true;
        }
        return false;
    }

    private List<Found> discover(Snapshot world, List<PackOrder.Line> logs) {
        var found = new ArrayList<>(builtins);
        if (world.files.containsKey(DATAPACKS)) {
            logs.add(new PackOrder.Line(PackOrder.Level.WARN, "Failed to list packs in world/" + DATAPACKS
                    + "\njava.nio.file.FileAlreadyExistsException: world/" + DATAPACKS));
        }
        var byPath = new ArrayList<List<PackOrder.Line>>();
        var paths = new ArrayList<>(world.paths.keySet());
        if (WINDOWS) paths.sort(DirectoryPackProbe::windowsPathOrder);
        for (String path : paths) {
            if (!path.startsWith(DATAPACKS + "/")) continue;
            var name = path.substring(DATAPACKS.length() + 1);
            if (name.contains("/")) continue;
            var id = "file/" + name;
            var discovery = new ArrayList<PackOrder.Line>();
            byPath.add(discovery);
            String content = path;
            if (world.links.containsKey(content)) {
                String destination = world.links.get(content);
                if (!world.allowed(destination)) {
                    refusal(discovery, content, List.of("world/" + content + "->" + destination));
                    continue;
                }
                if (!destination.startsWith("world/") || !world.paths.containsKey(destination.substring(6))) {
                    discovery.add(new PackOrder.Line(PackOrder.Level.WARN, "Failed to read properties of 'world/"
                            + content + "', ignoring\njava.nio.file.NoSuchFileException: " + destination));
                    continue;
                }
                path = destination.substring(6);
                if (world.links.containsKey(path)) throw outside("chained virtual link");
            }
            boolean directory = world.paths.get(path);
            if (directory) {
                var forbidden = new ArrayList<String>();
                for (var link : world.links.entrySet()) {
                    if (!link.getKey().startsWith(path + "/")) continue;
                    if (!world.allowed(link.getValue())) forbidden.add("world/" + link.getKey() + "->" + link.getValue());
                }
                if (forbidden.size() > 1) throw outside("filesystem-dependent link validation order");
                if (!forbidden.isEmpty()) {
                    refusal(discovery, content, forbidden);
                    continue;
                }
                for (var link : world.links.entrySet()) {
                    if (!link.getKey().startsWith(path + "/")) continue;
                    String relative = link.getKey().substring(path.length() + 1);
                    if (!listedResource(relative) || relative.endsWith("/" + META)
                            || (link.getValue().startsWith("world/")
                                && !world.files.containsKey(link.getValue().substring(6))))
                        throw outside("non-file link inside a pack");
                }
            }
            if (!directory && path.endsWith(".zip")) {
                var bytes = world.files.get(path);
                var archive = readWorldZip(bytes);
                if (archive == null) {
                    String reason = bytes.length == 0 ? "zip file is empty" : "zip END header not found";
                    discovery.add(new PackOrder.Line(PackOrder.Level.ERROR, "Failed to open pack world/" + path
                            + "\njava.util.zip.ZipException: " + reason));
                    discovery.add(new PackOrder.Line(PackOrder.Level.WARN, "Missing metadata in pack " + id));
                    continue;
                }
                var raw = archive.get(META);
                var document = raw == null ? new MetadataDocument(PackMetadata.decode(id, null), Map.of()) : metadata(id, raw);
                var decoded = document.decoded;
                discovery.addAll(decoded.logs());
                if (decoded.metadata().isEmpty()) continue;
                var meta = decoded.metadata().orElseThrow();
                var warnings = new ArrayList<PackOrder.Line>();
                var invalid = new ArrayList<InvalidPath>();
                var overlays = new LinkedHashMap<String, List<PackResourceStacks.Entry<byte[]>>>();
                if (meta.overlays().size() > 64) throw outside("active overlay count");
                for (String overlay : meta.overlays().reversed()) {
                    if (overlay.equals(".")) throw outside("overlay is not a distinct directory");
                    overlays.put(overlay, indexArchiveLayer(archive, overlay + "/", path, warnings, invalid));
                }
                var entries = indexArchiveLayer(archive, "", path, warnings, invalid);
                found.add(new Found(id, PackOrder.Source.WORLD, meta,
                        PackResourceStacks.index(meta, entries, overlays, List.of()),
                        List.copyOf(warnings), List.copyOf(invalid), document.fields));
                continue;
            }
            if (!directory || !world.files.containsKey(path + "/" + META)) {
                discovery.add(new PackOrder.Line(PackOrder.Level.INFO, "Found non-pack entry 'world/" + content + "', ignoring"));
                continue;
            }
            var document = metadata(id, world.files.get(path + "/" + META));
            var decoded = document.decoded;
            discovery.addAll(decoded.logs());
            if (decoded.metadata().isEmpty()) continue;
            var meta = decoded.metadata().orElseThrow();
            var warnings = new ArrayList<PackOrder.Line>();
            var invalid = new ArrayList<InvalidPath>();
            var overlays = new LinkedHashMap<String, List<PackResourceStacks.Entry<byte[]>>>();
            if (meta.overlays().size() > 64) throw outside("active overlay count");
            for (String overlay : meta.overlays().reversed()) {
                if (overlay.equals(".") || world.files.containsKey(path + "/" + overlay))
                    throw outside("overlay is not a distinct directory");
                // Diagnostics are collected from the top layer first.
                overlays.put(overlay, indexLayer(world, path + "/" + overlay + "/", warnings, invalid));
            }
            var base = indexLayer(world, path + "/", warnings, invalid);
            if (warnings.size() > 1 && !WINDOWS) throw outside("filesystem-dependent namespace warning order");
            found.add(new Found(id, PackOrder.Source.WORLD, meta, PackResourceStacks.index(meta, base, overlays, List.of()),
                    List.copyOf(warnings), List.copyOf(invalid), document.fields));
        }
        // The filesystem orders entries, not the messages generated by one entry. On Linux the
        // snapshot cannot prove the order of two noisy entries; silent neighbors don't matter.
        if (!WINDOWS && byPath.stream().filter(lines -> !lines.isEmpty()).limit(2).count() > 1)
            throw outside("filesystem-dependent diagnostic order");
        for (var messages : byPath) logs.addAll(messages);
        found.sort(java.util.Comparator.comparing(Found::id));
        return found;
    }

    private static List<PackResourceStacks.Entry<byte[]>> indexLayer(Snapshot world, String prefix,
                List<PackOrder.Line> warnings, List<InvalidPath> invalid) {
        if (world.files.containsKey(prefix + "data")) throw outside("data is not a directory");
        var entries = new ArrayList<PackResourceStacks.Entry<byte[]>>();
        var paths = new ArrayList<>(world.paths.entrySet());
        if (WINDOWS) paths.sort((a, b) -> windowsPathOrder(a.getKey(), b.getKey()));
        for (var entry : paths) {
            if (!entry.getKey().startsWith(prefix + DATA) || world.links.containsKey(entry.getKey())) continue;
            var relative = entry.getKey().substring(prefix.length());
            var afterData = relative.substring(DATA.length());
            int slash = afterData.indexOf('/');
            var namespace = slash == -1 ? afterData : afterData.substring(0, slash);
            if (slash == -1 && !entry.getValue()) throw outside("non-directory resource namespace");
            if (!namespace.matches("[a-z0-9_.-]+")) {
                if (slash == -1) warnings.add(new PackOrder.Line(PackOrder.Level.WARN,
                        "Non [a-z0-9_.-] character in namespace " + namespace
                                + " in pack directory world/" + prefix + "data, ignoring"));
                continue;
            }
            if (entry.getValue() || !listedResource(relative)) continue;
            var resourcePath = afterData.substring(slash + 1);
            if (!resourcePath.matches("[a-z0-9_./-]+")) invalid.add(new InvalidPath(namespace, resourcePath, false));
            else entries.add(new PackResourceStacks.Entry<>(new PackResourceStacks.Id(namespace, resourcePath),
                    world.files.get(entry.getKey())));
        }
        return entries;
    }

    private static List<PackResourceStacks.Entry<byte[]>> indexArchiveLayer(Map<String, byte[]> archive, String prefix,
            String path, List<PackOrder.Line> warnings, List<InvalidPath> invalid) {
        var entries = new ArrayList<PackResourceStacks.Entry<byte[]>>();
        for (var file : archive.entrySet()) {
            String name = file.getKey();
            if (!name.startsWith(prefix + DATA)) continue;
            var relative = name.substring(prefix.length() + DATA.length());
            int slash = relative.indexOf('/');
            String namespace = slash < 0 ? relative : relative.substring(0, slash);
            if (namespace.isEmpty()) continue;
            if (!namespace.matches("[a-z0-9_.-]+")) {
                warnings.add(new PackOrder.Line(PackOrder.Level.WARN, "Non [a-z0-9_.-] character in namespace "
                        + namespace + " in pack world/" + path + ", ignoring"));
                continue;
            }
            if (slash < 0 || name.endsWith("/") || !listedResource(name.substring(prefix.length()))) continue;
            var resourcePath = relative.substring(slash + 1);
            if (!resourcePath.matches("[a-z0-9_./-]+")) invalid.add(new InvalidPath(namespace, resourcePath, true));
            else entries.add(new PackResourceStacks.Entry<>(new PackResourceStacks.Id(namespace, resourcePath), file.getValue()));
        }
        return entries;
    }

    private static void refusal(List<PackOrder.Line> logs, String content, List<String> pairs) {
        logs.add(new PackOrder.Line(PackOrder.Level.WARN, "Ignoring potential pack entry: Failed to validate 'world/"
                + content + "'. Found forbidden symlinks: " + String.join(", ", pairs)));
    }

    private static List<String> allowPrefixes(byte[] bytes) {
        final String text;
        try { text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(); }
        catch (java.nio.charset.CharacterCodingException invalid) { throw outside("virtual link allow list encoding"); }
        var prefixes = new ArrayList<String>();
        for (String line : text.lines().toList()) {
            if (line.isBlank() || line.startsWith("#")) continue;
            if (line.startsWith("[prefix]")) line = line.substring(8);
            if (!line.startsWith(UNIVERSE)) throw outside("virtual link needs a local literal prefix");
            String prefix = line.substring(UNIVERSE.length());
            if (!prefix.matches("[a-zA-Z0-9_./ -]*") || prefixes.size() >= 64)
                throw outside("virtual link allow prefix");
            prefixes.add(prefix);
        }
        return List.copyOf(prefixes);
    }

    private static PackOrder.BootOptions boot(Map<?, ?> setup) {
        if (!(setup.get("init") instanceof Boolean initial) || !(setup.get("safe") instanceof Boolean safe))
            throw outside("missing setup flags");
        int flags = 0;
        for (var name : stringList(setup.get("features"))) {
            int colon = name.indexOf(':');
            var id = colon < 0 ? new PackFeatures.Id("minecraft", name)
                    : new PackFeatures.Id(name.substring(0, colon), name.substring(colon + 1));
            int bit = PackFeatures.bit(id);
            if (bit == 0) throw outside("unknown feature");
            flags |= bit;
        }
        return new PackOrder.BootOptions(stringList(setup.get("enabled")), stringList(setup.get("disabled")), flags, initial, safe);
    }

    private static MetadataDocument metadata(String id, byte[] raw) {
        if (raw.length > MAX_META) throw outside("metadata size");
        String text;
        Map<?, ?> fields;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
            var parsed = JsonReader.parseFirstDocument(text);
            fields = parsed.isPresent() && parsed.get().value() instanceof Map<?, ?> root ? root : Map.of();
        } catch (IllegalArgumentException | java.nio.charset.CharacterCodingException bad) {
            throw outside("metadata JSON outside the directory slice");
        }
        return new MetadataDocument(PackMetadata.decode(id, text), fields);
    }

    private static boolean listedResource(String path) {
        if (!path.startsWith(DATA)) return false;
        int slash = path.indexOf('/', DATA.length());
        if (slash < 0) return false;
        for (var group : GROUPS) if (path.startsWith(group + "/", slash + 1)) return true;
        return false;
    }

    private static PackResourceStacks.Pack<byte[]> resources(Map<String, byte[]> indexed) {
        return PackResourceStacks.index(archiveEntries(indexed), List.of(), List.of());
    }

    private static List<PackResourceStacks.Entry<byte[]>> archiveEntries(Map<String, byte[]> indexed) {
        var entries = new ArrayList<PackResourceStacks.Entry<byte[]>>();
        for (var file : indexed.entrySet()) {
            String path = file.getKey();
            if (!listedResource(path)) continue;
            int slash = path.indexOf('/', DATA.length());
            entries.add(new PackResourceStacks.Entry<>(
                    new PackResourceStacks.Id(path.substring(DATA.length(), slash), path.substring(slash + 1)), file.getValue()));
        }
        return entries;
    }

    // Compare each directory component as NTFS enumerates it, preserving the captured spelling.
    private static int windowsPathOrder(String a, String b) {
        String[] x = a.split("/", -1), y = b.split("/", -1);
        for (int i = 0; i < Math.min(x.length, y.length); i++) {
            int order = String.CASE_INSENSITIVE_ORDER.compare(x[i], y[i]);
            if (order != 0) return order;
        }
        return Integer.compare(x.length, y.length);
    }

    private record ZipMember(String name, long size, long crc) {}

    // Read only bounded, in-memory archive entries. Captured names never reach the host filesystem.
    private static Map<String, byte[]> readWorldZip(byte[] bytes) {
        if (bytes == null || bytes.length > 1 << 20) throw outside("world ZIP size");
        var central = centralDirectory(bytes);
        if (central == null) return null;
        var entries = new LinkedHashMap<String, byte[]>();
        int total = 0, count = 0;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (count >= central.size()) throw outside("world ZIP entry count");
                var member = central.get(count++);
                String name = entry.getName();
                if (!member.name().equals(name)) throw outside("world ZIP central entry differs");
                if (member.size() > MAX_TRANSCRIPT - total) throw outside("world ZIP expanded size");
                byte[] content = zip.readNBytes((int) member.size() + 1);
                if (content.length != member.size() || entry.getCrc() != member.crc())
                    throw outside("world ZIP member size or checksum differs");
                total += content.length;
                String components = entry.isDirectory() ? name.substring(0, name.length() - 1) : name;
                for (String part : components.split("/", -1))
                    if (part.isEmpty() || part.equals(".") || part.equals("..")) throw outside("nonlocal ZIP entry name");
                if ((entry.isDirectory() && content.length != 0) || entries.putIfAbsent(name, content) != null)
                    throw outside("nonordinary ZIP entry");
            }
        } catch (IOException | IllegalArgumentException invalid) {
            throw outside("malformed world ZIP");
        }
        if (count != central.size()) throw outside("world ZIP entry count differs");
        return entries;
    }

    private static List<ZipMember> centralDirectory(byte[] bytes) {
        var view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int end = bytes.length - 22;
        while (end >= Math.max(0, bytes.length - 65557)) {
            if (view.getInt(end) == 0x06054b50 && Short.toUnsignedInt(view.getShort(end + 20)) == bytes.length - end - 22)
                break;
            end--;
        }
        if (end < Math.max(0, bytes.length - 65557)) return null;
        int count = Short.toUnsignedInt(view.getShort(end + 10));
        long start = Integer.toUnsignedLong(view.getInt(end + 16));
        long size = Integer.toUnsignedLong(view.getInt(end + 12));
        if (view.getInt(end + 4) != 0 || Short.toUnsignedInt(view.getShort(end + 8)) != count
                || count > 1024 || start + size != end)
            throw outside("nonordinary world ZIP directory");
        var entries = new ArrayList<ZipMember>(count);
        int at = (int) start;
        for (int i = 0; i < count; i++) {
            if (end - at < 46 || view.getInt(at) != 0x02014b50) throw outside("malformed world ZIP directory");
            int nameLength = Short.toUnsignedInt(view.getShort(at + 28));
            int extraLength = Short.toUnsignedInt(view.getShort(at + 30));
            int commentLength = Short.toUnsignedInt(view.getShort(at + 32));
            int next = at + 46 + nameLength + extraLength + commentLength;
            int unixMode = view.getInt(at + 38) >>> 16;
            if (nameLength == 0 || nameLength > 1024 || next > end || view.getShort(at + 34) != 0
                    || (unixMode & 0xf000) == 0xa000 || Integer.toUnsignedLong(view.getInt(at + 42)) >= start)
                throw outside("nonordinary world ZIP directory entry");
            String name = new String(bytes, at + 46, nameLength, StandardCharsets.US_ASCII);
            if (!name.matches("[a-zA-Z0-9_./ -]+")) throw outside("nonstandard ZIP entry name");
            entries.add(new ZipMember(name, Integer.toUnsignedLong(view.getInt(at + 24)),
                    Integer.toUnsignedLong(view.getInt(at + 16))));
            at = next;
        }
        if (at != end) throw outside("unexpected world ZIP directory data");
        return entries;
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> items)) throw outside("setup list");
        var strings = new ArrayList<String>();
        for (var item : items) {
            if (!(item instanceof String s)) throw outside("setup string");
            strings.add(s);
        }
        return strings;
    }

    private static String path(Object raw) {
        if (!(raw instanceof String path) || path.length() > 1024 || !path.matches("[a-zA-Z0-9_./ -]+"))
            throw outside("nonstandard capture name");
        for (var component : path.split("/", -1))
            if (component.isEmpty() || component.equals(".") || component.equals("..")) throw outside("nonlocal capture name");
        if (WINDOWS && !path.equals(DATAPACKS) && !path.startsWith(DATAPACKS + "/"))
            throw outside("capture is not under datapacks");
        return path;
    }

    private static final class Snapshot {
        final Map<String, Boolean> paths = new LinkedHashMap<>();
        final Map<String, byte[]> files = new LinkedHashMap<>();
        final Map<String, String> links = new LinkedHashMap<>();
        List<String> allow;

        boolean allowed(String target) {
            return allow != null && allow.stream().anyMatch(target::startsWith);
        }

        void link(String path, String target) {
            if (!path.startsWith(DATAPACKS + "/") || paths.containsKey(path))
                throw outside("link is not a new datapack entry");
            directory(path.substring(0, path.lastIndexOf('/')));
            paths.put(path, false);
            links.put(path, target);
        }

        void directory(String path) {
            int split = path.lastIndexOf('/');
            if (split >= 0) directory(path.substring(0, split));
            if (Boolean.FALSE.equals(paths.putIfAbsent(path, true))) throw outside("directory/file conflict");
        }

        void file(String path, byte[] blob) {
            int split = path.lastIndexOf('/');
            if (split >= 0) directory(path.substring(0, split));
            if (links.containsKey(path) || Boolean.TRUE.equals(paths.putIfAbsent(path, false)))
                throw outside("file/directory conflict");
            files.put(path, blob);
        }
    }

    private static void lines(DataOutputStream out, List<PackOrder.Line> lines) throws IOException {
        out.writeInt(lines.size());
        for (var line : lines) {
            out.writeByte(line.level().ordinal());
            text(out, line.message().replace('\\', '/'));
        }
    }

    private static void names(DataOutputStream out, int bits) throws IOException {
        strings(out, PackFeatures.ids(bits));
    }

    private static void strings(DataOutputStream out, List<String> ids) throws IOException {
        out.writeInt(ids.size());
        for (var id : ids) text(out, id);
    }

    private static void text(DataOutputStream out, String value) throws IOException {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static byte[] bounded(InputStream stream, int limit) throws IOException {
        byte[] bytes = stream.readNBytes(limit + 1);
        if (bytes.length > limit) throw new IOException("pinned pack witness input exceeds byte bound");
        return bytes;
    }

    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static UnsupportedOperationException outside(String reason) {
        return new UnsupportedOperationException("outside the directory packs slice: " + reason);
    }
}
