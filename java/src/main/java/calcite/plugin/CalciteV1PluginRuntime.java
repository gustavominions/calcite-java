package calcite.plugin;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.LongFunction;

/**
 * Owner-thread lifecycle for admitted calcite_v1 modules. A backend must implement the
 * native or Wasm export calls and bind its imports to the supplied invocation core.
 * The factory is trusted host code and is opened only after metadata checks succeed.
 */
public final class CalciteV1PluginRuntime implements AutoCloseable, CalciteV1LiveEvents.Backend {
    public interface Module extends AutoCloseable {
        int abiVersion() throws Exception;
        /** Minimum ABI minor of imports actually selected from a validated guest module.
         * Trusted native adapters retain their existing default; this is not the SDK marker. */
        default int requiredImportMinor(){return 0;}
        /** Explicit trusted local, bounded stock-menu profile, not a full higher ABI. */
        default boolean stockMenuProfile(){return false;}
        default String stockMenuOwnerId(){return null;}
        default long stockMenuRequestedGrants(){return 0;}
        default boolean stockWorldStateProfile(){return false;}
        default String stockWorldStateOwnerId(){return null;}
        default long stockWorldStateRequestedGrants(){return 0;}
        /** Bind the native host table when applicable. Wasm backends can use the default. */
        default boolean bind() throws Exception { return true; }
        /** Trusted host backend requests diagnostic CPU samples, never a guest grant or budget change. */
        default boolean measureCallThreadCpu(){return false;}
        /** Explicit trusted raw-wall cohort tick budget profile, never a guest feature/grant. */
        default boolean rawTickBudget(){return false;}
        int onLoad(CalciteV1.ContextToken token, CalciteV1Core core) throws Exception;
        int onCall(CalciteV1.ContextToken token, int kind, long target, int inputLength,
                   CalciteV1Core core) throws Exception;
        default int onUnload(CalciteV1.ContextToken token, CalciteV1Core core) throws Exception { return 0; }
        @Override void close() throws Exception;
    }

    @FunctionalInterface
    public interface Factory { Module open() throws Exception; }

    /** Operator-supplied immutable, already validated local menu module. No path or guest reload API. */
    public interface StockMenuFactory extends Factory {
        String ownerId();
        long requestedGrants();
        String version();
    }

    /** Parsed and validated metadata and an operator-controlled backend factory. */
    public record Candidate(CalciteV1LoaderPreview.Descriptor descriptor,
                            CalciteV1ManifestOrder.Manifest manifest, Factory factory) {
        public Candidate {
            Objects.requireNonNull(descriptor);
            Objects.requireNonNull(manifest);
            Objects.requireNonNull(factory);
            if (!descriptor.id().equals(manifest.id())) throw new IllegalArgumentException("inconsistent plugin ID");
        }
    }

    public record LoadedInfo(String id, boolean enabled, long granted, long features) {}
    public record LoadReport(List<LoadedInfo> loaded, Map<String, String> rejected) {
        public LoadReport { loaded = List.copyOf(loaded); rejected = Map.copyOf(rejected); }
    }

    private static final class Plugin {
        final Candidate candidate;
        final Module module;
        final ArrayDeque<Long> faults = new ArrayDeque<>();
        final long features;
        final boolean measureCallThreadCpu;
        long granted;
        byte[] targets = new byte[0];
        CalciteV1EventRegistration.Plan events;
        CalciteV1Registry.Stage registry;
        boolean enabled = true;

        Plugin(Candidate candidate, Module module, long granted, long features) {
            this.candidate = candidate;
            this.module = module;
            this.granted = granted;
            this.features = features;
            this.measureCallThreadCpu=module.measureCallThreadCpu();
        }
        String id() { return candidate.descriptor().id(); }
    }

    private final Thread owner = Thread.currentThread();
    private final Map<String, Plugin> plugins = new LinkedHashMap<>();
    private final CalciteV1DataService data;
    private final CalciteV1PermissionService permissions;
    private final CalciteV1GlobalTaskService tasks;
    private final CalciteV1Registry registries = CalciteV1Registry.builtinData();
    private CalciteV1CustomEvents.Snapshot customEvents = CalciteV1CustomEvents.Snapshot.empty();
    private final CalciteV1LoaderPreview.Target target;
    private final CalciteV1LoaderPreview.OperatorPolicy policy;
    private final Consumer<String> log;
    private final long faultWindow;
    private final int faultLimit;
    private long serial;
    private long nextSubscription;
    private long tick = -1;
    private boolean calling;
    private boolean closed;

