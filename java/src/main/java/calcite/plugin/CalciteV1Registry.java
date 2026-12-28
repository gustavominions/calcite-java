package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.world.GeneratedBlockDeclarations;
import calcite.world.GeneratedStateCodec;
import calcite.world.VanillaWorldRegistries;
import java.util.Optional;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * An owner-thread, append-only registry for ABI data entries. The host supplies the
 * authoritative stock names in runtime ID order. Typed game registries need their own
 * validation and world bindings and are deliberately outside this adapter.
 */
public final class CalciteV1Registry {
    private static final int BAD_ARGUMENT = -1, BAD_HANDLE = -2, WRONG_PHASE = -6;
    private static final int CONFLICT = -12, BUDGET = -15;
    private static final int MAX_DEFINITION = 2 * 1024 * 1024, LOAD_BUDGET = 8 * 1024 * 1024;
    private static final Set<Integer> DATA_REGISTRIES = Set.of(5, 6, 10, 13, 16, 17, 18, 19, 20, 21, 22, 23, 24);
    private final Thread owner = Thread.currentThread();
    private final Map<Integer, List<String>> stock;
    private final Map<Integer, List<Entry>> entries = new HashMap<>();
    private Stage active;
    private boolean frozen,blocksFrozen;
    private BlockSnapshot blockSnapshot;
    private BlockLease blockLease;
    private long blockAuthorizationEpoch;
    private final Set<String> invalidBlockOwners=new HashSet<>();
    private record BlockMode(boolean reload,boolean append,boolean modded){}
    private static final class StockBlocks {
        static final int TYPES=VanillaWorldRegistries.v26_4_1().blockTypeCount();
        static final int STATES=VanillaWorldRegistries.v26_4_1().blockStates().size();
        static final BlockSnapshot EMPTY=new BlockSnapshot(List.of(),GeneratedBlockDeclarations.bind(List.of()),digest("states "+STATES));
    }
    /** Immutable staged declarations, not live world/transport registry publication. */
    public record BlockDescriptor(String name,String plugin,long handle,NbtCodec.CompoundTag definition,
            Optional<NbtCodec.CompoundTag> states,int firstState,int stateCount){
        public BlockDescriptor{Objects.requireNonNull(name);Objects.requireNonNull(plugin);Objects.requireNonNull(definition);Objects.requireNonNull(states);}
    }
    public record BlockSnapshot(List<BlockDescriptor> entries,GeneratedBlockDeclarations.Bound facts,String numberingSha256){
        public BlockSnapshot{entries=List.copyOf(entries);Objects.requireNonNull(facts);Objects.requireNonNull(numberingSha256);}
    }
    public record StateResult(int status,int firstState){}
    private record PendingBlock(BlockDescriptor descriptor,boolean numbered){}
    private record CompiledBlock(int count,long cost){}

    public record Result(int status, long handle) {}
    public record Entry(int registry, String name, long handle, String plugin, byte[] definition) {
        public Entry { definition = definition.clone(); }
        @Override public byte[] definition() { return definition.clone(); }
    }

    /** Stock lists must contain the complete ID space, including any non-minecraft names. */
    public CalciteV1Registry(Map<Integer, List<String>> stock) {
        var copy = new HashMap<Integer, List<String>>();
        for (var table : stock.entrySet()) {
            int registry = table.getKey();
            if (!DATA_REGISTRIES.contains(registry)) throw new IllegalArgumentException("typed registry is unsupported");
            var names = List.copyOf(table.getValue());
            var unique = new java.util.HashSet<String>();
            for (String name : names)
                if (!validId(name) || !unique.add(name)) throw new IllegalArgumentException("invalid stock registry entry");
            copy.put(registry, names);
        }
        this.stock = Map.copyOf(copy);
    }

    /** Fixed built-in data registries whose full ID tables ship with the server. */
    public static CalciteV1Registry builtinData() {
        var tables = new HashMap<Integer, List<String>>();
        for (int registry : List.of(13, 17, 18, 19, 24)) {
            var table = CalciteV1StockRegistries.table(registry);
            if (table != null) tables.put(registry, table.names());
        }
        return new CalciteV1Registry(tables);
    }

