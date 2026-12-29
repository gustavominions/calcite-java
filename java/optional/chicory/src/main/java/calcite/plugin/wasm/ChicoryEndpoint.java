package calcite.plugin.wasm;

import calcite.plugin.CalciteV1;
import calcite.plugin.CalciteV1AdmissionView;
import calcite.plugin.CalciteV1JoinQuit;
import calcite.plugin.CalciteV1PlayerView;
import calcite.wire.NbtCodec;
import calcite.plugin.CalciteV1Catalog;
import calcite.plugin.CalciteV1Core;
import calcite.plugin.CalciteV1EndpointSession;
import calcite.plugin.CalciteV1EventRegistration;
import calcite.plugin.CalciteV1PluginRuntime;
import calcite.plugin.CalciteV1WasmImportContract;
import calcite.plugin.CalciteV1WasmExportPreview.AbiMarker;
import com.dylibso.chicory.runtime.ByteArrayMemory;
import com.dylibso.chicory.runtime.HostFunction;
import com.dylibso.chicory.runtime.ImportValues;
import com.dylibso.chicory.runtime.Instance;
import com.dylibso.chicory.runtime.InterpreterMachine;
import com.dylibso.chicory.wasm.Parser;
import com.dylibso.chicory.wasm.types.FunctionType;
import com.dylibso.chicory.wasm.types.MemoryLimits;
import com.dylibso.chicory.wasm.types.ValType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Experimental single-threaded endpoint for the bounded straight-line profile; not a server loader. */
public final class ChicoryEndpoint implements AutoCloseable {
    public record Result(int status, byte[] output, List<CalciteV1Core.Log> logs) {
        public Result { output = output.clone(); logs = List.copyOf(logs); }
        @Override public byte[] output() { return output.clone(); }
    }
    private enum State { NEW, LOADED, CLOSED }
    private static final byte[] EMPTY = new byte[0];
    private final Thread owner = Thread.currentThread();
    private final String id;
    private final Instance instance;
    private final boolean canUnload;
    private final int abi,requiredImportMinor;
    private final CalciteV1EndpointSession session;
    // Scratch is reused. Only the validated guest range is transferred across the ABI.
    private final byte[] scratch = new byte[StraightLineProfile.PAGE];
    private final boolean general,stockMenus,stockWorldState;
    private long stockMenuRequestedGrants;
    private final boolean rawTimed;
    private long fuel;
    // Only the explicit internal ordinary host profile uses a raw monotonic
    // backstop. It is invocation-owned, not an ABI value or an instance floor.
    private long rawStartedNanos,rawLimitNanos,rawBudgetNanos;
    private long rawCpuStartedNanos=-1;
    private CalciteV1Core.RawTickTiming rawTickTiming;
    private CalciteV1Core active;
    private CalciteV1.ContextToken token;
    private long stockWorldStateRequestedGrants;
    private long serial;
    private State state = State.NEW;
    private byte[] targets = EMPTY;

    public ChicoryEndpoint(String id, byte[] bytes) {
        this(id, bytes, 0, 1, null, null);
    }

    /** Bind trusted host services and explicit grants to actual guest lifecycle callbacks. */
    public ChicoryEndpoint(String id, byte[] bytes, long granted, long features,
                          CalciteV1EventRegistration.Binding registration, CalciteV1EndpointSession.Services services) {
        this(id, bytes, granted, features, registration, services, false);
    }

    /** Load an operator-approved module using the metered interpreter. */
    public static ChicoryEndpoint general(String id, byte[] bytes, long granted, long features,
            CalciteV1EventRegistration.Binding registration, CalciteV1EndpointSession.Services services) {
        return new ChicoryEndpoint(id, bytes, granted, features, registration, services, true);
    }

    private ChicoryEndpoint(String id, byte[] bytes, long granted, long features,
            CalciteV1EventRegistration.Binding registration, CalciteV1EndpointSession.Services services, boolean general) {
        this(id,bytes,granted,features,registration,services,general,false);
    }

