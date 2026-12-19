package calcite.plugin;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/** In-memory global lifecycle for trusted hooks, not a runtime, loader or world binding. */
public final class CalciteV1EndpointSession implements AutoCloseable {
    private static final int MAX_INPUT = 65_536;
    private static final byte[] EMPTY = new byte[0];

    public enum State { NEW, LOADED, CLOSED }
    public enum Phase { LOAD, CALL, UNLOAD }

    public record Invocation(Phase phase, CalciteV1.ContextToken token, int kind, long target, int inputLength) {}

    @FunctionalInterface
    public interface Hook {
        int invoke(Invocation invocation, CalciteV1Core core);
    }

    public record Hooks(Hook load, Hook call, Optional<Hook> unload) {
        public Hooks {
            Objects.requireNonNull(load);
            Objects.requireNonNull(call);
            Objects.requireNonNull(unload);
        }
    }

    /** Authoritative flags and unloads at the server's callback barrier. */
    public record WorldAuthority(boolean anvilWorlds, boolean globalAuthority, Set<Long> stagedUnloads) {
        public WorldAuthority { stagedUnloads = Set.copyOf(stagedUnloads); }
    }

    /** The server owns the registry, phase supplier and storage dispatcher. */
    public record WorldLifecycleBinding(CalciteV1WorldLifecycleHost host, Supplier<WorldAuthority> authority,
                                        Supplier<CalciteV1WorldView> directory) {
        public WorldLifecycleBinding(CalciteV1WorldLifecycleHost host, Supplier<WorldAuthority> authority) {
            this(host, authority, () -> null);
        }
        public WorldLifecycleBinding {
            Objects.requireNonNull(host); Objects.requireNonNull(authority); Objects.requireNonNull(directory);
        }
        private CalciteV1WorldLifecycle.Snapshot snapshot() {
            var flags = Objects.requireNonNull(authority.get());
            return host.snapshot(flags.anvilWorlds(), flags.globalAuthority(), flags.stagedUnloads());
        }
        private boolean accept(CalciteV1WorldLifecycle.Batch batch) {
            var flags = Objects.requireNonNull(authority.get());
            return host.accept(batch, flags.anvilWorlds(), flags.globalAuthority(), flags.stagedUnloads());
        }
    }

    /** Shared owner-thread services for explicitly bound global invocations. */
    public record Services(CalciteV1PermissionService permissions, CalciteV1DataService data,
                           CalciteV1GlobalTaskService tasks, WorldLifecycleBinding worldLifecycle) {
        public Services(CalciteV1PermissionService permissions, CalciteV1DataService data,
                        CalciteV1GlobalTaskService tasks) {
            this(permissions, data, tasks, null);
        }
        public Services {
            Objects.requireNonNull(permissions); Objects.requireNonNull(data); Objects.requireNonNull(tasks);
        }
    }

    /** The output is publishable data only; a negative status keeps logs but drops staged output. */
    public record Result(int status, byte[] output, List<CalciteV1Core.Log> logs) {
        public Result { output = output.clone(); logs = List.copyOf(logs); }
        @Override public byte[] output() { return output.clone(); }
    }

    private final Thread owner = Thread.currentThread();
    private final String plugin;
    private final long granted, features;
    private final CalciteV1EventRegistration.Binding registration;
    private final Hooks hooks;
    private final Services services;
    private State state = State.NEW;
    private byte[] targets = EMPTY;
    private CalciteV1EventRegistration.Plan plan;
    private int serial;
    private boolean inCall;

    public CalciteV1EndpointSession(String plugin, long granted, long features,
                                    CalciteV1EventRegistration.Binding registration, Hooks hooks) {
        this(plugin,granted,features,registration,hooks,null);
    }

    public CalciteV1EndpointSession(String plugin, long granted, long features,
                                    CalciteV1EventRegistration.Binding registration, Hooks hooks, Services services) {
        this.plugin = Objects.requireNonNull(plugin);
        this.granted = granted;
        this.features = features;
        this.registration = Objects.requireNonNull(registration);
        this.hooks = Objects.requireNonNull(hooks);
        this.services = services;
    }

    public State state() { checkOwner(); return state; }
    public byte[] targets() { checkOwner(); return targets.clone(); }
    public Optional<CalciteV1EventRegistration.Plan> registrations() { checkOwner(); return Optional.ofNullable(plan); }