    public Stage begin(String plugin) {
        checkOwner();
        if(frozen||active!=null||blockLease!=null)throw new IllegalStateException("registry is frozen or already lent");
        if (plugin == null || !plugin.matches("[a-z][a-z0-9_-]{0,63}")
                || plugin.equals("minecraft") || plugin.equals("calcite"))
            throw new IllegalArgumentException("invalid plugin namespace");
        active = new Stage(plugin);
        return active;
    }

    /** Explicit trusted local metadata stage; no capability or ABI feature is
     * advertised, and neither register(0) nor blockStates enters this path. */
    Stage beginTrustedBlocks(CalciteV1LoaderPreview.Descriptor descriptor,CalciteV1ManifestOrder.Manifest manifest,
            CalciteV1LoaderPreview.Target target,CalciteV1LoaderPreview.OperatorPolicy policy,long granted,boolean reload,boolean append){
        checkOwner();
        if(active!=null||blockLease!=null||reload!=blocksFrozen||append&&!reload)throw new IllegalStateException("block declaration phase is not available");
        String id=descriptor.id();
        long registries=1L<<CalciteV1Catalog.CAPABILITIES.get("registries"),modded=1L<<CalciteV1Catalog.CAPABILITIES.get("modded_clients");
        if(!id.equals(manifest.id())||!policy.trusted().contains(id)||!explicitGrant(descriptor,policy,"registries")||(granted&registries)==0
                ||!(CalciteV1LoaderPreview.inspect(descriptor,target,policy) instanceof CalciteV1LoaderPreview.Report))
            throw new IllegalArgumentException("trusted block declaration owner or grant does not match manifest");
        active=new Stage(id,new BlockMode(reload,append,(granted&modded)!=0&&explicitGrant(descriptor,policy,"modded_clients")));
        return active;
    }
    private static boolean explicitGrant(CalciteV1LoaderPreview.Descriptor descriptor,CalciteV1LoaderPreview.OperatorPolicy policy,String capability){
        var rule=policy.rules().get(descriptor.id());
        return descriptor.requested().contains(capability)&&rule!=null&&rule.grant().contains(capability)&&!rule.deny().contains(capability);
    }
    void freezeBlockDescriptors(){checkOwner();if(active!=null||blockLease!=null)throw new IllegalStateException("registry is lent");blocksFrozen=true;}
    public BlockSnapshot stagedBlockSnapshot(){checkOwner();return blockSnapshot==null?StockBlocks.EMPTY:blockSnapshot;}
    /** A one-shot exact frozen generation, issued only by this trusted owner.
     * The saved-world owner must claim it before any physical state admission. */
    public static final class BlockEpoch {
        private final CalciteV1Registry registry;
        private final BlockSnapshot snapshot;
        private final long authorization;
        private boolean used;
        private BlockEpoch(CalciteV1Registry registry){this.registry=registry;snapshot=registry.stagedBlockSnapshot();authorization=registry.blockAuthorizationEpoch;}
        public BlockLease claim(){
            registry.checkOwner();
            if(used||registry.active!=null||registry.blockLease!=null||!registry.blocksFrozen
                    ||registry.stagedBlockSnapshot()!=snapshot||registry.blockAuthorizationEpoch!=authorization
                    ||!registry.invalidBlockOwners.isEmpty())throw new IllegalStateException("stale or occupied frozen block epoch");
            used=true;return registry.blockLease=new BlockLease(registry,snapshot,authorization);
        }
    }
    public static final class BlockLease implements AutoCloseable {
        private final CalciteV1Registry registry;
        private final BlockSnapshot snapshot;
        private final long authorization;
        private boolean closed;
        private BlockLease(CalciteV1Registry registry,BlockSnapshot snapshot,long authorization){this.registry=registry;this.snapshot=snapshot;this.authorization=authorization;}
        public BlockSnapshot snapshot(){
            registry.checkOwner();
            if(closed||registry.blockLease!=this||registry.stagedBlockSnapshot()!=snapshot
                    ||registry.blockAuthorizationEpoch!=authorization)throw new IllegalStateException("declared block epoch retired or revoked");
            return snapshot;
        }
        @Override public void close(){registry.checkOwner();if(closed)return;closed=true;if(registry.blockLease==this)registry.blockLease=null;}
    }
    BlockEpoch frozenBlockEpoch(){
        checkOwner();if(!blocksFrozen||active!=null||blockLease!=null||!invalidBlockOwners.isEmpty()||stagedBlockSnapshot().entries().isEmpty())
            throw new IllegalStateException("no available authorized frozen block epoch");
        return new BlockEpoch(this);
    }
    void invalidateBlockOwner(String plugin){
        checkOwner();
        if(blockSnapshot!=null&&blockSnapshot.entries().stream().anyMatch(e->e.plugin().equals(plugin))&&invalidBlockOwners.add(plugin))
            blockAuthorizationEpoch=Math.incrementExact(blockAuthorizationEpoch);
    }
    void requireUnclaimedBlockEpoch(){checkOwner();if(blockLease!=null)throw new IllegalStateException("physical declared-block owner must close first");}
    public void freeze() {
        checkOwner();
        if(active!=null||blockLease!=null)throw new IllegalStateException("registry is lent");
        frozen=true;blocksFrozen=true;
    }