    private ChicoryEndpoint(String id,byte[] bytes,long granted,long features,
            CalciteV1EventRegistration.Binding registration,CalciteV1EndpointSession.Services services,
            boolean general,boolean rawTimed){
        this(id,bytes,granted,features,registration,services,general,rawTimed,false);
    }
    private ChicoryEndpoint(String id,byte[] bytes,long granted,long features,CalciteV1EventRegistration.Binding registration,CalciteV1EndpointSession.Services services,boolean general,boolean rawTimed,boolean stockMenus){
        this(id,bytes,granted,features,registration,services,general,rawTimed,stockMenus,false);
    }
    private ChicoryEndpoint(String id,byte[] bytes,long granted,long features,CalciteV1EventRegistration.Binding registration,CalciteV1EndpointSession.Services services,boolean general,boolean rawTimed,boolean stockMenus,boolean stockWorldState){
        if(rawTimed&&(!general||services!=null))throw new IllegalArgumentException("raw timing requires managed backend");
        this.general = general;this.stockMenus=stockMenus;this.stockWorldState=stockWorldState;
        this.rawTimed=rawTimed;
        this.id = Objects.requireNonNull(id);
        if (id.isEmpty() || id.length() > 64) throw new IllegalArgumentException("plugin identifier limit");
        if (bytes.length > (general ? GeneralWasmProfile.MAX_BYTES : StraightLineProfile.MAX_MODULE_BYTES)) throw new IllegalArgumentException("module byte limit");
        byte[] module = bytes.clone(); // validation and interpretation operate on the same snapshot
        if ((registration == null) != (services == null))
            throw new IllegalArgumentException("registration and services must be supplied together");
        var checked = general ? GeneralWasmProfile.check(module,stockMenus,stockWorldState) : null;
        canUnload = checked != null ? checked.unload() : StraightLineProfile.check(module, services != null);
        var imports = ImportValues.builder();
        var linked=checked!=null?checked.imports():StraightLineProfile.HOST;
        requiredImportMinor=linked.stream().mapToInt(CalciteV1WasmImportContract.Entry::sinceMinor).max().orElse(0);
        for (var h : linked) {
            var params = new ArrayList<ValType>();
            for (char c : h.signature().parameters().toCharArray()) params.add(switch (c) {
                case 'I' -> ValType.I64; case 'f' -> ValType.F32; case 'F' -> ValType.F64; default -> ValType.I32;
            });
            var type = FunctionType.of(params, List.of(ValType.I32));
            imports.addFunction(new HostFunction(CalciteV1Catalog.IMPORT_MODULE, h.name(), type,
                    (caller, args) -> new long[] {imported(caller, h.id(), args)}));
        }
        var builder = Instance.builder(Parser.parse(module)).withStart(false)
                .withImportValues(imports.build());
        if (general) {
            builder.withMachineFactory(InterpreterMachine::new)
                    .withMemoryFactory(limits -> {
                        if (limits.initialPages() > GeneralWasmProfile.MAX_PAGES || limits.shared())
                            throw new IllegalArgumentException("unsupported memory limits");
                        return new ByteArrayMemory(new MemoryLimits(limits.initialPages(),
                                Math.min(limits.maximumPages(), GeneralWasmProfile.MAX_PAGES)));
                    });
            if(rawTimed)builder.withUnsafeExecutionListener((instruction,stack)->{
                if(--fuel<0)throw new IllegalStateException("plugin instruction budget exceeded");
                if((fuel&1023)==0)checkRawDeadline();
            });
            else builder.withUnsafeExecutionListener((instruction, stack) -> {
                if (--fuel < 0) throw new IllegalStateException("plugin instruction budget exceeded");
            });
        } else {
            builder.withMemoryFactory(ByteArrayMemory::new).withMemoryLimits(new MemoryLimits(1, 1));
        }
        instance = builder.build();
        if (!general && (instance.memory().pages() != 1 || instance.memory().maximumPages() != 1))
            throw new IllegalStateException("incorrect engine page limit");
        if (general) {
            for (var expected : calcite.plugin.CalciteV1WasmExportPreview.expected()) {
                if (!expected.required() && !canUnload) continue;
                var actual = instance.exportType(expected.symbol());
                var params = new ArrayList<ValType>();
                for (char c : expected.signature().parameters().toCharArray())
                    params.add(c == 'I' ? ValType.I64 : ValType.I32);
                if (!actual.equals(FunctionType.of(params, List.of(ValType.I32))))
                    throw new IllegalArgumentException("invalid export signature: " + expected.symbol());
            }
        }
        fuel = GeneralWasmProfile.CALL_FUEL;
        abi = (int) instance.export(StraightLineProfile.ABI).apply()[0];
        if (!new AbiMarker(abi).hasKnownMajor()) throw new IllegalArgumentException("unsupported ABI major");
        session = services == null ? null : new CalciteV1EndpointSession(id, granted, features, registration,
                new CalciteV1EndpointSession.Hooks(
                    (call, core) -> guest(StraightLineProfile.LOAD, call, core),
                    (call, core) -> guest(StraightLineProfile.CALL, call, core),
                    canUnload ? java.util.Optional.of((call, core) -> guest(StraightLineProfile.UNLOAD, call, core))
                              : java.util.Optional.empty()), services);
    }

