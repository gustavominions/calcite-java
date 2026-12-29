package calcite.plugin;

import calcite.game.MobEffects;
import calcite.runtime.StatisticRegistry;
import calcite.runtime.StatisticRegistry.Builtin;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PlayParticlePackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.StockItemEnchantments;
import calcite.world.BlockStateSyntax;
import calcite.world.ChunkPos;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Objects;
import java.util.UUID;

/**
 * Standalone byte-array implementation of a calcite_v1 subset.
 * Not an engine, and does not advertise or implement the entire core feature.
 */
public final class CalciteV1Core implements AutoCloseable {
    private static final int ABI_VERSION = (CalciteV1Catalog.ABI_MAJOR << 16) | CalciteV1Catalog.ABI_MINOR;
    private static final int BAD_ARGUMENT = -1;
    private static final int BAD_HANDLE = -2;
    private static final int STALE_HANDLE = -3;
    private static final int NOT_FOUND = -9;
    private static final int DENIED = -10;
    private static final int BAD_UTF8 = -13;
    private static final int BAD_LAYOUT = -14;
    private static final int BUDGET_EXCEEDED = -15;
    private static final int INTERNAL = -19;
    private static final int LOG_BYTES = 65_536;
    private static final int LOG_LINES = 128;
    private static final int INVENTORY_KIND = 5;
    private static final int REGISTRY_ENTRY_KIND = 6;
    private static final int REGISTRY_COUNT = 25;
    private static final int ITEM_REGISTRY = 1;
    private static final int BLOCK_ENTITY_REGISTRY = 3;
    private static final int FLUID_REGISTRY = 4;
    private static final int SOUND_REGISTRY = 7;
    private static final int PARTICLE_REGISTRY = 8;
    private static final int EFFECT_REGISTRY = 9;
    private static final List<String> STOCK_FLUIDS = List.of("minecraft:empty", "minecraft:water", "minecraft:lava");
    private static final int ITEM_COMPONENT_REGISTRY = 11;
    private static final List<Component> INSPECTABLE_ITEM_COMPONENTS = List.of(
            Component.DAMAGE, Component.REPAIR_COST, Component.UNBREAKABLE, Component.GLINT_OVERRIDE,
            Component.MAX_STACK_SIZE, Component.MAX_DAMAGE, Component.WAXED,
            Component.DYE, Component.DYED_COLOR, Component.BASE_COLOR, Component.MAP_ID, Component.RARITY,
            Component.ITEM_MODEL, Component.BREAK_SOUND, Component.FOOD, Component.ENCHANTMENTS, Component.STORED_ENCHANTMENTS);
    private static final NbtCodec.Limits ITEM_PATCH_LIMIT = new NbtCodec.Limits(64, 65_536, 2_097_152, 1_048_576);
    private static final int TASK_KIND = 7;
    private static final int SCRATCH_KIND = 8;
    private static final int SCRATCH_BYTES = 8 * 1_048_576;
    private static final long TARGETS = CalciteV1.Handle.make(SCRATCH_KIND, 0, 1).raw();

    private final CalciteV1.Invocation invocation;
    private final Thread owner = Thread.currentThread();
    private final byte[] pluginId;
    private final byte[] input;
    private final byte[] targets;
    private final CalciteV1ChunkView chunkView;
    private final CalciteV1WorldView worldView;
    private final CalciteV1PlayerView playerView;
    private final CalciteV1AdmissionView admission;
    private final boolean joinQuitEvent;
    private final EventState eventEdits;
    private final SessionRecords sessionRecords;
    private final TaskRecords taskRecords;
    private final CalciteV1DensityStage densityStage;
    private final CalciteV1EventRegistration.Stage registration;
    private final ScratchSequence scratchSequence;
    private Map<Long, byte[]> scratch;
    private int scratchLeft = SCRATCH_BYTES;
    private final List<Log> logs = new ArrayList<>();
    private byte[] error = new byte[0];
    // Native CAL-2904 keeps the generic function/status pair until asked for
    // its words. An explicitly supplied host detail remains a byte snapshot.
    private boolean genericFailure;
    private int failedFunction,failedStatus;
    private byte[] output = new byte[0];
    private byte[] kept;
    private byte[] connectionWrite;
    private ArrayList<calcite.wire.ConfigurationPackets.CustomPayload> payloadSends;
    private int connectionWriteCost;
    private CalciteV1GuestMailbox.Stage guestMail;
    private CalciteV1VirtualMenus.Stage virtualMenus;
    void bindVirtualMenus(CalciteV1VirtualMenus.Stage stage){virtualMenus=stage;}
    boolean finishVirtualMenus(boolean accept){return virtualMenus==null||virtualMenus.finish(accept);}
    void bindGuestMail(CalciteV1GuestMailbox.Stage stage){guestMail=stage;}
    void finishGuestMail(boolean accept){if(guestMail!=null){guestMail.finish(accept);guestMail=null;}}
    private int guestMessage(int id,byte[] memory,long[] args){
        if(guestMail==null)return CalciteV1.UNSUPPORTED;
        String recipient;
        long channel,ptr,len,player=0;
        CalciteV1GuestMailbox.Resident resident=null;
        CalciteV1WorldBlocks.MailChunk chunk=null;
        if(id==92){
            if(args[5]>3)return BAD_ARGUMENT;
            if(args[5]!=0)return CalciteV1.UNSUPPORTED;
            if(args[0]==1){
                if(invocation.token().scope()!=CalciteV1.Scope.REGION.code()||playerView==null)
                    return CalciteV1.UNSUPPORTED;
                if(!new CalciteV1.Handle(args[1]).isKind(CalciteV1PlayerView.PLAYER_KIND))return BAD_HANDLE;
                var target=playerView.session(invocation.token().scope(),args[1]);
                if(target==null||target.departing())return STALE_HANDLE;
                player=target.identity().handle();
            }else if(args[0]==2){
                if(invocation.token().scope()!=CalciteV1.Scope.REGION.code()||playerView==null||admission==null)
                    return CalciteV1.UNSUPPORTED;
                var raw=new CalciteV1.Handle(args[1]);
                if(!raw.isKind(2))return BAD_HANDLE;
                if(CalciteV1PlayerView.playerEntityHandle(raw))return CalciteV1.UNSUPPORTED;
                var target=playerView.entity(args[1]);
                if(target==null||target.snapshot().entity()!=args[1]||target.saved()==null)return STALE_HANDLE;
                if(!admission.owns(target))return CalciteV1AdmissionView.OUT_OF_REGION;
                resident=CalciteV1GuestMailbox.Resident.from(target);
            }else if(args[0]==3){
                if(invocation.token().scope()!=CalciteV1.Scope.REGION.code()||worldBlocks==null||!worldBlocks.bindsChunks())
                    return CalciteV1.UNSUPPORTED;
                var raw=new CalciteV1.Handle(args[1]);
                if(!raw.isKind(CalciteV1ChunkView.CHUNK_KIND))return BAD_HANDLE;
                var location=worldBlocks.chunkLocation(raw);
                if(location==null)return STALE_HANDLE;
                if(!worldBlocks.mailWorld(location))return CalciteV1AdmissionView.OUT_OF_REGION;
                chunk=worldBlocks.mailChunk(args[1]);
                if(chunk==null)return STALE_HANDLE;
            }else if(args[0]!=0||args[1]!=0)return CalciteV1.UNSUPPORTED;
            recipient=new String(pluginId,StandardCharsets.UTF_8);channel=args[2];ptr=args[3];len=args[4];
        }else{
            if(args[1]>64||!fits(memory,args[0],args[1]))return BAD_ARGUMENT;
            try{recipient=decodeUtf8(memory,args[0],args[1]);}
            catch(CharacterCodingException malformed){return BAD_UTF8;}
            channel=args[2];ptr=args[3];len=args[4];
        }
        if(channel<0||channel>0xffff_ffffL||len>1_048_576||!fits(memory,ptr,len))return BAD_ARGUMENT;
        if(len>CalciteV1GuestMailbox.MAX_PAYLOAD)return CalciteV1.UNSUPPORTED;
        return guestMail.post(recipient,player,resident,chunk,channel,len==0?new byte[0]:Arrays.copyOfRange(memory,(int)ptr,(int)(ptr+len)));
    }
    private CalciteV1ConnectionPosts connectionPosts;
    private ArrayList<CalciteV1ConnectionPosts.Post> deferredPosts;
    void bindConnectionPosts(CalciteV1ConnectionPosts posts){connectionPosts=posts;}
    private int logBytes;
    private int logLines;
    private boolean active = true;
    private boolean readOnlySuggestion;
    private boolean managedCallStarted;
    private long managedCallStartNanos;
    private long managedCallCpuStartNanos=-1;

    /** Host-only diagnostic receipt of completed real raw tick calls. No
     * guest import exposes this and it never controls admission or a deadline. */
    public record RawTickTiming(long wallNanos,long cpuNanos,long budgetNanos,long backstopNanos){}
    private RawTickTiming rawTickTiming;
    private long rawTickBackstop;
    void bindRawTickBackstop(long ns,RawTickTiming timing){requireActive();rawTickBackstop=ns;rawTickTiming=timing;}
    /** Current real shared clock's prior settled calls, null for unshared or set clocks. */
    public RawTickTiming rawTickTiming(){requireActive();return rawTickTiming;}
    /** Host-only anchor limit for the explicitly selected shared raw profile. Zero elsewhere. */
    public long rawTickBackstopNanos(){requireActive();return rawTickBackstop;}
    // Only the existing owner guard can bind a start; no guest import exposes it.
    void bindManagedCallStart(long beganNanos){bindManagedCallStart(beganNanos,-1);}

    void bindManagedCallStart(long beganNanos,long cpuNanos){
        requireActive();
        if(managedCallStarted)throw new IllegalStateException("managed call already started");
        managedCallStartNanos=beganNanos;managedCallCpuStartNanos=cpuNanos;managedCallStarted=true;
    }

    /** Read-only host backend clock anchor; the anchor is never shared beyond this live invocation. */
    public long managedCallStartNanos(){
        requireActive();
        if(!managedCallStarted)throw new IllegalStateException("managed call start absent");
        return managedCallStartNanos;
    }

    /** Host-only diagnostic CPU anchor; -1 when no reading is available or requested. */
    public long managedCallCpuStartNanos(){
        requireActive();
        if(!managedCallStarted)throw new IllegalStateException("managed call start absent");
        return managedCallCpuStartNanos;
    }

    private static final class CpuClock {
        static final java.lang.management.ThreadMXBean MX=discover();
        private static java.lang.management.ThreadMXBean discover(){
            try{return java.lang.management.ManagementFactory.getThreadMXBean();}
            catch(UnsupportedOperationException|SecurityException unavailable){return null;}
        }
    }
    /** Read this owner thread's measured CPU clock without enabling any VM-wide instrumentation. */
    public static long currentThreadCpuNanos(){
        try{
            var mx=CpuClock.MX;
            return mx!=null&&mx.isCurrentThreadCpuTimeSupported()&&mx.isThreadCpuTimeEnabled()?mx.getCurrentThreadCpuTime():-1;
        }catch(UnsupportedOperationException|SecurityException unavailable){return -1;}
    }


    void bindReadOnlySuggestion(){readOnlySuggestion=true;}

    private static boolean suggestionRead(int id){
        return switch(id){
            // Pure protocol, input/output/scratch, logging and detached identity/registry reads.
            case 0,1,2,3,4,5,6,7,8,9,12,14,15,18,19,21,22,23,24,25,26,27,28,29,31,33,36,38,
                    40,48,50,51,52,55,58,60,62,64,66,67,68,69,72,73,84,135,144,170,174,187,198 -> true;
            default -> false;
        };
    }

    public record Log(int level, String message) {}

    public static final int EVENT_FLAG_CANCELLABLE = 1;
    public static final int EVENT_FLAG_WRITABLE = 2;
    public static final int EVENT_FLAG_CANCELLED = 4;

    interface EventState {
        byte[] input();
        default int eventId() { return -1; }
        default boolean canCancel() { return false; }
        default boolean hasMutableField() { return false; }
        default int cancel(boolean value) { return DENIED; }
        default int cancelled() { return 0; }
        int set(String name, byte[] memory, long ptr, long length);
    }

    /** Per-call snapshot only; there is no generic inventory or mutation service. */
    interface EventInventory extends EventState {
        long snapshot();
        int size();
        byte[] item(int slot);
    }

    /** Entity state loaned for the duration of an event. */
    interface EventEntity extends EventState {
        byte[] entitySnapshot(long raw);
    }

    /** Local stage only: no world clock or other world service is installed in the default core. */
    interface EventClock extends EventState {
        int proposeTime(long world, int ticks);
    }

    /** The host lends its recorded tick clock and this plugin/place's deterministic random stream. */
    public interface ClockRandom {
        long tick();
        long nowMillis();
        long nextLong();
    }

    record SessionRead(int status, byte[] bytes) {}
    interface SessionRecords {
        SessionRead read(long owner, long key, long lifetime, String name);
        int write(long owner, long key, long lifetime, String name, byte[] memory, long pointer, long count);
        int remove(long owner, long key, long lifetime, String name);
    }