    public CalciteV1PluginRuntime(Path dataRoot, CalciteV1DataService.Owners owners,
            LongFunction<CalciteV1PermissionService.Subject> players,
            CalciteV1PermissionService.Provider provider, CalciteV1LoaderPreview.Target target,
            CalciteV1LoaderPreview.OperatorPolicy policy, int taskLimit, int faultLimit,
            Duration faultWindow, Consumer<String> log) throws IOException {
        this.target = Objects.requireNonNull(target);
        this.policy = Objects.requireNonNull(policy);
        this.log = Objects.requireNonNull(log);
        this.faultWindow = Objects.requireNonNull(faultWindow).toNanos();
        if (faultLimit < 1 || this.faultWindow <= 0) throw new IllegalArgumentException("invalid fault policy");
        this.faultLimit = faultLimit;
        data = new CalciteV1DataService(dataRoot, owners);
        permissions = new CalciteV1PermissionService(players, provider);
        tasks = new CalciteV1GlobalTaskService(taskLimit);
    }

    /** Load one candidate after its required dependencies have been admitted. */
    public LoadedInfo load(Candidate candidate) throws IOException {
        idle();
        String id = candidate.descriptor().id();
        if (plugins.containsKey(id)) throw new IOException("duplicate plugin: " + id);
        for (var dep : candidate.manifest().dependencies()) {
            Plugin p = plugins.get(dep.id());
            if (!dep.soft() && (p == null || !p.enabled || !dep.requirement().matches(p.candidate.manifest().version())))
                throw new IOException("missing or incompatible dependency: " + dep.id());
        }
        var result = CalciteV1LoaderPreview.inspect(candidate.descriptor(), target, policy);
        if (result instanceof CalciteV1LoaderPreview.Refused refused)
            throw new IOException("plugin " + id + " refused: " + refused.reason());
        var report = (CalciteV1LoaderPreview.Report) result;
        Module module = null;
        boolean accepted = false;
        try {
            module = Objects.requireNonNull(candidate.factory().open());
            int abi = module.abiVersion();
            if ((abi >>> 16) != target.abiMajor()) throw new IOException("plugin ABI major mismatch: " + id);
            int requiredMinor=module.requiredImportMinor();
            if(requiredMinor<0||requiredMinor>CalciteV1Catalog.ABI_MINOR)
                throw new IOException("plugin imports require unsupported host ABI: "+id);
            if(candidate.descriptor().abiMinor()<requiredMinor)
                throw new IOException("plugin imports require ABI "+target.abiMajor()+"."+requiredMinor
                        +"; manifest declares "+candidate.descriptor().abiMajor()+"."+candidate.descriptor().abiMinor()+": "+id);
            if (!module.bind()) throw new IOException("plugin bind failed: " + id);
            Plugin p = new Plugin(candidate, module, report.predictedCapMask(), report.predictedFeatures());
            var invocation = invocation(p, CalciteV1.Scope.GLOBAL, true);
            var stage = new CalciteV1EventRegistration.Stage(id,
                    new CalciteV1EventRegistration.Binding(nextSubscription, customEvents.liveOwners()));
            var definitions = new CalciteV1CustomEvents.Stage(id, customEvents.forReload(id));
            try (var registry = registries.begin(id)) {
                p.registry = registry;
                var answer = execute(p, invocation, new byte[0], stage, null, definitions,
                        (token, core) -> moduleLoad(p, token, core));
                if (answer.status < 0) throw new IOException("plugin on_load failed: " + id, answer.failure);
                registry.finish(true);
                customEvents = definitions.snapshot();
                p.targets = answer.output;
                p.events = stage.plan();
                nextSubscription = p.events.nextSubscription();
            }
            plugins.put(id, p);
            accepted = true;
            return info(p);
        } catch (Exception | LinkageError | AssertionError failure) {
            if (failure instanceof IOException io) throw io;
            throw new IOException("could not load plugin " + id, failure);
        } finally {
            if (!accepted && module != null) closeModule(id, module);
        }
    }