    /** Open a metered Wasm backend for the shared plugin runtime after its admission checks. */
    public static CalciteV1PluginRuntime.Factory module(String id, byte[] bytes) {
        return moduleFactory(id,bytes,false);
    }

    /** Explicit local operator-selected manifest. This does not register any general ABI 1.25 host. */
    public static CalciteV1PluginRuntime.Factory stockMenuModule(calcite.plugin.CalciteV1LoaderPreview.Descriptor manifest,byte[] bytes){
        return stockMenuModule(manifest,bytes,"");
    }
    /** Explicit local operator opt-in to reload; immutable version accompanies validated module. */
    public static CalciteV1PluginRuntime.Factory reloadableStockMenuModule(calcite.plugin.CalciteV1LoaderPreview.Descriptor manifest,byte[] bytes,String version){
        if(version==null||!version.matches("[0-9A-Za-z][0-9A-Za-z.+_-]{0,127}"))
            throw new IllegalArgumentException("invalid reload version");
        if(!manifest.protocolPins().isEmpty()&&!manifest.protocolPins().contains(779L))
            throw new IllegalArgumentException("reload manifest does not admit the stock protocol");
        return stockMenuModule(manifest,bytes,version);
    }
    private static CalciteV1PluginRuntime.Factory stockMenuModule(calcite.plugin.CalciteV1LoaderPreview.Descriptor manifest,byte[] bytes,String version){
        Objects.requireNonNull(manifest);var module=Objects.requireNonNull(bytes).clone();
        if(module.length>GeneralWasmProfile.MAX_BYTES||manifest.abiMajor()!=1||manifest.abiMinor()<25||manifest.abiMinor()>26
                ||!manifest.requested().containsAll(List.of("events","virtual")))throw new IllegalArgumentException("stock menu manifest requires declared ABI 1.25 and requested capabilities");
        var checked=GeneralWasmProfile.check(module,true);
        if(checked.imports().stream().mapToInt(CalciteV1WasmImportContract.Entry::sinceMinor).max().orElse(0)>manifest.abiMinor())
            throw new IllegalArgumentException("manifest below selected import version");
        long mask=0;for(var name:manifest.requested()){
            Integer bit=CalciteV1Catalog.CAPABILITIES.get(name);
            if(bit==null||!List.of("events","virtual","world_write").contains(name))throw new IllegalArgumentException("outside stock menu profile capabilities");
            mask|=1L<<bit;
        }final long requested=mask;
        return new CalciteV1PluginRuntime.StockMenuFactory(){
            public String ownerId(){return manifest.id();}
            public long requestedGrants(){return requested;}
            public String version(){return version;}
            public CalciteV1PluginRuntime.Module open(){
                var endpoint=new ChicoryEndpoint(manifest.id(),module,0,0,null,null,true,false,true);
                endpoint.stockMenuRequestedGrants=requested;return new Backend(endpoint);
            }
        };
    }
    /** Explicit local stock world-state extension. No other ABI1.23 functionality is linked. */
    public static CalciteV1PluginRuntime.Factory stockWorldStateModule(calcite.plugin.CalciteV1LoaderPreview.Descriptor manifest,byte[] bytes){
        return stockWorldStateModule(manifest,bytes,false);
    }
    /** Explicit local raw-wall fallback, never inferred from a manifest or ordinary module. */
    public static CalciteV1PluginRuntime.Factory stockWorldStateRawTimedModule(calcite.plugin.CalciteV1LoaderPreview.Descriptor manifest,byte[] bytes){
        return stockWorldStateModule(manifest,bytes,true);
    }
    private static CalciteV1PluginRuntime.Factory stockWorldStateModule(calcite.plugin.CalciteV1LoaderPreview.Descriptor manifest,byte[] bytes,boolean rawTimed){
        Objects.requireNonNull(manifest);var module=Objects.requireNonNull(bytes).clone();
        if(module.length>GeneralWasmProfile.MAX_BYTES||manifest.abiMajor()!=1||manifest.abiMinor()<23||manifest.abiMinor()>26
                ||!manifest.requested().contains("events"))throw new IllegalArgumentException("stock world-state profile requires native ABI1.23 and events");
        var checked=GeneralWasmProfile.check(module,false,true);
        if(checked.imports().stream().mapToInt(CalciteV1WasmImportContract.Entry::sinceMinor).max().orElse(0)>manifest.abiMinor())
            throw new IllegalArgumentException("manifest below selected import version");
        long mask=0;for(var name:manifest.requested()){
            Integer bit=CalciteV1Catalog.CAPABILITIES.get(name);
            if(bit==null||!List.of("events","world_write").contains(name))throw new IllegalArgumentException("outside stock world-state profile capabilities");
            mask|=1L<<bit;
        }final long requested=mask;
        return ()->{var endpoint=new ChicoryEndpoint(manifest.id(),module,0,0,null,null,true,rawTimed,false,true);
            endpoint.stockWorldStateRequestedGrants=requested;return new Backend(endpoint);};
    }

