package calcite.pack;

import calcite.data.JsonReader;
import calcite.plugin.LegacyBundle;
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
import java.util.zip.ZipFile;
import java.util.zip.CRC32;
import java.util.HashSet;
import java.util.Set;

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
    // A captured world pack set is immutable. Never retain a mutable
    // caller-supplied stock layer's decoded state in this cache.
    private static final int PREPARED_TAG_GROUP_LIMIT=128,PREPARED_TAG_RESOURCE_LIMIT=16_384;
    private static final long PREPARED_TAG_BYTES_LIMIT=4L<<20;
    private final Object preparedTagBudget=new Object();
    private int preparedTagGroups,preparedTagResources;
    private long preparedTagBytes;
    private static final RegistryTagDeclarations.Prepared EMPTY_TAG_GROUP=RegistryTagDeclarations.prepare("tags/empty",List.of(),i->"");
    private final java.util.concurrent.ConcurrentHashMap<String,RegistryTagDeclarations.Prepared> preparedTags=
            new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Id, byte[]> overrides;
    // One contiguous path-sorted key list over captured winners. Direct
    // resource lookup keeps the existing constant-time immutable map.
    private final List<Id> overrideOrder;
    private final List<List<PackResourceStacks.Block>> filters;
    /** Explicit local inspection only. No plugin activation, trust decision, or selected-world edit. */
    public record BundleInput(String id,Path archive,String sha256){
        public BundleInput{
            if(id==null||!id.matches("[a-z][a-z0-9_-]{0,63}")||id.equals("minecraft")||id.equals("calcite"))
                throw new IllegalArgumentException("invalid selected plugin id");
            archive=java.util.Objects.requireNonNull(archive).toAbsolutePath().normalize();
            if(sha256==null||!sha256.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("expected pinned lowercase SHA-256");
        }
    }
    public record BundleReceipt(String id,String artifactSha256,String dataHash,boolean belowWorld,boolean present){}
    private final List<BundleReceipt> bundleReceipts;

    private ServerDataPacks(List<String> enabled, List<String> disabled, List<PackOrder.Line> logs,
                            List<Pack<byte[]>> layers, Map<Id, byte[]> overrides,
                            List<List<PackResourceStacks.Block>> filters,List<BundleReceipt> bundleReceipts) {
        this.enabled = List.copyOf(enabled);
        this.disabled = List.copyOf(disabled);
        this.logs = List.copyOf(logs);
        this.layers = List.copyOf(layers);
        this.overrides = Map.copyOf(overrides);
        this.overrideOrder = this.overrides.keySet().stream().sorted().toList();
        this.filters = List.copyOf(filters);
        this.bundleReceipts=List.copyOf(bundleReceipts);
    }

    public static ServerDataPacks open(Path world, Optional<LevelData.DataPacks> saved, int features)throws IOException{
        return openDetached(world,saved,features,List.of());
    }

    /** A separate read-only projection, never called by live world startup. The caller
     * explicitly selects already known local native artifacts and their order/pins.
     * The bundle's code is never extracted, loaded, or considered trusted here. */
    public static ServerDataPacks inspectLocalBundles(Path world,Optional<LevelData.DataPacks> saved,int features,List<BundleInput> bundles)throws IOException{
        world=world.toAbsolutePath().normalize();
        realParents(world);
        if(bundles.isEmpty()||bundles.size()>64)throw new IOException("choose 1 to 64 explicit local bundle data packs");
        return openDetached(world,saved,features,List.copyOf(bundles));
    }

    private static ServerDataPacks openDetached(Path world,Optional<LevelData.DataPacks> saved,int features,List<BundleInput> bundles)throws IOException{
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
        var receipts=new ArrayList<BundleReceipt>();var ids=new HashSet<String>();var artifacts=new HashSet<Path>();
        for(BundleInput bundle:bundles){
            if(!ids.add(bundle.id)||!artifacts.add(bundle.archive))throw new IOException("duplicate explicitly selected plugin bundle");
            projectBundle(bundle,budget,found,logs,receipts);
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
        return new ServerDataPacks(selection.enabled(), selection.disabled(), logs, layers, overrides, filters,receipts);
    }

    private static void realParents(Path path)throws IOException{
        for(Path at=path;at!=null;at=at.getParent())if(!Files.isDirectory(at,NOFOLLOW))
            throw new IOException("expected real local directory: "+at);
    }
    private static BasicFileAttributes attributes(Path path)throws IOException{return Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW);}
    private static boolean sameFile(BasicFileAttributes a,BasicFileAttributes b){
        return a.isRegularFile()&&b.isRegularFile()&&a.size()==b.size()&&a.lastModifiedTime().equals(b.lastModifiedTime())
                &&java.util.Objects.equals(a.fileKey(),b.fileKey());
    }
    static String localNativeEntry()throws IOException{
        String os=System.getProperty("os.name","").toLowerCase(java.util.Locale.ROOT);
        String abi=System.getProperty("os.arch","").toLowerCase(java.util.Locale.ROOT);
        String platform=os.startsWith("windows")?"windows":os.contains("mac")||os.contains("darwin")?"macos":os.contains("linux")?"linux":null;
        String cpu=Set.of("aarch64","arm64").contains(abi)?"arm64":Set.of("amd64","x86_64").contains(abi)?"x64":null;
        if(platform==null||cpu==null)throw new IOException("unsupported explicit native bundle platform");
        String extension=platform.equals("windows")?"dll":platform.equals("macos")?"dylib":"so";
        return "native/"+platform+"-"+cpu+"."+extension;
    }
    private static void projectBundle(BundleInput bundle,Budget budget,List<Discovered> found,List<PackOrder.Line> logs,
            List<BundleReceipt> receipts)throws IOException{
        Path path=bundle.archive;realParents(path.getParent());var before=attributes(path);
        if(!before.isRegularFile()||before.size()>LegacyBundle.BUNDLE_MAX||!bundle.sha256.equals(LegacyBundle.sha256(path)))
            throw new IOException("local native bundle SHA-256 differs from pin: "+bundle.id);
        // Existing LegacyBundle inspection enforces portable names, clash and raw archive
        // limits, and verified manifest bytes. Do not infer plugin identity/trust from code.
        var inspection=LegacyBundle.inspect(path);
        calcite.world.LocalAssetManifest.requireLiteralIdentity(inspection.manifest(),bundle.id);
        if(!inspection.buildEntries().contains(localNativeEntry()))
            throw new IOException("explicit bundle projection requires a native artifact for this platform: "+bundle.id);
        var files=new LinkedHashMap<String,byte[]>();
        if(!inspection.dataEntries().isEmpty()){
            try(var zip=new ZipFile(path.toFile(),StandardCharsets.UTF_8)){
                var selected=new ArrayList<String>(inspection.dataEntries());
                if(inspection.packMeta())selected.add("pack.mcmeta");
                for(String name:selected){
                    budget.entry();var entry=zip.getEntry(name);
                    if(entry==null||entry.isDirectory()||entry.getSize()>(name.equals("pack.mcmeta")?LegacyBundle.MANIFEST_MAX:FILE_LIMIT))
                        throw new IOException("bundle data entry changed or exceeds detached resource bound: "+name);
                    byte[] bytes;
                    try(var in=zip.getInputStream(entry)){bytes=budget.read(in);}
                    var crc=new CRC32();crc.update(bytes);
                    if(bytes.length!=entry.getSize()||crc.getValue()!=entry.getCrc())throw new IOException("bundle data entry size/CRC differs: "+name);
                    files.put(name,bytes);
                }
            }
        }
        realParents(path.getParent());
        if(!sameFile(before,attributes(path))||!bundle.sha256.equals(LegacyBundle.sha256(path)))
            throw new IOException("local native bundle changed during projection: "+bundle.id);
        String id="plugin/"+bundle.id;
        if(files.isEmpty()){receipts.add(new BundleReceipt(id,bundle.sha256,inspection.dataHash(),false,false));return;}
        // Native bundle_pack extracts only data/ and root pack.mcmeta, and defaults
        // a missing metadata file to an ordinary compatible Plugin <id> pack.
        var raw=files.get("pack.mcmeta");Map<?,?> fields=Map.of();PackMetadata meta;
        if(raw==null)meta=new PackMetadata("{\"text\":\"Plugin "+bundle.id+"\"}",PackFormat.Compatibility.COMPATIBLE,0,List.of());
        else{
            final String json;
            try{json=StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(raw)).toString();}
            catch(java.nio.charset.CharacterCodingException invalid){throw new IOException("invalid bundle pack.mcmeta UTF-8: "+bundle.id,invalid);}
            var decoded=PackMetadata.decode(id,json);logs.addAll(decoded.logs());
            if(decoded.metadata().isEmpty()){receipts.add(new BundleReceipt(id,bundle.sha256,inspection.dataHash(),false,false));return;}
            var tree=JsonReader.parseDocument(json);
            if(!(tree instanceof Map<?,?> map))throw new IOException("bundle pack.mcmeta isn't an object");
            fields=map;meta=decoded.metadata().orElseThrow();
        }
        boolean below=fields.get("calcite") instanceof Map<?,?> own&&Boolean.TRUE.equals(own.get("below_world"));
        var descriptor=new PackOrder.Found(id,PackOrder.Source.PLUGIN,meta.features(),below);
        found.add(new Discovered(descriptor,meta,fields,files));
        receipts.add(new BundleReceipt(id,bundle.sha256,inspection.dataHash(),below,true));
    }

    public static int inspectBundlesCli(String[] args){
        if(args.length<3){System.err.println("Usage: --inspect-plugin-datapacks WORLD ID=SHA256=LOCAL_CALCITE ...");return 2;}
        try{
            var bundles=new ArrayList<BundleInput>();
            for(int i=2;i<args.length;i++){
                String[] row=args[i].split("=",3);
                if(row.length!=3)throw new IllegalArgumentException("expected explicit ID=SHA256=LOCAL_CALCITE");
                bundles.add(new BundleInput(row[0],Path.of(row[2]),row[1]));
            }
            // Match native initial selection from vanilla. This is a detached view only.
            var packs=inspectLocalBundles(Path.of(args[1]),Optional.empty(),1,bundles);
            System.out.println("Selected local pack order: "+String.join(",",packs.enabled()));
            for(var receipt:packs.bundleReceipts()){
                System.out.println(receipt.id+" data-sha256="+receipt.dataHash+" present="+receipt.present+" below-world="+receipt.belowWorld);
            }
            for(var line:packs.logs())System.out.println(line.level()+": "+line.message());
            System.out.println("Detached local inspection only; no plugin activated, no world modified.");
            return 0;
        }catch(IOException|IllegalArgumentException invalid){System.err.println("Local bundle data pack refused: "+invalid.getMessage());return 1;}
    }
    public List<BundleReceipt> bundleReceipts(){return bundleReceipts;}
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

    /** Existing selected plain function bodies/tags only. A fault drain
     * cannot infer ordinary stock ownership for a changed registry, terrain,
     * predicate/loot catalogue or filter. No resource is activated here. */
    public boolean stockFunctionFaultSourcesOnly(){
        return filters.stream().allMatch(List::isEmpty)&&overrides.keySet().stream().allMatch(id->
                id.path().startsWith("function/")||id.path().startsWith("tags/function/"));
    }

    /** Whether a resource from a lower stock layer survives every selected pack filter. */
    public boolean includesStock(String namespace, String path) {
        var id = new Id(namespace, path);
        return filters.stream().noneMatch(rules -> PackResourceStacks.matchesFilter(rules, id));
    }

    /** Holder freeze needs only existence in this already captured winner map. */
    boolean hasCapturedResource(String namespace,String path){return overrides.containsKey(new Id(namespace,path));}

    /** The winning resource from world packs, if any. */
    public Optional<byte[]> resource(String namespace, String path) {
        byte[] bytes = overrides.get(new Id(namespace, path));
        return bytes == null ? Optional.empty() : Optional.of(bytes.clone());
    }

    /** Winning world resources immediately or recursively beneath a registry directory. */
    public Map<String, byte[]> resources(String directory, String suffix) {
        String prefix = directory + "/";
        var out = new LinkedHashMap<String, byte[]>();
        // Native first_at_least on the already captured winners. No rewalk
        // of lower pack stacks, and no .mcmeta companion in a listing.
        for(int at=PackResourceStacks.firstAtLeastIds(overrideOrder,prefix),n=overrideOrder.size();at<n;at++){
            var id=overrideOrder.get(at);String key=id.path();
            if(!key.startsWith(prefix))break;
            if(!key.endsWith(suffix)||key.endsWith(".mcmeta"))continue;
            String path=key.substring(prefix.length(),key.length()-suffix.length());
            out.put(id.namespace()+":"+path,overrides.get(id).clone());
        }
        return java.util.Collections.unmodifiableMap(out);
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

    /** Selected recipe headers are usable only against unchanged item identities/tags and
     * unfiltered lower packs. Return no partial catalogue on budget/authority failure. */
    public Optional<List<String>> selectedCookingRecipeNames() {
        if(enabled.isEmpty()||!enabled.getFirst().equals("vanilla")||!bundleReceipts.isEmpty()
                ||filters.stream().anyMatch(rules->!rules.isEmpty())||overrides.keySet().stream()
                .anyMatch(id->id.path().startsWith("tags/item/")))return Optional.empty();
        return selectedNames("recipe/",256,1L<<20);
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
        if(stock.isEmpty())return selectedTagGroup(group).collected();
        var packs = new ArrayList<>(stock);
        packs.addAll(layers);
        String folder = "tags/" + group;
        return RegistryTagDeclarations.collect(folder,
                PackResourceStacks.stacks(packs, folder, ".json"),
                i -> i < stock.size() ? "vanilla" : enabled.get(i - stock.size()));
    }

    /** Decoded selected tag layers in their original pack order. */
    public List<RegistryTags.Fragment> tagFragments(String group) {
        return selectedTagGroup(group).fragments();
    }

    /** The same declarations used for final binding; malformed JSON and
     * valid-but-malformed declarations retain their native distinction. */
    boolean hasTagDeclaration(String group,Id name){
        return selectedTagGroup(group).declares(name);
    }

    private RegistryTagDeclarations.Prepared selectedTagGroup(String group){
        var cached=preparedTags.get(group);
        if(cached!=null)return cached;
        String folder="tags/"+group;
        var stacks=PackResourceStacks.stacks(layers,folder,".json");
        if(stacks.isEmpty())return EMPTY_TAG_GROUP;
        // The prepared graph is an optimization, not a second admission
        // limit. Bound retained groups, source references and raw bytes;
        // a larger capture still performs the exact uncached read.
        long bytes=0;int resources=0;
        for(var stack:stacks)for(var resource:stack.resources()){
            bytes+=resource.reference().length;resources++;
        }
        final long reserveBytes=bytes;final int reserveResources=resources;
        var made=preparedTags.computeIfAbsent(group,g->{
            synchronized(preparedTagBudget){
                if(preparedTagGroups>=PREPARED_TAG_GROUP_LIMIT
                        ||reserveBytes>PREPARED_TAG_BYTES_LIMIT-preparedTagBytes
                        ||reserveResources>PREPARED_TAG_RESOURCE_LIMIT-preparedTagResources)return null;
                preparedTagGroups++;preparedTagBytes+=reserveBytes;preparedTagResources+=reserveResources;
            }
            try{return RegistryTagDeclarations.prepare(folder,stacks,enabled::get);}
            catch(RuntimeException|Error failure){
                synchronized(preparedTagBudget){
                    preparedTagGroups--;preparedTagBytes-=reserveBytes;preparedTagResources-=reserveResources;
                }
                throw failure;
            }
        });
        return made!=null?made:RegistryTagDeclarations.prepare(folder,stacks,enabled::get);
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
        // Native pack discovery reads a complete central directory. A
        // local-header-only stream is not a selected pack: it can appear
        // complete even when the archive has no valid final directory.
        try (var channel = java.nio.channels.FileChannel.open(path, java.nio.file.StandardOpenOption.READ, NOFOLLOW)) {
            var directory = new CapturedPackZip(channel, ENTRY_LIMIT - budget.entries, FILE_LIMIT);
            channel.position(0);
            try (var zip = new ZipInputStream(java.nio.channels.Channels.newInputStream(channel))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    budget.entry();
                    var member = directory.next();
                    CapturedPackZip.require(member != null, "extra local member");
                    String key = entry.getName();
                    CapturedPackZip.require(member.name().equals(key), "local member order/name");
                    if (!entry.isDirectory() && (key.startsWith("/") || key.contains("\\") || key.contains(":")
                            || List.of(key.split("/", -1)).contains("..")))
                        throw new IOException("unsafe datapack archive entry: " + key);
                    // Drain every entry through the existing budget, including
                    // ignored entries, and compare with its central declaration.
                    byte[] bytes = budget.read(zip);
                    member.requireLocal(entry, bytes.length);
                    if (!entry.isDirectory() && (key.equals("pack.mcmeta") || key.contains("data/")))
                        files.put(key, bytes);
                }
                directory.finish();
            }
        }
        return files;
    }
}