    /** Explicit local operator metadata; never taken from a guest invocation. */
    record TrustedBlockRequest(String name,byte[] definition,Optional<byte[]> states){
        TrustedBlockRequest{Objects.requireNonNull(name);definition=definition.clone();states=states.map(byte[]::clone);}
        @Override public byte[] definition(){return definition.clone();}
        @Override public Optional<byte[]> states(){return states.map(byte[]::clone);}
    }
    /** Use the active registry owner and the ALREADY admitted module's
     * actual manifest and grant. This prepares a frozen descriptor generation
     * for the eventual storage/remapping owner, not a live custom registry. */
    CalciteV1Registry.BlockSnapshot stageTrustedBlockDescriptors(String id,List<TrustedBlockRequest> requests,
            boolean reload,boolean append)throws IOException{
        idle();var p=plugins.get(id);
        long capability=1L<<CalciteV1Catalog.CAPABILITIES.get("registries");
        if(p==null||!p.enabled||(p.granted&capability)==0)throw new IOException("no admitted trusted registry owner: "+id);
        try(var stage=registries.beginTrustedBlocks(p.candidate.descriptor(),p.candidate.manifest(),target,policy,p.granted,reload,append)){
            for(var request:List.copyOf(requests)){
                var entry=stage.registerBlockDescriptor(request.name(),request.definition());
                if(entry.status()!=CalciteV1.OK)throw new IOException("block descriptor refused: "+request.name()+" ("+entry.status()+")");
                if(request.states().isPresent()){
                    var states=stage.numberBlockDescriptor(entry.handle(),request.states().orElseThrow());
                    if(states.status()!=CalciteV1.OK)throw new IOException("block state descriptor refused: "+request.name()+" ("+states.status()+")");
                }
            }
            stage.finish(true);
            return registries.stagedBlockSnapshot();
        }catch(IllegalArgumentException|IllegalStateException refused){throw new IOException("trusted block descriptor transaction refused: "+id,refused);}
    }
    void freezeTrustedBlockDescriptors(){idle();registries.freezeBlockDescriptors();}
    CalciteV1Registry.BlockSnapshot trustedBlockSnapshot(){idle();return registries.stagedBlockSnapshot();}
    CalciteV1Registry.BlockEpoch trustedBlockEpoch(){idle();return registries.frozenBlockEpoch();}

    /** Order candidates by their declared dependencies and isolate each failed load. */
    public LoadReport loadAll(List<Candidate> candidates) {
        idle();
        var rejected = new LinkedHashMap<String, String>();
        var unique = new java.util.TreeMap<String, Candidate>();
        var duplicates = new java.util.HashSet<String>();
        for (var candidate : List.copyOf(candidates)) {
            String id = candidate.descriptor().id();
            if (plugins.containsKey(id)) rejected.put(id, "already loaded");
            else if (unique.putIfAbsent(id, candidate) != null) duplicates.add(id);
        }
        for (String id : duplicates) {
            unique.remove(id);
            rejected.put(id, "duplicate plugin ID");
        }
        var rows = new ArrayList<CalciteV1ManifestOrder.Manifest>();
        for (var plugin : plugins.values()) rows.add(plugin.candidate.manifest());
        int existing = rows.size();
        var pending = new ArrayList<>(unique.values());
        for (var candidate : pending) rows.add(candidate.manifest());
        var ordering = CalciteV1ManifestOrder.order(rows);
        for (var failure : ordering.failed()) {
            if (failure.index() >= existing)
                rejected.put(rows.get(failure.index()).id(), failure.problem().toString());
        }
        var loaded = new ArrayList<LoadedInfo>();
        for (int index : ordering.order()) {
            if (index < existing) continue;
            var candidate = pending.get(index - existing);
            try { loaded.add(load(candidate)); }
            catch (IOException failure) {
                rejected.put(candidate.descriptor().id(), Objects.toString(failure.getMessage(), "load failed"));
            }
        }
        return new LoadReport(loaded, rejected);
    }

    private static int moduleLoad(Plugin p, CalciteV1.ContextToken token, CalciteV1Core core) throws Exception {
        return p.module.onLoad(token, core);
    }

    /** The caller supplies the original call kind and target. */
    public int call(String id, CalciteV1.Scope scope, int kind, long target, byte[] input) {
        idle();
        Plugin p = plugins.get(id);
        if (p == null || !p.enabled) return CalciteV1.STALE_CONTEXT;
        return call(p, scope, kind, target, input, null).status;
    }

    private record Execution(int status, byte[] output, Throwable failure) {}
    @FunctionalInterface
    private interface Entry { int run(CalciteV1.ContextToken token, CalciteV1Core core) throws Exception; }