    /** Internal candidate for trusted ordinary calls on the native raw clock fallback.
     * No service/held clock, scheduler-wait or per-module deadline is implied. */
    static CalciteV1PluginRuntime.Factory rawTimedModule(String id,byte[] bytes){
        return moduleFactory(id,bytes,true);
    }

    private static CalciteV1PluginRuntime.Factory moduleFactory(String id,byte[] bytes,boolean rawTimed){
        Objects.requireNonNull(id);
        byte[] module = Objects.requireNonNull(bytes).clone();
        if (module.length > GeneralWasmProfile.MAX_BYTES) throw new IllegalArgumentException("module byte limit");
        return () -> new Backend(new ChicoryEndpoint(id, module, 0, 0, null, null, true,rawTimed));
    }

    private static final class Backend implements CalciteV1PluginRuntime.Module {
        private final ChicoryEndpoint endpoint;
        private State state = State.NEW;
        Backend(ChicoryEndpoint endpoint) { this.endpoint = endpoint; }
        @Override public int abiVersion() { return endpoint.abi; }
        @Override public int requiredImportMinor(){return endpoint.requiredImportMinor;}
        @Override public boolean stockMenuProfile(){return endpoint.stockMenus;}
        @Override public String stockMenuOwnerId(){return endpoint.stockMenus?endpoint.id:null;}
        @Override public long stockMenuRequestedGrants(){return endpoint.stockMenuRequestedGrants;}
        @Override public boolean stockWorldStateProfile(){return endpoint.stockWorldState;}
        @Override public String stockWorldStateOwnerId(){return endpoint.stockWorldState?endpoint.id:null;}
        @Override public long stockWorldStateRequestedGrants(){return endpoint.stockWorldStateRequestedGrants;}
        @Override public boolean measureCallThreadCpu(){return endpoint.rawTimed;}
        @Override public boolean rawTickBudget(){return endpoint.rawTimed;}
        @Override public int onLoad(CalciteV1.ContextToken token, CalciteV1Core core) {
            if (state != State.NEW) throw new IllegalStateException("module already loaded");
            int status = endpoint.guest(StraightLineProfile.LOAD,
                    new CalciteV1EndpointSession.Invocation(CalciteV1EndpointSession.Phase.LOAD, token, 0, 0, 0), core);
            state = status >= 0 ? State.LOADED : State.CLOSED;
            return status;
        }
        @Override public int onCall(CalciteV1.ContextToken token, int kind, long target, int inputLength, CalciteV1Core core) {
            if (state != State.LOADED) throw new IllegalStateException("module is not loaded");
            return endpoint.guest(StraightLineProfile.CALL,
                    new CalciteV1EndpointSession.Invocation(CalciteV1EndpointSession.Phase.CALL, token, kind, target, inputLength), core);
        }
        @Override public int onUnload(CalciteV1.ContextToken token, CalciteV1Core core) {
            if (state != State.LOADED) throw new IllegalStateException("module is not loaded");
            try {
                return endpoint.canUnload ? endpoint.guest(StraightLineProfile.UNLOAD,
                        new CalciteV1EndpointSession.Invocation(CalciteV1EndpointSession.Phase.UNLOAD, token, 0, 0, 0), core) : 0;
            } finally { state = State.CLOSED; }
        }
        @Override public void close() { state = State.CLOSED; endpoint.close(); }
    }

    public Result load(byte[] input) {
        if (session != null) {
            if (Objects.requireNonNull(input).length != 0) throw new IllegalArgumentException("managed load has no input");
            return load(0);
        }
        check(State.NEW);
        var result = invoke(StraightLineProfile.LOAD, true, 0, 0, input);
        if (result.status() >= 0) {
            targets = result.output().clone();
            state = State.LOADED;
        } else state = State.CLOSED;
        return result;
    }

    public Result load(long tick) {
        if (session == null) return load(EMPTY);
        check(State.NEW);
        try {
            var result = session.load(tick);
            state = result.status() >= 0 ? State.LOADED : State.CLOSED;
            return result(result);
        } catch (RuntimeException | Error failure) { state = State.CLOSED; throw failure; }
    }