    record ScheduledTask(int status, long handle) {}
    /** No task service is bound unless an explicit trusted rehearsal loans one. */
    interface TaskRecords {
        ScheduledTask schedule(int owner, long key, int delay, int period, int callback,
                               byte[] memory, long capturesPointer, long capturesLength);
        int cancel(CalciteV1.Handle task);
    }

    interface PermissionRecords {
        int register(String name, int level, boolean namespace);
        int check(long player, String node);
    }

    private PermissionRecords permissionRecords;
    private CalciteV1Commands.Loan commands;
    private CalciteV1WorldBlocks.Region worldBlocks;
    private CalciteV1Moderation.Transaction moderation;
    private CalciteV1WorldLifecycle.Transaction worldLifecycle;
    private CalciteV1CustomEvents.Stage customEvents;
    private CalciteV1CustomEvents.Fire customFire;
    private CalciteV1Registry.Stage registryStage;
    private CalciteV1Providers.Stage providerStage;
    private ClockRandom clockRandom;
    private long storageHandle;
    private boolean stockWorldStateProfile;
    void bindStockWorldStateProfile(){stockWorldStateProfile=true;}
    private CalciteV1HostServices hostServices;
    private final Map<Long, byte[]> projectedFood = new HashMap<>();
    private final Map<Long, Integer> projectedModes = new HashMap<>();

    /** Bind owner-thread services for routes outside the locally installed loans. */
    public void bindHostServices(CalciteV1HostServices services) {
        requireActive();
        if (hostServices != null) throw new IllegalStateException("host services already bound");
        hostServices = Objects.requireNonNull(services);
    }

    public void bindClockRandom(ClockRandom service) {
        requireActive();
        if (clockRandom != null) throw new IllegalStateException("clock already bound");
        clockRandom = Objects.requireNonNull(service);
    }

    /** Attach the host's load-local event definitions or the current published firing view. */
    public void bindCustomEvents(CalciteV1CustomEvents.Stage stage, CalciteV1CustomEvents.Fire fire) {
        requireActive();
        if (customEvents != null || customFire != null) throw new IllegalStateException("custom events already bound");
        if (stage != null && !stage.owner().equals(new String(pluginId, StandardCharsets.UTF_8)))
            throw new IllegalArgumentException("custom event stage belongs to another plugin");
        customEvents = stage;
        customFire = fire;
    }

    void bindRegistry(CalciteV1Registry.Stage stage) {
        requireActive();
        if (registryStage != null) throw new IllegalStateException("registry already bound");
        registryStage = Objects.requireNonNull(stage);
    }

    void bindProviders(CalciteV1Providers.Stage stage) {
        requireActive();
        if (providerStage != null) throw new IllegalStateException("providers already bound");
        providerStage = Objects.requireNonNull(stage);
    }

    private Map<String,String> language = Map.of();
    void bindLanguage(Map<String,String> language) { this.language = language; }

    void bindCommands(CalciteV1Commands.Loan loan) {
        requireActive();
        if (commands != null) throw new IllegalStateException("commands already bound");
        commands = Objects.requireNonNull(loan);
    }

    void bindWorldBlocks(CalciteV1WorldBlocks.Region region) {
        requireActive();
        if (worldBlocks != null) throw new IllegalStateException("world blocks already bound");
        worldBlocks = Objects.requireNonNull(region);
    }

    /** Attach a trusted, invocation-bound dynamic world snapshot before entering the guest. */
    public void bindWorldLifecycle(CalciteV1WorldLifecycle.Transaction transaction) {
        requireActive();
        if (worldLifecycle != null) throw new IllegalStateException("world lifecycle already bound");
        Objects.requireNonNull(transaction).attach(invocation.token(), pluginId);
        worldLifecycle = transaction;
    }

    /** Attach a trusted, invocation-bound moderation snapshot before entering the guest. */
    public void bindModeration(CalciteV1Moderation.Transaction transaction) {
        requireActive();
        if (moderation != null) throw new IllegalStateException("moderation already bound");
        Objects.requireNonNull(transaction).attach(invocation.token(), pluginId);
        moderation = transaction;
    }

    static CalciteV1Core permissionLoan(CalciteV1.Invocation invocation, String pluginId, PermissionRecords records) {
        var core = new CalciteV1Core(invocation, pluginId, new byte[0]);
        core.permissionRecords = Objects.requireNonNull(records);
        return core;
    }

    /** Bind services belonging to the same invocation and publish them at its boundary. */
    static CalciteV1Core serviceLoan(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
            CalciteV1EventRegistration.Stage registration, PermissionRecords permissions,
            SessionRecords data, TaskRecords tasks) {
        return serviceLoan(invocation, pluginId, input, targets, registration, permissions, data, tasks, null);
    }

    static CalciteV1Core serviceLoan(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
            CalciteV1EventRegistration.Stage registration, PermissionRecords permissions,
            SessionRecords data, TaskRecords tasks, CalciteV1WorldView worlds) {
        return serviceLoan(invocation, pluginId, input, targets, registration, permissions, data, tasks,
                worlds, null, null, false, null);
    }

    static CalciteV1Core serviceLoan(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
            CalciteV1EventRegistration.Stage registration, PermissionRecords permissions,
            SessionRecords data, TaskRecords tasks, CalciteV1WorldView worlds, CalciteV1PlayerView players,
            CalciteV1AdmissionView admission, boolean joinQuit, EventState event) {
        var core = new CalciteV1Core(invocation, pluginId, input, targets, null, null, worlds, players,
                admission, joinQuit, event, registration, data, tasks, null);
        core.permissionRecords = permissions;
        return core;
    }

    /** A sequence owned by the plugin host, reused across its invocations; seed as a 55-bit word. */
    public static final class ScratchSequence {
        private static final long MASK = 0x7f_ffff_ffff_ffffL;
        private final AtomicLong counter;
        public ScratchSequence(long seed) { counter = new AtomicLong(seed & MASK); }
        private long next() {
            long word = counter.updateAndGet(n -> (n + 1L) & MASK);
            return CalciteV1.Handle.make(SCRATCH_KIND, word, (int)(word >>> 32) | 0x80_0000).raw();
        }
    }