    private Execution call(Plugin p, CalciteV1.Scope scope, int kind, long target, byte[] input,
                           CalciteV1Core.EventState event) {
        var invocation = invocation(p, scope, false);
        byte[] wire = event == null ? input : event.input();
        var result = execute(p, invocation, wire, null, event,
                (token, core) -> p.module.onCall(token, kind, target, wire.length, core));
        // RPC negative statuses are replies and do not fault their owner.
        if (result.status < 0 && (kind != 10 || result.failure != null)) fault(p, result);
        return result;
    }

    private Execution execute(Plugin p, CalciteV1.Invocation invocation, byte[] input,
                              CalciteV1EventRegistration.Stage registration, CalciteV1Core.EventState event,
                              Entry entry) {
        return execute(p, invocation, input, registration, event, new CalciteV1CustomEvents.Stage(p.id(), customEvents), entry);
    }

    private Execution execute(Plugin p, CalciteV1.Invocation invocation, byte[] input,
                              CalciteV1EventRegistration.Stage registration, CalciteV1Core.EventState event,
                              CalciteV1CustomEvents.Stage definitions, Entry entry) {
        long beganNanos=System.nanoTime();
        long cpuBegan=p.measureCallThreadCpu?CalciteV1Core.currentThreadCpuNanos():-1;
        calling = true;
        try (var permissionLoan = permissions.begin(invocation, p.id());
             var taskLoan = tasks.begin(invocation, p.id(), Math.max(0, tick), input);
             var dataLoan = data.begin(invocation, p.id(), input);
             var core = CalciteV1Core.serviceLoan(invocation, p.id(), input, p.targets, registration,
                     permissionLoan.records(), dataLoan.records(), taskLoan.records(),
                     null, null, null, false, event)) {
            core.bindManagedCallStart(beganNanos,cpuBegan);
            if (p.registry != null) core.bindRegistry(p.registry);
            core.bindCustomEvents(definitions, null);
            int status = entry.run(invocation.token(), core);
            byte[] output = core.output();
            if (status >= 0) {
                // Data quota validation can fail. Publish it before the other staged effects.
                dataLoan.finish(true);
                permissionLoan.finish(true);
                taskLoan.finish(true);
            }
            return new Execution(status, output, null);
        } catch (Exception | LinkageError | AssertionError failure) {
            return new Execution(-19, new byte[0], failure);
        } finally {
            calling = false;
        }
    }

    private CalciteV1.Invocation invocation(Plugin p, CalciteV1.Scope scope, boolean load) {
        long n = serial++;
        if (n >= 0xff_ffffL * 0xffff_ffffL) throw new IllegalStateException("context sequence exhausted");
        int generation = (int)(n % 0xff_ffffL) + 1;
        long slot = n / 0xff_ffffL + 1;
        var token = CalciteV1.ContextToken.make(scope, load, generation, slot);
        return new CalciteV1.Invocation(token, p.granted, p.features);
    }

    @Override
    public CalciteV1LiveEvents.Return invoke(CalciteV1EventRegistration.Route route, CalciteV1.Scope scope,
                                             byte[] input, CalciteV1Core.EventState event) {
        idle();
        Plugin p = plugins.get(route.plugin());
        if (p == null || !p.enabled) return new CalciteV1LiveEvents.Return(CalciteV1LiveEvents.End.SKIPPED, 0);
        Execution result = call(p, scope, 0, route.target(), input, event);
        var end = result.status >= 0 ? CalciteV1LiveEvents.End.RETURNED
                : p.enabled ? CalciteV1LiveEvents.End.FAULT : CalciteV1LiveEvents.End.FAULT_DISABLED;
        return new CalciteV1LiveEvents.Return(end, result.status);
    }

    /** Run global tasks after the host has published the tick. No catch-up burst is generated. */
    public void runGlobalTasks(long now) {
        idle();
        if (now < 0 || now <= tick) throw new IllegalArgumentException("tick must increase");
        tick = now;
        for (long id : tasks.ready(now)) {
            var firing = tasks.takeDue(now, id);
            if (firing.isEmpty()) continue;
            var task = firing.get();
            Plugin p = plugins.get(task.plugin());
            if (p != null && p.enabled)
                call(p, CalciteV1.Scope.GLOBAL, 2, Integer.toUnsignedLong(task.callbackBits()), task.captures(), null);
        }
    }