    public List<Entry> entries(int registry) {
        checkOwner();
        return List.copyOf(entries.getOrDefault(registry, List.of()));
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("registry owner changed");
    }

    private static final class BlockBudget extends RuntimeException {}
    private static NbtCodec.CompoundTag blockDefinition(byte[] bytes)throws IOException{
        if(bytes.length>MAX_DEFINITION)throw new IllegalArgumentException("definition length");
        if(bytes.length==0)return new NbtCodec.CompoundTag(Map.of());
        var reader=new PacketReader(bytes);var tag=NbtCodec.readNetwork(reader,new NbtCodec.Limits(128,65_536,MAX_DEFINITION,1_048_576));
        reader.finish();if(!(tag instanceof NbtCodec.CompoundTag compound))throw new IllegalArgumentException("block definition isn't compound");return compound;
    }
    private static NbtCodec.CompoundTag effectiveDefinition(NbtCodec.CompoundTag base,Optional<NbtCodec.CompoundTag> states){
        var fields=new LinkedHashMap<>(base.children());
        if(states.isPresent()){
            for(String key:List.of("properties","default","states")){
                fields.remove(key);var value=states.orElseThrow().children().get(key);if(value!=null)fields.put(key,value);
            }
        }else if(!fields.containsKey("properties")){
            // Native number_last_block discards transforms specified for
            // states the plugin never numbered. The declaration is retained.
            for(String key:List.of("turned","left_right","front_back")){
                var value=fields.get(key);
                if(value instanceof NbtCodec.ListTag list&&list.elements().size()!=1
                        ||value instanceof NbtCodec.IntArrayTag array&&array.value().length!=1)fields.remove(key);
            }
        }
        return new NbtCodec.CompoundTag(fields);
    }
    private static CompiledBlock compileDescriptor(String name,NbtCodec.CompoundTag base,Optional<NbtCodec.CompoundTag> states,int bytes,long remaining,boolean modded){
        var effective=effectiveDefinition(base,states);var schema=GeneratedStateCodec.Schema.fromDefinition(name,effective);
        long count=1;
        for(var options:schema.properties().values()){
            if(options.isEmpty()||options.size()>65536/count)throw new IllegalArgumentException("block state count");
            count*=options.size();
        }
        var fields=effective.children();long nested=0;int overrides=0;
        try{
            for(String key:List.of("collision","support"))if(fields.containsKey(key))nested+=NbtCodec.writeNetwork(fields.get(key)).length;
            if(fields.get("states") instanceof NbtCodec.ListTag list){
                overrides=list.elements().size();
                for(var value:list.elements())if(value instanceof NbtCodec.CompoundTag row)
                    for(String key:List.of("collision","support"))if(row.children().containsKey(key))nested+=NbtCodec.writeNetwork(row.children().get(key)).length;
            }
        }catch(IOException malformed){throw new IllegalArgumentException("invalid nested state facts",malformed);}
        // Conservative Java retained-facts loan; bounds before expansion,
        // including worst-case copied geometry and override matching work.
        long cost=2560L+2L*name.length()+4L*bytes+Math.max(4,count)*(512L+4L*nested+16L*overrides);
        if(cost>remaining)throw new BlockBudget();
        var facts=GeneratedBlockDeclarations.bind(List.of(new GeneratedBlockDeclarations.Definition(name,effective)));
        if(!modded&&!passiveStockRepresentation(fields,facts,name))throw new IllegalArgumentException("unproven stock-client block facts require explicit modded_clients staging grant");
        return new CompiledBlock((int)count,cost);
    }
    /** Only fixed passive stone is independently proven compatible here;
     * richer client prediction checks are not substituted by a declaration. */
    private static boolean passiveStockRepresentation(Map<String,NbtCodec.Tag> fields,GeneratedBlockDeclarations.Bound facts,String name){
        if(fields.containsKey("template")&&(!(fields.get("template") instanceof NbtCodec.StringTag v)
                ||!v.value().equals("stone")&&!v.value().equals("minecraft:stone")))return false;
        if(changesClientFacts(fields)||(facts.callbacks().getOrDefault(name,0)&8)!=0)return false;
        if(fields.get("states") instanceof NbtCodec.ListTag list)for(var value:list.elements())
            if(value instanceof NbtCodec.CompoundTag row&&changesClientFacts(row.children()))return false;
        return facts.templates().equals(facts.shownStates());
    }
    private static boolean changesClientFacts(Map<String,NbtCodec.Tag> fields){
        return fields.containsKey("collision")||fields.containsKey("light")||fields.containsKey("opacity")
                ||fields.containsKey("fluid")||fields.containsKey("replaceable");
    }
    private static String digest(String input){
        try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    private static boolean validId(String name) {
        return name != null && name.length() <= 32767 && name.matches("[a-z0-9_.-]+:[a-z0-9_/.-]+");
    }

    /** Load-local changes become visible to later plugins only after finish(true). */
    public final class Stage implements AutoCloseable {
        private final String plugin;
        private final Map<Integer, List<Entry>> pending = new HashMap<>();
        private int remaining = LOAD_BUDGET;
        private final BlockMode blockMode;
        private final List<PendingBlock> pendingBlocks=new ArrayList<>();
        private final Set<Long> redeclaredBlocks=new HashSet<>(),redeclaredStates=new HashSet<>();
        private Stage(String plugin){this(plugin,null);}
        private Stage(String plugin,BlockMode mode){this.plugin=plugin;blockMode=mode;}

        /** Native BLOCK registry registration, callable only through this
         * explicit owner stage. The guest ABI register() remains unsupported. */
        Result registerBlockDescriptor(String name,byte[] definition){
            checkOwner();
            if(active!=this||blockMode==null)return new Result(WRONG_PHASE,0);
            if(name==null||definition==null)return new Result(BAD_ARGUMENT,0);
            String full=name.indexOf(':')<0?plugin+":"+name:name;
            if(!validId(full)||!full.startsWith(plugin+":")||VanillaWorldRegistries.v26_4_1().blockTypeId(full)>=0)
                return new Result(BAD_ARGUMENT,0);
            NbtCodec.CompoundTag tag;
            try{tag=blockDefinition(definition);}catch(IOException|IllegalArgumentException invalid){return new Result(BAD_ARGUMENT,0);}
            var before=stagedBlockSnapshot().entries();
            for(var old:before)if(old.name().equals(full)){
                if(!blockMode.reload()||!old.plugin().equals(plugin)||!old.definition().equals(tag)||!redeclaredBlocks.add(old.handle()))
                    return new Result(blockMode.reload()?WRONG_PHASE:CONFLICT,0);
                return new Result(0,old.handle());
            }
            if(blockMode.reload()&&!blockMode.append())return new Result(WRONG_PHASE,0);
            for(var old:pendingBlocks)if(old.descriptor().name().equals(full))return new Result(CONFLICT,0);
            boolean numbered=tag.children().containsKey("properties");
            CompiledBlock compiled;
            try{compiled=compileDescriptor(full,tag,Optional.empty(),definition.length,remaining,blockMode.modded());}
            catch(BlockBudget exhausted){return new Result(BUDGET,0);}
            catch(IllegalArgumentException|UnsupportedOperationException invalid){return new Result(BAD_ARGUMENT,0);}
            int first=before.isEmpty()?StockBlocks.STATES:Math.addExact(before.getLast().firstState(),before.getLast().stateCount());
            if(!pendingBlocks.isEmpty()){
                var previous=pendingBlocks.getLast();var d=previous.descriptor();
                first=Math.addExact(d.firstState(),d.stateCount());
                if(!previous.numbered())pendingBlocks.set(pendingBlocks.size()-1,new PendingBlock(d,true));
            }
            long index=(long)StockBlocks.TYPES+before.size()+pendingBlocks.size();
            if(index>0xffff_ffffL)return new Result(BUDGET,0);
            long handle=CalciteV1.Handle.make(6,index,1).raw(); // registry BLOCK=0, generation=registry+1
            pendingBlocks.add(new PendingBlock(new BlockDescriptor(full,plugin,handle,tag,Optional.empty(),first,compiled.count()),numbered));
            remaining-=(int)compiled.cost();return new Result(0,handle);
        }
        /** Native separate states declaration: only the last new unnumbered
         * block, or the exact same existing descriptor during owner's reload. */
        StateResult numberBlockDescriptor(long raw,byte[] properties){
            checkOwner();
            if(active!=this||blockMode==null)return new StateResult(WRONG_PHASE,0);
            var h=new CalciteV1.Handle(raw);
            long index=h.index()-StockBlocks.TYPES;
            var before=stagedBlockSnapshot().entries();
            if(!h.isKind(6)||h.generation()!=1||index<0||index>=before.size()+pendingBlocks.size())return new StateResult(BAD_HANDLE,0);
            if(properties==null)return new StateResult(BAD_ARGUMENT,0);
            NbtCodec.CompoundTag tag;
            try{tag=blockDefinition(properties);}catch(IOException|IllegalArgumentException invalid){return new StateResult(BAD_ARGUMENT,0);}
            if(index<before.size()){
                var old=before.get((int)index);
                if(!blockMode.reload()||!old.plugin().equals(plugin)||!redeclaredBlocks.contains(raw)
                        ||old.states().isEmpty()||!old.states().orElseThrow().equals(tag)||!redeclaredStates.add(raw))
                    return new StateResult(WRONG_PHASE,0);
                return new StateResult(0,old.firstState());
            }
            int at=(int)(index-before.size());var pending=pendingBlocks.get(at);var old=pending.descriptor();
            if(at!=pendingBlocks.size()-1||pending.numbered())return new StateResult(WRONG_PHASE,0);
            CompiledBlock compiled;
            try{compiled=compileDescriptor(old.name(),old.definition(),Optional.of(tag),properties.length,remaining,blockMode.modded());}
            catch(BlockBudget exhausted){return new StateResult(BUDGET,0);}
            catch(IllegalArgumentException|UnsupportedOperationException invalid){return new StateResult(BAD_ARGUMENT,0);}
            var next=new BlockDescriptor(old.name(),plugin,raw,old.definition(),Optional.of(tag),old.firstState(),compiled.count());
            pendingBlocks.set(at,new PendingBlock(next,true));remaining-=(int)compiled.cost();return new StateResult(0,next.firstState());
        }
        private void commitBlocks(){
            var before=stagedBlockSnapshot();
            if(blockMode.reload())for(var old:before.entries())if(old.plugin().equals(plugin)){
                if(!redeclaredBlocks.contains(old.handle())||old.states().isPresent()&&!redeclaredStates.contains(old.handle()))
                    throw new IllegalStateException("incomplete block redeclaration: "+old.name());
            }
            if(pendingBlocks.isEmpty())return; // exact reload preserves the entire frozen snapshot
            var entries=new ArrayList<>(before.entries());
            for(var row:pendingBlocks)entries.add(row.descriptor());
            // Compile the complete generation exactly once, after the stage's
            // semantic guards; only this single immutable receipt is published.
            var facts=GeneratedBlockDeclarations.bind(entries.stream().map(d->new GeneratedBlockDeclarations.Definition(d.name(),effectiveDefinition(d.definition(),d.states()))).toList());
            var codec=facts.registry().stateCodec();var lines=new ArrayList<String>();lines.add("states "+codec.size());
            for(int i=0;i<entries.size();i++){
                var row=entries.get(i);int type=StockBlocks.TYPES+i;
                if(codec.blockType(row.name())!=type||codec.firstState(type)!=row.firstState()||codec.stateCount(type)!=row.stateCount())
                    throw new IllegalStateException("staged block ID or state order changed");
                var schema=GeneratedStateCodec.Schema.fromDefinition(row.name(),effectiveDefinition(row.definition(),row.states()));
                String text=schema.properties().entrySet().stream().map(e->e.getKey()+"="+String.join(",",e.getValue())).collect(java.util.stream.Collectors.joining(";"));
                lines.add(row.name()+" ["+text+"] "+(codec.defaultState(type)-row.firstState()));
            }
            blockSnapshot=new BlockSnapshot(entries,facts,digest(String.join("\n",lines)));
        }

        public Result register(int registry, String name, byte[] definition) {
            checkOwner();
            if (active != this || frozen || blockMode!=null) return new Result(WRONG_PHASE, 0);
            if (!DATA_REGISTRIES.contains(registry) || !stock.containsKey(registry))
                return new Result(CalciteV1.UNSUPPORTED, 0);
            if (name == null || definition == null) return new Result(BAD_ARGUMENT, 0);
            String full = name.indexOf(':') < 0 ? plugin + ":" + name : name;
            if (!validId(full) || !full.startsWith(plugin + ":")) return new Result(BAD_ARGUMENT, 0);
            if (stock.get(registry).contains(full)) return new Result(BAD_ARGUMENT, 0);
            if (resolve(registry, full) != null) return new Result(CONFLICT, 0);
            if (definition.length > MAX_DEFINITION) return new Result(BAD_ARGUMENT, 0);
            byte[] canonical = definition;
            try {
                if (definition.length == 0) canonical = NbtCodec.writeNetwork(new NbtCodec.CompoundTag(Map.of()));
                var reader = new PacketReader(canonical);
                var tag = NbtCodec.readNetwork(reader, new NbtCodec.Limits(128, 65_536, MAX_DEFINITION, 1_048_576));
                reader.finish();
                if (!(tag instanceof NbtCodec.CompoundTag)) return new Result(BAD_ARGUMENT, 0);
            } catch (IOException invalid) { return new Result(BAD_ARGUMENT, 0); }
            long cost = 2560L + 2L * full.length() + 4L * canonical.length;
            if (cost > remaining) return new Result(BUDGET, 0);
            var staged = pending.computeIfAbsent(registry, ignored -> new ArrayList<>());
            long index = (long) stock.get(registry).size() + entries.getOrDefault(registry, List.of()).size() + staged.size();
            if (index > 0xffff_ffffL) return new Result(BUDGET, 0);
            long handle = CalciteV1.Handle.make(6, index, registry + 1).raw();
            staged.add(new Entry(registry, full, handle, plugin, canonical));
            remaining -= (int) cost;
            return new Result(0, handle);
        }

        /** Resolves only custom entries. A null result leaves stock lookup to the host. */
        public Long resolve(int registry, String name) {
            checkOwner();
            if (name == null) return null;
            String full = name.indexOf(':') < 0 ? "minecraft:" + name : name;
            if (active == this) for (var e : pending.getOrDefault(registry, List.of()))
                if (e.name().equals(full)) return e.handle();
            for (var e : entries.getOrDefault(registry, List.of())) if (e.name().equals(full)) return e.handle();
            return null;
        }

        /** Returns a custom name, or null for an unknown or stock handle. */
        public String name(long raw) {
            checkOwner();
            var handle = new CalciteV1.Handle(raw);
            int registry = handle.generation() - 1;
            if (!handle.isKind(6) || !stock.containsKey(registry)) return null;
            long offset = handle.index() - stock.get(registry).size();
            var committed = entries.getOrDefault(registry, List.of());
            if (offset < 0) return null;
            if (offset < committed.size()) return committed.get((int) offset).name();
            offset -= committed.size();
            var staged = active == this ? pending.getOrDefault(registry, List.of()) : List.<Entry>of();
            return offset < staged.size() ? staged.get((int) offset).name() : null;
        }

        /** Block state numbering requires the typed block registry. */
        public int blockStates(long block, byte[] properties) { checkOwner(); return CalciteV1.UNSUPPORTED; }

        public void finish(boolean success) {
            checkOwner();
            if (active != this) throw new IllegalStateException("registry stage expired");
            try{
                if(blockMode!=null){if(success)commitBlocks();}
                else if(success)for(var row:pending.entrySet())entries.computeIfAbsent(row.getKey(),ignored->new ArrayList<>()).addAll(row.getValue());
            }finally{pending.clear();pendingBlocks.clear();redeclaredBlocks.clear();redeclaredStates.clear();active=null;}
        }

        @Override public void close() { checkOwner(); if (active == this) finish(false); }
    }
}