    public Result call(int kind, long target, byte[] input) {
        if (session != null) return call(kind, target, input, 0);
        check(State.LOADED);
        return invoke(StraightLineProfile.CALL, false, kind, target, input);
    }

    public Result call(int kind, long target, byte[] input, long tick) {
        if (session == null) return call(kind, target, input);
        check(State.LOADED);
        if (Objects.requireNonNull(input).length > StraightLineProfile.PAGE)
            throw new IllegalArgumentException("input exceeds one page");
        try { return result(session.call(kind, target, input, tick)); }
        catch (RuntimeException | Error failure) {
            state = State.CLOSED;
            if (session.state() != CalciteV1EndpointSession.State.CLOSED) session.close();
            throw failure;
        }
    }

    public calcite.plugin.CalciteV1Chat.Decision chat(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,
            long subject,String message,calcite.plugin.CalciteV1Chat.Decision initial,
            CalciteV1JoinQuit.Priority priority,int subscriptions,long tick) {
        check(State.LOADED);
        if(session==null)throw new IllegalStateException("no managed session");
        return session.chat(region,players,subject,message,initial,priority,subscriptions,tick);
    }

    public boolean cancelConsumption(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,
            long subject,NbtCodec.CompoundTag item,CalciteV1JoinQuit.Priority priority,int subscriptions,
            boolean cancelled,long tick) {
        check(State.LOADED);
        if(session==null)throw new IllegalStateException("no managed session");
        return session.cancelConsumption(region,players,subject,item,priority,subscriptions,cancelled,tick);
    }

    public boolean cancelHeldSelection(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,
            long subject,int previous,int requested,CalciteV1JoinQuit.Priority priority,int subscriptions,
            boolean cancelled,long tick) {
        check(State.LOADED);
        if(session==null)throw new IllegalStateException("no managed session");
        return session.cancelHeldSelection(region,players,subject,previous,requested,priority,subscriptions,cancelled,tick);
    }

    public boolean cancelMovement(CalciteV1AdmissionView.Region region, CalciteV1PlayerView players,
            long subject, calcite.plugin.CalciteV1MovementDispatch.Event event,
            calcite.game.AuthoritativeMovement.Proposed move, CalciteV1JoinQuit.Priority priority,
            int subscriptions, boolean cancelled, long tick) {
        check(State.LOADED);
        if (session == null) throw new IllegalStateException("no managed session");
        return session.cancelMovement(region, players, subject, event, move, priority, subscriptions, cancelled, tick);
    }

    void bindConnectionPosts(calcite.plugin.CalciteV1ConnectionPosts posts){
        if(session==null)throw new IllegalStateException("no managed session");
        session.bindConnectionPosts(posts);
    }
    public Result customPayload(CalciteV1AdmissionView.Net connection,int channel,byte[] bytes,long tick){
        check(State.LOADED);
        if(session==null)throw new IllegalStateException("no managed session");
        return result(session.customPayload(connection,channel,bytes,tick));
    }

    public Result configurationStarted(CalciteV1AdmissionView.Net connection,calcite.wire.LoginPackets.Profile profile,
            CalciteV1JoinQuit.Priority priority,int subscriptions,long tick){
        check(State.LOADED);
        if(session==null)throw new IllegalStateException("no managed session");
        return result(session.configurationStarted(connection,profile,priority,subscriptions,tick));
    }

    public Result resourcePackStatus(CalciteV1AdmissionView.Net connection,
            calcite.wire.ConfigurationPackets.ResourcePackReply reply, CalciteV1JoinQuit.Priority priority,
            int subscriptions, long tick) {
        check(State.LOADED);
        if (session == null) throw new IllegalStateException("no managed session");
        return result(session.resourcePackStatus(connection, reply, priority, subscriptions, tick));
    }

    public Result resourcePackStatus(CalciteV1AdmissionView.Region region, CalciteV1PlayerView players,
            long subject, calcite.wire.ConfigurationPackets.ResourcePackReply reply,
            CalciteV1JoinQuit.Priority priority, int subscriptions, long tick) {
        check(State.LOADED);
        if (session == null) throw new IllegalStateException("no managed session");
        return result(session.resourcePackStatus(region, players, subject, reply, priority, subscriptions, tick));
    }

    public CalciteV1EndpointSession.Result changedWorld(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView players,long subject,long from,long to,CalciteV1JoinQuit.Priority priority,
            int subscriptions,long tick) {
        check(State.LOADED);
        if(session==null)throw new IllegalStateException("no managed session");
        return session.changedWorld(region,players,subject,from,to,priority,subscriptions,tick);
    }