    public CalciteV1EventRegistration.ActiveBuiltIns hooks() {
        idle();
        var plans = new ArrayList<CalciteV1EventRegistration.Plan>();
        var enabled = new java.util.HashSet<String>();
        for (Plugin p : plugins.values()) {
            plans.add(p.events);
            if (p.enabled) enabled.add(p.id());
        }
        return CalciteV1EventRegistration.activeBuiltIns(plans, enabled);
    }

    public List<LoadedInfo> plugins() {
        idle();
        return plugins.values().stream().map(CalciteV1PluginRuntime::info).toList();
    }

    private static LoadedInfo info(Plugin p) { return new LoadedInfo(p.id(), p.enabled, p.granted, p.features); }

    public void revoke(String id, int capability) {
        idle();
        Plugin p = plugins.get(id);
        if(p!=null&&capability>=0&&capability<64){
            long bit=1L<<capability;boolean had=(p.granted&bit)!=0;p.granted&=~bit;
            if(had&&(capability==CalciteV1Catalog.CAPABILITIES.get("registries")||capability==CalciteV1Catalog.CAPABILITIES.get("modded_clients")))
                registries.invalidateBlockOwner(id);
        }
    }

    public void forgetPlayer(java.util.UUID player) { idle(); data.forgetPlayer(player); }
    public void forgetChunk(String world, int x, int z) { idle(); data.forgetChunk(world, x, z); }
    public void forgetWorld(String world) { idle(); data.forgetWorld(world); }
    public void flush() throws IOException { idle(); data.flush(); }
    public boolean allows(long player, String node) { idle(); return permissions.allows(player, node); }

    private void fault(Plugin p, Execution result) {
        emit("plugin " + p.id() + " callback failed (" + result.status + ")"
                + (result.failure == null ? "" : ": " + result.failure));
        long now = System.nanoTime();
        while (!p.faults.isEmpty() && now - p.faults.peekFirst() > faultWindow) p.faults.removeFirst();
        p.faults.addLast(now);
        if (p.faults.size() >= faultLimit) disable(p);
    }

    private void disable(Plugin p) {
        if (!p.enabled) return;
        p.enabled = false;
        registries.invalidateBlockOwner(p.id());
        customEvents = customEvents.forReload(p.id());
        permissions.forgetPlugin(p.id());
        tasks.forgetPlugin(p.id());
        data.forgetPlugin(p.id());
        emit("plugin " + p.id() + " disabled");
        for (Plugin dependent : plugins.values())
            if (dependent.enabled && dependent.candidate.manifest().dependencies().stream()
                    .anyMatch(d -> !d.soft() && d.id().equals(p.id()))) disable(dependent);
    }

    /** Unload dependents first. Saved records remain in the data service until flushed. */
    public List<String> unload(String id, boolean cascade) {
        idle();
        if (!plugins.containsKey(id)) throw new IllegalArgumentException("unknown plugin: " + id);
        var affected = new java.util.LinkedHashSet<String>();
        affected.add(id);
        for (Plugin p : plugins.values()) {
            if (p.candidate.manifest().dependencies().stream().anyMatch(d -> !d.soft() && affected.contains(d.id()))) {
                if (!cascade) throw new IllegalStateException("plugin has dependent: " + p.id());
                affected.add(p.id());
            }
        }
        var order = new ArrayList<>(affected);
        Collections.reverse(order);
        for (String name : order) {
            Plugin p = plugins.get(name);
            if (p.enabled) {
                var invocation = invocation(p, CalciteV1.Scope.GLOBAL, false);
                var result = execute(p, invocation, new byte[0], null, null, p.module::onUnload);
                if (result.status < 0) emit("plugin " + name + " on_unload failed: " + result.status);
            }
            disable(p);
            plugins.remove(name);
            closeModule(name, p.module);
        }
        return List.copyOf(order);
    }

    private void closeModule(String id, Module module) {
        try { module.close(); }
        catch (Exception | LinkageError | AssertionError e) { emit("plugin " + id + " close failed: " + e); }
    }

    private void emit(String message) {
        try { log.accept(message); } catch (RuntimeException ignored) { }
    }

    private void idle() {
        if (Thread.currentThread() != owner || closed || calling)
            throw new IllegalStateException("plugin runtime is closed, busy or owned by another thread");
    }

    @Override public void close() throws IOException {
        if (closed) return;
        idle();registries.requireUnclaimedBlockEpoch();
        var order = new ArrayList<>(plugins.keySet());
        Collections.reverse(order);
        for (String id : order) if (plugins.containsKey(id)) unload(id, false);
        try { data.close(); } finally { closed = true; }
    }
}