    public Result load() {
        return load(0);
    }

    public Result load(long tick) {
        require(State.NEW);
        var staged = new CalciteV1EventRegistration.Stage(plugin, registration);
        Result result = run(Phase.LOAD, 0, 0, EMPTY, hooks.load(), staged, tick);
        if (result.status() >= 0) {
            plan = staged.plan();
            targets = result.output();
            state = State.LOADED;
        } else retire();
        return result;
    }

    public Result call(int kind, long target, byte[] input) {
        return call(kind,target,input,0);
    }

    public Result call(int kind, long target, byte[] input, long tick) {
        require(State.LOADED);
        if (input.length > MAX_INPUT) throw new IllegalArgumentException("fixture endpoint input too large");
        return run(Phase.CALL, kind, target, input, hooks.call(), null, tick);
    }

    public Result unload() {
        return unload(0);
    }

    public Result unload(long tick) {
        require(State.LOADED);
        try {
            return hooks.unload().isEmpty() ? new Result(CalciteV1.OK, EMPTY, List.of())
                    : run(Phase.UNLOAD, 0, 0, EMPTY, hooks.unload().orElseThrow(), null, tick);
        } finally {
            retire();
            releaseServices();
        }
    }

    private Result run(Phase phase, int kind, long target, byte[] input, Hook hook,
                       CalciteV1EventRegistration.Stage staged, long tick) {
        if (serial == 0xff_ffff) {
            retire();
            throw new IllegalStateException("fixture endpoint token budget exhausted");
        }
        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, phase == Phase.LOAD, ++serial, 0);
        var invocation = new CalciteV1.Invocation(token, granted, features);
        var worlds = services == null ? null : services.worldLifecycle();
        inCall = true;
        try (var permissions = services == null ? null : services.permissions().begin(invocation, plugin);
             var data = services == null ? null : openData(invocation,input);
             var tasks = services == null ? null : services.tasks().begin(invocation,plugin,tick,input);
             var lifecycle = worlds == null ? null : CalciteV1WorldLifecycle.begin(worlds.snapshot(), invocation, plugin);
             var core = CalciteV1Core.serviceLoan(invocation,plugin,input,targets,staged,
                     permissions==null?null:permissions.records(),data==null?null:data.records(),
                     tasks==null?null:tasks.records(), worlds==null?null:worlds.directory().get())) {
            if (lifecycle != null) core.bindWorldLifecycle(lifecycle);
            int status = hook.invoke(new Invocation(phase, token, kind, target, input.length), core);
            if (phase == Phase.UNLOAD && status == CalciteV1.UNSUPPORTED) status = CalciteV1.OK;
            if (lifecycle != null) {
                var batch = lifecycle.finish(status >= 0);
                if (status >= 0 && !batch.proposals().isEmpty() && !worlds.accept(batch))
                    return new Result(-12, EMPTY, core.logs());
            }
            var result=new Result(status,status>=0?core.output():EMPTY,core.logs());
            if (status>=0 && services!=null) {
                data.finish(true);
                tasks.finish(true);
                permissions.finish(true);
            }
            return result;
        } catch (RuntimeException | Error stopped) {
            retire();
            releaseServices();
            throw stopped;
        } finally {
            inCall = false;
        }
    }

    private CalciteV1DataService.Loan openData(CalciteV1.Invocation invocation,byte[] input) {
        try { return services.data().begin(invocation,plugin,input); }
        catch (IOException failure) { throw new UncheckedIOException(failure); }
    }

    private void releaseServices() {
        if (services!=null) {
            services.tasks().forgetPlugin(plugin);
            services.permissions().forgetPlugin(plugin);
            services.data().forgetPlugin(plugin);
        }
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("fixture endpoint has another owner");
    }

    private void require(State expected) {
        checkOwner();
        if (state != expected || inCall) throw new IllegalStateException("invalid fixture endpoint phase or re-entry");
    }

    private void retire() {
        state = State.CLOSED;
        plan = null;
        targets = EMPTY;
    }

    /** Revokes the session without calling a hook. Use unload for graceful retirement. */
    @Override public void close() {
        checkOwner();
        if (inCall) throw new IllegalStateException("cannot revoke from a running hook");
        retire();
        releaseServices();
    }
}