    public CalciteV1EndpointSession.InteractionResult interactEntity(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView players, long source, long target, int hand, CalciteV1JoinQuit.Priority priority,
            int subscriptions, boolean cancelled, long tick) {
        check(State.LOADED);
        if (session == null) throw new IllegalStateException("no managed session");
        return session.interactEntity(region, players, source, target, hand, priority, subscriptions, cancelled, tick);
    }
    public CalciteV1EndpointSession.PlacementResult blockPlacement(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView players,long source,calcite.world.BlockPos pos,calcite.world.BlockPos against,int state,
            calcite.plugin.CalciteV1JoinQuit.Priority priority,int subscriptions,boolean cancelled,long tick) {
        check(State.LOADED);
        if(session==null)throw new IllegalStateException("no managed session");
        return session.blockPlacement(region,players,source,pos,against,state,priority,subscriptions,cancelled,tick);
    }
    public CalciteV1EndpointSession.BreakResult blockBreak(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView players,long source,calcite.world.BlockPos pos,int state,List<NbtCodec.CompoundTag> drops,
            CalciteV1JoinQuit.Priority priority,int subscriptions,boolean cancelled,long tick) {
        check(State.LOADED);
        if(session==null)throw new IllegalStateException("no managed session");
        return session.blockBreak(region,players,source,pos,state,drops,priority,subscriptions,cancelled,tick);
    }
    public CalciteV1EndpointSession.EntitySpawnResult entitySpawn(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView players,calcite.plugin.CalciteV1EntitySnapshot snapshot,int reason,
            CalciteV1JoinQuit.Priority priority,int subscriptions,boolean cancelled,long tick) {
        return session.entitySpawn(region,players,snapshot,reason,priority,subscriptions,cancelled,tick);
    }

    public CalciteV1EndpointSession.ProjectileResult projectileHit(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView players,long projectile,long entity,calcite.world.BlockPos pos,
            CalciteV1JoinQuit.Priority priority,int subscriptions,boolean cancelled,long tick) {
        check(State.LOADED);
        if(session==null)throw new IllegalStateException("no managed session");
        return session.projectileHit(region,players,projectile,entity,pos,priority,subscriptions,cancelled,tick);
    }

    /** Execute a host-resolved command; replies are published only on a successful guest return. */
    public CalciteV1EndpointSession.Result command(boolean global, CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView players, long player, long target, byte[] input, long tick) {
        check(State.LOADED);
        if (session == null) throw new IllegalStateException("no managed session");
        try {
            if (!global) return session.playerCommand(region, players, player, target, input, tick);
            if (player != 0) return session.globalPlayerCommand(players, player, target, input, tick);
            return session.call(1, target, input, tick);
        } catch (RuntimeException | Error failure) {
            state = State.CLOSED;
            if (session.state() != CalciteV1EndpointSession.State.CLOSED) session.close();
            throw failure;
        }
    }

    public CalciteV1EndpointSession.JoinQuitResult joinQuit(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView players, long subject, CalciteV1JoinQuit.Event event,
            CalciteV1JoinQuit.Priority priority, int subscriptions, NbtCodec.Tag message, long tick) {
        check(State.LOADED);
        if (session == null) throw new IllegalStateException("no managed session");
        return session.joinQuit(region, players, subject, event, priority, subscriptions, message,
                CalciteV1JoinQuit.plainText(), tick);
    }

    private static Result result(CalciteV1EndpointSession.Result result) {
        return new Result(result.status(), result.output(), result.logs());
    }

    /** Committed load registrations for a service-bound endpoint. */
    public java.util.Optional<CalciteV1EventRegistration.Plan> registrations() {
        check(State.LOADED);
        return session == null ? java.util.Optional.empty() : session.registrations();
    }

    public Result unload() {
        if (session != null) return unload(0);
        check(State.LOADED);
        try {
            if (!canUnload) return new Result(0, EMPTY, List.of());
            var result = invoke(StraightLineProfile.UNLOAD, false, 0, 0, EMPTY);
            return result.status() == CalciteV1.UNSUPPORTED ? new Result(0, result.output(), result.logs()) : result;
        } finally { targets = EMPTY; state = State.CLOSED; }
    }

    public Result unload(long tick) {
        if (session == null) return unload();
        check(State.LOADED);
        try { return result(session.unload(tick)); }
        finally { targets = EMPTY; state = State.CLOSED; }
    }

    private void check(State required) {
        if (Thread.currentThread() != owner || state != required || active != null)
            throw new IllegalStateException("wrong thread, endpoint state, or re-entry");
    }