    public CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input) {
        this(invocation, pluginId, input, new byte[0]);
    }

    /** `targets` is the owning plugin's last successful load output, not this invocation's input. */
    public CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets) {
        this(invocation, pluginId, input, targets, null, null);
    }

    /** Region snapshot is optional; no chunk capabilities are bound in the default constructor. */
    public CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
                         CalciteV1ChunkView chunkView, ScratchSequence scratchSequence) {
        this(invocation, pluginId, input, targets, chunkView, scratchSequence,
                chunkView == null ? null : chunkView.worldView());
    }

    public CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
                         CalciteV1ChunkView chunkView, ScratchSequence scratchSequence, CalciteV1WorldView worldView) {
        this(invocation, pluginId, input, targets, chunkView, scratchSequence, worldView, null);
    }

    public CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
                         CalciteV1ChunkView chunkView, ScratchSequence scratchSequence, CalciteV1WorldView worldView,
                         CalciteV1PlayerView playerView) {
        this(invocation, pluginId, input, targets, chunkView, scratchSequence, worldView, playerView, null);
    }

    public CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
                         CalciteV1ChunkView chunkView, ScratchSequence scratchSequence, CalciteV1WorldView worldView,
                         CalciteV1PlayerView playerView, CalciteV1AdmissionView admission) {
        this(invocation, pluginId, input, targets, chunkView, scratchSequence, worldView, playerView, admission, false);
    }

    CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
                  CalciteV1ChunkView chunkView, ScratchSequence scratchSequence, CalciteV1WorldView worldView,
                  CalciteV1PlayerView playerView, CalciteV1AdmissionView admission, boolean joinQuitEvent) {
        this(invocation, pluginId, input, targets, chunkView, scratchSequence, worldView, playerView, admission, joinQuitEvent, null);
    }

    CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
                  CalciteV1ChunkView chunkView, ScratchSequence scratchSequence, CalciteV1WorldView worldView,
                  CalciteV1PlayerView playerView, CalciteV1AdmissionView admission, boolean joinQuitEvent,
                  EventState eventEdits) {
        this(invocation, pluginId, input, targets, chunkView, scratchSequence, worldView, playerView,
                admission, joinQuitEvent, eventEdits, null);
    }

    CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
                  CalciteV1ChunkView chunkView, ScratchSequence scratchSequence, CalciteV1WorldView worldView,
                  CalciteV1PlayerView playerView, CalciteV1AdmissionView admission, boolean joinQuitEvent,
                  EventState eventEdits, CalciteV1EventRegistration.Stage registration) {
        this(invocation, pluginId, input, targets, chunkView, scratchSequence, worldView, playerView,
                admission, joinQuitEvent, eventEdits, registration, null);
    }

    CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, SessionRecords sessionRecords) {
        this(invocation, pluginId, new byte[0], new byte[0], null, null, null,
                null, null, false, null, null, sessionRecords);
    }

    static CalciteV1Core dataLoan(CalciteV1.Invocation invocation, String pluginId, byte[] input, SessionRecords records) {
        return new CalciteV1Core(invocation, pluginId, input, new byte[0], null, null, null,
                null, null, false, null, null, Objects.requireNonNull(records));
    }

    static CalciteV1Core taskLoan(CalciteV1.Invocation invocation, String pluginId, byte[] input, TaskRecords taskRecords) {
        return new CalciteV1Core(invocation, pluginId, input, new byte[0], null, null, null,
                null, null, false, null, null, null, Objects.requireNonNull(taskRecords));
    }

    static CalciteV1Core densityLoan(CalciteV1.Invocation invocation, String pluginId, byte[] input,
                                    CalciteV1DensityStage stage) {
        return new CalciteV1Core(invocation, pluginId, input, new byte[0], null, null, null,
                null, null, false, null, null, null, null, Objects.requireNonNull(stage));
    }

    private CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
                  CalciteV1ChunkView chunkView, ScratchSequence scratchSequence, CalciteV1WorldView worldView,
                  CalciteV1PlayerView playerView, CalciteV1AdmissionView admission, boolean joinQuitEvent,
                  EventState eventEdits, CalciteV1EventRegistration.Stage registration, SessionRecords sessionRecords) {
        this(invocation, pluginId, input, targets, chunkView, scratchSequence, worldView, playerView,
                admission, joinQuitEvent, eventEdits, registration, sessionRecords, null);
    }

    private CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
                  CalciteV1ChunkView chunkView, ScratchSequence scratchSequence, CalciteV1WorldView worldView,
                  CalciteV1PlayerView playerView, CalciteV1AdmissionView admission, boolean joinQuitEvent,
                  EventState eventEdits, CalciteV1EventRegistration.Stage registration, SessionRecords sessionRecords,
                  TaskRecords taskRecords) {
        this(invocation, pluginId, input, targets, chunkView, scratchSequence, worldView,
                playerView, admission, joinQuitEvent, eventEdits, registration, sessionRecords, taskRecords, null);
    }

    private CalciteV1Core(CalciteV1.Invocation invocation, String pluginId, byte[] input, byte[] targets,
                  CalciteV1ChunkView chunkView, ScratchSequence scratchSequence, CalciteV1WorldView worldView,
                  CalciteV1PlayerView playerView, CalciteV1AdmissionView admission, boolean joinQuitEvent,
                  EventState eventEdits, CalciteV1EventRegistration.Stage registration, SessionRecords sessionRecords,
                  TaskRecords taskRecords, CalciteV1DensityStage densityStage) {
        this.invocation = Objects.requireNonNull(invocation, "invocation");
        if (invocation.token().raw() == 0) throw new IllegalArgumentException("invocation token is null");
        this.pluginId = utf8(pluginId);
        this.input = input.clone();
        this.targets = targets.clone();
        this.chunkView = chunkView;
        this.worldView = worldView;
        this.playerView = playerView;
        this.admission = admission;
        this.joinQuitEvent = joinQuitEvent;
        this.eventEdits = eventEdits;
        this.sessionRecords = sessionRecords;
        this.taskRecords = taskRecords;
        this.densityStage = densityStage;
        this.registration = registration;
        this.scratchSequence = chunkView == null ? null : Objects.requireNonNull(scratchSequence, "scratch sequence");
        scratch = chunkView == null ? null : new HashMap<>();
    }

    static CalciteV1Core storageLoan(CalciteV1.Invocation invocation, String plugin, byte[] input, long handle) {
        if (invocation.token().scope() != CalciteV1.Scope.STORAGE.code() || handle == 0)
            throw new IllegalArgumentException("a storage call needs a nonzero store handle");
        var core = new CalciteV1Core(invocation, plugin, input);
        core.storageHandle = handle;
        return core;
    }

    /** Trusted Java worker equivalent of storage_current_handle, not an advertised binary ABI slot. */
    public int storageCurrentHandle(CalciteV1.ContextToken token, byte[] memory, long out) {
        if (token == null) return CalciteV1.STALE_CONTEXT;
        if (token.scope() != CalciteV1.Scope.STORAGE.code()) return CalciteV1.WRONG_PHASE;
        if (Thread.currentThread() != owner) return CalciteV1.WRONG_PHASE;
        if (!active || !token.equals(invocation.token())) return CalciteV1.STALE_CONTEXT;
        // storage_file_read shares this operation's scope, feature and capability.
        int status = CalciteV1.checkCall(180, token, invocation);
        if (status != CalciteV1.OK) return status;
        if (memory == null || !fits(memory, out, Long.BYTES)) return BAD_ARGUMENT;
        if (storageHandle == 0) return STALE_HANDLE;
        writeWord(memory, out, storageHandle);
        return CalciteV1.OK;
    }

    public void lastError(String message) {
        requireActive();
        error = utf8(message);
        genericFailure=false;
    }

    private String genericFailureWords(){
        var function=CalciteV1SyncedCatalog.function(failedFunction);
        return (function==null?"unknown":function.name())+": "+statusName(failedStatus);
    }

    private byte[] lastErrorBytes(){return genericFailure?utf8(genericFailureWords()):error;}

    /** The owner can report a returned guest failure before revoking its invocation. */
    String lastErrorMessage(){
        requireActive();
        return genericFailure?genericFailureWords():new String(error,StandardCharsets.UTF_8);
    }

    static String statusName(int status){
        for(var entry:CalciteV1SyncedCatalog.STATUS.entrySet())
            if(entry.getValue()==status)return entry.getKey();
        return "unknown";
    }

    public byte[] output() {
        requireActive();
        return output.clone();
    }

    public List<Log> logs() {
        requireActive();
        return List.copyOf(logs);
    }

    /**
     * Applies native ordering: look up the invocation, apply the gate, validate flat arity, then
     * check the per-call memory and arguments. Pointers and lengths carry unsigned wire bits.
     */
    private boolean stagedMenuLoad,stagedMenuLoadRefused;
    void onlyMenuRegistration(){stagedMenuLoad=true;}
    boolean menuRegistrationRefused(){return stagedMenuLoadRefused;}

    public int dispatch(int id, CalciteV1.ContextToken token, byte[] memory, long... args) {
        if (Thread.currentThread() != owner || !active || !invocation.token().equals(token))
            return CalciteV1.STALE_CONTEXT;
        // CAL-2904: native and Wasm imports record the last refusal, not the
        // last successful operation. An already-explained host failure wins.
        // A preloaded replacement may only prepare its immutable registration/output.
        // Refuse even ignored attempted service effects before touching the old instance.
        if(stagedMenuLoad&&switch(id){
            case 0,1,2,3,4,5,6,7,8,9,14,15,18,19,21,22,23,24,74 -> false;
            default -> true;
        }){stagedMenuLoadRefused=true;return CalciteV1.UNSUPPORTED;}
        byte[] before=error;
        int status=dispatchChecked(id,token,memory,args);
        if(status<0&&status!=CalciteV1.STALE_CONTEXT&&error==before){
            genericFailure=true;failedFunction=id;failedStatus=status;
        }
        return status;
    }

    private int dispatchChecked(int id,CalciteV1.ContextToken token,byte[] memory,long[] args){
        int status;
        if(CalciteV1WasmImportContract.stockWorldStateExtension(id)){
            if(!stockWorldStateProfile)return CalciteV1.UNSUPPORTED;
            var f=CalciteV1WasmImportContract.stockWorldStateImport(id);
            if((f.scopesMask()&CalciteV1.scopeBit(token.scope()))==0)return CalciteV1.WRONG_SCOPE;
            if((invocation.features()&(1L<<f.featureBit()))==0)return CalciteV1.UNSUPPORTED;
            return worldStateRead(id,memory,args);
        }
        if(CalciteV1WasmImportContract.stockMenuExtension(id)){
            if(virtualMenus==null)return CalciteV1.UNSUPPORTED;
            var f=CalciteV1WasmImportContract.stockMenuImport(id);
            if((f.scopesMask()&CalciteV1.scopeBit(token.scope()))==0)return CalciteV1.WRONG_SCOPE;
            if((invocation.features()&(1L<<f.featureBit()))==0)return CalciteV1.UNSUPPORTED;
            if((invocation.granted()&(1L<<f.capabilityBit()))==0)return CalciteV1.MISSING_CAPABILITY;
            status=CalciteV1.OK;
        }else status = CalciteV1.checkCall(id, token, invocation);
        if (status != CalciteV1.OK) return status;
        if(id==197&&!stockWorldStateProfile)return CalciteV1.UNSUPPORTED;
        if(readOnlySuggestion&&!suggestionRead(id))return CalciteV1.UNSUPPORTED;
        if(CalciteV1WasmImportContract.stockMenuExtension(id)||id==71&&virtualMenus!=null){
            int expected=CalciteV1WasmImportContract.stockMenuImport(id).arity();
            if(memory==null||args==null||args.length!=expected)return BAD_ARGUMENT;
            return virtualMenus.call(this,id,memory,args);
        }
        if(virtualMenus!=null&&id>=68&&id<=70&&args!=null&&args.length>0&&CalciteV1VirtualMenus.namespace(args[0])
                &&!(eventEdits instanceof EventInventory snapshot&&args[0]==snapshot.snapshot())){
            int expected=CalciteV1WasmImportContract.stockMenuImport(id).arity();
            if(memory==null||args.length!=expected)return BAD_ARGUMENT;return virtualMenus.call(this,id,memory,args);
        }
        if((id==92||id==93)&&guestMail==null)return CalciteV1.UNSUPPORTED;
        if ((id == 10 || id == 11 || id == 16 || id == 17) && clockRandom == null) return CalciteV1.UNSUPPORTED;
        if (id >= 68 && id <= 70 && !(eventEdits instanceof EventInventory) && hostServices == null) return CalciteV1.UNSUPPORTED;
        if (id == 196 && !(eventEdits instanceof EventClock) && hostServices == null) return CalciteV1.UNSUPPORTED;
        if (id >= 85 && id <= 87 && sessionRecords == null) return CalciteV1.UNSUPPORTED;
        if (id == 90 && taskRecords == null) return CalciteV1.UNSUPPORTED;
        if ((id == 55 || id >= 58 && id <= 62 || id == 64 || id == 65) && worldBlocks == null)
            return CalciteV1.UNSUPPORTED;
        if ((id == 80 || id == 81) && commands == null) return CalciteV1.UNSUPPORTED;
        if ((id == 83 || id == 84 || id == 171) && permissionRecords == null) return CalciteV1.UNSUPPORTED;
        if (id >= 199 && id <= 201 && worldLifecycle == null) return CalciteV1.UNSUPPORTED;
        if (id >= 202 && id <= 204 && moderation == null) return CalciteV1.UNSUPPORTED;
        if ((id == 78 || id == 156) && customEvents == null) return CalciteV1.UNSUPPORTED;
        if (id == 79 && !token.inLoad() && customFire == null) return CalciteV1.UNSUPPORTED;
        if ((id == 97 || id == 98) && registryStage == null || (id == 99 || id == 161) && providerStage == null)
            return CalciteV1.UNSUPPORTED;
        int arity = switch (id) {
            case 0, 1, 2, 9, 10, 11, 14, 16, 29, 68, 75, 91, 199, 200, 201 -> 1;
            case 76 -> 0;
            case 8, 50, 55, 59, 60, 62, 73, 78, 79, 87, 93, 109, 130, 156 -> 5;
            case 61, 64, 72, 92, 97, 99 -> 6;
            case 65 -> 7;
            case 58 -> 4;
            case 85, 86, 202 -> 7;
            case 90 -> 8;
            case 3, 5, 6, 7, 12, 33, 38, 67, 135, 144, 161, 170, 174, 196, 198 -> 2;
            case 4, 17, 19, 21, 22, 25, 26, 27, 28, 31, 36, 40, 48, 51, 52, 74, 80, 81, 83, 84, 129, 171, 187 -> 3;
            case 18, 66, 69, 70, 77, 98, 203, 204 -> 4;
            default -> CalciteV1HostServices.Wire.arity(id);
        };
        if (arity < 0) return CalciteV1.UNSUPPORTED;
        if (memory == null || args == null || args.length != arity) return BAD_ARGUMENT;
        return switch (id) {
            case 0 -> version(memory, args[0]);
            case 1 -> maskedBit(invocation.features(), (int) args[0]);
            case 2 -> maskedBit(invocation.granted(), (int) args[0]);
            case 3 -> give(memory, args[0], args[1], lastErrorBytes());
            case 4 -> log(memory, args[0], args[1], args[2]);
            case 5 -> give(memory, args[0], args[1], pluginId);
            case 6 -> give(memory, args[0], args[1], eventEdits == null ? input : eventEdits.input());
            case 7 -> setOutput(memory, args[0], args[1]);
            case 8 -> scratchRead(memory, args[0], args[1], args[2], args[3], args[4]);
            case 9 -> scratchFree(args[0]);
            case 10, 11, 16, 17 -> clockRandom(id, memory, args);
            case 12 -> serverPlayers(memory, args[0], args[1]);
            case 14 -> serverProtocol(memory, args[0]);
            case 15 -> give(memory, args[0], args[1], utf8(MinecraftProtocol.VERSION_NAME));
            case 18 -> registryResolve(memory, args[0], args[1], args[2], args[3]);
            case 19 -> registryName(memory, args[0], args[1], args[2]);
            case 21 -> blockStateResolve(memory, args[0], args[1], args[2]);
            case 22 -> blockStateName(memory, (int) args[0], args[1], args[2]);
            case 23, 24 -> textCodec(id, memory, args);
            case 25 -> playerByUuid(memory, args[0], args[1], args[2]);
            case 26 -> playerByName(memory, args[0], args[1], args[2]);
            case 27 -> playerName(memory, args[0], args[1], args[2]);
            case 28 -> playerUuid(memory, args[0], args[1], args[2]);
            case 29 -> playerOnline(args[0]);
            case 31 -> playerLocation(memory, args[0], args[1], args[2]);
            case 33 -> playerMode(memory, args[0], args[1]);
            case 34 -> playerSetMode(memory, args);
            case 36 -> playerLocale(memory, args[0], args[1], args[2]);
            case 38 -> playerConnection(memory, args[0], args[1]);
            case 40 -> entitySnapshot(memory,args[0],args[1],args[2]);
            case 50 -> entitiesInBox(memory,args);
            case 48 -> entityNbt(memory,args[0],args[1],args[2]);
            case 174 -> connectionPlayer(memory, args[0], args[1]);
            case 187 -> playerFood(memory, args[0], args[1], args[2]);
            case 188 -> playerSetFood(memory,args);
            case 198 -> playerSelectedSlot(memory, args[0], args[1]);
            case 51 -> worldByName(memory, args[0], args[1], args[2]);
            case 52 -> worldName(memory, args[0], args[1], args[2]);
            case 55, 58, 60, 62, 64 -> worldBlocksRead(id, memory, args);
            case 59, 61, 65 -> worldBlocksWrite(id, memory, args);
            case 66 -> chunkAt(memory, args[0], (int)args[1], (int)args[2], args[3]);
            case 67 -> chunkNbtRead(memory, args[0], args[1]);
            case 68 -> eventInventory(args[0]) ? inventorySize(args[0])
                    : CalciteV1HostServices.Wire.dispatch(this, hostServices, id, memory, args);
            case 69 -> eventInventory(args[0]) ? inventoryGet(memory, args[0], (int) args[1], args[2], args[3])
                    : CalciteV1HostServices.Wire.dispatch(this, hostServices, id, memory, args);
            case 70 -> eventInventory(args[0]) ? inventorySet(memory, args[0], args[2], args[3])
                    : CalciteV1HostServices.Wire.dispatch(this, hostServices, id, memory, args);
            case 72 -> itemMake(memory, args[0], (int) args[1], args[2], args[3], args[4], args[5]);
            case 73 -> itemComponent(memory, args[0], args[1], args[2], args[3], args[4]);
            case 74 -> eventSubscribe(memory, args[0], args[1], args[2]);
            case 75 -> args[0] != 0 && args[0] != 1 ? BAD_ARGUMENT
                    : eventEdits != null ? eventEdits.cancel(args[0] == 1)
                    : joinQuitEvent ? DENIED : CalciteV1.WRONG_PHASE;
            case 76 -> eventEdits != null ? eventEdits.cancelled()
                    : joinQuitEvent ? 0 : CalciteV1.WRONG_PHASE;
            case 77 -> eventEdits == null ? CalciteV1.UNSUPPORTED : eventSetField(memory, args[0], args[1], args[2], args[3]);
            case 78, 156 -> customEventRegistration(id, memory, args);
            case 79 -> token.inLoad() ? CalciteV1.WRONG_PHASE : customEventFire(memory, args);
            case 80 -> commandRegister(memory, args[0], args[1], args[2]);
            case 81 -> commandReply(memory, args[0], args[1], args[2]);
            case 83, 84, 171 -> permissionRecord(id, memory, args);
            case 85, 86, 87 -> sessionRecord(id, memory, args);
            case 90 -> scheduleTask(memory, args);
            case 92,93 -> guestMessage(id,memory,args);
            case 97, 98, 99, 161 -> registryProvider(id, memory, args);
            case 91 -> {
                var task = new CalciteV1.Handle(args[0]);
                yield !task.isKind(TASK_KIND) ? BAD_HANDLE
                        : taskRecords == null ? CalciteV1.UNSUPPORTED : taskRecords.cancel(task);
            }
            case 109 -> densityPoint(memory, args[0], (int) args[1], (int) args[2], (int) args[3], args[4]);
            case 129 -> registerConfigChannel(memory,args[0],args[1],(int)args[2]);
            case 130 -> sendChannelPayload(memory,args[0],args[1],args[2],args[3],args[4]);
            case 135 -> take(memory, args[0], args[1]);
            case 144 -> playerEntity(memory, args[0], args[1]);
            case 170 -> worldOpenState(memory, args[0], args[1]);
            case 196 -> eventEdits instanceof EventClock clock ? clock.proposeTime(args[0], (int) args[1])
                    : CalciteV1HostServices.Wire.dispatch(this, hostServices, id, memory, args);
            case 199 -> worldLifecycle.request(CalciteV1WorldLifecycle.Operation.SNAPSHOT, args[0]);
            case 200 -> worldLifecycle.request(CalciteV1WorldLifecycle.Operation.ROLLBACK, args[0]);
            case 201 -> worldLifecycle.request(CalciteV1WorldLifecycle.Operation.DELETE, args[0]);
            case 202, 203, 204 -> moderationRecord(id, memory, args);
            default -> CalciteV1HostServices.Wire.dispatch(this, hostServices, id, memory, args);
        };
    }

    private int worldStateRead(int id,byte[] memory,long[] args){
        int arity=id==422?3:5;
        if(memory==null||args==null||args.length!=arity)return BAD_ARGUMENT;
        if(!new CalciteV1.Handle(args[0]).isKind(CalciteV1WorldView.WORLD_KIND))return BAD_HANDLE;
        var world=new CalciteV1HostServices.Argument("handle:world",args[0],new byte[0]);
        List<CalciteV1HostServices.Argument> request;
        if(id==422)request=List.of(world);
        else{
            if(!fits(memory,args[1],args[2]))return BAD_ARGUMENT;
            String rule;
            try{rule=decodeUtf8(memory,args[1],args[2]);}catch(CharacterCodingException invalid){return BAD_UTF8;}
            request=List.of(world,new CalciteV1HostServices.Argument("str",0,utf8(rule)));
        }
        if(!fits(memory,args[arity-2],args[arity-1]))return BAD_ARGUMENT;
        if(invocation.token().inLoad()||hostServices==null)return CalciteV1.WRONG_PHASE;
        var result=hostServices.invoke(id,request);
        if(result.status()<0)return result.status();
        if(id==422&&result.bytes().length!=48)return -19;
        return give(memory,args[arity-2],args[arity-1],result.bytes());
    }
    private int worldBlocksRead(int id, byte[] memory, long[] args) {
        if (!new CalciteV1.Handle(args[0]).isKind(CalciteV1WorldView.WORLD_KIND)) return BAD_HANDLE;
        CalciteV1WorldBlocks.Read read;
        if (id == 55) {
            if (args[3] < 0 || args[3] > 5 || !fits(memory, args[4], Integer.BYTES)) return BAD_ARGUMENT;
            read = worldBlocks.top(args[0], (int)args[1], (int)args[2], (int)args[3]);
            if (read.status() < 0) return read.status();
            System.arraycopy(read.bytes(), 0, memory, (int)args[4], Integer.BYTES);
            return 0;
        }
        if (id == 58 || id == 60 || id == 62) {
            int size = id == 60 ? 24 : 12;
            if (args[2] != size) return BAD_LAYOUT;
            if (!fits(memory, args[1], size) || !fits(memory, args[3], id == 58 ? 4 : args[4])) return BAD_ARGUMENT;
            var pos = ByteBuffer.wrap(memory, (int)args[1], size).order(ByteOrder.LITTLE_ENDIAN);
            if (id == 58) read = worldBlocks.block(args[0], pos.getInt(), pos.getInt(), pos.getInt());
            else if (id == 62) read = worldBlocks.blockEntity(args[0], pos.getInt(), pos.getInt(), pos.getInt());
            else read = worldBlocks.box(args[0], pos.getInt(), pos.getInt(), pos.getInt(),
                    pos.getInt(), pos.getInt(), pos.getInt());
        } else {
            if (!fits(memory, args[4], args[5])) return BAD_ARGUMENT;
            read = worldBlocks.section(args[0], (int)args[1], (int)args[2], (int)args[3]);
        }
        if (read.status() < 0) return read.status();
        if (id == 58) {
            System.arraycopy(read.bytes(), 0, memory, (int)args[3], Integer.BYTES);
            return 0;
        }
        return id == 60 || id == 62 ? give(memory, args[3], args[4], read.bytes()) : give(memory, args[4], args[5], read.bytes());
    }

    private int textCodec(int id, byte[] memory, long[] args) {
        if (!fits(memory, args[0], args[1])) return BAD_ARGUMENT;
        byte[] result;
        if (id == 23) {
            final String text;
            try { text = decodeUtf8(memory, args[0], args[1]); }
            catch (CharacterCodingException invalid) { return BAD_UTF8; }
            if (!fits(memory, args[2], args[3])) return BAD_ARGUMENT;
            result = CalciteV1Text.parse(text);
        } else {
            if (!fits(memory, args[2], args[3])) return BAD_ARGUMENT;
            byte[] encoded = args[1] == 0 ? new byte[0]
                    : Arrays.copyOfRange(memory, (int) args[0], (int) (args[0] + args[1]));
            try { result = utf8(CalciteV1Text.plain(encoded, language)); }
            catch (IOException invalid) { return BAD_ARGUMENT; }
        }
        return give(memory, args[2], args[3], result);
    }

    private int worldBlocksWrite(int id, byte[] memory, long[] args) {
        if (!new CalciteV1.Handle(args[0]).isKind(CalciteV1WorldView.WORLD_KIND)) return BAD_HANDLE;
        long flags = args[args.length - 1];
        if (flags < 0 || flags > 0x3ff) return BAD_ARGUMENT;
        if (id == 65) {
            if (args[5] != 16648) return BAD_LAYOUT;
            if (!fits(memory, args[4], args[5])) return BAD_ARGUMENT;
            int cx = (int)args[1], sy = (int)args[2], cz = (int)args[3];
            var old = worldBlocks.section(args[0], cx, sy, cz);
            if (old.status() < 0) return old.status();
            var data = ByteBuffer.wrap(memory, (int)args[4], 16648).order(ByteOrder.LITTLE_ENDIAN);
            int[] states = new int[4096];
            for (int i = 0; i < states.length; i++) states[i] = data.getInt();
            // Biome replacement requires its own live publication path.
            var prior = ByteBuffer.wrap(old.bytes()).order(ByteOrder.LITTLE_ENDIAN);
            prior.position(16384);
            boolean changedBiomes = false;
            for (int i = 0; i < 64; i++) {
                int biome = data.getInt();
                if (!CalciteV1WorldBlocks.validBiome(biome)) return BAD_ARGUMENT;
                changedBiomes |= biome != prior.getInt();
            }
            data.getInt(); // non-air is advisory
            if (data.getInt() != 0) return -14;
            if (changedBiomes) return CalciteV1.UNSUPPORTED;
            int x = cx << 4, y = sy << 4, z = cz << 4;
            return worldBlocks.write(args[0], x, y, z, x + 15, y + 15, z + 15, states, (int)flags);
        }
        int size = id == 59 ? 12 : 24;
        if (args[2] != size) return BAD_LAYOUT;
        if (!fits(memory, args[1], size)) return BAD_ARGUMENT;
        var pos = ByteBuffer.wrap(memory, (int)args[1], size).order(ByteOrder.LITTLE_ENDIAN);
        int x0 = pos.getInt(), y0 = pos.getInt(), z0 = pos.getInt();
        int x1 = id == 59 ? x0 : pos.getInt(), y1 = id == 59 ? y0 : pos.getInt(), z1 = id == 59 ? z0 : pos.getInt();
        if (id == 59) return worldBlocks.write(args[0], x0, y0, z0, x1, y1, z1, new int[] {(int)args[3]}, (int)flags);
        if (args[4] <= 0 || args[4] > 4096 * 4 || (args[4] & 3) != 0 || !fits(memory, args[3], args[4]))
            return BAD_ARGUMENT;
        var data = ByteBuffer.wrap(memory, (int)args[3], (int)args[4]).order(ByteOrder.LITTLE_ENDIAN);
        int[] states = new int[(int)args[4] / 4];
        for (int i = 0; i < states.length; i++) states[i] = data.getInt();
        return worldBlocks.write(args[0], x0, y0, z0, x1, y1, z1, states, (int)flags);
    }

    private int commandRegister(byte[] memory, long pointer, long length, long out) {
        if (!fits(memory, pointer, length) || !fits(memory, out, Long.BYTES) || length > 1_048_576)
            return BAD_ARGUMENT;
        byte[] spec = length == 0 ? new byte[0] : Arrays.copyOfRange(memory, (int) pointer, (int) (pointer + length));
        var result = commands.register(spec);
        if (result.status() >= 0) writeWord(memory, out, result.handle());
        return result.status();
    }

    private int commandReply(byte[] memory, long pointer, long length, long failure) {
        if (failure != 0 && failure != 1 || length > 1_048_576 || !fits(memory, pointer, length)) return BAD_ARGUMENT;
        byte[] text = length == 0 ? new byte[0] : Arrays.copyOfRange(memory, (int) pointer, (int) (pointer + length));
        return commands.reply(text, failure != 0);
    }

    private int moderationRecord(int id, byte[] memory, long[] args) {
        if (args[1] != 16) return BAD_LAYOUT;
        if (!fits(memory, args[0], args[1])) return BAD_ARGUMENT;
        var uuidBytes = ByteBuffer.wrap(memory, (int) args[0], 16).order(ByteOrder.LITTLE_ENDIAN);
        UUID uuid = new UUID(uuidBytes.getLong(), uuidBytes.getLong());
        if (id == 203) {
            if (!fits(memory, args[2], args[3])) return BAD_ARGUMENT;
            var read = moderation.read(uuid);
            return read.status() < 0 ? read.status() : give(memory, args[2], args[3], read.bytes());
        }
        if (!fits(memory, args[2], args[3]) || args[3] > 4096) return BAD_ARGUMENT;
        final String text;
        try { text = decodeUtf8(memory, args[2], args[3]); }
        catch (CharacterCodingException e) { return BAD_UTF8; }
        if (id == 204) return moderation.pardon(uuid, text);
        if (!fits(memory, args[5], args[6]) || args[6] > 4096) return BAD_ARGUMENT;
        final String reason;
        try { reason = decodeUtf8(memory, args[5], args[6]); }
        catch (CharacterCodingException e) { return BAD_UTF8; }
        return moderation.create(uuid, text, args[4], reason);
    }

    private int permissionRecord(int id, byte[] memory, long[] args) {
        boolean query = id == 84;
        if (query && !new CalciteV1.Handle(args[0]).isKind(CalciteV1PlayerView.PLAYER_KIND)) return BAD_HANDLE;
        long pointer = args[query ? 1 : 0], length = args[query ? 2 : 1];
        if (!fits(memory, pointer, length)) return BAD_ARGUMENT;
        final String node;
        try { node = decodeUtf8(memory, pointer, length); }
        catch (CharacterCodingException e) { return BAD_UTF8; }
        if (query) return permissionRecords.check(args[0], node);
        if (args[2] < 0 || args[2] > 5) return BAD_ARGUMENT;
        return permissionRecords.register(node, (int) args[2], id == 171);
    }

    private int densityPoint(byte[] memory, long raw, int x, int y, int z, long out) {
        var handle = new CalciteV1.Handle(raw);
        if (!handle.isKind(CalciteV1DensityStage.REGISTRY_ENTRY)) return BAD_HANDLE;
        if (!fits(memory, out, Double.BYTES)) return BAD_ARGUMENT;
        if (densityStage == null) return CalciteV1.WRONG_PHASE;
        String name = densityStage.name(handle);
        if (name == null) return BAD_HANDLE;
        if (!densityStage.hasSampler()) return CalciteV1.WRONG_PHASE;
        final double value;
        try {
            value = densityStage.at(name, x, y, z);
        } catch (UnsupportedOperationException outsideSlice) {
            return CalciteV1.UNSUPPORTED;
        } catch (IllegalArgumentException invalidSample) {
            return BAD_ARGUMENT;
        }
        ByteBuffer.wrap(memory, (int) out, Double.BYTES).order(ByteOrder.LITTLE_ENDIAN).putDouble(value);
        return CalciteV1.OK;
    }

    private int scheduleTask(byte[] memory, long[] args) {
        long owner = args[0], captures = args[5], length = args[6], out = args[7];
        if (owner < 0 || owner > 3 || !fits(memory, captures, length) || !fits(memory, out, Long.BYTES))
            return BAD_ARGUMENT;
        var task = taskRecords.schedule((int) owner, args[1], (int) args[2], (int) args[3], (int) args[4],
                memory, captures, length);
        if (task.status() >= 0) writeWord(memory, out, task.handle());
        return task.status();
    }

    private static int version(byte[] memory, long pointer) {
        if (!fits(memory, pointer, Integer.BYTES)) return BAD_ARGUMENT;
        for (int i = 0; i < Integer.BYTES; i++)
            memory[(int) pointer + i] = (byte) (ABI_VERSION >>> (Byte.SIZE * i));
        return CalciteV1.OK;
    }

    private static int maskedBit(long mask, int u32) {
        return Integer.compareUnsigned(u32, Long.SIZE) < 0 ? (int) ((mask >>> u32) & 1L) : 0;
    }

    private int clockRandom(int id, byte[] memory, long[] args) {
        if (id != 17) {
            if (!fits(memory, args[0], Long.BYTES)) return BAD_ARGUMENT;
            long value = switch (id) {
                case 10 -> clockRandom.tick();
                case 11 -> clockRandom.nowMillis();
                default -> clockRandom.nextLong();
            };
            writeWord(memory, args[0], value);
            return CalciteV1.OK;
        }
        if (!fits(memory, args[1], args[2])) return BAD_ARGUMENT;
        long length = Integer.toUnsignedLong((int)args[0]);
        if (length > 65_536) return BAD_ARGUMENT;
        byte[] bytes = new byte[(int)length];
        for (int at = 0; at < bytes.length;) {
            long word = clockRandom.nextLong();
            for (int i = 0; i < Long.BYTES && at < bytes.length; i++, at++)
                bytes[at] = (byte)(word >>> (i * Byte.SIZE));
        }
        return give(memory, args[1], args[2], bytes);
    }

    int give(byte[] memory, long pointer, long capacity, byte[] data) {
        return give(memory, pointer, capacity, data, 0, data.length);
    }

    private int give(byte[] memory, long pointer, long capacity, byte[] data, int offset, int length) {
        if (!fits(memory, pointer, capacity)) return BAD_ARGUMENT;
        if (length == 0) return 0;
        if (length > capacity)
            kept = offset == 0 && length == data.length ? data : Arrays.copyOfRange(data, offset, offset + length);
        else System.arraycopy(data, offset, memory, (int) pointer, length);
        return length;
    }

    private int scratchRead(byte[] memory, long raw, long offset, long requestedLength, long pointer, long capacity) {
        var buffer = new CalciteV1.Handle(raw);
        if (!buffer.isKind(SCRATCH_KIND)) return BAD_HANDLE;
        if (!fits(memory, pointer, capacity)) return BAD_ARGUMENT;
        byte[] bytes = raw == TARGETS ? targets : scratch == null ? null : scratch.get(raw);
        if (bytes == null) return (buffer.generation() & 0x80_0000) != 0 ? STALE_HANDLE : BAD_HANDLE;
        if (Long.compareUnsigned(offset, bytes.length) >= 0) return 0;
        int length = (int) Math.min(bytes.length - offset, Integer.toUnsignedLong((int) requestedLength));
        return give(memory, pointer, capacity, bytes, (int) offset, length);
    }

    private int scratchFree(long raw) {
        if (!new CalciteV1.Handle(raw).isKind(SCRATCH_KIND)) return BAD_HANDLE;
        if (raw == TARGETS) return CalciteV1.UNSUPPORTED;
        // Free removes the lookup, not a retained result or the cumulative allocation charge.
        return scratch != null && scratch.remove(raw) != null ? CalciteV1.OK : STALE_HANDLE;
    }

    private boolean eventInventory(long raw) {
        return eventEdits instanceof EventInventory view && (raw == view.snapshot() || hostServices == null);
    }

    private int inventorySize(long raw) {
        if (!new CalciteV1.Handle(raw).isKind(INVENTORY_KIND)) return BAD_HANDLE;
        var view = (EventInventory) eventEdits;
        return raw == view.snapshot() ? view.size() : STALE_HANDLE;
    }

    private int inventoryGet(byte[] memory, long raw, int slot, long pointer, long capacity) {
        if (!new CalciteV1.Handle(raw).isKind(INVENTORY_KIND)) return BAD_HANDLE;
        if (!fits(memory, pointer, capacity)) return BAD_ARGUMENT;
        var view = (EventInventory) eventEdits;
        if (raw != view.snapshot()) return STALE_HANDLE;
        if (slot < 0 || slot >= view.size()) return BAD_ARGUMENT;
        return give(memory, pointer, capacity, view.item(slot));
    }

    private int inventorySet(byte[] memory, long raw, long pointer, long length) {
        if (!new CalciteV1.Handle(raw).isKind(INVENTORY_KIND)) return BAD_HANDLE;
        if (!fits(memory, pointer, length)) return BAD_ARGUMENT;
        var view = (EventInventory) eventEdits;
        // A borrowed event inventory cannot be written, regardless of slot or item bytes.
        return raw == view.snapshot() ? DENIED : STALE_HANDLE;
    }

    private int sessionRecord(int id, byte[] memory, long[] args) {
        long owner = args[0], key = args[1], life = args[2];
        if (owner < 0 || owner > 4 || (life != 0 && life != 1) || !fits(memory, args[3], args[4])) return BAD_ARGUMENT;
        final String name;
        try {
            name = decodeUtf8(memory, args[3], args[4]);
        } catch (CharacterCodingException e) {
            return BAD_UTF8;
        }
        if (id != 87 && !fits(memory, args[5], args[6])) return BAD_ARGUMENT;
        if (owner == 2 && CalciteV1PlayerView.playerEntityHandle(new CalciteV1.Handle(key))) {
            // A player's live entity and player handle name one UUID-backed record.
            if (!playerDirectoryAvailable()) return CalciteV1.UNSUPPORTED;
            var player = playerView.session(invocation.token().scope(),
                    CalciteV1AdmissionView.kindOf(key, CalciteV1PlayerView.PLAYER_KIND));
            if (player == null) return STALE_HANDLE;
            key = player.identity().handle();
            owner = 1;
        }
        if (id == 87) return sessionRecords.remove(owner, key, life, name);
        if (id == 86) return sessionRecords.write(owner, key, life, name, memory, args[5], args[6]);
        SessionRead result = sessionRecords.read(owner, key, life, name);
        return result.status() < 0 ? result.status() : give(memory, args[5], args[6], result.bytes());
    }

    private int eventSubscribe(byte[] memory, long event, long priority, long outputPtr) {
        if (!CalciteV1EventRegistration.validEvent(event) || priority < 0 || priority > 3) return BAD_ARGUMENT;
        if (!fits(memory, outputPtr, Long.BYTES)) return BAD_ARGUMENT;
        long features = invocation.features();
        if((event==80||event==81)&&!stockWorldStateProfile)return BAD_ARGUMENT;
        if(event==61){if(virtualMenus==null&&!stagedMenuLoad)return BAD_ARGUMENT;if((features&32)==0)return CalciteV1.UNSUPPORTED;
            if((invocation.granted()&64)==0)return CalciteV1.MISSING_CAPABILITY;}
        if (registration == null) {
            if (event >= CalciteV1EventRegistration.PLUGIN_EVENT_BASE)
                return (features & (1L << 10)) == 0 ? CalciteV1.UNSUPPORTED : NOT_FOUND;
            return CalciteV1.WRONG_PHASE;
        }
        var result = registration.subscribe(event, (int) priority, features);
        if (result.status() == CalciteV1.OK) writeWord(memory, outputPtr, result.raw());
        return result.status();
    }

    private int sendChannelPayload(byte[] memory,long connection,long ptr,long len,long data,long size){
        if(!new CalciteV1.Handle(connection).isKind(CalciteV1AdmissionView.CONNECTION_KIND))return BAD_HANDLE;
        if(!fits(memory,ptr,len))return BAD_ARGUMENT;
        String name;
        try{name=decodeUtf8(memory,ptr,len);}
        catch(CharacterCodingException invalid){return BAD_UTF8;}
        if(!fits(memory,data,size)||size>1048576)return BAD_ARGUMENT;
        boolean net=invocation.token().scope()==CalciteV1.Scope.NET.code();
        var peer=net&&admission!=null?admission.net():null;
        var channels=net?(peer==null?null:peer.channels()):connectionPosts==null?null:connectionPosts.channels();
        if(channels==null||net&&peer.state()==null)return CalciteV1.UNSUPPORTED;
        long cost=256+len+size;
        if(cost>8*1048576-connectionWriteCost)return BUDGET_EXCEEDED;
        connectionWriteCost+=(int)cost;
        try{name=calcite.wire.ConfigurationPackets.id(name);}
        catch(calcite.wire.ProtocolException invalid){return NOT_FOUND;}
        var route=channels.find(name);
        if(route==null)return NOT_FOUND;
        if(!route.plugin().equals(new String(pluginId,StandardCharsets.UTF_8)))return DENIED;
        if(net){
            if((connection!=peer.liveConnection()&&connection!=CalciteV1AdmissionView.CURRENT_CONNECTION)
                    ||!peer.state().live())return STALE_HANDLE;
            if(!route.open(peer.protocolState()))return CalciteV1.WRONG_PHASE;
        }else if(new CalciteV1.Handle(connection).generation()==0)return STALE_HANDLE;
        var payload=new calcite.wire.ConfigurationPackets.CustomPayload(name,Arrays.copyOfRange(memory,(int)data,(int)(data+size)));
        if(net){
            if(payloadSends==null)payloadSends=new ArrayList<>();
            payloadSends.add(payload);
        }else{
            if(deferredPosts==null)deferredPosts=new ArrayList<>();
            deferredPosts.add(new CalciteV1ConnectionPosts.Payload(connection,payload));
        }
        return CalciteV1.OK;
    }

    private int registerConfigChannel(byte[] memory,long ptr,long length,int states){
        if(registration==null)return CalciteV1.WRONG_PHASE;
        if(!fits(memory,ptr,length))return BAD_ARGUMENT;
        try{return registration.registerChannel(decodeUtf8(memory,ptr,length),(int)length,states);}
        catch(CharacterCodingException invalid){return BAD_UTF8;}
    }

    private boolean missingConsoleCapability() {
        return eventEdits.eventId() == 11 && invocation.token().scope() == CalciteV1.Scope.GLOBAL.code()
                && (invocation.granted() & (1L << 12)) == 0;
    }

    /** Java handler binding for event_flags. Reading flags does not reserve, edit or cancel an event. */
    public int eventFlags(CalciteV1.ContextToken token, byte[] memory, long out) {
        if (Thread.currentThread() != owner || !active) return CalciteV1.STALE_CONTEXT;
        // The pinned event_cancelled call has the same gates as event_flags.
        int gate = CalciteV1.checkCall(76, token, invocation);
        if (gate != CalciteV1.OK) return gate;
        if (memory == null || !fits(memory, out, Integer.BYTES)) return BAD_ARGUMENT;
        if (eventEdits == null && !joinQuitEvent) return CalciteV1.WRONG_PHASE;
        int flags = 0;
        if (eventEdits != null) {
            if (eventEdits.canCancel()) flags |= EVENT_FLAG_CANCELLABLE;
            if (eventEdits.hasMutableField() && !missingConsoleCapability()) flags |= EVENT_FLAG_WRITABLE;
            if (eventEdits.cancelled() != 0) flags |= EVENT_FLAG_CANCELLED;
        }
        ByteBuffer.wrap(memory, (int)out, Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN).putInt(flags);
        return CalciteV1.OK;
    }

    private int eventSetField(byte[] memory, long fieldPtr, long fieldLen, long valuePtr, long valueLen) {
        if (!fits(memory, fieldPtr, fieldLen)) return BAD_ARGUMENT;
        final String name;
        try {
            name = decodeUtf8(memory, fieldPtr, fieldLen);
        } catch (CharacterCodingException e) {
            return BAD_UTF8;
        }
        if (!fits(memory, valuePtr, valueLen)) return BAD_ARGUMENT;
        if (name.equals("command") && missingConsoleCapability())
            return CalciteV1.MISSING_CAPABILITY;
        return eventEdits.set(name, memory, valuePtr, valueLen);
    }

    private int customEventRegistration(int id, byte[] memory, long[] args) {
        if (!fits(memory, args[0], args[1])) return BAD_ARGUMENT;
        final String first, second;
        try { first = decodeUtf8(memory, args[0], args[1]); }
        catch (CharacterCodingException invalid) { return BAD_UTF8; }
        if (!fits(memory, args[2], args[3])) return BAD_ARGUMENT;
        if (id == 156) {
            try { second = decodeUtf8(memory, args[2], args[3]); }
            catch (CharacterCodingException invalid) { return BAD_UTF8; }
        } else second = null;
        if (!fits(memory, args[4], Integer.BYTES)) return BAD_ARGUMENT;
        var result = id == 156 ? customEvents.lookup(first, second)
                : customEvents.define(first, args[3] == 0 ? new byte[0]
                    : Arrays.copyOfRange(memory, (int)args[2], (int)(args[2] + args[3])));
        if (result.status() == CalciteV1.OK)
            ByteBuffer.wrap(memory, (int)args[4], Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN).putInt((int)result.id());
        return result.status();
    }

    private int customEventFire(byte[] memory, long[] args) {
        if (!fits(memory, args[1], args[2]) || !fits(memory, args[3], args[4])) return BAD_ARGUMENT;
        if (args[2] > 1_048_576) return BAD_ARGUMENT;
        byte[] payload = args[2] == 0 ? new byte[0] : Arrays.copyOfRange(memory, (int)args[1], (int)(args[1] + args[2]));
        int[] status = { INTERNAL };
        byte[] answer = customFire.fire(new String(pluginId, StandardCharsets.UTF_8), Integer.toUnsignedLong((int)args[0]), payload, status);
        return status[0] < 0 ? status[0] : give(memory, args[3], args[4], answer);
    }

    private int registryProvider(int id, byte[] memory, long[] args) {
        if (id == 161) {
            if (!new CalciteV1.Handle(args[0]).isKind(15)) return BAD_HANDLE;
            return providerStage.limit(args[0], (int)args[1]);
        }
        if (id == 98) {
            if (!new CalciteV1.Handle(args[0]).isKind(REGISTRY_ENTRY_KIND)) return BAD_HANDLE;
            if (!fits(memory, args[1], args[2]) || !fits(memory, args[3], Integer.BYTES)) return BAD_ARGUMENT;
            byte[] properties = args[2] == 0 ? new byte[0] : Arrays.copyOfRange(memory, (int)args[1], (int)(args[1]+args[2]));
            return registryStage.blockStates(args[0], properties);
        }
        if (id == 97) {
            if (args[0] < 0 || args[0] >= REGISTRY_COUNT || !fits(memory, args[1], args[2])) return BAD_ARGUMENT;
            final String name;
            try { name = decodeUtf8(memory, args[1], args[2]); }
            catch (CharacterCodingException invalid) { return BAD_UTF8; }
            if (!fits(memory, args[3], args[4]) || !fits(memory, args[5], Long.BYTES)) return BAD_ARGUMENT;
            byte[] definition = args[4] == 0 ? new byte[0] : Arrays.copyOfRange(memory, (int)args[3], (int)(args[3]+args[4]));
            var result = registryStage.register((int)args[0], name, definition);
            if (result.status() == CalciteV1.OK) writeWord(memory, args[5], result.handle());
            return result.status();
        }
        if (args[0] < 0 || args[0] >= CalciteV1Catalog.PROVIDERS.size() || !fits(memory, args[1], args[2])) return BAD_ARGUMENT;
        final String target;
        try { target = decodeUtf8(memory, args[1], args[2]); }
        catch (CharacterCodingException invalid) { return BAD_UTF8; }
        if (args[3] < 0 || args[3] > 1 || !fits(memory, args[5], Long.BYTES)) return BAD_ARGUMENT;
        var result = providerStage.claim((int)args[0], target, (int)args[3], (int)args[4]);
        if (result.status() == CalciteV1.OK) writeWord(memory, args[5], result.handle());
        return result.status();
    }

    private boolean playerDirectoryAvailable() {
        return playerView != null && playerView.available(invocation.token().scope());
    }

    private int serverProtocol(byte[] memory, long ptr) {
        if (!fits(memory, ptr, Integer.BYTES)) return BAD_ARGUMENT;
        ByteBuffer.wrap(memory, (int) ptr, Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(MinecraftProtocol.PROTOCOL_VERSION);
        return CalciteV1.OK;
    }

    private int serverPlayers(byte[] memory, long ptr, long capacity) {
        if (!fits(memory, ptr, capacity)) return BAD_ARGUMENT;
        if (!playerDirectoryAvailable()) return CalciteV1.WRONG_PHASE;
        return give(memory, ptr, capacity, playerView.records(invocation.token().scope()));
    }

    private int playerByUuid(byte[] memory, long ptr, long length, long outputPtr) {
        if (length != 16) return BAD_LAYOUT; // layout precedes memory access
        if (!fits(memory, ptr, length) || !fits(memory, outputPtr, Long.BYTES)) return BAD_ARGUMENT;
        if (!playerDirectoryAvailable()) return CalciteV1.WRONG_PHASE;
        var encoded = ByteBuffer.wrap(memory, (int) ptr, 16).order(ByteOrder.LITTLE_ENDIAN);
        long handle = playerView.byUuid(invocation.token().scope(), new UUID(encoded.getLong(), encoded.getLong()));
        if (handle == 0) return NOT_FOUND;
        writeWord(memory, outputPtr, handle);
        return CalciteV1.OK;
    }

    private int playerByName(byte[] memory, long ptr, long length, long outputPtr) {
        if (!fits(memory, ptr, length)) return BAD_ARGUMENT;
        final String name;
        try {
            name = decodeUtf8(memory, ptr, length);
        } catch (CharacterCodingException e) {
            return BAD_UTF8;
        }
        if (!fits(memory, outputPtr, Long.BYTES)) return BAD_ARGUMENT;
        if (!playerDirectoryAvailable()) return CalciteV1.WRONG_PHASE;
        long handle = playerView.byName(invocation.token().scope(), name);
        if (handle == 0) return NOT_FOUND;
        writeWord(memory, outputPtr, handle);
        return CalciteV1.OK;
    }

    private int playerName(byte[] memory, long raw, long ptr, long capacity) {
        var handle = new CalciteV1.Handle(raw);
        if (!handle.isKind(CalciteV1PlayerView.PLAYER_KIND)) return BAD_HANDLE;
        if (!fits(memory, ptr, capacity)) return BAD_ARGUMENT;
        var name = playerView == null ? null : playerView.name(invocation.token().scope(), handle);
        return name == null ? STALE_HANDLE : give(memory, ptr, capacity, utf8(name));
    }

    private int playerUuid(byte[] memory, long raw, long ptr, long capacity) {
        var handle = new CalciteV1.Handle(raw);
        if (!handle.isKind(CalciteV1PlayerView.PLAYER_KIND)) return BAD_HANDLE;
        if (!fits(memory, ptr, capacity)) return BAD_ARGUMENT;
        var uuid = playerView == null ? null : playerView.uuid(invocation.token().scope(), handle);
        if (uuid == null) return STALE_HANDLE;
        byte[] data = new byte[16];
        writeWord(data, 0, uuid.getMostSignificantBits());
        writeWord(data, 8, uuid.getLeastSignificantBits());
        return give(memory, ptr, capacity, data);
    }

    private int playerOnline(long raw) {
        if (!new CalciteV1.Handle(raw).isKind(CalciteV1PlayerView.PLAYER_KIND)) return BAD_HANDLE;
        if (!playerDirectoryAvailable()) return CalciteV1.WRONG_PHASE;
        return playerView.online(invocation.token().scope(), raw) ? 1 : 0;
    }

    private static boolean isPlayer(long raw) { return new CalciteV1.Handle(raw).isKind(CalciteV1PlayerView.PLAYER_KIND); }

    private int playerLocation(byte[] memory, long raw, long ptr, long capacity) {
        if (!isPlayer(raw)) return BAD_HANDLE;
        if (!fits(memory, ptr, capacity)) return BAD_ARGUMENT;
        var permission = playerView == null ? null : playerView.permission();
        if (permission != null)
            return permission.handle() != raw ? STALE_HANDLE
                    : permission.location() == null ? CalciteV1.UNSUPPORTED : give(memory, ptr, capacity, permission.location().bytes());
        if (!playerDirectoryAvailable()) return CalciteV1.UNSUPPORTED;
        var player = playerView.session(invocation.token().scope(), raw);
        if (player == null) return STALE_HANDLE;
        if (admission == null || !admission.owns(player)) return CalciteV1AdmissionView.OUT_OF_REGION;
        return give(memory, ptr, capacity, player.location().bytes());
    }

    private int playerMode(byte[] memory, long raw, long outputPtr) {
        if (!isPlayer(raw)) return BAD_HANDLE;
        if (!fits(memory, outputPtr, Integer.BYTES)) return BAD_ARGUMENT;
        int mode;
        var permission = playerView == null ? null : playerView.permission();
        if (permission != null) {
            if (permission.handle() != raw) return STALE_HANDLE;
            if (permission.location() == null) return CalciteV1.UNSUPPORTED;
            mode = permission.mode();
        } else {
            if (!playerDirectoryAvailable()) return CalciteV1.UNSUPPORTED;
            var player = playerView.session(invocation.token().scope(), raw);
            if (player == null) return STALE_HANDLE;
            if (admission == null || !admission.owns(player)) return CalciteV1AdmissionView.OUT_OF_REGION;
            mode = player.gameMode();
        }
        mode = projectedModes.getOrDefault(raw, mode);
        for (int i = 0; i < Integer.BYTES; i++) memory[(int)outputPtr + i] = (byte)(mode >>> (i * Byte.SIZE));
        return CalciteV1.OK;
    }

    private int playerSetMode(byte[] memory, long[] args) {
        int result = CalciteV1HostServices.Wire.dispatch(this, hostServices, 34, memory, args);
        if (result == CalciteV1.OK) projectedModes.put(args[0], (int) args[1]);
        return result;
    }

    private int playerFood(byte[] memory,long raw,long ptr,long capacity) {
        if(!isPlayer(raw))return BAD_HANDLE;
        if(!fits(memory,ptr,capacity))return BAD_ARGUMENT;
        if(!playerDirectoryAvailable())return CalciteV1.UNSUPPORTED;
        var player=playerView.session(invocation.token().scope(),raw);
        if(player==null)return STALE_HANDLE;
        if(admission==null||!admission.owns(player))return CalciteV1AdmissionView.OUT_OF_REGION;
        var pending=projectedFood.get(raw);
        if(pending!=null)return give(memory,ptr,capacity,pending);
        if(player.food()<0)return CalciteV1.UNSUPPORTED;
        byte[] bytes=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(player.food()).putFloat(player.saturation()).array();
        return give(memory,ptr,capacity,bytes);
    }

    private int playerSetFood(byte[] memory,long[] args) {
        int result=CalciteV1HostServices.Wire.dispatch(this,hostServices,188,memory,args);
        if(result==CalciteV1.OK)projectedFood.put(args[0],ByteBuffer.allocate(8)
                .order(ByteOrder.LITTLE_ENDIAN).putInt((int)args[1]).putInt((int)args[2]).array());
        return result;
    }

    private int playerEntity(byte[] memory,long raw,long ptr) {
        if(!isPlayer(raw))return BAD_HANDLE;
        if(!fits(memory,ptr,Long.BYTES))return BAD_ARGUMENT;
        if(!playerDirectoryAvailable())return CalciteV1.UNSUPPORTED;
        var player=playerView.session(invocation.token().scope(),raw);
        if(player==null||player.departing())return STALE_HANDLE;
        if(admission==null||!admission.owns(player))return CalciteV1AdmissionView.OUT_OF_REGION;
        writeWord(memory,ptr,CalciteV1AdmissionView.kindOf(raw,2));
        return CalciteV1.OK;
    }

    private int entitySnapshot(byte[] memory,long raw,long ptr,long capacity) {
        if(!new CalciteV1.Handle(raw).isKind(2))return BAD_HANDLE;
        if(!fits(memory,ptr,capacity))return BAD_ARGUMENT;
        if(eventEdits instanceof EventEntity entities) {
            byte[] snapshot=entities.entitySnapshot(raw);
            if(snapshot!=null)return give(memory,ptr,capacity,snapshot);
        }
        if(playerView==null||!playerView.hasEntities())return CalciteV1.UNSUPPORTED;
        var loan=playerView.entity(raw);
        if(loan==null)return STALE_HANDLE;
        if(admission==null||!admission.owns(loan))return CalciteV1AdmissionView.OUT_OF_REGION;
        return give(memory,ptr,capacity,loan.snapshot().bytes());
    }

    private int entitiesInBox(byte[] memory,long[] args) {
        var world=new CalciteV1.Handle(args[0]);
        if(!world.isKind(3))return BAD_HANDLE;
        if(args[2]!=24)return BAD_LAYOUT;
        if(!fits(memory,args[1],24)||!fits(memory,args[3],args[4]))return BAD_ARGUMENT;
        var region=admission==null?null:admission.region();
        if(region==null||playerView==null||worldView==null||!worldView.directoryAvailable())return CalciteV1.WRONG_PHASE;
        if(!worldView.eventWorldKnown(world))return STALE_HANDLE;
        if(region.world()!=world.raw())return CalciteV1AdmissionView.OUT_OF_REGION;
        var bytes=ByteBuffer.wrap(memory,(int)args[1],24).order(ByteOrder.LITTLE_ENDIAN);
        var box=new CalciteV1PlayerView.Box(bytes.getInt(),bytes.getInt(),bytes.getInt(),bytes.getInt(),bytes.getInt(),bytes.getInt());
        if(!box.valid())return BAD_ARGUMENT;
        if(!region.singleOwner())for(int x=box.minX()>>4;x<=box.maxX()>>4;x++)
            for(int z=box.minZ()>>4;z<=box.maxZ()>>4;z++)
                if(!region.ownsPoint(world.raw(),x<<4,z<<4))return CalciteV1AdmissionView.OUT_OF_REGION;
        var rows=playerView.entitiesInBox(world.raw(),box,region);
        if(rows==null)return CalciteV1.WRONG_PHASE;
        var out=ByteBuffer.allocate(Math.multiplyExact(96,rows.size())).order(ByteOrder.LITTLE_ENDIAN);
        for(var v:rows)v.write(out);
        return give(memory,args[3],args[4],out.array());
    }

    private int entityNbt(byte[] memory,long raw,long ptr,long capacity) {
        if(!new CalciteV1.Handle(raw).isKind(2))return BAD_HANDLE;
        if(!fits(memory,ptr,capacity))return BAD_ARGUMENT;
        if(playerView==null||!playerView.hasEntities())return CalciteV1.WRONG_PHASE;
        var loan=playerView.entity(raw);
        if(loan==null)return STALE_HANDLE;
        if(admission==null||!admission.owns(loan))return CalciteV1AdmissionView.OUT_OF_REGION;
        if(loan.saved()==null)return CalciteV1.UNSUPPORTED;
        try {
            var tag=loan.saved().get();
            if(tag==null)return CalciteV1.UNSUPPORTED;
            byte[] bytes=NbtCodec.writeNetwork(tag);
            return bytes.length>1048576?BUDGET_EXCEEDED:give(memory,ptr,capacity,bytes);
        } catch(IOException|java.io.UncheckedIOException invalid){return INTERNAL;}
    }

    private int itemMake(byte[] memory, long raw, int count, long patchPtr, long patchLength,
                         long out, long capacity) {
        var handle = new CalciteV1.Handle(raw);
        if (!handle.isKind(REGISTRY_ENTRY_KIND)) return BAD_HANDLE;
        if (!fits(memory, patchPtr, patchLength) || !fits(memory, out, capacity)) return BAD_ARGUMENT;
        if (handle.generation() != ITEM_REGISTRY + 1) return BAD_HANDLE;
        var items = ScalarItemStacks.builtin();
        if (handle.index() >= items.itemCount()) return BAD_HANDLE;
        if (patchLength != 0) {
            if (patchLength > ITEM_PATCH_LIMIT.bytes()) return BAD_LAYOUT;
            final NbtCodec.Tag patch;
            try {
                var reader = new PacketReader(ByteBuffer.wrap(memory, (int) patchPtr, (int) patchLength));
                patch = NbtCodec.readNetwork(reader, ITEM_PATCH_LIMIT);
                reader.finish();
            } catch (IOException malformed) {
                return BAD_LAYOUT;
            }
            if (!(patch instanceof NbtCodec.CompoundTag compound)) return BAD_ARGUMENT;
            // Only stock defaults are supported; never discard an input patch to make it fit.
            if (!compound.children().isEmpty()) return CalciteV1.UNSUPPORTED;
        }
        int item = (int) handle.index();
        if (item == 0 || count < 1 || count > 99) return BAD_ARGUMENT;
        try {
            var stack = new ScalarItemStacks.Stack(item, count, List.of());
            if (items.scalarLimitError(stack) != null) return BAD_ARGUMENT;
            var saved = StockItemData.toSaved(stack);
            if (saved == null) return BAD_ARGUMENT;
            return give(memory, out, capacity, NbtCodec.writeNetwork(saved));
        } catch (IOException encoding) {
            return INTERNAL;
        }
    }

    private int itemComponent(byte[] memory, long ptr, long length, long raw, long out, long capacity) {
        if (!fits(memory, ptr, length)) return BAD_ARGUMENT;
        var handle = new CalciteV1.Handle(raw);
        if (!handle.isKind(REGISTRY_ENTRY_KIND)) return BAD_HANDLE;
        if (!fits(memory, out, capacity)) return BAD_ARGUMENT;
        if (handle.generation() != ITEM_COMPONENT_REGISTRY + 1) return BAD_HANDLE;
        var items = ScalarItemStacks.builtin();
        if (handle.index() >= items.componentCount()) return BAD_HANDLE;
        var component = inspectableItemComponent(items, (int) handle.index());
        if (component == null) return CalciteV1.UNSUPPORTED;
        if (length == 0) return 0;
        if (length > ITEM_PATCH_LIMIT.bytes()) return BAD_LAYOUT;
        final NbtCodec.Tag data;
        try {
            var reader = new PacketReader(ByteBuffer.wrap(memory, (int) ptr, (int) length));
            data = NbtCodec.readNetwork(reader, ITEM_PATCH_LIMIT);
            reader.finish();
        } catch (IOException malformed) {
            return BAD_LAYOUT;
        }
        if (!(data instanceof NbtCodec.CompoundTag root)) return BAD_ARGUMENT;
        var patch = root.children().get("components");
        if (patch != null && !(patch instanceof NbtCodec.CompoundTag)) return BAD_ARGUMENT;
        if (patch instanceof NbtCodec.CompoundTag map) {
            for (String key : map.children().keySet()) {
                String name = key.startsWith("!") ? key.substring(1) : key;
                if (inspectableItemComponentId(items, registryKey(name)) < 0) return CalciteV1.UNSUPPORTED;
            }
        }
        var decoded = StockItemData.fromSavedPlay(root);
        switch (decoded.status()) {
            case INVALID -> { return BAD_ARGUMENT; }
            case UNSUPPORTED -> { return CalciteV1.UNSUPPORTED; }
            case OK -> {}
        }
        var value = items.effective(decoded.stack(), component);
        if (value == null) return 0;
        // The existing save projection does not promise native byte order for larger level maps.
        if (value instanceof StockItemEnchantments.Levels levels && levels.entries().size() > 1)
            return CalciteV1.UNSUPPORTED;
        try { return give(memory, out, capacity, NbtCodec.writeNetwork(StockItemData.savedComponent(value))); }
        catch (IOException encoding) { return INTERNAL; }
    }

    private static Component inspectableItemComponent(ScalarItemStacks items, int id) {
        for (var component : INSPECTABLE_ITEM_COMPONENTS) if (items.componentId(component) == id) return component;
        return null;
    }

    private static int inspectableItemComponentId(ScalarItemStacks items, String name) {
        for (var component : INSPECTABLE_ITEM_COMPONENTS) if (component.key().equals(name)) return items.componentId(component);
        return -1;
    }

    private static String registryKey(String name) {
        if (name.indexOf(':') < 0) return "minecraft:" + name;
        return name.startsWith(":") ? "minecraft" + name : name;
    }

    private static Builtin builtinRegistry(int registry) {
        return switch (registry) {
            case 0 -> Builtin.BLOCK;
            case 1 -> Builtin.ITEM;
            case 2 -> Builtin.ENTITY_TYPE;
            default -> null;
        };
    }

    private int registryResolve(byte[] memory, long registry, long ptr, long length, long out) {
        if (registry < 0 || registry >= REGISTRY_COUNT || !fits(memory, ptr, length)) return BAD_ARGUMENT;
        final String text;
        try { text = decodeUtf8(memory, ptr, length); }
        catch (CharacterCodingException invalid) { return BAD_UTF8; }
        if (!fits(memory, out, Long.BYTES)) return BAD_ARGUMENT;
        if (registryStage != null) {
            Long custom = registryStage.resolve((int)registry, text);
            if (custom != null) { writeWord(memory, out, custom); return CalciteV1.OK; }
        }
        String name = registryKey(text);
        int id;
        if (registry == BLOCK_ENTITY_REGISTRY) {
            id = VanillaWorldRegistries.v26_4_1().blockEntityType(name);
        } else if (registry == FLUID_REGISTRY) {
            id = STOCK_FLUIDS.indexOf(name);
        } else if (registry == SOUND_REGISTRY) {
            id = ScalarItemStacks.builtin().stockSoundId(name);
        } else if (registry == PARTICLE_REGISTRY) {
            id = PlayParticlePackets.Type.byKey(name).map(PlayParticlePackets.Type::ordinal).orElse(-1);
        } else if (registry == EFFECT_REGISTRY) {
            id = MobEffects.find(name).map(MobEffects.Kind::id).orElse(-1);
        } else {
            var builtin = builtinRegistry((int) registry);
            if (builtin != null) {
                id = StatisticRegistry.VANILLA_26_4_1.builtinId(builtin, name);
            } else {
                var table = CalciteV1StockRegistries.table((int) registry);
                if (table == null) return CalciteV1.UNSUPPORTED;
                id = table.id(name);
            }
        }
        if (id < 0) return NOT_FOUND;
        writeWord(memory, out, CalciteV1.Handle.make(REGISTRY_ENTRY_KIND, id, (int) registry + 1).raw());
        return CalciteV1.OK;
    }

    private int registryName(byte[] memory, long raw, long ptr, long capacity) {
        var handle = new CalciteV1.Handle(raw);
        if (!handle.isKind(REGISTRY_ENTRY_KIND)) return BAD_HANDLE;
        if (!fits(memory, ptr, capacity)) return BAD_ARGUMENT;
        if (registryStage != null) {
            String custom = registryStage.name(raw);
            if (custom != null) return give(memory, ptr, capacity, utf8(custom));
        }
        int registry = handle.generation() - 1;
        if (registry < 0 || registry >= REGISTRY_COUNT) return BAD_HANDLE;
        if (handle.index() > Integer.MAX_VALUE) return BAD_HANDLE;
        int id = (int) handle.index();
        final String name;
        if (registry == BLOCK_ENTITY_REGISTRY) {
            try { name = VanillaWorldRegistries.v26_4_1().blockEntityName(id); }
            catch (IndexOutOfBoundsException unknown) { return BAD_HANDLE; }
        } else if (registry == FLUID_REGISTRY) {
            name = id < STOCK_FLUIDS.size() ? STOCK_FLUIDS.get(id) : null;
        } else if (registry == SOUND_REGISTRY) {
            var items = ScalarItemStacks.builtin();
            name = id < items.stockSoundCount() ? items.stockBreakSoundName(id) : null;
        } else if (registry == PARTICLE_REGISTRY) {
            name = PlayParticlePackets.Type.byId(id).map(PlayParticlePackets.Type::key).orElse(null);
        } else if (registry == EFFECT_REGISTRY) {
            name = id < MobEffects.REGISTRY.size() ? "minecraft:" + MobEffects.REGISTRY.get(id).path() : null;
        } else {
            var builtin = builtinRegistry(registry);
            if (builtin != null) {
                name = StatisticRegistry.VANILLA_26_4_1.builtinName(builtin, id).orElse(null);
            } else {
                var table = CalciteV1StockRegistries.table(registry);
                if (table == null) return CalciteV1.UNSUPPORTED;
                name = table.name(id);
            }
        }
        return name == null ? BAD_HANDLE : give(memory, ptr, capacity, utf8(name));
    }

    private static int blockStateResolve(byte[] memory, long ptr, long length, long out) {
        if (!fits(memory, ptr, length)) return BAD_ARGUMENT;
        final String text;
        try { text = decodeUtf8(memory, ptr, length); }
        catch (CharacterCodingException invalid) { return BAD_UTF8; }
        if (!fits(memory, out, Integer.BYTES)) return BAD_ARGUMENT;
        try {
            var state = BlockStateSyntax.resolveAbi(VanillaWorldRegistries.v26_4_1(), text);
            if (state.isEmpty()) return NOT_FOUND;
            ByteBuffer.wrap(memory, (int) out, Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN).putInt(state.getAsInt());
            return CalciteV1.OK;
        } catch (IllegalArgumentException invalid) {
            return BAD_ARGUMENT;
        }
    }

    private int blockStateName(byte[] memory, int state, long ptr, long capacity) {
        if (!fits(memory, ptr, capacity)) return BAD_ARGUMENT;
        var registry = VanillaWorldRegistries.v26_4_1();
        if (state < 0 || state >= registry.blockStates().size()) return BAD_ARGUMENT;
        return give(memory, ptr, capacity, utf8(registry.commandText(state)));
    }

    private int playerSelectedSlot(byte[] memory,long raw,long ptr) {
        if(!isPlayer(raw))return BAD_HANDLE;
        if(!fits(memory,ptr,Integer.BYTES))return BAD_ARGUMENT;
        if(!playerDirectoryAvailable())return CalciteV1.UNSUPPORTED;
        var player=playerView.session(invocation.token().scope(),raw);
        if(player==null)return STALE_HANDLE;
        if(player.selectedSlot()<0)return CalciteV1.UNSUPPORTED;
        ByteBuffer.wrap(memory,(int)ptr,Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN).putInt(player.selectedSlot());
        return CalciteV1.OK;
    }

    private int playerLocale(byte[] memory, long raw, long ptr, long capacity) {
        if (!isPlayer(raw)) return BAD_HANDLE;
        if (!fits(memory, ptr, capacity)) return BAD_ARGUMENT;
        if (!playerDirectoryAvailable()) return CalciteV1.WRONG_PHASE;
        int scope = invocation.token().scope();
        var player = playerView.session(scope, raw);
        if (player == null) return STALE_HANDLE;
        if (scope != CalciteV1.Scope.NET.code() && (admission == null || !admission.owns(player)))
            return CalciteV1AdmissionView.OUT_OF_REGION;
        return give(memory, ptr, capacity, utf8(player.locale()));
    }

    private int playerConnection(byte[] memory, long raw, long ptr) {
        if (!isPlayer(raw)) return BAD_HANDLE;
        if (!fits(memory, ptr, Long.BYTES)) return BAD_ARGUMENT;
        int scope = invocation.token().scope();
        if (playerView == null || !playerView.isNetSubject(scope, raw)) {
            if (!playerDirectoryAvailable()) return CalciteV1.WRONG_PHASE;
            var player = playerView.session(scope, raw);
            if (player == null || player.departing()) return STALE_HANDLE;
            if (player.connection()!=null) {
                var net=player.connection();
                if (net.state()==null||!net.state().live()) return STALE_HANDLE;
                writeWord(memory,ptr,net.liveConnection());
                return CalciteV1.OK;
            }
        }
        writeWord(memory, ptr, CalciteV1AdmissionView.kindOf(raw, CalciteV1AdmissionView.CONNECTION_KIND));
        return CalciteV1.OK;
    }

    // ABI 1.3 is not advertised; trusted Java callbacks can read only their bound views.
    private int connectionAccess(CalciteV1.ContextToken token,long raw,byte[] memory,long ptr,long length,boolean writing){
        if(Thread.currentThread()!=owner||!active||!invocation.token().equals(token))return CalciteV1.STALE_CONTEXT;
        boolean net=token.scope()==CalciteV1.Scope.NET.code();
        if(!net&&token.scope()!=CalciteV1.Scope.REGION.code())return CalciteV1.WRONG_SCOPE;
        if(!net&&writing&&connectionPosts==null)return CalciteV1.WRONG_SCOPE;
        if((invocation.features()&1)==0)return CalciteV1.UNSUPPORTED;
        if(!new CalciteV1.Handle(raw).isKind(CalciteV1AdmissionView.CONNECTION_KIND))return BAD_HANDLE;
        if(memory==null||!fits(memory,ptr,length))return BAD_ARGUMENT;
        if(!net)return CalciteV1.OK;
        if(admission==null||admission.net()==null)return CalciteV1.WRONG_PHASE;
        return raw==admission.net().liveConnection()||raw==CalciteV1AdmissionView.CURRENT_CONNECTION?CalciteV1.OK:STALE_HANDLE;
    }
    private CalciteV1AdmissionView.Net connectionView(CalciteV1.ContextToken token,long raw){
        if(token.scope()==CalciteV1.Scope.NET.code())return admission.net();
        return playerView==null?null:playerView.connection(token.scope(),raw);
    }
    public int connectionInfo(CalciteV1.ContextToken token,long raw,byte[] memory,long ptr,long capacity){
        int status=connectionAccess(token,raw,memory,ptr,capacity,false);
        if(status!=CalciteV1.OK)return status;
        var net=connectionView(token,raw);
        if(net==null||(net.state()!=null&&!net.state().live()))return STALE_HANDLE;
        try{return give(memory,ptr,capacity,net.infoBytes());}
        catch(IOException invalid){return INTERNAL;}
    }
    public int connectionStateRead(CalciteV1.ContextToken token,long raw,byte[] memory,long ptr,long capacity){
        int status=connectionAccess(token,raw,memory,ptr,capacity,false);
        if(status!=CalciteV1.OK)return status;
        var net=connectionView(token,raw);
        if(net==null)return STALE_HANDLE;
        if(net.state()==null)return CalciteV1.UNSUPPORTED;
        if(!net.state().live())return STALE_HANDLE;
        byte[] data=connectionWrite;
        if(deferredPosts!=null)for(int i=deferredPosts.size()-1;i>=0;i--){
            if(deferredPosts.get(i) instanceof CalciteV1ConnectionPosts.Write w&&w.target()==net.state()){data=w.bytes();break;}
        }
        if(data==null)data=net.state().get(new String(pluginId,StandardCharsets.UTF_8));
        return data==null?STALE_HANDLE:give(memory,ptr,capacity,data);
    }
    public int connectionStateWrite(CalciteV1.ContextToken token,long raw,byte[] memory,long ptr,long length){
        int status=connectionAccess(token,raw,memory,ptr,length,true);
        if(status!=CalciteV1.OK)return status;
        var net=connectionView(token,raw);
        if(net==null)return STALE_HANDLE;
        var state=net.state();
        if(state==null)return CalciteV1.UNSUPPORTED;
        if(!state.live())return STALE_HANDLE;
        if(length>262144)return BAD_ARGUMENT;
        int cost=256+(int)length;
        if(cost>8*1048576-connectionWriteCost)return BUDGET_EXCEEDED;
        connectionWriteCost+=cost;
        byte[] copy=Arrays.copyOfRange(memory,(int)ptr,(int)(ptr+length));
        if(token.scope()==CalciteV1.Scope.NET.code())connectionWrite=copy;
        else{
            if(deferredPosts==null)deferredPosts=new ArrayList<>();
            deferredPosts.add(new CalciteV1ConnectionPosts.Write(state,copy));
        }
        return CalciteV1.OK;
    }
    void finishConnectionState(boolean accept){
        if(accept&&payloadSends!=null)admission.net().state().publishPayloads(admission.net().protocolState(),payloadSends);
        payloadSends=null;
        if(accept&&connectionWrite!=null)admission.net().state().commit(new String(pluginId,StandardCharsets.UTF_8),connectionWrite);
        if(accept&&deferredPosts!=null)connectionPosts.add(new String(pluginId,StandardCharsets.UTF_8),deferredPosts);
        connectionWrite=null;
        deferredPosts=null;
    }

    private int connectionPlayer(byte[] memory, long raw, long ptr) {
        if (!new CalciteV1.Handle(raw).isKind(CalciteV1AdmissionView.CONNECTION_KIND)) return BAD_HANDLE;
        if (!fits(memory, ptr, Long.BYTES)) return BAD_ARGUMENT;
        if (admission == null || admission.net() == null) return CalciteV1.WRONG_PHASE;
        var net = admission.net();
        if (raw != net.liveConnection() && raw != CalciteV1AdmissionView.CURRENT_CONNECTION) return STALE_HANDLE;
        if (net.protocolState() != CalciteV1AdmissionView.PLAY) return CalciteV1.WRONG_PHASE;
        writeWord(memory, ptr, net.playerHandle());
        return CalciteV1.OK;
    }

    private int worldByName(byte[] memory, long ptr, long length, long outputPtr) {
        if (!fits(memory, ptr, length)) return BAD_ARGUMENT;
        final String key;
        try {
            key = decodeUtf8(memory, ptr, length);
        } catch (CharacterCodingException e) {
            return BAD_UTF8;
        }
        if (!fits(memory, outputPtr, Long.BYTES)) return BAD_ARGUMENT;
        if (worldView == null || !worldView.directoryAvailable()) return CalciteV1.WRONG_PHASE;
        long found = worldView.findByName(key);
        if (found == 0) return NOT_FOUND;
        writeWord(memory, outputPtr, found);
        return CalciteV1.OK;
    }

    private int worldName(byte[] memory, long raw, long ptr, long capacity) {
        var world = new CalciteV1.Handle(raw);
        if (!world.isKind(CalciteV1WorldView.WORLD_KIND)) return BAD_HANDLE;
        if (!fits(memory, ptr, capacity)) return BAD_ARGUMENT;
        if (worldView == null) return world.generation() == 2 ? STALE_HANDLE : CalciteV1.WRONG_PHASE;
        var result = worldView.name(world);
        return result.status() == CalciteV1.OK ? give(memory, ptr, capacity, utf8(result.name())) : result.status();
    }

    private int worldOpenState(byte[] memory, long raw, long outputPtr) {
        var world = new CalciteV1.Handle(raw);
        if (!world.isKind(CalciteV1WorldView.WORLD_KIND)) return BAD_HANDLE;
        if (!fits(memory, outputPtr, Integer.BYTES)) return BAD_ARGUMENT;
        var state = worldView == null ? null : worldView.open(world);
        if (state == null) return STALE_HANDLE;
        for (int i = 0; i < Integer.BYTES; i++) memory[(int)outputPtr + i] = (byte)(state.wire >>> (i * Byte.SIZE));
        return CalciteV1.OK;
    }

    private int chunkAt(byte[] memory, long world, int x, int z, long outputPtr) {
        if (!new CalciteV1.Handle(world).isKind(CalciteV1ChunkView.WORLD_KIND)) return BAD_HANDLE;
        if (!fits(memory, outputPtr, Long.BYTES)) return BAD_ARGUMENT;
        if (!CalciteV1ChunkView.blockCoordinateRange(x) || !CalciteV1ChunkView.blockCoordinateRange(z))
            return BAD_ARGUMENT;
        var pos = new ChunkPos(x, z);
        if (chunkView == null) {
            if (worldBlocks == null) return CalciteV1.UNSUPPORTED;
            long handle = worldBlocks.chunkAt(world,pos);
            if (handle < 0) return (int) handle;
            writeWord(memory,outputPtr,handle);
            return CalciteV1.OK;
        }
        int status = chunkView.checkChunkAt(world, pos);
        if (status != CalciteV1.OK) return status;
        long handle = chunkView.remember(world, pos);
        if (handle == 0) return BUDGET_EXCEEDED;
        writeWord(memory, outputPtr, handle);
        return CalciteV1.OK;
    }

    private int chunkNbtRead(byte[] memory, long raw, long outputPtr) {
        var chunk = new CalciteV1.Handle(raw);
        if (!chunk.isKind(CalciteV1ChunkView.CHUNK_KIND)) return BAD_HANDLE;
        if (!fits(memory, outputPtr, Long.BYTES)) return BAD_ARGUMENT;
        boolean stock = chunkView == null && worldBlocks != null && worldBlocks.bindsChunks();
        if (chunkView == null && !stock) return CalciteV1.UNSUPPORTED;
        var location = stock ? worldBlocks.chunkLocation(chunk) : chunkView.location(chunk);
        if (location == null) return STALE_HANDLE;
        if (scratchLeft == 0) return BUDGET_EXCEEDED;
        byte[] bytes;
        if (stock) {
            var read = worldBlocks.chunkNbt(location);
            if (read.status() != CalciteV1.OK) return read.status();
            bytes = read.bytes();
        } else {
            int allowed = chunkView.checkReadable(location);
            if (allowed != CalciteV1.OK) return allowed;
            bytes = chunkView.encodeLoaded(location.position());
            if (bytes == null) return NOT_FOUND;
        }
        if (bytes.length > scratchLeft) return BUDGET_EXCEEDED;
        scratchLeft -= bytes.length;
        long handle = (stock ? worldBlocks.scratchSequence() : scratchSequence).next();
        if (scratch == null) scratch = new HashMap<>();
        scratch.put(handle, bytes);
        writeWord(memory, outputPtr, handle);
        return CalciteV1.OK;
    }

    private static void writeWord(byte[] memory, long outputPtr, long handle) {
        for (int i = 0; i < Long.BYTES; i++)
            memory[(int)outputPtr + i] = (byte)(handle >>> (i * Byte.SIZE));
    }

    private int take(byte[] memory, long pointer, long capacity) {
        if (!fits(memory, pointer, capacity)) return BAD_ARGUMENT;
        if (kept == null) return NOT_FOUND;
        byte[] data = kept;
        kept = null;
        // An insufficient retry keeps precisely the original result again.
        return give(memory, pointer, capacity, data);
    }

    private int setOutput(byte[] memory, long pointer, long length) {
        if (!fits(memory, pointer, length)) return BAD_ARGUMENT;
        if(readOnlySuggestion&&length>1_048_576)return BUDGET_EXCEEDED;
        output = length == 0 ? new byte[0] : Arrays.copyOfRange(memory, (int) pointer, (int) (pointer + length));
        return CalciteV1.OK;
    }

    private int log(byte[] memory, long level, long pointer, long length) {
        if (level < 0 || level > 4 || !fits(memory, pointer, length)) return BAD_ARGUMENT;
        final String message;
        try {
            message = decodeUtf8(memory, pointer, length);
        } catch (CharacterCodingException e) {
            return BAD_UTF8;
        }
        // Check after decoding so malformed UTF-8 has the upstream precedence.
        if (length > LOG_BYTES - logBytes) return BUDGET_EXCEEDED;
        int lines = 1;
        boolean previousCarriageReturn = false;
        for (int i = 0; i < message.length(); i++) {
            char c = message.charAt(i);
            if (c == '\r' || (c == '\n' && !previousCarriageReturn)) lines++;
            previousCarriageReturn = c == '\r';
        }
        if (lines > LOG_LINES - logLines) return BUDGET_EXCEEDED;
        logLines += lines;
        logBytes += (int) length;
        logs.add(new Log((int) level, message));
        return CalciteV1.OK;
    }

    private static boolean fits(byte[] memory, long pointer, long length) {
        // The unsigned range must fit a Java array without wrapping. Zero bytes exist at any pointer.
        return length == 0 || (length > 0 && length <= memory.length && pointer >= 0
                && pointer <= memory.length - length);
    }

    private static String decodeUtf8(byte[] memory, long pointer, long length) throws CharacterCodingException {
        if (length == 0) return "";
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(memory, (int) pointer, (int) length)).toString();
    }

    private static byte[] utf8(String text) {
        return Objects.requireNonNull(text, "text").getBytes(StandardCharsets.UTF_8);
    }

    private void requireActive() {
        if (Thread.currentThread() != owner || !active) throw new IllegalStateException("invocation is not live");
    }

    @Override
    public void close() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("invocation is owned by another thread");
        active = false;
        managedCallStarted=false;managedCallStartNanos=0;managedCallCpuStartNanos=-1;
        rawTickBackstop=0;rawTickTiming=null;
        storageHandle = 0;
        connectionWrite = null;
        payloadSends = null;
        deferredPosts = null;
        connectionPosts = null;
        kept = null;
        output = new byte[0];
        error = new byte[0];genericFailure=false;failedFunction=0;failedStatus=0;
        logs.clear();
        if (scratch != null) scratch.clear();
        Arrays.fill(input, (byte) 0);
        Arrays.fill(targets, (byte) 0);
    }
}
