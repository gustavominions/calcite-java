package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.wire.NbtCodec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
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
                           CalciteV1GlobalTaskService tasks, WorldLifecycleBinding worldLifecycle,
                           CalciteV1Commands commands, CalciteV1WorldBlocks worldBlocks,
                           CalciteV1Registry registry, CalciteV1Providers providers,
                           CalciteV1CustomEvents.Host customEvents, CalciteV1HostServices.Factory hostServices,
                           Map<String,String> language) {
        public Services(CalciteV1PermissionService permissions, CalciteV1DataService data,
                        CalciteV1GlobalTaskService tasks, WorldLifecycleBinding worldLifecycle,
                        CalciteV1Commands commands, CalciteV1WorldBlocks worldBlocks,
                        CalciteV1Registry registry, CalciteV1Providers providers,
                        CalciteV1CustomEvents.Host customEvents, CalciteV1HostServices.Factory hostServices) {
            this(permissions,data,tasks,worldLifecycle,commands,worldBlocks,registry,providers,customEvents,hostServices,Map.of());
        }
        public Services(CalciteV1PermissionService permissions, CalciteV1DataService data,
                        CalciteV1GlobalTaskService tasks, WorldLifecycleBinding worldLifecycle,
                        CalciteV1Commands commands, CalciteV1WorldBlocks worldBlocks,
                        CalciteV1Registry registry, CalciteV1Providers providers,
                        CalciteV1CustomEvents.Host customEvents) {
            this(permissions, data, tasks, worldLifecycle, commands, worldBlocks, registry, providers, customEvents, null);
        }
        public Services(CalciteV1PermissionService permissions, CalciteV1DataService data,
                        CalciteV1GlobalTaskService tasks, WorldLifecycleBinding worldLifecycle,
                        CalciteV1Commands commands, CalciteV1WorldBlocks worldBlocks) {
            this(permissions, data, tasks, worldLifecycle, commands, worldBlocks, null, null, null);
        }
        public Services(CalciteV1PermissionService permissions, CalciteV1DataService data,
                        CalciteV1GlobalTaskService tasks) {
            this(permissions, data, tasks, null, null, null);
        }
        public Services(CalciteV1PermissionService permissions, CalciteV1DataService data,
                        CalciteV1GlobalTaskService tasks, WorldLifecycleBinding worldLifecycle) {
            this(permissions, data, tasks, worldLifecycle, null, null);
        }
        public Services(CalciteV1PermissionService permissions, CalciteV1DataService data,
                        CalciteV1GlobalTaskService tasks, WorldLifecycleBinding worldLifecycle,
                        CalciteV1Commands commands) {
            this(permissions, data, tasks, worldLifecycle, commands, null);
        }
        public Services {
            language = calcite.world.PackedStockLanguage.retain(language);
            Objects.requireNonNull(permissions); Objects.requireNonNull(data); Objects.requireNonNull(tasks);
        }
    }

    /** The output is publishable data only; a negative status keeps logs but drops staged output. */
    public record Result(int status, byte[] output, List<CalciteV1Core.Log> logs,
                         List<CalciteV1Commands.Reply> replies) {
        public Result(int status, byte[] output, List<CalciteV1Core.Log> logs) {
            this(status, output, logs, List.of());
        }
        public Result { output = output.clone(); logs = List.copyOf(logs); replies = List.copyOf(replies); }
        @Override public byte[] output() { return output.clone(); }
    }

    private final Thread owner = Thread.currentThread();
    private final String plugin;
    private final long granted, features;
    private final CalciteV1EventRegistration.Binding registration;
    private final Hooks hooks;
    private Services services;
    private boolean stagedMenuLoad;
    void stageMenuLoad(){require(State.NEW);if(services!=null)throw new IllegalStateException("live services already bound");stagedMenuLoad=true;}
    void activateMenuLoad(Services live,CalciteV1VirtualMenus owner,CalciteV1ConnectionPosts posts,CalciteV1GuestMailbox mail){
        require(State.LOADED);if(!stagedMenuLoad||services!=null||plan==null||!plan.channels().isEmpty())throw new IllegalStateException("not a prepared menu reload");
        services=Objects.requireNonNull(live);virtualMenus=Objects.requireNonNull(owner);virtualMenus.enable(plugin);
        connectionPosts=Objects.requireNonNull(posts);guestMail=Objects.requireNonNull(mail);stagedMenuLoad=false;
    }
    private State state = State.NEW;
    private CalciteV1ConnectionPosts connectionPosts;
    private CalciteV1GuestMailbox guestMail;
    private boolean stockWorldStateProfile;
    void bindStockWorldStateProfile(){require(State.NEW);stockWorldStateProfile=true;}
    private CalciteV1VirtualMenus virtualMenus;
    void bindVirtualMenus(CalciteV1VirtualMenus owner){require(State.NEW);virtualMenus=Objects.requireNonNull(owner);virtualMenus.enable(plugin);}
    void bindGuestMail(CalciteV1GuestMailbox mail){require(State.NEW);guestMail=Objects.requireNonNull(mail);}
    public void bindConnectionPosts(CalciteV1ConnectionPosts posts){require(State.NEW);connectionPosts=Objects.requireNonNull(posts);}
    private boolean measureCpu;
    private CalciteV1RawTickMeter rawTick;
    @FunctionalInterface interface CallbackSettlement {void accept(int kind,int status,CalciteV1Core core);}
    private CallbackSettlement callbackSettlement;
    void bindMeasuredCpu(boolean enabled){require(State.NEW);measureCpu=enabled;}
    void bindRawTickMeter(CalciteV1RawTickMeter meter){
        require(State.NEW);rawTick=Objects.requireNonNull(meter);
    }
    void bindCallbackSettlement(CallbackSettlement report){
        require(State.NEW);if(callbackSettlement!=null)throw new IllegalStateException("callback settlement already bound");
        callbackSettlement=Objects.requireNonNull(report);
    }
    CalciteV1RawTickMeter rawTick(){return rawTick;}
    private byte[] targets = EMPTY;
    private CalciteV1EventRegistration.Plan plan;
    private CalciteV1Registry.Stage registryView;
    private boolean customAccepted, providersAccepted;
    private long serial;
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

    private int settleCallback(CalciteV1RawTickMeter meter,long began,int kind,int status,CalciteV1Core core){
        boolean over=false;
        if(meter!=null){
            // Take the original raw end first, then measure the separate CPU
            // diagnostic. CPU sampling cannot reduce or restart the guard.
            long ended=System.nanoTime();
            long cpuBegan=core.managedCallCpuStartNanos();
            long cpuEnded=meter.realDiagnostics()&&cpuBegan>=0?CalciteV1Core.currentThreadCpuNanos():-1;
            over=meter.finish(began,ended,cpuBegan,cpuEnded);
        }
        if(over){
            // Native Guard.settle chooses CLOCK_OVER before interpreting a returned
            // status. Keep the existing hard limit even if the backend also failed.
            // Report just this verdict, before the service transactions settle.
            core.lastError(String.format(java.util.Locale.ROOT,"%.6f ms / 10 ms",meter.spent()/1e6));
            status=-15;
        }
        if(callbackSettlement!=null)callbackSettlement.accept(kind,status,core);
        return status;
    }

    public State state() { checkOwner(); return state; }
    public byte[] targets() { checkOwner(); return targets.clone(); }
    public Optional<CalciteV1EventRegistration.Plan> registrations() { checkOwner(); return Optional.ofNullable(plan); }

    public Result load() {
        return load(0);
    }

    public Result load(long tick) {
        require(State.NEW);
        var binding = registration;
        if (services != null && services.customEvents() != null) {
            var owners = new java.util.HashMap<>(registration.liveCustomEventOwners());
            owners.putAll(services.customEvents().liveOwners());
            binding = new CalciteV1EventRegistration.Binding(registration.nextSubscription(), owners,registration.configChannels());
        }
        var staged = new CalciteV1EventRegistration.Stage(plugin, binding);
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

    /** Consume a queued player message only after the cohort resolves its live incarnation again. */
    Result playerMessage(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long player,
                         long channel,byte[] input,long tick){
        require(State.LOADED);
        var subject=players.session(CalciteV1.Scope.REGION.code(),player);
        if(subject==null||subject.departing()||!region.owns(subject)||input.length>MAX_INPUT)
            throw new IllegalArgumentException("message player is outside its current owner");
        return run(Phase.CALL,3,channel,input,hooks.call(),null,tick,
                new RegionBinding(players,new CalciteV1AdmissionView(region,null),null));
    }

    Result residentMessage(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,
                           CalciteV1GuestMailbox.Resident target,long channel,byte[] input,long tick){
        require(State.LOADED);
        var subject=directory.entity(target.entity());
        if(!target.matches(subject)||subject.saved()==null||!region.owns(subject)||input.length>MAX_INPUT)
            throw new IllegalArgumentException("resident message outside exact held owner");
        return run(Phase.CALL,3,channel,input,hooks.call(),null,tick,
                new RegionBinding(directory,new CalciteV1AdmissionView(region,null),null));
    }

    Result chunkMessage(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,
                        CalciteV1WorldBlocks.MailChunk target,long channel,byte[] input,long tick){
        require(State.LOADED);
        if(services.worldBlocks()==null||!services.worldBlocks().currentMailChunk(target)
                ||region.world()!=target.world()||region.id()!=target.region()||input.length>MAX_INPUT)
            throw new IllegalArgumentException("chunk message lost its FULL permit");
        return run(Phase.CALL,3,channel,input,hooks.call(),null,tick,
                new RegionBinding(directory,new CalciteV1AdmissionView(region,null),null));
    }

    /** Only the cohort's committed, read-only global-event route enters here, not generic calls/tasks. */
    Result readOnlyGlobalEvent(long target, byte[] input, long tick) {
        require(State.LOADED);
        var info = CalciteV1EventMapping.byId((int)target).orElse(null);
        if (input.length > MAX_INPUT || info == null || !CalciteV1EventMapping.acceptsScope(info, CalciteV1.Scope.GLOBAL)
                || info.cancellable() || info.fields().stream().anyMatch(CalciteV1Catalog.Field::mutable))
            throw new IllegalArgumentException("not a read-only global event");
        var observation = new CalciteV1Core.EventState() {
            public byte[] input() { return input; }
            public int eventId() { return info.id(); }
            public int set(String field, byte[] memory, long pointer, long length) {
                return CalciteV1EventMapping.field(info, field).isPresent() ? -10 : -9;
            }
        };
        return run(Phase.CALL, 0, target, input, hooks.call(), null, tick, new RegionBinding(null, null, observation, true));
    }

    /** Editable stock weather event on the owner global phase. */
    Result stockWeatherEvent(long target,byte[] input,CalciteV1Core.EventState edits,long tick){
        require(State.LOADED);
        if(!stockWorldStateProfile||edits.eventId()!=38||(int)target!=38||input.length>MAX_INPUT)
            throw new IllegalArgumentException("invalid stock weather event");
        return run(Phase.CALL,0,target,input,hooks.call(),null,tick,new RegionBinding(null,null,edits,true));
    }

    /** Editable command-preprocess event, lent only for a verified player in its owner region. */
    Result playerCommandPreprocess(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,
            long player,long target,byte[] input,CalciteV1Core.EventState edits,long tick) {
        require(State.LOADED);
        var subject=Objects.requireNonNull(players).session(CalciteV1.Scope.REGION.code(),player);
        if(subject==null||subject.departing()||!Objects.requireNonNull(region).owns(subject)
                ||edits.eventId()!=11||(int)target!=11||input.length>MAX_INPUT)
            throw new IllegalArgumentException("command preprocess outside owning region");
        return run(Phase.CALL,0,target,input,hooks.call(),null,tick,
                new RegionBinding(players,new CalciteV1AdmissionView(region,null),edits));
    }

    /** Invoke a committed command for a live player on that player's owning region. */
    public Result playerCommand(CalciteV1AdmissionView.Region region, CalciteV1PlayerView players,
                                long player, long target, byte[] input, long tick) {
        require(State.LOADED);
        var subject = Objects.requireNonNull(players).session(CalciteV1.Scope.REGION.code(), player);
        if (subject == null || subject.departing() || !Objects.requireNonNull(region).owns(subject))
            throw new IllegalArgumentException("command sender is outside the owning region");
        if (!new CalciteV1.Handle(target).isKind(16) || input.length > MAX_INPUT)
            throw new IllegalArgumentException("invalid command");
        return run(Phase.CALL, 1, target, input, hooks.call(), null, tick,
                new RegionBinding(players, new CalciteV1AdmissionView(region, null), null));
    }

    /** Global command invoked by a player, with the authoritative player directory. */
    public Result globalPlayerCommand(CalciteV1PlayerView players, long player, long target, byte[] input, long tick) {
        require(State.LOADED);
        var subject = Objects.requireNonNull(players).session(CalciteV1.Scope.GLOBAL.code(), player);
        if (subject == null || subject.departing() || !new CalciteV1.Handle(target).isKind(16) || input.length > MAX_INPUT)
            throw new IllegalArgumentException("invalid global command sender");
        return run(Phase.CALL, 1, target, input, hooks.call(), null, tick, new RegionBinding(players, null, null, true));
    }

    /** CAL-1635 scalar suggestion: retain the command's scope and player identity, but
     * construct a dedicated read-only invocation rather than lending normal command effects. */
    Result playerSuggestion(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long player,
            long target,byte[] input,boolean global,long tick){
        require(State.LOADED);
        var scope=global?CalciteV1.Scope.GLOBAL:CalciteV1.Scope.REGION;
        var subject=Objects.requireNonNull(players).session(scope.code(),player);
        if(subject==null||subject.departing()||!global&&!Objects.requireNonNull(region).owns(subject)
                ||!new CalciteV1.Handle(target).isKind(16)||input.length>MAX_INPUT)
            throw new IllegalArgumentException("invalid command suggestion owner");
        if(serial>=0xff_ffffL*0xffff_ffffL){retire();throw new IllegalStateException("plugin context token space exhausted");}
        var meter=rawTick!=null&&rawTick.active(tick)?rawTick:null;
        if(meter!=null&&meter.hardSpent())return new Result(-15,EMPTY,List.of());
        long sequence=serial++;
        var token=CalciteV1.ContextToken.make(scope,false,(int)(sequence%0xff_ffffL)+1,sequence/0xff_ffffL+1);
        var invocation=new CalciteV1.Invocation(token,granted,features);
        // Borrow directory facts and optional permission checks only. No inventory/world-write,
        // data/task mutation, lifecycle, moderation, posts, custom event, reply or host-service loan.
        var worldView=services==null?null:services.worldLifecycle()!=null&&global
                ?services.worldLifecycle().directory().get():services.worldBlocks()!=null?services.worldBlocks().directory():null;
        var admission=global?null:new CalciteV1AdmissionView(region,null);
        long beganNanos=System.nanoTime();
        long cpuBegan=measureCpu?CalciteV1Core.currentThreadCpuNanos():-1;
        long rawBegan=meter==null?0:meter.sample(beganNanos);
        inCall=true;
        try(var permissions=services==null?null:services.permissions().begin(invocation,plugin);
            var core=CalciteV1Core.serviceLoan(invocation,plugin,input,targets,null,
                    permissions==null?null:permissions.records(),null,null,worldView,players,admission,false,null)){
            core.bindManagedCallStart(beganNanos,cpuBegan);
            if(meter!=null)core.bindRawTickBackstop(meter.remainingBackstop(),meter.diagnostics());
            core.bindReadOnlySuggestion();
            if(services!=null)core.bindLanguage(services.language());
            if(registryView!=null)core.bindRegistry(registryView);
            int status=hooks.call().invoke(new Invocation(Phase.CALL,token,1,target,input.length),core);
            status=settleCallback(meter,rawBegan,1,status,core);
            return new Result(status,status>=0?core.output():EMPTY,core.logs());
        }catch(RuntimeException|Error failure){
            retire();releaseServices(true);throw failure;
        }finally{inCall=false;}
    }

    /** A single owner-region join or quit delivery. Edits publish only on successful return. */
    public record JoinQuitResult(Result result, boolean changed, Optional<NbtCodec.Tag> message) {}

    public JoinQuitResult joinQuit(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
            CalciteV1PlayerView directory, long subject, CalciteV1JoinQuit.Event event,
            CalciteV1JoinQuit.Priority priority, int subscriptions, NbtCodec.Tag message,
            CalciteV1JoinQuit.MessageCodec codec, long tick) {
        var region = CalciteV1AdmissionView.Region.forTurn(turn, world);
        return joinQuit(region, directory, subject, event, priority, subscriptions, message, codec, tick);
    }

    /** Single-owner servers can supply their settled region ownership directly. */
    public JoinQuitResult joinQuit(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView directory, long subject, CalciteV1JoinQuit.Event event,
            CalciteV1JoinQuit.Priority priority, int subscriptions, NbtCodec.Tag message,
            CalciteV1JoinQuit.MessageCodec codec, long tick) {
        require(State.LOADED);
        Objects.requireNonNull(region); Objects.requireNonNull(event); Objects.requireNonNull(priority);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || !region.owns(player) || player.departing() != (event == CalciteV1JoinQuit.Event.QUIT))
            throw new IllegalArgumentException("join/quit subject is not owned by this region");
        byte[] input = CalciteV1JoinQuit.input(subject, message);
        var edits = new CalciteV1JoinQuit.EditState(subject, priority != CalciteV1JoinQuit.Priority.OBSERVE, codec, input);
        var binding = new RegionBinding(directory, new CalciteV1AdmissionView(region, null), edits);
        Result result = run(Phase.CALL, 0, CalciteV1JoinQuit.target(event, priority, subscriptions), input,
                hooks.call(), null, tick, binding);
        boolean changed = result.status() >= 0 && edits.touched();
        return new JoinQuitResult(result, changed, Optional.ofNullable(changed ? edits.message() : message));
    }

    /** Dispatch one regional chat route with immutable signed text and staged moderation. */
    public CalciteV1Chat.Decision chat(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,
            long subject,String message,CalciteV1Chat.Decision initial,CalciteV1JoinQuit.Priority priority,
            int subscriptions,long tick) {
        require(State.LOADED);
        var player=Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(),subject);
        if(player==null||player.departing()||!Objects.requireNonNull(region).owns(player))
            throw new IllegalArgumentException("chat subject is outside the owning region");
        var edits=new CalciteV1Chat.Stage(subject,message,initial,priority!=CalciteV1JoinQuit.Priority.OBSERVE);
        var result=run(Phase.CALL,0,CalciteV1EventRegistration.target(10,priority,subscriptions),edits.input(),
                hooks.call(),null,tick,new RegionBinding(directory,new CalciteV1AdmissionView(region,null),edits));
        return result.status()>=0?edits.decision():initial;
    }

    /** Lend one admitted player and their immutable consumed item to a committed handler. */
    public boolean cancelConsumption(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,
            long subject,NbtCodec.CompoundTag item,CalciteV1JoinQuit.Priority priority,int subscriptions,
            boolean cancelled,long tick) {
        require(State.LOADED);
        var player=Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(),subject);
        if(player==null||player.departing()||!Objects.requireNonNull(region).owns(player))
            throw new IllegalArgumentException("item-use subject is not owned by this region");
        byte[] input;
        try{input=CalciteV1ItemUse.consumptionFrame(subject,Objects.requireNonNull(item));}
        catch(IOException unrepresentable){return cancelled;}
        if(input.length>MAX_INPUT)return cancelled;
        var edits=new CalciteV1ItemUse.State(input,false,cancelled,priority!=CalciteV1JoinQuit.Priority.OBSERVE);
        var result=run(Phase.CALL,0,CalciteV1EventRegistration.target(CalciteV1ItemUse.CONSUMED,priority,subscriptions),
                input,hooks.call(),null,tick,new RegionBinding(directory,new CalciteV1AdmissionView(region,null),edits));
        return result.status()>=0?edits.cancelled()!=0:cancelled;
    }

    CalciteV1ItemDrop.Decision stockMenuDrop(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,
                                             long subject,CalciteV1ItemDrop.Decision prior,CalciteV1JoinQuit.Priority priority,
                                             int subscriptions,long tick){
        require(State.LOADED);
        var player=directory.session(CalciteV1.Scope.REGION.code(),subject);
        if(virtualMenus==null||player==null||player.departing()||!region.owns(player))return new CalciteV1ItemDrop.Decision(prior.stack(),true);
        var edits=new CalciteV1ItemDrop.State(subject,prior,priority!=CalciteV1JoinQuit.Priority.OBSERVE);
        byte[] input=edits.input();if(input.length>MAX_INPUT)return new CalciteV1ItemDrop.Decision(prior.stack(),true);
        var result=run(Phase.CALL,0,CalciteV1EventRegistration.target(16,priority,subscriptions),input,hooks.call(),null,tick,
                new RegionBinding(directory,new CalciteV1AdmissionView(region,null),edits));
        return result.status()>=0?edits.result():prior;
    }

    /** Regional click event exposes the exact menu snapshot as a read-only, one-call handle. */
    public boolean cancelInventoryClick(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,
            long subject,CalciteV1InventoryClick.Input original,CalciteV1InventoryClick.SnapshotSequence sequence,
            CalciteV1JoinQuit.Priority priority,int subscriptions,boolean cancelled,long tick){
        require(State.LOADED);
        var player=Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(),subject);
        if(player==null||player.departing()||!region.owns(player))
            throw new IllegalArgumentException("inventory click subject outside region");
        var edits=new CalciteV1InventoryClick.State(subject,sequence.next(),original,cancelled,
                priority!=CalciteV1JoinQuit.Priority.OBSERVE);
        byte[] input=edits.input();
        if(input.length>MAX_INPUT)return cancelled;
        var result=run(Phase.CALL,0,CalciteV1EventRegistration.target(19,priority,subscriptions),input,
                hooks.call(),null,tick,new RegionBinding(directory,new CalciteV1AdmissionView(region,null),edits));
        return result.status()>=0?edits.cancelled()!=0:cancelled;
    }

    /** Deliver a changed hotbar selection to one committed regional observer or handler. */
    public boolean cancelHeldSelection(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,
            long subject,int previous,int requested,CalciteV1JoinQuit.Priority priority,int subscriptions,
            boolean cancelled,long tick) {
        require(State.LOADED);
        var player=Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(),subject);
        if(player==null||player.departing()||!Objects.requireNonNull(region).owns(player)
                ||player.selectedSlot()!=previous||!CalciteV1HotbarDispatch.validSlot(previous)
                ||!CalciteV1HotbarDispatch.validSlot(requested)||previous==requested)
            throw new IllegalArgumentException("invalid owned held selection");
        var input=CalciteV1HotbarDispatch.frame(subject,previous,requested);
        var edits=new CalciteV1HotbarDispatch.Stage(input,cancelled,priority!=CalciteV1JoinQuit.Priority.OBSERVE);
        var result=run(Phase.CALL,0,CalciteV1EventRegistration.target(CalciteV1HotbarDispatch.EVENT,priority,subscriptions),
                input,hooks.call(),null,tick,new RegionBinding(directory,new CalciteV1AdmissionView(region,null),edits));
        return result.status()>=0?edits.cancelled()!=0:cancelled;
    }

    /** Observe a Play resource-pack reply on its owning player region. */
    public Result resourcePackStatus(CalciteV1AdmissionView.Region region, CalciteV1PlayerView directory,
            long subject, calcite.wire.ConfigurationPackets.ResourcePackReply reply,
            CalciteV1JoinQuit.Priority priority, int subscriptions, long tick) {
        require(State.LOADED);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || player.departing() || !Objects.requireNonNull(region).owns(player))
            throw new IllegalArgumentException("resource-pack subject is outside the owning region");
        byte[] frame = CalciteV1ResourcePackStatus.frame(reply, 0, subject);
        var state = new CalciteV1Core.EventState() {
            @Override public byte[] input() { return frame.clone(); }
            @Override public int set(String name, byte[] memory, long ptr, long length) {
                return switch (name) {
                    case "connection", "player", "pack", "action" -> -10;
                    default -> -9;
                };
            }
        };
        return run(Phase.CALL, 0, CalciteV1EventRegistration.target(57, priority, subscriptions),
                frame, hooks.call(), null, tick, new RegionBinding(directory, new CalciteV1AdmissionView(region, null), state));
    }

    public Result customPayload(CalciteV1AdmissionView.Net connection,int channel,byte[] bytes,long tick){
        require(State.LOADED);
        if((connection.protocolState()!=3&&connection.protocolState()!=4)||channel<0||bytes.length>32767)throw new IllegalArgumentException("invalid custom payload");
        return run(Phase.CALL,3,channel,bytes,hooks.call(),null,tick,new RegionBinding(null,new CalciteV1AdmissionView(null,connection),null));
    }

    public Result configurationStarted(CalciteV1AdmissionView.Net connection, calcite.wire.LoginPackets.Profile profile,
            CalciteV1JoinQuit.Priority priority,int subscriptions,long tick) {
        require(State.LOADED);
        if(connection.protocolState()!=3)throw new IllegalArgumentException("expected a configuring peer");
        var subject=connection.configuringPeer(profile);
        var players=new CalciteV1PlayerView(null,List.of(),null,List.of(),subject,null);
        var fields=new java.util.HashMap<String,NbtCodec.Tag>();
        fields.put("connection",new NbtCodec.LongTag(connection.liveConnection()));
        fields.put("player",new NbtCodec.LongTag(subject.handle()));
        byte[] frame;
        try{frame=NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields));}
        catch(IOException impossible){throw new UncheckedIOException(impossible);}
        var state=new CalciteV1Core.EventState(){
            public byte[] input(){return frame.clone();}
            public int set(String field,byte[] memory,long ptr,long len){return fields.containsKey(field)?-10:-9;}
        };
        return run(Phase.CALL,0,CalciteV1EventRegistration.target(2,priority,subscriptions),frame,hooks.call(),null,
                tick,new RegionBinding(players,new CalciteV1AdmissionView(null,connection),state));
    }

    /** Observe a configuration reply on the connection's server-owner turn. */
    public Result resourcePackStatus(CalciteV1AdmissionView.Net connection,
            calcite.wire.ConfigurationPackets.ResourcePackReply reply,
            CalciteV1JoinQuit.Priority priority, int subscriptions, long tick) {
        require(State.LOADED);
        if (Objects.requireNonNull(connection).protocolState() != 3)
            throw new IllegalArgumentException("resource-pack status requires configuration");
        byte[] frame = CalciteV1ResourcePackStatus.frame(reply, connection.liveConnection(), 0);
        var state = new CalciteV1Core.EventState() {
            @Override public byte[] input() { return frame.clone(); }
            @Override public int set(String name, byte[] memory, long ptr, long length) {
                return switch (name) {
                    case "connection", "player", "pack", "action" -> -10;
                    default -> -9;
                };
            }
        };
        return run(Phase.CALL, 0, CalciteV1EventRegistration.target(57, priority, subscriptions),
                frame, hooks.call(), null, tick, new RegionBinding(null, new CalciteV1AdmissionView(null, connection), state));
    }

    /** Deliver one movement route while the movement owner still holds the player. */
    public boolean cancelMovement(CalciteV1AdmissionView.Region region, CalciteV1PlayerView directory,
            long subject, CalciteV1MovementDispatch.Event event,
            calcite.game.AuthoritativeMovement.Proposed move, CalciteV1JoinQuit.Priority priority,
            int subscriptions, boolean cancelled, long tick) {
        require(State.LOADED);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || player.departing() || !Objects.requireNonNull(region).owns(player))
            throw new IllegalArgumentException("movement subject is outside the owning region");
        byte[] input = CalciteV1MovementDispatch.liveFrame(event, subject, move);
        var edits = CalciteV1MovementDispatch.liveState(event, input, priority != CalciteV1JoinQuit.Priority.OBSERVE, cancelled);
        var result = run(Phase.CALL, 0, CalciteV1EventRegistration.target(event.id, priority, subscriptions),
                input, hooks.call(), null, tick, new RegionBinding(directory, new CalciteV1AdmissionView(region, null), edits));
        return result.status() >= 0 ? edits.cancelled() != 0 : cancelled;
    }

    /** Observe a settled world change with the player lent by the destination region. */
    public Result changedWorld(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,
            long subject,long from,long to,CalciteV1JoinQuit.Priority priority,int subscriptions,long tick) {
        require(State.LOADED);
        var player=Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(),subject);
        if(player==null||player.departing()||!Objects.requireNonNull(region).owns(player)
                ||to!=region.world()||from==to||!new CalciteV1.Handle(from).isKind(CalciteV1WorldView.WORLD_KIND))
            throw new IllegalArgumentException("world change is not owned by the destination region");
        var fields=new java.util.LinkedHashMap<String,NbtCodec.Tag>();
        // Native JavaHashMap order: from in bucket 10, to in 11, player in 15.
        fields.put("from",new NbtCodec.LongTag(from));
        fields.put("to",new NbtCodec.LongTag(to));
        fields.put("player",new NbtCodec.LongTag(subject));
        byte[] input;
        try {input=NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields));}
        catch(IOException impossible){throw new IllegalStateException("fixed-size world change payload",impossible);}
        var event=new CalciteV1Core.EventState(){
            @Override public byte[] input(){return input;}
            @Override public int set(String name,byte[] memory,long pointer,long length){
                return fields.containsKey(name)?-10:-9;
            }
        };
        return run(Phase.CALL,0,CalciteV1EventRegistration.target(8,priority,subscriptions),input,hooks.call(),
                null,tick,new RegionBinding(directory,new CalciteV1AdmissionView(region,null),event));
    }

    /** Dispatch a use on a peer or an owner-captured resident before applying its effects. */
    public InteractionResult interactEntity(CalciteV1AdmissionView.Region region, CalciteV1PlayerView directory,
            long source, long subject, int hand, CalciteV1JoinQuit.Priority priority,
            int subscriptions, boolean cancelled, long tick) {
        require(State.LOADED);
        if (hand < 0 || hand > 1 || source == subject) throw new IllegalArgumentException("invalid interaction");
        var from = directory.session(CalciteV1.Scope.REGION.code(), source);
        if (from == null || !region.owns(from))
            throw new IllegalArgumentException("interaction source is outside the owning region");
        var handle = new CalciteV1.Handle(subject);
        long entity;
        if (handle.isKind(2) && handle.index() >= 0x8000_0000L) {
            var loan = directory.entity(subject);
            if (loan == null || !region.owns(loan) || loan.snapshot().entity() != subject)
                throw new IllegalArgumentException("interaction resident is outside the owning region");
            entity = subject;
        } else {
            var to = directory.session(CalciteV1.Scope.REGION.code(), subject);
            if (to == null || !region.owns(to))
                throw new IllegalArgumentException("interaction peer is outside the owning region");
            entity = CalciteV1AdmissionView.kindOf(subject, 2);
        }
        var edits = new InteractionState(source, entity, hand, cancelled,
                priority != CalciteV1JoinQuit.Priority.OBSERVE);
        long target = CalciteV1EventRegistration.target(13, priority, subscriptions);
        var result = run(Phase.CALL, 0, target, edits.input(), hooks.call(), null, tick,
                new RegionBinding(directory, new CalciteV1AdmissionView(region, null), edits));
        return new InteractionResult(result, result.status() >= 0 ? edits.cancelled() != 0 : cancelled);
    }

    public record InteractionResult(Result result, boolean cancelled) {}

    /** Invoke one placement listener on the owning region before the world edit. */
    public PlacementResult blockPlacement(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,
            long subject,calcite.world.BlockPos pos,calcite.world.BlockPos against,int state,
            CalciteV1JoinQuit.Priority priority,int subscriptions,boolean cancelled,long tick) {
        require(State.LOADED);
        var player=Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(),subject);
        if(player==null||player.departing()||!Objects.requireNonNull(region).owns(player))
            throw new IllegalArgumentException("placement subject is outside the owning region");
        var input=new CalciteV1BlockPlacement.Input(pos,against,Integer.toUnsignedLong(state));
        var edits=new CalciteV1BlockPlacement.State(subject,input,cancelled,priority!=CalciteV1JoinQuit.Priority.OBSERVE);
        long target=CalciteV1EventRegistration.target(15,priority,subscriptions);
        var result=run(Phase.CALL,0,target,edits.input(),hooks.call(),null,tick,
                new RegionBinding(directory,new CalciteV1AdmissionView(region,null),edits));
        return result.status()>=0?new PlacementResult(result,edits.state(),edits.cancelled()!=0)
                :new PlacementResult(result,state,cancelled);
    }
    public record PlacementResult(Result result,int state,boolean cancelled) {}

    /** Invoke one pre-break listener with the already generated stock drops. */
    public BreakResult blockBreak(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,long subject,
            calcite.world.BlockPos pos,int state,List<NbtCodec.CompoundTag> drops,
            CalciteV1JoinQuit.Priority priority,int subscriptions,boolean cancelled,long tick) {
        require(State.LOADED);
        var player=Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(),subject);
        if(player==null||player.departing()||!Objects.requireNonNull(region).owns(player))
            throw new IllegalArgumentException("break subject is outside the owning region");
        var input=new CalciteV1BlockBreak.Input(pos,Integer.toUnsignedLong(state),0,List.of());
        var list=new NbtCodec.ListTag(drops.isEmpty()?0:10,new java.util.ArrayList<NbtCodec.Tag>(drops));
        var edits=new CalciteV1BlockBreak.State(subject,input,CalciteV1BlockBreak.Phase.PROJECTED,cancelled,
                priority!=CalciteV1JoinQuit.Priority.OBSERVE,list,false);
        long target=CalciteV1EventRegistration.target(14,priority,subscriptions);
        var result=run(Phase.CALL,0,target,edits.input(),hooks.call(),null,tick,
                new RegionBinding(directory,new CalciteV1AdmissionView(region,null),edits));
        return result.status()>=0?new BreakResult(result,edits.cancelled()!=0,edits.dropsCleared())
                :new BreakResult(result,cancelled,false);
    }
    public record BreakResult(Result result,boolean cancelled,boolean clearDrops) {}

    /** Dispatch a projectile hit owned by the live dimension, before its effects. */
    public ProjectileResult projectileHit(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,
            long projectile,long entity,calcite.world.BlockPos pos,CalciteV1JoinQuit.Priority priority,
            int subscriptions,boolean cancelled,long tick) {
        require(State.LOADED);
        var edits=new CalciteV1ProjectileHit(projectile,entity,pos,cancelled,priority!=CalciteV1JoinQuit.Priority.OBSERVE);
        long target=CalciteV1EventRegistration.target(29,priority,subscriptions);
        var result=run(Phase.CALL,0,target,edits.input(),hooks.call(),null,tick,
                new RegionBinding(Objects.requireNonNull(directory),
                        new CalciteV1AdmissionView(Objects.requireNonNull(region),null),edits));
        return new ProjectileResult(result,result.status()>=0?edits.cancelled()!=0:cancelled);
    }
    public record ProjectileResult(Result result,boolean cancelled) {}

    boolean pistonEvent(int event,CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,byte[] frame,
                       CalciteV1JoinQuit.Priority priority,int subscriptions,boolean cancelled,long tick){
        require(State.LOADED);
        var edits=new CalciteV1Core.EventState(){
            private boolean veto=cancelled;
            public int eventId(){return event;}
            public byte[] input(){return frame;}
            public boolean canCancel(){return event==37&&priority!=CalciteV1JoinQuit.Priority.OBSERVE;}
            public int cancelled(){return veto?1:0;}
            public int cancel(boolean b){if(!canCancel())return -10;veto=b;return 0;}
            public int set(String key,byte[] memory,long ptr,long length){
                var field=CalciteV1EventMapping.field(CalciteV1EventMapping.byId(event).orElseThrow(),key);
                return field.isPresent()||event==37&&(key.equals("destroyed")||key.equals("affected"))?-10:-9;
            }
        };
        var result=run(Phase.CALL,0,CalciteV1EventRegistration.target(event,priority,subscriptions),frame,hooks.call(),null,tick,
                new RegionBinding(directory,new CalciteV1AdmissionView(region,null),edits));
        return result.status()<0?cancelled:edits.cancelled()!=0;
    }

    calcite.runtime.LiveItemEntities.DamageDecision entityDamage(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView directory,CalciteV1EntitySnapshot victim,long source,long attacker,
            CalciteV1JoinQuit.Priority priority,int subscriptions,calcite.runtime.LiveItemEntities.DamageDecision previous,long tick){
        require(State.LOADED);
        var edits=new CalciteV1EntityDamage(victim,source,attacker,previous,priority!=CalciteV1JoinQuit.Priority.OBSERVE);
        var result=run(Phase.CALL,0,CalciteV1EventRegistration.target(25,priority,subscriptions),edits.input(),hooks.call(),null,tick,
                new RegionBinding(directory,new CalciteV1AdmissionView(region,null),edits));
        return result.status()<0?previous:edits.decision();
    }

    calcite.runtime.LiveItemEntities.HealDecision entityHeal(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView directory,CalciteV1EntitySnapshot victim,String reason,
            CalciteV1JoinQuit.Priority priority,int subscriptions,calcite.runtime.LiveItemEntities.HealDecision previous,long tick){
        require(State.LOADED);
        var edits=new CalciteV1EntityHeal(victim,reason,previous,priority!=CalciteV1JoinQuit.Priority.OBSERVE);
        var result=run(Phase.CALL,0,CalciteV1EventRegistration.target(27,priority,subscriptions),edits.input(),hooks.call(),null,tick,
                new RegionBinding(directory,new CalciteV1AdmissionView(region,null),edits));
        return result.status()<0?previous:edits.decision();
    }

    /** Dispatch a natural spawn while its reserved identity is still owned by the world. */
    public EntitySpawnResult entitySpawn(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,
            CalciteV1EntitySnapshot snapshot,int reason,CalciteV1JoinQuit.Priority priority,int subscriptions,
            boolean cancelled,long tick) {
        require(State.LOADED);
        var edits=new CalciteV1EntitySpawn(snapshot,reason,cancelled,priority!=CalciteV1JoinQuit.Priority.OBSERVE);
        long target=CalciteV1EventRegistration.target(23,priority,subscriptions);
        var result=run(Phase.CALL,0,target,edits.input(),hooks.call(),null,tick,
                new RegionBinding(Objects.requireNonNull(directory),
                        new CalciteV1AdmissionView(Objects.requireNonNull(region),null),edits));
        return new EntitySpawnResult(result,result.status()>=0?edits.cancelled()!=0:cancelled);
    }
    Result chunkEvent(CalciteV1AdmissionView.Region region,long target,byte[] frame,long tick) {
        require(State.LOADED);
        var info=CalciteV1Catalog.event((int)target);
        if(info==null || (info.id()!=33 && info.id()!=34))throw new IllegalArgumentException("not a chunk event");
        var observation=new CalciteV1Core.EventState() {
            public int eventId(){return info.id();}
            public byte[] input(){return frame;}
            public int set(String key,byte[] memory,long at,long length){
                return CalciteV1EventMapping.field(info,key).isPresent() ? -10 : -9;
            }
        };
        return run(Phase.CALL,0,target,frame,hooks.call(),null,tick,
                new RegionBinding(null,new CalciteV1AdmissionView(region,null),observation));
    }

    public record EntitySpawnResult(Result result,boolean cancelled) {}

    private static final class InteractionState implements CalciteV1Core.EventState {
        private final byte[] input;
        private final boolean mutable;
        private boolean cancelled;
        InteractionState(long player, long entity, int hand, boolean cancelled, boolean mutable) {
            this.cancelled = cancelled; this.mutable = mutable;
            var fields = new java.util.LinkedHashMap<String, NbtCodec.Tag>();
            fields.put("player", new NbtCodec.LongTag(player));
            fields.put("entity", new NbtCodec.LongTag(entity));
            fields.put("hand", new NbtCodec.IntTag(hand));
            try { input = NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields)); }
            catch (IOException impossible) { throw new IllegalStateException(impossible); }
        }
        @Override public byte[] input() { return input; }
        @Override public boolean canCancel() { return mutable; }
        @Override public int cancel(boolean value) {
            if (!canCancel()) return -10;
            cancelled = value; return 0;
        }
        @Override public int cancelled() { return cancelled ? 1 : 0; }
        @Override public int set(String name, byte[] memory, long ptr, long length) {
            return name.equals("player") || name.equals("entity") || name.equals("hand") ? -10 : -9;
        }
    }

    Result virtualMenuEvent(CalciteV1AdmissionView.Region region,CalciteV1PlayerView directory,long subject,
                            CalciteV1VirtualMenus.Notice n,long target,long tick){
        var event=n.event();var fields=new java.util.LinkedHashMap<String,NbtCodec.Tag>();
        fields.put("uuid",new NbtCodec.StringTag(n.player().id().toString()));fields.put("view",new NbtCodec.LongTag(n.view()));
        fields.put("key",new NbtCodec.LongTag(n.key()));fields.put("phase",new NbtCodec.IntTag(event.phase().ordinal()));
        fields.put("size",new NbtCodec.IntTag(n.size()));
        java.util.List<calcite.wire.ScalarItemStacks.Stack> visible=null;
        if(event.phase()==calcite.runtime.LocalStockMenu.Phase.CLICK){
            var click=event.click();fields.put("slot",new NbtCodec.IntTag(click.slot()));fields.put("button",new NbtCodec.IntTag(click.button()));
            fields.put("action",new NbtCodec.IntTag(click.rawInput()));visible=event.visible();
            if(event.carried()!=null)try{fields.put("carried",NbtCodec.readNetwork(CalciteV1VirtualMenus.item(event.carried())));}
            catch(IOException invalid){throw new UncheckedIOException(invalid);}
        }else if(event.phase()==calcite.runtime.LocalStockMenu.Phase.CLOSED&&n.interactive())visible=event.top();
        if(subject!=0)fields.put("player",new NbtCodec.LongTag(subject));
        if(visible!=null)fields.put("inventory",new NbtCodec.LongTag(n.snapshot()));
        final long snapshot=visible==null?0:n.snapshot();final java.util.List<calcite.wire.ScalarItemStacks.Stack> slots=visible==null?List.of():visible;
        try{
            var ordered=new java.util.HashMap<String,NbtCodec.Tag>();fields.forEach(ordered::put);
            byte[] frame=NbtCodec.writeNetwork(new NbtCodec.CompoundTag(new java.util.LinkedHashMap<>(ordered)));
            var state=new CalciteV1Core.EventInventory(){
                public byte[] input(){return frame;}public long snapshot(){return snapshot;}public int size(){return slots.size();}
                public byte[] item(int slot){try{return CalciteV1VirtualMenus.item(slots.get(slot));}catch(IOException invalid){throw new UncheckedIOException(invalid);}}
                public int set(String name,byte[] memory,long p,long len){return fields.containsKey(name)?-10:-9;}
            };
            return run(Phase.CALL,0,target,frame,hooks.call(),null,tick,new RegionBinding(directory,new CalciteV1AdmissionView(region,null),state));
        }catch(IOException invalid){throw new UncheckedIOException(invalid);}
    }

    private record RegionBinding(CalciteV1PlayerView players, CalciteV1AdmissionView admission,
                                 CalciteV1Core.EventState edits, boolean global) {
        private RegionBinding(CalciteV1PlayerView players, CalciteV1AdmissionView admission, CalciteV1Core.EventState edits) {
            this(players, admission, edits, false);
        }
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
            releaseServices(false);
        }
    }

    private Result run(Phase phase, int kind, long target, byte[] input, Hook hook,
                       CalciteV1EventRegistration.Stage staged, long tick) {
        return run(phase, kind, target, input, hook, staged, tick, null);
    }

    private Result run(Phase phase, int kind, long target, byte[] input, Hook hook,
                       CalciteV1EventRegistration.Stage staged, long tick, RegionBinding region) {
        if (serial >= 0xff_ffffL * 0xffff_ffffL) {
            retire();
            throw new IllegalStateException("plugin context token space exhausted");
        }
        var scope = region != null && region.admission() != null && region.admission().net() != null
                ? CalciteV1.Scope.NET : region == null || region.global() ? CalciteV1.Scope.GLOBAL : CalciteV1.Scope.REGION;
        var meter=phase==Phase.CALL&&kind>=0&&kind<=3&&scope!=CalciteV1.Scope.NET
                &&rawTick!=null&&rawTick.active(tick)?rawTick:null;
        // Skipped calls never enter the guest or accrue another fault.
        if(meter!=null&&meter.hardSpent())return new Result(-15,EMPTY,List.of());
        long sequence = serial++;
        var token = CalciteV1.ContextToken.make(scope, phase == Phase.LOAD,
                (int)(sequence % 0xff_ffffL) + 1, sequence / 0xff_ffffL + 1);
        var invocation = new CalciteV1.Invocation(token, granted, features);
        var worlds = services == null || region != null && !region.global() ? null : services.worldLifecycle();
        var blocks = services != null && services.worldBlocks() != null && region != null && !region.global()
                && region.admission() != null && region.admission().region() != null
                ? services.worldBlocks().bind(region.admission()) : null;
        var worldView = worlds != null ? worlds.directory().get()
                : services != null && services.worldBlocks() != null ? services.worldBlocks().directory() : null;
        if (services != null && services.worldBlocks() != null)
            services.worldBlocks().settleChunkRecords(services.data());
        long beganNanos=System.nanoTime();
        long cpuBegan=measureCpu?CalciteV1Core.currentThreadCpuNanos():-1;
        long rawBegan=meter==null?0:meter.sample(beganNanos);
        inCall = true;
        try (var permissions = services == null ? null : services.permissions().begin(invocation, plugin);
             var data = services == null ? null : openData(invocation,input);
             var tasks = services == null ? null : services.tasks().begin(invocation,plugin,tick,input);
             var commands = services == null || services.commands() == null ? null : services.commands().begin(invocation, plugin);
             var registry = phase == Phase.LOAD && services != null && services.registry() != null
                     ? services.registry().begin(plugin) : null;
             var providers = phase == Phase.LOAD && services != null && services.providers() != null
                     ? services.providers().begin(plugin) : null;
             var lifecycle = worlds == null ? null : CalciteV1WorldLifecycle.begin(worlds.snapshot(), invocation, plugin);
             var hostLoan = services == null || services.hostServices() == null ? null
                     : services.hostServices().begin(plugin, invocation, worldView,
                             region == null ? null : region.players(), region == null ? null : region.admission(),
                             phase == Phase.CALL && kind >= 0 && kind <= 2 &&
                                     (worlds == null || worlds.authority().get().globalAuthority()));
             var core = CalciteV1Core.serviceLoan(invocation,plugin,input,targets,staged,
                     permissions==null?null:permissions.records(),data==null?null:data.records(),
                     tasks==null?null:tasks.records(), worldView,
                     region==null?null:region.players(), region==null?null:region.admission(),
                     region!=null && region.edits()!=null, region==null?null:region.edits())) {
            core.bindManagedCallStart(beganNanos,cpuBegan);
            if(meter!=null)core.bindRawTickBackstop(meter.remainingBackstop(),meter.diagnostics());
            if (services != null && phase != Phase.LOAD) core.bindLanguage(services.language());
            if (scope!=CalciteV1.Scope.NET && phase==Phase.CALL && connectionPosts!=null)core.bindConnectionPosts(connectionPosts);
            if(phase==Phase.CALL&&guestMail!=null)core.bindGuestMail(guestMail.stage(plugin));
            if(virtualMenus!=null&&phase!=Phase.UNLOAD)core.bindVirtualMenus(virtualMenus.stage(plugin,
                    region==null?null:region.players(),region==null?null:region.admission()));
            if (lifecycle != null) core.bindWorldLifecycle(lifecycle);
            if (hostLoan != null) core.bindHostServices(hostLoan);
            if(stockWorldStateProfile)core.bindStockWorldStateProfile();
            if (commands != null) core.bindCommands(commands);
            if (blocks != null) {
                core.bindWorldBlocks(blocks);
                if (blocks.bindsChunks()) data.bindChunks(blocks::chunkOwner);
            }
            if (registry != null || registryView != null) core.bindRegistry(registry != null ? registry : registryView);
            if (providers != null) core.bindProviders(providers);
            var custom = services == null || services.customEvents() == null ? null : services.customEvents().stage(plugin);
            if (custom != null) core.bindCustomEvents(custom, services.customEvents().fire());
            if(stagedMenuLoad&&phase==Phase.LOAD)core.onlyMenuRegistration();
            int status = hook.invoke(new Invocation(phase, token, kind, target, input.length), core);
            if(stagedMenuLoad&&phase==Phase.LOAD&&core.menuRegistrationRefused())status=CalciteV1.UNSUPPORTED;
            if(phase==Phase.CALL)status=settleCallback(meter,rawBegan,kind,status,core);
            if (phase == Phase.UNLOAD && status == CalciteV1.UNSUPPORTED) status = CalciteV1.OK;
            if (lifecycle != null) {
                var batch = lifecycle.finish(status >= 0);
                if (status >= 0 && !batch.proposals().isEmpty() && !worlds.accept(batch))
                    return new Result(-12, EMPTY, core.logs());
            }
            var replies = commands == null ? List.<CalciteV1Commands.Reply>of() : commands.finish(status >= 0);
            var result=new Result(status,status>=0?core.output():EMPTY,core.logs(),replies);
            if (status>=0 && services!=null) {
                data.finish(true);
                tasks.finish(true);
                permissions.finish(true);
                if (registry != null) { registry.finish(true); registryView = registry; }
                if (providers != null) { providers.finish(true); providersAccepted = true; }
                if (phase == Phase.LOAD && custom != null) {
                    services.customEvents().accept(custom, staged.plan());
                    customAccepted = true;
                }
            }
            if (blocks != null) blocks.finish(status >= 0);
            if (hostLoan != null) hostLoan.finish(status >= 0);
            core.finishConnectionState(status >= 0);
            core.finishGuestMail(status >= 0);
            if(!core.finishVirtualMenus(status>=0))return new Result(-12,EMPTY,core.logs());
            return result;
        } catch (RuntimeException | Error stopped) {
            retire();
            releaseServices(phase == Phase.CALL);
            throw stopped;
        } finally {
            inCall = false;
        }
    }

    private CalciteV1DataService.Loan openData(CalciteV1.Invocation invocation,byte[] input) {
        try { return services.data().begin(invocation,plugin,input); }
        catch (IOException failure) { throw new UncheckedIOException(failure); }
    }

    void disable() {
        checkOwner();
        if (inCall) throw new IllegalStateException("cannot disable a running hook");
        retire();
        releaseServices(true);
    }

    private void releaseServices(boolean disabled) {
        if(virtualMenus!=null)virtualMenus.disable(plugin);
        if (services!=null) {
            services.tasks().forgetPlugin(plugin);
            services.permissions().forgetPlugin(plugin);
            services.data().forgetPlugin(plugin);
            if (services.commands() != null) services.commands().forgetPlugin(plugin);
            if (customAccepted && services.customEvents() != null) {
                services.customEvents().forget(plugin);
                customAccepted = false;
            }
            if (providersAccepted && services.providers() != null) {
                var providers = services.providers();
                if (!disabled) providers.forget(plugin);
                else if (providers.disable(plugin) && services.permissions().anyOpenDefaults()) {
                    System.err.println("plugin " + plugin + " no longer decides permissions; "
                            + (providers.usesFallback() ? "using registered defaults" : "open nodes require operator level 4"));
                }
                providersAccepted = false;
            }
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
        releaseServices(false);
    }
}