    private Result invoke(String export, boolean loading, int kind, long target, byte[] input) {
        Objects.requireNonNull(input);
        if (input.length > StraightLineProfile.PAGE) throw new IllegalArgumentException("input exceeds one page");
        if (++serial > 0xffff_ffffL) { state = State.CLOSED; throw new IllegalStateException("token budget exhausted"); }
        token = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, loading, (int)serial, serial);
        // Core dispatch requires the core gate; this partial profile must not advertise a full feature to guests.
        try (var ctx = new CalciteV1Core(new CalciteV1.Invocation(token, 0, 1), id, input, targets)) {
            active = ctx;
            long[] args = export.equals(StraightLineProfile.CALL)
                    ? new long[] {token.raw(), Integer.toUnsignedLong(kind), target, input.length}
                    : new long[] {token.raw()};
            int status = (int) instance.export(export).apply(args)[0];
            return new Result(status, ctx.output(), ctx.logs());
        } catch (RuntimeException e) {
            state = State.CLOSED; // an engine error poisons this experimental instance
            throw e;
        } finally { active = null; token = null; }
    }

    private int guest(String export, CalciteV1EndpointSession.Invocation call, CalciteV1Core core) {
        if (Thread.currentThread() != owner || active != null) throw new IllegalStateException("guest re-entry");
        active = core;
        token = call.token();
        fuel = GeneralWasmProfile.CALL_FUEL;
        try {
            if(rawTimed){
                if(call.phase()==CalciteV1EndpointSession.Phase.CALL&&
                        (call.kind()<0||call.kind()>2&&!(call.kind()==3&&core.rawTickBackstopNanos()>0)||call.token().scope()!=CalciteV1.Scope.GLOBAL.code()
                                &&call.token().scope()!=CalciteV1.Scope.REGION.code()))
                    throw new IllegalStateException("unsupported raw-timed call scope");
                // CAL-3233: do not reread the start when the store arms. The
                // ordinary native 10ms budget has a 50ms minimum backstop;
                // load/unload 5000ms have 4x room. Existing fuel is untouched.
                rawStartedNanos=core.managedCallStartNanos();rawCpuStartedNanos=core.managedCallCpuStartNanos();
                rawTickTiming=core.rawTickTiming();
                rawBudgetNanos=call.phase()==CalciteV1EndpointSession.Phase.CALL?10_000_000L:5_000_000_000L;
                rawLimitNanos=Math.max(4*rawBudgetNanos,50_000_000L);
                if(core.rawTickBackstopNanos()>0)rawLimitNanos=Math.min(rawLimitNanos,core.rawTickBackstopNanos());
                checkRawDeadline();
            }
            long[] args = export.equals(StraightLineProfile.CALL)
                    ? new long[] {token.raw(), Integer.toUnsignedLong(call.kind()), call.target(), call.inputLength()}
                    : new long[] {token.raw()};
            int status=(int)instance.export(export).apply(args)[0];
            checkRawDeadline();
            return status;
        } finally { rawLimitNanos=0;rawStartedNanos=0;rawBudgetNanos=0;rawCpuStartedNanos=-1;rawTickTiming=null;active = null; token = null; }
    }

    private void checkRawDeadline(){
        if(rawLimitNanos==0)return;
        long elapsed=System.nanoTime()-rawStartedNanos;
        if(elapsed<rawLimitNanos)return;
        long cpu=rawCpuStartedNanos<0?-1:CalciteV1Core.currentThreadCpuNanos();
        String words="plugin call wall budget exceeded";
        if(cpu>=0&&cpu>=rawCpuStartedNanos){
            long spent=cpu-rawCpuStartedNanos;
            if(rawTickTiming==null)words=rawStoppedWords(spent,rawBudgetNanos,elapsed,rawLimitNanos);
            else if(rawTickTiming.cpuNanos()>=0){
                // Native Guard.stopped_words describes the full shared tick,
                // not a new budget or only the remaining raw backstop.
                words=rawStoppedWords(saturating(spent,rawTickTiming.cpuNanos()),rawTickTiming.budgetNanos(),
                        saturating(elapsed,rawTickTiming.wallNanos()),rawTickTiming.backstopNanos());
            }
        }
        throw new IllegalStateException(words);
    }

    private static long saturating(long a,long b){return a+Math.min(Long.MAX_VALUE-a,b);}

    // Native Guard.stopped_words for ordinary raw-clock measurements only.
    // No CPU deadline or CPU fuel ratio is inferred from this diagnostic.
    static String rawStoppedWords(long spent,long budget,long wall,long backstop){
        var locale=java.util.Locale.ROOT;
        double used=spent/1e6,passed=wall/1e6;
        if(spent>budget||wall<=backstop)
            return String.format(locale,"ran past its %d ms budget: %.6f ms on the CPU, %.6f ms on the wall clock",budget/1_000_000,used,passed);
        return String.format(locale,"%.6f ms on the wall clock / %d ms, %.6f ms on the CPU",passed,backstop/1_000_000,used);
    }

    private int imported(Instance caller, int fid, long[] args) {
        if (Thread.currentThread() != owner || active == null || caller != instance || args[0] != token.raw())
            return CalciteV1.STALE_CONTEXT;
        if (fid == 1 && !general) return 0; // no complete official feature, including "core", is implemented
        var signature = stockMenus?CalciteV1WasmImportContract.stockMenuImport(fid):stockWorldState?CalciteV1WasmImportContract.stockWorldStateImport(fid):CalciteV1WasmImportContract.byId(fid).orElseThrow();
        long[] flat = new long[args.length - 1];
        for (int i = 0; i < flat.length; i++) flat[i] = signature.argumentBits(i + 1, args[i + 1]);

        if (general) {
            checkRawDeadline();
            // The ABI uses offsets into the guest's current linear memory. Snapshotting it also
            // preserves overlapping input/output ranges and exact boundary checks in the core.
            int size = Math.multiplyExact(caller.memory().pages(), GeneralWasmProfile.PAGE);
            byte[] memory = caller.memory().readBytes(0, size);
            int status = active.dispatch(fid, token, memory, flat);
            caller.memory().write(0, memory, 0, memory.length);
            checkRawDeadline();
            return status;
        }
        // Copy each input range before dispatch, including overlapping input/output ranges.
        switch (fid) {
            case 4, 18 -> copyIn(caller, flat[1], flat[2]);
            case 21, 51, 73 -> copyIn(caller, flat[0], flat[1]);
            case 72 -> copyIn(caller, flat[2], flat[3]);
            case 7, 83, 171 -> copyIn(caller, flat[0], flat[1]);
            case 84 -> copyIn(caller, flat[1], flat[2]);
            case 85, 86, 87 -> {
                copyIn(caller, flat[3], flat[4]);
                if (fid == 86) copyIn(caller, flat[5], flat[6]);
            }
            case 90 -> copyIn(caller, flat[5], flat[6]);
            default -> { }
        }
        int status = active.dispatch(fid, token, scratch, flat);
        switch (fid) {
            case 0 -> { if (status == 0) copyOut(caller, flat[0], 4); }
            case 18 -> { if (status == 0) copyOut(caller, flat[3], 8); }
            case 72 -> { if (status > 0 && status <= flat[5]) copyOut(caller, flat[4], status); }
            case 73 -> { if (status > 0 && status <= flat[4]) copyOut(caller, flat[3], status); }
            case 74 -> { if (status == 0) copyOut(caller, flat[2], 8); }
            case 21, 51, 170 -> { if (status == 0) copyOut(caller, flat[flat.length - 1], fid == 51 ? 8 : 4); }
            case 19, 22, 52 -> { if (status > 0 && status <= flat[2]) copyOut(caller, flat[1], status); }
            case 90 -> { if (status == 0) copyOut(caller, flat[7], 8); }
            case 3, 5, 6, 135 -> { if (status > 0 && status <= flat[1]) copyOut(caller, flat[0], status); }
            case 8 -> { if (status > 0 && status <= flat[4]) copyOut(caller, flat[3], status); }
            case 85 -> { if (status > 0 && status <= flat[6]) copyOut(caller, flat[5], status); }
            default -> { }
        }
        return status;
    }

    private boolean range(long pointer, long length) {
        return length > 0 && length <= scratch.length && pointer >= 0 && pointer <= scratch.length - length;
    }

    private void copyIn(Instance caller, long pointer, long length) {
        if (!range(pointer, length)) return;
        byte[] data = caller.memory().readBytes((int) pointer, (int) length);
        System.arraycopy(data, 0, scratch, (int) pointer, (int) length);
    }

    private void copyOut(Instance caller, long pointer, long length) {
        if (range(pointer, length)) caller.memory().write((int) pointer, scratch, (int) pointer, (int) length);
    }

    /** Discard without executing guest code. Call unload() explicitly for the optional callback. */
    @Override public void close() {
        if (Thread.currentThread() != owner || active != null) throw new IllegalStateException("endpoint is busy or foreign");
        if (session != null && session.state() != CalciteV1EndpointSession.State.CLOSED) session.close();
        targets = EMPTY;
        state = State.CLOSED;
    }
}
