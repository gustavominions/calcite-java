package calcite.plugin;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.ToIntFunction;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Trusted Java extensions, not a sandbox or a loader for upstream native/Wasm binaries.
 * Events and tick work are serialized at this boundary; the server must call this host
 * at the appropriate phase. Callback outcomes and mutations commit only on success.
 */
public final class PluginHost implements AutoCloseable {
    public static final int SPI_VERSION = 1;
    public static final int MAX_TASKS_PER_PLUGIN = 65_536;
    private static final int MAX_MANIFEST = 32_768;
    private static final int MAX_SUBSCRIPTIONS = 4096;
    private static final int MAX_RECORDS_PER_CALLBACK = 1024;
    private static final int MAX_CHANGES_PER_CALLBACK = 8 * 1024 * 1024;
    private static final int MAX_LOGS_PER_CALLBACK = 128;
    // Native retained mail bounds; fresh host submissions have a separate
    // deliberate local cap, since this is not the guest Post service.
    private static final int MAIL_MAX_RETAINED=1024, MAIL_MAX_BYTES=8*1024*1024;
    private static final int MAIL_MAX_FRESH=2*MAIL_MAX_RETAINED, MAIL_MAX_FRESH_BYTES=2*MAIL_MAX_BYTES;
    private static final String LOCAL_MAIL_EVENT="calcite:local_plugin_message";

    private final Path dataRoot;
    private final PluginDataStore.DirectoryOwner dataOwner;
    private static final int DATA_WRITERS=8; // native Saving.WRITERS
    private final Set<String> trusted;
    private final Consumer<String> log;
    private final long callbackBudget;
    private final LongSupplier clock;
    private final long faultWindow;
    private final int faultLimit;
    private final calcite.config.LocalStorageBudgetSettings storageBudgets;
    private final Map<String, Loaded> plugins = new LinkedHashMap<>();
    // Native Store is host-owned, not an incarnation's callback state. Keep
    // only accepted dirty saved bytes on a failed ordinary local retirement.
    // One store per trusted ID; neither loader nor session can be retained.
    private final Map<String,PluginDataStore> retiredData=new LinkedHashMap<>();
    private long trustedLifecycleRevision;
    synchronized long trustedLifecycleRevision(){requireOpen();return trustedLifecycleRevision;}
    private void changedTrustedLifecycle(){
        trustedLifecycleRevision=trustedLifecycleRevision==Long.MAX_VALUE?1:trustedLifecycleRevision+1;
    }
    // A copy remains held until the actual SQLite backend has closed and
    // its owned physical staging directory has been cleaned.
    private final Map<String,Thread> databaseBackups=new HashMap<>();
    private IOException backupShutdownFailure;
    private PluginDatabaseQueries databaseQueries;
    private boolean databaseQueriesStopped;
    private IOException queryShutdownFailure;
    private final Map<String, List<Subscription>> listeners = new HashMap<>();
    // Native queue_change: no listener runs while a callback/provider owns its
    // incarnation. Paired reload and cascading faults keep FIFO phase order.
    private record LifecycleChange(String subject,String reason,int before){}
    private final ArrayDeque<LifecycleChange> lifecycleChanges=new ArrayDeque<>();
    private void queueLifecycle(Loaded subject,String reason,int before){
        String event=reason==null?"plugin_enabled":"plugin_disabled";
        var registered=listeners.get(event);
        if(registered!=null&&!registered.isEmpty())
            lifecycleChanges.addLast(new LifecycleChange(subject.descriptor.id,reason,before));
    }
    private void publishLifecycle(){
        if(callingPlugin||localMailRunning)return;
        while(!lifecycleChanges.isEmpty()){
            var change=lifecycleChanges.removeFirst();
            String name=change.reason()==null?"plugin_enabled":"plugin_disabled";
            var registrations=listeners.get(name);
            if(registrations==null||registrations.isEmpty())continue;
            var plugin=change.subject().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var fields=change.reason()==null?Map.of("plugin",plugin):Map.of("plugin",plugin,"reason",
                    change.reason().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var event=new PluginEvent(name,PluginEvent.Scope.GLOBAL,false,fields,Set.of());
            for(var sub:List.copyOf(registrations)){
                var owner=sub.owner;
                // No self. Already retired instances, including later members
                // of the reverse final-stop walk, cannot be called again.
                if(!owner.enabled||!owner.admitted||owner.order>=change.before()
                        ||owner.descriptor.id.equals(change.subject()))continue;
                invoke(owner,PluginContext.Phase.EVENT,PluginEvent.Scope.GLOBAL,event,sub.priority,sub.action);
            }
        }
    }
    private PluginPermissions permissions = new PluginPermissions();
    private List<PluginPermissions.Registration> expectedReloadPermissions;
    private ToIntFunction<UUID> operatorLevels = player -> -1;
    private PermissionProvider permissionProvider = (player, node) -> PermissionAnswer.DEFAULT;
    private final Map<Long, Task> tasks = new HashMap<>();
    private final PriorityQueue<Task> queue = new PriorityQueue<>(
            Comparator.comparingLong((Task t) -> t.due).thenComparingInt(t -> t.owner.order)
                    .thenComparingLong(t -> t.id));
    private long tick;
    private long lastTick = -1;
    private long nextTask = 1;
    private int nextPlugin = 0;
    private volatile boolean closed,closing;
    private Thread closingThread;
    private boolean retiringLocalMenus;
    private boolean callingPlugin;
    private final ArrayDeque<LocalMail> localMail=new ArrayDeque<>(), lateMail=new ArrayDeque<>();
    private int localMailBytes,lateMailBytes;
    private long localMailDropped;
    private boolean localMailWarned,mailTiming,localMailRunning,mailCrowded;
    private Thread localMailWriter;

    public PluginHost(Path dataRoot, Set<String> trustedIds) throws IOException {
        this(dataRoot,trustedIds,calcite.config.LocalStorageBudgetSettings.defaults());
    }

    /** Operator-owned local SPI policy; this never grants storage or a guest
     * capability to an otherwise untrusted/disabled plugin. */
    public PluginHost(Path dataRoot,Set<String> trustedIds,calcite.config.LocalStorageBudgetSettings storageBudgets)throws IOException{
        this(dataRoot,trustedIds,System.err::println,Duration.ofMillis(10),5,
                Duration.ofSeconds(storageBudgets.faultWindowSeconds()),System::nanoTime,storageBudgets);
    }

    public PluginHost(Path dataRoot, Set<String> trustedIds, Consumer<String> log,
                      Duration callbackBudget, int faultLimit, Duration faultWindow) throws IOException {
        this(dataRoot,trustedIds,log,callbackBudget,faultLimit,faultWindow,System::nanoTime);
    }

    /** Same actual host with a fixture-controlled monotonic clock; never
     * selected by guest metadata or exposed to a Java plugin context. */
    PluginHost(Path dataRoot,Set<String> trustedIds,Consumer<String> log,Duration callbackBudget,
               int faultLimit,Duration faultWindow,LongSupplier clock)throws IOException{
        this(dataRoot,trustedIds,log,callbackBudget,faultLimit,faultWindow,clock,calcite.config.LocalStorageBudgetSettings.defaults());
    }
    private PluginHost(Path dataRoot,Set<String> trustedIds,Consumer<String> log,Duration callbackBudget,
               int faultLimit,Duration faultWindow,LongSupplier clock,calcite.config.LocalStorageBudgetSettings storageBudgets)throws IOException{
        this.clock=Objects.requireNonNull(clock);
        this.dataRoot = Objects.requireNonNull(dataRoot).toAbsolutePath().normalize();
        this.trusted = Set.copyOf(trustedIds);
        for (String id : trusted) checkPluginId(id);
        this.storageBudgets=Objects.requireNonNull(storageBudgets);
        if(!trusted.containsAll(storageBudgets.operatorOverrides().keySet()))
            throw new IllegalArgumentException("storage budget override is not an operator-trusted plugin");
        this.log = Objects.requireNonNull(log);
        this.callbackBudget = positive(callbackBudget);
        this.faultWindow = positive(faultWindow);
        if (faultLimit < 1) throw new IllegalArgumentException("fault limit must be positive");
        this.faultLimit = faultLimit;
        Files.createDirectories(this.dataRoot);
        if (Files.isSymbolicLink(this.dataRoot)) throw new IOException("Plugin data root is a symbolic link");
        dataOwner=PluginDataStore.DirectoryOwner.capture(this.dataRoot);
    }

    public record PluginInfo(String id, String version, Set<String> capabilities, boolean enabled) {}

    public enum PermissionAnswer { GRANTED, DENIED, DEFAULT }

    /** Trusted server-side permission provider. An absent opinion uses the registered default. */
    @FunctionalInterface
    public interface PermissionProvider {
        PermissionAnswer answer(UUID player, String node);
    }

    /** Bind authoritative player levels and an optional provider. A negative level denotes an unknown player. */
    public synchronized void bindPermissions(ToIntFunction<UUID> levels, PermissionProvider provider) {
        requireOpen();
        operatorLevels = Objects.requireNonNull(levels);
        permissionProvider = provider == null ? (player, node) -> PermissionAnswer.DEFAULT : provider;
        permissions.invalidate();
    }

    /** Call when operator levels or provider answers change. */
    public synchronized void invalidatePermissions() {
        requireOpen();
        permissions.invalidate();
    }

    public synchronized long permissionVersion() { return permissions.version(); }

    /** Server-side check using the bound authoritative player source. */
    public synchronized boolean hasPermission(UUID player, String node) {
        requireOpen();
        return checkPermission(player, node);
    }

    private boolean checkPermission(UUID player, String node) {
        return checkPermission(player, node, permissions);
    }

    private boolean checkPermission(UUID player, String node, PluginPermissions registry) {
        Objects.requireNonNull(player);
        if (!PluginPermissions.validNode(node)) throw new IllegalArgumentException("invalid permission node");
        int level = operatorLevels.applyAsInt(player);
        if (level < 0) return false;
        PermissionAnswer answer = Objects.requireNonNull(permissionProvider.answer(player, node));
        return registry.allows(node, level, answer);
    }

    /** Enumerates metadata without loading or executing any Java class. */
    public synchronized PluginInfo inspect(Path jar) throws IOException {
        requireOpen();
        return readDescriptor(jar).info(false);
    }

    public synchronized List<PluginInfo> plugins() {
        return plugins.values().stream().map(p -> p.descriptor.info(p.enabled)).toList();
    }

    private calcite.runtime.PreparedCohortService.TicketedWorld stockWorldStateOwner;
    synchronized void bindStockWorldState(calcite.runtime.PreparedCohortService.TicketedWorld owner){
        requireOpen();stockWorldStateOwner=owner;
    }

    /** Whether an enabled plugin has registered this event. */
    public synchronized boolean listens(String name) {
        requireOpen();
        var registered = listeners.get(name);
        return registered != null && registered.stream().anyMatch(sub -> sub.owner.enabled);
    }

    /**
     * Requires explicit operator trust by manifest ID before mapping classes or instantiating
     * the provider. An allowlist is meaningful only for an operator-controlled plugins directory.
     */
    public synchronized PluginInfo loadTrusted(Path jar) throws IOException {
        requireOpen();
        Descriptor descriptor = readDescriptor(jar);
        return load(descriptor);
    }

    /** Deterministic hard dependency ordering; returns successfully loaded and rejected IDs. */
    public synchronized LoadReport loadTrusted(List<Path> jars) {
        requireOpen();
        var waiting = new TreeMap<String, Descriptor>();
        var rejected = new TreeMap<String, String>();
        var successes = new ArrayList<PluginInfo>();
        var duplicates = new java.util.HashSet<String>();
        for (Path jar : jars) {
            try {
                Descriptor d = readDescriptor(jar);
                if (waiting.putIfAbsent(d.id, d) != null) duplicates.add(d.id);
            } catch (IOException e) {
                rejected.put(jar.toString(), e.getMessage());
            }
        }
        for (String duplicate : duplicates) {
            waiting.remove(duplicate);
            rejected.put(duplicate, "duplicate plugin ID");
        }
        while (true) {
            Descriptor next = waiting.values().stream()
                    .filter(d -> d.requires.stream().allMatch(this::isEnabled)).findFirst().orElse(null);
            if (next == null) break;
            waiting.remove(next.id);
            try { successes.add(load(next)); }
            catch (IOException e) { rejected.put(next.id, e.getMessage()); }
        }
        for (Descriptor d : waiting.values()) rejected.put(d.id, "missing, failed or cyclic hard dependency");
        return new LoadReport(List.copyOf(successes), Collections.unmodifiableMap(rejected));
    }

    public record LoadReport(List<PluginInfo> loaded, Map<String, String> rejected) {}

    private PluginInfo load(Descriptor d) throws IOException {return load(d,null,null,null);}
    private PluginInfo load(Descriptor d,Integer originalOrder,PluginDataStore predecessor,
                            PreparedProvider staged) throws IOException {
        if (!trusted.contains(d.id)) throw new IOException("Plugin ID is not trusted: " + d.id);
        if (plugins.containsKey(d.id)) throw new IOException("Duplicate plugin ID: " + d.id);
        if(originalOrder==null)publishLifecycle();
        if (!d.requires.stream().allMatch(this::isEnabled))
            throw new IOException("Missing or disabled hard dependency for " + d.id);
        if(dataOwner!=null)dataOwner.requireCurrent();
        // A retired dirty local owner must finish its exact physical write
        // before another instance can open the same saved-image name.
        retryRetiredData(d.id);
        Path dir = dataRoot.resolve(d.id);
        PluginDataStore data=new PluginDataStore(dir,Files.exists(dir,LinkOption.NOFOLLOW_LINKS),dataOwner);
        if(predecessor!=null)data.carryReloadSessions(predecessor);
        int order=originalOrder==null?nextPlugin++:originalOrder;
        try (var mapped=staged==null?prepareProvider(d,null):staged) {
            // A reload's linked but uninitialized candidate must still be
            // exactly the artifact preflighted before the retirement cut.
            mapped.requireCurrent(d);
            var plugin = new Loaded(d,mapped.loader,data,order);
            plugin.entry=mapped.provider.get();
            // Capabilities/import metadata were checked before executing this Java provider.
            Call load = invoke(plugin, PluginContext.Phase.LOAD, PluginEvent.Scope.GLOBAL, null,
                    null, plugin.entry::onLoad);
            if (load.error != null) throw new IOException("Plugin load failed: " + d.id, load.error);
            plugins.put(d.id, plugin);plugin.admitted=true;
            // Selective reload retains original insertion/callback order.
            if(originalOrder!=null){var ordered=plugins.values().stream().sorted(Comparator.comparingInt(p->p.order)).toList();
                plugins.clear();for(var loaded:ordered)plugins.put(loaded.descriptor.id,loaded);}
            mapped.accepted=true;
            changedTrustedLifecycle();
            if(originalOrder==null){queueLifecycle(plugin,null,Integer.MAX_VALUE);publishLifecycle();}
            return d.info(plugin.enabled);
        } catch (ServiceConfigurationError | LinkageError e) {
            throw new IOException("Could not load Java SPI provider for " + d.id, e);
        }
    }

    private static final class PreparedProvider implements AutoCloseable {
        final URLClassLoader loader;
        final ServiceLoader.Provider<CalcitePlugin> provider;
        final ReloadJar identity;
        boolean accepted,closed;
        PreparedProvider(URLClassLoader loader,ServiceLoader.Provider<CalcitePlugin> provider,ReloadJar identity){
            this.loader=loader;this.provider=provider;this.identity=identity;
        }
        void requireCurrent(Descriptor d)throws IOException {
            if(closed)throw new IOException("plugin candidate already retired");
            if(identity!=null&&!identity.equals(reloadJar(d.jar)))
                throw new IOException("plugin reload JAR changed after preflight");
        }
        @Override public void close()throws IOException {
            if(!accepted&&!closed){closed=true;loader.close();}
        }
    }

    // Resolve the one JAR-local provider type and constructor shape; do not
    // instantiate or initialize it until after the old unload has committed.
    private static PreparedProvider prepareProvider(Descriptor d,ReloadJar identity)throws IOException {
        var loader=new URLClassLoader(new URL[]{d.jar.toUri().toURL()},new ApiParent());
        boolean accepted=false;
        try{
            var providers=ServiceLoader.load(CalcitePlugin.class,loader).stream().toList();
            if(providers.size()!=1||providers.getFirst().type().getClassLoader()!=loader)
                throw new IOException("Expected one JAR-local CalcitePlugin provider for "+d.id);
            var candidate=new PreparedProvider(loader,providers.getFirst(),identity);
            candidate.requireCurrent(d);
            accepted=true;
            return candidate;
        }catch(ServiceConfigurationError|LinkageError e){
            throw new IOException("Could not link Java SPI provider for "+d.id,e);
        }finally{
            if(!accepted)loader.close();
        }
    }

    private record ReloadJar(Object key,long size,java.nio.file.attribute.FileTime modified,String sha256){}
    private static ReloadJar jarFields(Path path,String sha)throws IOException{
        var a=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!a.isRegularFile()||a.fileKey()==null)throw new IOException("plugin reload requires a physical JAR identity");
        return new ReloadJar(a.fileKey(),a.size(),a.lastModifiedTime(),sha);
    }
    private static ReloadJar reloadJar(Path path)throws IOException{
        ReloadJar before=jarFields(path,null);
        try(var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){
            var digest=java.security.MessageDigest.getInstance("SHA-256");
            byte[] block=new byte[65536];long total=0;
            for(int n;(n=in.read(block))!=-1;){
                if(n<=0||(total+=n)>before.size)throw new IOException("plugin reload JAR changed while reading");
                digest.update(block,0,n);
            }
            if(total!=before.size||!before.equals(jarFields(path,null)))
                throw new IOException("plugin reload JAR changed while reading");
            return new ReloadJar(before.key,before.size,before.modified,java.util.HexFormat.of().formatHex(digest.digest()));
        }catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    /** Local operator-owned integrations can bind a screen to an exact loaded SPI incarnation.
     * A held menu is retired on its real owner thread before unload/reload, while that exact
     * old instance can still receive its final top. Not a PluginContext or guest capability. */
    @FunctionalInterface public interface LocalMenuClose {boolean close()throws IOException;}
    private record HeldLocalMenu(Thread owner,LocalMenuClose close){}
    public final class LocalOwnerReceipt implements java.util.function.BooleanSupplier {
        private final Loaded incarnation;
        private LocalOwnerReceipt(Loaded incarnation){this.incarnation=incarnation;}
        // Lock-free incarnation read prevents view-lock/host-lock inversion during old-owner retirement.
        @Override public boolean getAsBoolean(){return !closed&&!closing&&incarnation.enabled&&incarnation.admitted;}
        /** Only the already admitted local menu owner supplies the exact close transaction. */
        public LocalMenuLease holdMenu(Object menu,LocalMenuClose close)throws IOException{synchronized(PluginHost.this){
            if(!getAsBoolean()||incarnation.retiringMenus||incarnation.localMenus.size()>=1024
                    ||incarnation.localMenus.containsKey(menu))throw new IOException("local menu owner unavailable");
            var held=new HeldLocalMenu(Thread.currentThread(),Objects.requireNonNull(close));
            incarnation.localMenus.put(Objects.requireNonNull(menu),held);return new LocalMenuLease(incarnation,menu,held);
        }}
    }
    public final class LocalMenuLease implements AutoCloseable {
        private final Loaded incarnation;private final Object menu;private final HeldLocalMenu held;
        private LocalMenuLease(Loaded incarnation,Object menu,HeldLocalMenu held){this.incarnation=incarnation;this.menu=menu;this.held=held;}
        @Override public void close(){synchronized(PluginHost.this){incarnation.localMenus.remove(menu,held);}}
    }
    public synchronized java.util.function.BooleanSupplier localOwner(String id) {
        requireOpen();var owner=plugins.get(id);
        if(owner==null||!owner.enabled)throw new IllegalArgumentException("plugin not enabled");return new LocalOwnerReceipt(owner);
    }
    private void retireLocalMenus(List<Loaded> owners)throws IOException {
        for(var plugin:owners)for(var held:plugin.localMenus.values())if(held.owner()!=Thread.currentThread())
            throw new IOException("local menu retirement requires its verified player owner thread");
        retiringLocalMenus=true;for(var plugin:owners)plugin.retiringMenus=true;
        try{
            for(var plugin:owners)for(var menu:List.copyOf(plugin.localMenus.entrySet())){
                if(plugin.localMenus.get(menu.getKey())!=menu.getValue())continue;
                if(!menu.getValue().close().close())throw new IOException("local menu cursor return refused; plugin remains loaded");
                if(plugin.localMenus.containsKey(menu.getKey()))throw new IOException("local menu retirement did not release its lease");
            }
        }finally{for(var plugin:owners)plugin.retiringMenus=false;retiringLocalMenus=false;}
    }

    /** Trusted host only; the JVM plugin API and classloader expose no
     * sender or mailbox access. A committed existing single NORMAL events
     * registration is the recipient, not a broadcast or a guest capability.
     * Delivery is at the next existing global tick owner, in send order. */
    public synchronized boolean postTrustedLocalMessage(String recipient,int channel,byte[] payload){
        requireOpen();
        if(localMailWriter!=null&&localMailWriter!=Thread.currentThread())return false;
        var plugin=plugins.get(recipient);
        if(plugin==null||!plugin.enabled||payload==null||payload.length>PluginEvent.MAX_EVENT_BYTES-4
                ||localMail.size()>=MAIL_MAX_FRESH||payload.length>MAIL_MAX_FRESH_BYTES-localMailBytes)return false;
        Subscription chosen=null;
        for(var sub:listeners.getOrDefault(LOCAL_MAIL_EVENT,List.of()))if(sub.owner==plugin){
            if(chosen!=null||sub.priority!=PluginContext.Priority.NORMAL)return false;
            chosen=sub;
        }
        if(chosen==null)return false;
        localMailWriter=Thread.currentThread();
        localMail.addLast(new LocalMail(chosen,channel,payload.clone()));
        localMailBytes+=payload.length;
        return true;
    }

    record LocalMailState(int queued,int queuedBytes,int retained,int retainedBytes,long dropped){}
    synchronized LocalMailState localMailState(){
        requireOpen();return new LocalMailState(localMail.size(),localMailBytes,lateMail.size(),lateMailBytes,localMailDropped);
    }

    public synchronized long tick() { return tick; }

    /** Advances once. A skipped tick does not replay a backlog of recurring callbacks. */
    public synchronized void advanceTick(long tickNumber) {
        beginTick(tickNumber);
        runLocalMail();
        runTasks(tickNumber);
    }

    /** Publish the active tick before notifying plugins, then run already-due global work. */
    public synchronized void startTick(long tickNumber) {
        beginTick(tickNumber);
        if (listeners.containsKey("tick_start")) {
            byte[] number = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(tickNumber).array();
            dispatch(new PluginEvent("tick_start", PluginEvent.Scope.GLOBAL, false, Map.of("tick", number), Set.of()));
        }
        runLocalMail();
        runTasks(tickNumber);
    }

    private void beginTick(long tickNumber) {
        requireOpen();
        if (tickNumber < 0 || tickNumber <= lastTick)
            throw new IllegalArgumentException("tick must increase monotonically");
        // A loaded host may be handed from startup to its first tick
        // owner. Once ticks exist, outstanding mail belongs to its one
        // writer; no cross-thread receipt or implicit reordering.
        if(lastTick>=0&&localMailWriter!=null&&localMailWriter!=Thread.currentThread()
                &&(!localMail.isEmpty()||!lateMail.isEmpty()))
            throw new IllegalStateException("foreign local mail tick owner");
        localMailWriter=Thread.currentThread();
        tick = lastTick = tickNumber;
        if(lateMail.isEmpty())localMailWarned=false;
        mailTiming=!lateMail.isEmpty()||!localMail.isEmpty();
        if(mailTiming){
            mailCrowded=lateMail.size()>=MAIL_MAX_RETAINED/2||lateMailBytes>=MAIL_MAX_BYTES/2;
            for(var p:plugins.values()){p.mailSpent=0;p.mailed=false;p.mailBehind=false;}
            for(var mail:lateMail){
                var p=mail.handler.owner;
                if(p.enabled&&plugins.get(p.descriptor.id)==p)p.mailBehind=true;
            }
        }
        publishLifecycle();
    }

    // Native global service order: the prior tick's deferred mail before
    // fresh mail, after tick_start and before due global tasks. Only take
    // the batch at this cut; even a trusted log callback cannot add to it.
    private void runLocalMail(){
        if(!mailTiming)return;
        localMailRunning=true;
        try{
            var batch=new ArrayList<LocalMail>(lateMail.size()+localMail.size());
            batch.addAll(lateMail);
            batch.addAll(localMail);
            lateMail.clear();localMail.clear();lateMailBytes=localMailBytes=0;
            // Native tick_below_percent(90); avoid multiplying a Duration
            // near Long.MAX_VALUE. This is the existing JVM wall clock's
            // advisory budget, not a Wasmtime/CPU/held-back time claim.
            long ninety=callbackBudget-callbackBudget/10;
            for(var mail:batch){
                var handler=mail.handler;var p=handler.owner;
                if(!p.enabled||plugins.get(p.descriptor.id)!=p)continue;
                long remaining=callbackBudget-p.mailSpent;
                if(remaining==0||p.mailed&&p.mailSpent>=ninety&&!(mailCrowded&&p.mailBehind)){
                    holdLocalMail(mail);continue;
                }
                byte[] channel=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(mail.channel).array();
                var event=new PluginEvent(LOCAL_MAIL_EVENT,PluginEvent.Scope.GLOBAL,false,
                        Map.of("channel",channel,"payload",mail.payload),Set.of());
                p.mailed=true;
                invoke(p,PluginContext.Phase.EVENT,PluginEvent.Scope.GLOBAL,event,handler.priority,handler.action,remaining);
            }
        }finally{mailTiming=false;localMailRunning=false;}
    }

    private void holdLocalMail(LocalMail mail){
        int bytes=mail.payload.length;
        if(lateMail.size()<MAIL_MAX_RETAINED&&bytes<=MAIL_MAX_BYTES-lateMailBytes){
            lateMail.addLast(mail);lateMailBytes+=bytes;return;
        }
        localMailDropped++;
        if(!localMailWarned){
            localMailWarned=true;
            emit("plugin "+mail.handler.owner.descriptor.id+": Messages are being dropped: too many wait for a tick with time left to deliver them");
        }
    }
    private void forgetLocalMail(Loaded p){
        localMail.removeIf(m->{if(m.handler.owner!=p)return false;localMailBytes-=m.payload.length;return true;});
        lateMail.removeIf(m->{if(m.handler.owner!=p)return false;lateMailBytes-=m.payload.length;return true;});
    }

    private void runTasks(long tickNumber) {
        while (!queue.isEmpty() && queue.peek().due <= tickNumber) {
            Task t = queue.remove();
            if (tasks.get(t.id) != t || !t.owner.enabled) continue;
            invoke(t.owner, PluginContext.Phase.TASK, PluginEvent.Scope.GLOBAL,
                    null, null, t.action);
            if (tasks.get(t.id) != t) continue; // cancelled by a successful callback or fault limit
            if (t.period > 0 && tickNumber <= Long.MAX_VALUE - t.period) {
                t.due = tickNumber + t.period;
                queue.add(t);
            } else {
                dropTask(t);
            }
        }
    }

    public synchronized PluginEvent dispatch(PluginEvent value) {
        requireOpen();
        PluginEvent event = Objects.requireNonNull(value);
        var registrations = listeners.get(value.name());
        if (registrations == null) return event;
        // A callback may disable the handler collection via fault accounting.
        for (Subscription sub : List.copyOf(registrations)) {
            if (!sub.owner.enabled) continue;
            Call call = invoke(sub.owner, PluginContext.Phase.EVENT, event.scope(), event,
                    sub.priority, sub.action);
            if (call.error == null) event = call.event;
        }
        return event;
    }

    public synchronized void forgetPlayerSession(UUID player) {
        requireOpen();
        for (Loaded p : plugins.values()) p.data.forgetSession(PluginDataKey.Owner.PLAYER, player.toString());
    }

    public synchronized void forgetChunkSession(String world, int x, int z) {
        requireOpen();
        String id = PluginDataKey.chunkId(world, x, z);
        for (Loaded p : plugins.values()) p.data.forgetSession(PluginDataKey.Owner.CHUNK, id);
    }

    /** Internal settled stock holder cut, not a plugin callback or new chunk lookup. */
    synchronized void forgetChunkSessions(Map<String,Set<calcite.world.ChunkPos>> gone){
        requireOpen();
        var ids=new java.util.HashSet<String>();
        for(var world:gone.entrySet())for(var at:world.getValue())
            ids.add(PluginDataKey.chunkId(world.getKey(),at.x(),at.z()));
        if(!ids.isEmpty())for(Loaded p:plugins.values())p.data.forgetChunkSessions(ids);
    }

    public synchronized void forgetWorldSession(String world) {
        requireOpen();
        Objects.requireNonNull(world);
        for (Loaded p : plugins.values()) p.data.forgetSession(PluginDataKey.Owner.WORLD, world);
    }

    /** Operator-only backup of an already loaded trusted local plugin's fixed
     * SQLite database. Engine turns run outside the host's tick/callback monitor. */
    public Path backupDatabase(String id,String name,PluginSqliteBackupEngine engine)throws IOException{
        Objects.requireNonNull(engine);checkPluginId(id);PluginDatabaseBackup.checkName(name);
        String key=id+"/"+name;Loaded admitted;
        synchronized(this){
            requireOpen();admitted=plugins.get(id);
            if(admitted==null||!admitted.enabled||!trusted.contains(id))throw new IOException("plugin database is not owned by an enabled trusted plugin");
            if(databaseBackups.putIfAbsent(key,Thread.currentThread())!=null)
                throw new IOException("plugin database backup already pending");
        }
        try{
            java.util.function.BooleanSupplier stopped=()->{
                synchronized(this){return closed||closing||plugins.get(id)!=admitted||!admitted.enabled;}
            };
            return PluginDatabaseBackup.copy(dataRoot.resolve(id),name,engine,stopped,action->{
                synchronized(this){
                    if(stopped.getAsBoolean())throw new java.io.InterruptedIOException("plugin database owner ended");
                    action.run();
                }
            });
        }catch(PluginDatabaseBackup.CleanupFailure failure){
            synchronized(this){if(closing)backupShutdownFailure=add(backupShutdownFailure,failure);}
            throw failure;
        }finally{
            synchronized(this){databaseBackups.remove(key,Thread.currentThread());notifyAll();}
        }
    }

    /** Explicit trusted local integration only; never opens a guest SQL capability. The host chooses
     * the existing owned database and runs one bounded read query on its separate worker. */
    public java.util.concurrent.CompletableFuture<PluginSqliteQueryEngine.Result> queryDatabase(
            String id,String sql,List<PluginSqliteQueryEngine.Value> params,int maxBytes,PluginSqliteQueryEngine engine)
            throws IOException {
        Loaded admitted;PluginDatabaseQueries lane;
        synchronized(this){
            requireOpen();checkPluginId(id);
            admitted=plugins.get(id);
            if(admitted==null||!admitted.enabled||!trusted.contains(id))
                throw new IOException("plugin database is not owned by an enabled trusted plugin");
            if(databaseQueries==null)databaseQueries=new PluginDatabaseQueries();
            lane=databaseQueries;
        }
        // Bound the request and copy data outside the tick/callback monitor.
        var receipt=new LocalOwnerReceipt(admitted);
        return lane.query(dataRoot.resolve(id),admitted,sql,params,maxBytes,engine,()->!receipt.getAsBoolean());
    }

    /** Scope-limited local storage reader. A caller cannot mint a world binding or obtain a write
     * method on this loan. Plugin code is the same trusted JVM SPI as its existing load. */
    /** Current exact local storage SPI admission; this neither opens a provider nor grants an ABI feature. */
    public synchronized boolean hasTrustedLocalStorage(String id){
        if(closed||closing)return false;var loaded=plugins.get(id);
        return loaded!=null&&loaded.enabled&&trusted.contains(id)&&loaded.entry instanceof LocalStorageProvider;
    }
    public interface ManagedStorageRead {
        CalciteV1StorageSession.ReadResult read(CalciteV1StorageWire.Key key)throws IOException;
        List<Long> presence(CalciteV1StorageWire.Key region)throws IOException;
        List<CalciteV1StorageWire.Position> regions(CalciteV1StorageWire.Kind kind)throws IOException;
    }
    public interface ManagedStorageWrite extends ManagedStorageRead {
        boolean takesSections()throws IOException;
        CalciteV1StorageSession.WriteResult write(CalciteV1StorageSession.Write write)throws IOException;
        boolean faulted()throws IOException;
    }
    @FunctionalInterface public interface ManagedStorageAction<T>{T read(ManagedStorageRead view)throws IOException;}
    @FunctionalInterface public interface ManagedStorageWriteAction<T>{T write(ManagedStorageWrite view)throws IOException;}
    private synchronized LocalProviderCallLane.Limit localProviderLimit(Loaded admitted,boolean recovering){
        int budget=storageBudgets.forPlugin(admitted.descriptor.id);
        if(recovering)return LocalProviderCallLane.Limit.recovery(budget);
        long now=clock.getAsLong();
        // Native FaultWindow.expire drops a fault at the exact end of
        // its window, not one tick or nanosecond later.
        while(!admitted.faults.isEmpty()&&now-admitted.faults.peekFirst()>=faultWindow)admitted.faults.removeFirst();
        return LocalProviderCallLane.Limit.ordinary(budget,!admitted.faults.isEmpty());
    }
    private synchronized void localProviderFault(Loaded admitted,IOException failure){
        if(plugins.get(admitted.descriptor.id)!=admitted||!admitted.enabled)return;
        String measurement=failure instanceof LocalProviderCallLane.Fault fault?
                " (wall="+fault.wall()+"ns, cpu="+(fault.cpu()<0?"unavailable":fault.cpu()+"ns")+")":"";
        emit("plugin "+admitted.descriptor.id+" storage fault: "+failure.getMessage()+measurement);
        if(!(failure instanceof LocalProviderCallLane.Fault fault)||fault.chargeable())recordFault(admitted,true);
    }
    private long nextLocalStorageHandle;
    public <T> T readManagedStorage(calcite.world.ManagedProviderRealm.Binding binding,ManagedStorageAction<T> action)throws IOException{
        Objects.requireNonNull(action);return managedStorage(binding,false,action::read);
    }
    public <T> T writeManagedStorage(calcite.world.ManagedProviderRealm.Binding binding,ManagedStorageWriteAction<T> action)throws IOException{
        Objects.requireNonNull(action);return managedStorage(binding,true,action);
    }
    private <T> T managedStorage(calcite.world.ManagedProviderRealm.Binding binding,boolean writing,ManagedStorageWriteAction<T> action)throws IOException{
        Objects.requireNonNull(binding);binding.requireCurrent();
        if(writing&&!binding.writesAllowed())throw new IOException("local storage write loan requires an explicit transaction owner");
        Loaded admitted;LocalStorageProvider provider;long handle;
        synchronized(this){
            requireOpen();admitted=plugins.get(binding.provider());
            if(admitted==null||!admitted.enabled||!trusted.contains(binding.provider())
                    ||!(admitted.entry instanceof LocalStorageProvider local)||admitted.localStorageInUse)
                throw new IOException("pinned provider is not an enabled trusted local reader");
            provider=local;handle=++nextLocalStorageHandle;
            if(handle==0)throw new IOException("local storage handle exhausted");
            admitted.localStorageInUse=true;
        }
        try{
            binding.requireCurrent();
            var releaseFailure=new java.util.concurrent.atomic.AtomicReference<IOException>();
            var offer=new CalciteV1StorageSession.Offer(binding.provider(),binding.target(),binding.format(),handle,
                    0,1L,admitted.localStorageAccount,()->{
                try{
                    var lane=LocalProviderCallLane.open(()->{
                        var claim=provider.localStorageClaim(binding.target()).orElseThrow(()->new IOException("pinned target is not claimed"));
                        if(!binding.target().equals(claim.target())||binding.format()!=claim.format())throw new IOException("pinned storage format or target changed");
                        return writing?provider.openLocalStorageWriter(binding.directory(),claim):provider.openLocalStorageReader(binding.directory(),claim);
                    },()->localProviderLimit(admitted,binding.recoveryProfile()));
                    return new CalciteV1StorageSession.Worker(){
                        public CalciteV1StorageSession.Outcome call(CalciteV1Core core,CalciteV1.ContextToken token,int kind,long target,int length){
                            try{
                                byte[] input=new byte[length];
                                if(core.dispatch(6,token,input,0,length)!=length)throw new IOException("cannot lend provider request");
                                byte[] reply=lane.invoke(input);
                                if(core.dispatch(7,token,reply,0,reply.length)!=CalciteV1.OK)throw new IOException("provider reply refused");
                                return CalciteV1StorageSession.Outcome.finished(0);
                            }catch(IOException failure){localProviderFault(admitted,failure);return CalciteV1StorageSession.Outcome.faulted(failure.getMessage());}
                        }
                        public void release(){try{lane.close();}catch(IOException failure){if(failure instanceof LocalProviderCallLane.Fault fault&&fault.timed())localProviderFault(admitted,failure);releaseFailure.compareAndSet(null,failure);}}
                    };
                }catch(IOException failure){if(failure instanceof LocalProviderCallLane.Fault fault&&fault.timed())localProviderFault(admitted,failure);throw new java.io.UncheckedIOException(failure);}
            });
            var session=CalciteV1StorageSession.select(List.of(offer),binding.target(),binding.format());
            var problem=session.open(binding.world(),binding.dimension(),handle);
            if(problem.isPresent()){
                var failure=new IOException(problem.get());if(releaseFailure.get()!=null)failure.addSuppressed(releaseFailure.get());throw failure;
            }
            Throwable prior=null;
            try{
                var view=new ManagedStorageWrite(){
                    private void valid()throws IOException{
                        binding.requireCurrent();
                        synchronized(PluginHost.this){if(closed||plugins.get(binding.provider())!=admitted||!admitted.enabled)
                            throw new IOException("pinned local storage owner ended");}
                    }
                    public CalciteV1StorageSession.ReadResult read(CalciteV1StorageWire.Key key)throws IOException{
                        valid();var read=session.read(key);valid();return read;
                    }
                    public List<Long> presence(CalciteV1StorageWire.Key key)throws IOException{
                        valid();var bits=session.checkedPresence(key);valid();return bits;
                    }
                    public List<CalciteV1StorageWire.Position> regions(CalciteV1StorageWire.Kind kind)throws IOException{
                        valid();var regions=session.checkedRegions(kind);valid();return regions;
                    }
                    public boolean takesSections()throws IOException{valid();return session.takesSections();}
                    public boolean faulted()throws IOException{valid();return session.instanceFault().isPresent();}
                    public CalciteV1StorageSession.WriteResult write(CalciteV1StorageSession.Write write)throws IOException{
                        valid();if(!writing)throw new IOException("read-only provider loan");binding.requireWrite(write);
                        var result=session.write(write);valid();return result;
                    }
                };
                T result=action.write(view);binding.requireCurrent();
                synchronized(this){if(plugins.get(binding.provider())!=admitted||!admitted.enabled)throw new IOException("pinned local storage owner ended");}
                var flushed=session.flush();if(flushed.isPresent())throw new IOException(flushed.get());
                return result;
            }catch(IOException|RuntimeException|Error failure){prior=failure;throw failure;}
            finally{
                var closed=session.close();
                if(closed.isPresent()||releaseFailure.get()!=null){
                    var failure=closed.isPresent()?new IOException(closed.get()):releaseFailure.get();
                    if(closed.isPresent()&&releaseFailure.get()!=null)failure.addSuppressed(releaseFailure.get());
                    if(prior!=null)prior.addSuppressed(failure);else throw failure;
                }
            }
        }catch(java.io.UncheckedIOException failure){throw failure.getCause();}
        finally{synchronized(this){admitted.localStorageInUse=false;}}
    }

    public synchronized void flush() throws IOException {
        requireOpen();
        try{flushDataOwners();}
        finally{retiredData.entrySet().removeIf(row->!row.getValue().dirty());}
    }

    private void retryRetiredData(String id)throws IOException{
        var pending=retiredData.get(id);
        if(pending==null)return;
        pending.flush();
        if(pending.dirty())throw new IOException("plugin retired data still pending: "+id);
        retiredData.remove(id,pending);
    }

    private void flushDataOwners()throws IOException{
        var dirty=new ArrayList<PluginDataStore>();
        boolean privateOwners=dataOwner!=null;
        // Earlier accepted retirement data is written before active owners
        // in the serial path; all owners still get an independent receipt.
        for(var entry:retiredData.entrySet())if(entry.getValue().dirty()){
            dirty.add(entry.getValue());
            if(!trusted.contains(entry.getKey()))privateOwners=false;
        }
        for(Loaded p:plugins.values())if(p.data.dirty()){
            dirty.add(p.data);
            if(!trusted.contains(p.descriptor.id))privateOwners=false;
        }
        if(privateOwners&&dirty.size()>1){
            var distinct=new java.util.HashSet<Object>();
            var distinctFiles=new java.util.HashSet<Object>();
            for(var store:dirty){
                var key=store.parallelKey();
                if(key==null||!distinct.add(key)){privateOwners=false;break;}
                try{
                    var physical=store.parallelFileKey();
                    if(physical==null||!distinctFiles.add(physical)){privateOwners=false;break;}
                }catch(IOException changed){privateOwners=false;break;}
            }
        }
        // Fewer than two fixed physical files, or any unverified identity:
        // keep the existing ordered, serial writer. No guest or provider
        // callback runs on these lanes. The host monitor holds the snapshots
        // and loaded incarnations until every accepted write is definitive.
        if(dirty.size()<2||!privateOwners){
            IOException first=null;
            for(var store:dirty)try{store.flush();}catch(IOException failure){first=add(first,failure);}
            if(first!=null)throw first;
            return;
        }
        int lanes=Math.min(DATA_WRITERS,dirty.size());
        var failures=new Throwable[dirty.size()];
        var started=new ArrayList<Thread>(lanes);
        boolean interrupted=false;
        try{
            for(int lane=0;lane<lanes;lane++){
                final int at=lane;
                Runnable action=()->{
                    for(int i=at;i<dirty.size();i+=lanes)
                        try{dirty.get(i).flush();}
                        catch(IOException|RuntimeException|Error failure){failures[i]=failure;}
                };
                try{started.add(Thread.ofPlatform().name("plugin-data-writer-"+lane).start(action));}
                catch(OutOfMemoryError|SecurityException unavailable){
                    // Already started lanes still owe terminal receipts; if
                    // this one cannot start, write its share on the owner.
                    action.run();
                }
            }
        }finally{
            for(var worker:started)for(;;){
                try{worker.join();break;}catch(InterruptedException waiting){interrupted=true;}
            }
            if(interrupted)Thread.currentThread().interrupt();
        }
        // Preserve insertion-order failures, not completion order. The
        // synchronous public receipt never precedes any physical lane.
        Throwable first=null;
        for(var failure:failures)if(failure!=null){
            if(first==null)first=failure;else first.addSuppressed(failure);
        }
        if(first instanceof IOException io)throw io;
        if(first instanceof RuntimeException runtime)throw runtime;
        if(first instanceof Error error)throw error;
    }

    public record LocalReload(boolean changed,Optional<PluginInfo> replacement,Optional<String> failure){}
    /** Explicit configured loaded leaf JAR, identical capabilities and existing
     * dependencies. Other incarnations keep their original order and ownership.
     * Failed activation retires only that leaf; callers still refresh peers. */
    public synchronized LocalReload reloadTrustedLocal(String id) {
        requireOpen();
        publishLifecycle();
        var old=plugins.get(id);
        if(old==null||!old.enabled||!old.admitted||!trusted.contains(id))
            return new LocalReload(false,Optional.empty(),Optional.of("an already enabled explicitly trusted Java plugin is required"));
        if(!old.descriptor.requires.stream().allMatch(this::isEnabled)||plugins.values().stream().anyMatch(p->p!=old&&p.descriptor.requires.contains(id)))
            return new LocalReload(false,Optional.empty(),Optional.of("selective local reload requires an enabled leaf with unchanged active dependencies"));
        Descriptor next; PreparedProvider candidate;
        try{
            var identity=reloadJar(old.descriptor.jar);
            next=readDescriptor(old.descriptor.jar);
            if(!next.id.equals(old.descriptor.id)||!next.capabilities.equals(old.descriptor.capabilities)
                    ||!next.requires.equals(old.descriptor.requires))
                throw new IOException("replacement changes trusted identity, capabilities or dependencies");
            // Native swap_in maps/validates the new backend before the old
            // unload. JVM linking is safe here; initialization is not.
            candidate=prepareProvider(next,identity);
        }catch(IOException|RuntimeException failure){return new LocalReload(false,Optional.empty(),Optional.of(failure.toString()));}
        var expected=permissions.registered();
        try(candidate){
            unload(id,false,false);
            expectedReloadPermissions=expected;
            // The native reload cut retains the old store's committed session
            // records, including on_unload's writes, before new on_load.
            load(next,old.order,old.data,candidate);
            // The native reload pair belongs to the new committed incarnation,
            // with the same subject excluded from both notifications.
            expectedReloadPermissions=null;
            queueLifecycle(old,"reload",Integer.MAX_VALUE);
            queueLifecycle(plugins.get(id),null,Integer.MAX_VALUE);
            publishLifecycle();
            return new LocalReload(true,Optional.of(plugins.get(id).descriptor.info(plugins.get(id).enabled)),Optional.empty());
        }catch(IOException|RuntimeException failure){
            boolean retired=plugins.get(id)!=old;
            // The existing Java local loader cannot restore an instance whose
            // physical retirement succeeded. Report only that real unload, not
            // a successful native reload or a fabricated enabled replacement.
            if(retired&&plugins.get(id)==null){expectedReloadPermissions=null;
                queueLifecycle(old,"unload",Integer.MAX_VALUE);publishLifecycle();}
            return new LocalReload(retired,Optional.empty(),Optional.of(failure.toString()));
        }finally{expectedReloadPermissions=null;}
    }

    /** Unload a running plugin at a server phase boundary. Dependents are removed first when cascading. */
    public synchronized List<String> unload(String id, boolean cascade) throws IOException {
        requireOpen();
        return unload(id,cascade,true);
    }
    private List<String> unload(String id,boolean cascade,boolean notices)throws IOException{
        if (!plugins.containsKey(id)) throw new IllegalArgumentException("unknown plugin: " + id);
        var affected = new LinkedHashSet<String>();
        affected.add(id);
        // Plugins are inserted after their dependencies, so one forward pass finds the closure.
        for (Loaded p : plugins.values()) {
            if (p.descriptor.requires.stream().anyMatch(affected::contains)) {
                if (!cascade) throw new IllegalStateException("plugin has dependent: " + p.descriptor.id);
                affected.add(p.descriptor.id);
            }
        }
        for(String name:affected)if(plugins.get(name).localStorageInUse)
            throw new IOException("cannot unload a plugin with a held local storage session");
        var order = new ArrayList<>(affected);
        Collections.reverse(order);
        retireLocalMenus(order.stream().map(plugins::get).toList());
        if(notices)publishLifecycle();
        IOException first = null;
        for (String name : order) {
            Loaded p = plugins.get(name);
            // Invalidate the exact lock-free owner receipt before removal.
            p.admitted=false;plugins.remove(name);
            boolean enabled=p.enabled;
            first = dispose(p, first);
            if(notices&&enabled){queueLifecycle(p,"unload",Integer.MAX_VALUE);publishLifecycle();}
        }
        if (first != null) throw first;
        return List.copyOf(order);
    }

    private IOException dispose(Loaded p, IOException first) {
        p.admitted=false;
        changedTrustedLifecycle();
        if (p.enabled && p.entry != null)
            invoke(p, PluginContext.Phase.UNLOAD, PluginEvent.Scope.GLOBAL, null, null, p.entry::onUnload);
        p.enabled = false;
        p.localStorageAccount.disable();
        if(databaseQueries!=null)databaseQueries.retire(p);
        forgetLocalMail(p);
        for (List<Subscription> subs : listeners.values()) subs.removeIf(s -> s.owner == p);
        for (Task task : List.copyOf(tasks.values())) if (task.owner == p) dropTask(task);
        permissions.removeOwner(p.descriptor.id);
        try { p.data.flush(); }
        catch (IOException e) {
            first=add(first,e);
            if(p.data.dirty()){
                // An IO refusal doesn't revoke accepted saved writes. The
                // retired object itself, its callbacks and transient data
                // never participate in future retries.
                p.data.forgetSessions();
                if(retiredData.putIfAbsent(p.descriptor.id,p.data)!=null)
                    first=add(first,new IOException("duplicate retired plugin data owner: "+p.descriptor.id));
            }
        }
        try { p.loader.close(); }
        catch (IOException e) { first = add(first, e); }
        return first;
    }

    @Override
    public synchronized void close() throws IOException {
        if(databaseBackups.containsValue(Thread.currentThread()))
            throw new IOException("cannot close the host from its held database backup");
        if(databaseQueries!=null&&databaseQueries.onWorker())
            throw new IOException("cannot close the host from its held SQL worker");
        boolean interrupted=false,awaited=false;
        try{
            // Concurrent close callers wait for the same terminal owner;
            // none can mistake a cancellation request for a completed copy.
            while(closing&&!closed){
                if(closingThread==Thread.currentThread())throw new IOException("plugin host shutdown already owned by caller");
                awaited=true;
                try{wait();}catch(InterruptedException waiting){interrupted=true;}
            }
            if(closed){
                if(!retiredData.isEmpty())throw new IOException("plugin saved data remains pending after shutdown");
                if(queryShutdownFailure!=null)throw new IOException("plugin SQL session close failed during shutdown",queryShutdownFailure);
                if(awaited&&backupShutdownFailure!=null)
                    throw new IOException("plugin backup cleanup failed during shutdown",backupShutdownFailure);
                return;
            }
            requireOpen();
            if(plugins.values().stream().anyMatch(p->p.localStorageInUse))
                throw new IOException("cannot close while local storage is held");
            var ordered = new ArrayList<>(plugins.values());
            Collections.reverse(ordered);retireLocalMenus(ordered);
            closing=true;closingThread=Thread.currentThread();
            if(databaseQueries!=null)databaseQueries.stop(failure->{
                synchronized(this){queryShutdownFailure=failure;databaseQueriesStopped=true;notifyAll();}
            });
            // Native AsyncIo.stop joins its database worker and Copier.stop
            // finishes its held copies. Release the monitor: the worker's
            // cancellation checks and physical owner cleanup still need it.
            while(!databaseBackups.isEmpty()||databaseQueries!=null&&!databaseQueriesStopped)try{wait();}
            catch(InterruptedException waiting){interrupted=true;}
            databaseQueries=null;
            IOException first=backupShutdownFailure;
            if(queryShutdownFailure!=null)first=add(first,queryShutdownFailure);
            // Retained earlier retirements get one terminal ordinary attempt;
            // an active owner that fails below reports that failure instead of
            // entering an unbounded shutdown retry loop.
            for(String id:List.copyOf(retiredData.keySet()))try{retryRetiredData(id);}
            catch(IOException failure){first=add(first,failure);}
            publishLifecycle();
            for (Loaded p : ordered){
                boolean enabled=p.enabled;
                first=dispose(p,first);
                if(enabled){queueLifecycle(p,"unload",p.order);publishLifecycle();}
            }
            plugins.clear();
            listeners.clear();
            lifecycleChanges.clear();
            tasks.clear();
            queue.clear();
            localMail.clear();lateMail.clear();localMailBytes=lateMailBytes=0;
            closed=true;
            if(first!=null)throw first;
        }finally{
            if(closingThread==Thread.currentThread()){closing=false;closingThread=null;notifyAll();}
            if(interrupted)Thread.currentThread().interrupt();
        }
    }

    private Call invoke(Loaded p, PluginContext.Phase phase, PluginEvent.Scope scope,
                        PluginEvent event, PluginContext.Priority priority, PluginContext.Handler callback) {
        return invoke(p,phase,scope,event,priority,callback,callbackBudget);
    }

    private Call invoke(Loaded p,PluginContext.Phase phase,PluginEvent.Scope scope,
                        PluginEvent event,PluginContext.Priority priority,PluginContext.Handler callback,long limitOnMail){
        long start=clock.getAsLong(),charged=-1;
        var ctx = new Context(p, phase, scope, event, priority);
        callingPlugin = true;
        try {
            callback.invoke(ctx);
            long limit = phase == PluginContext.Phase.LOAD ? Math.max(callbackBudget, 5_000_000_000L)
                    : Math.min(callbackBudget,limitOnMail);
            charged=Math.max(0,clock.getAsLong()-start);
            if (charged > limit)
                throw new IllegalStateException("advisory callback budget exceeded upon return");
            PluginEvent result = ctx.eventValue();
            ctx.commit();
            return new Call(result, null);
        } catch (Exception | LinkageError | AssertionError | ServiceConfigurationError e) {
            emit("plugin " + p.descriptor.id + " " + phase + " failed: " + e);
            if (phase == PluginContext.Phase.EVENT || phase == PluginContext.Phase.TASK) recordFault(p);
            return new Call(event, e);
        } finally {
            if(mailTiming&&(phase==PluginContext.Phase.EVENT||phase==PluginContext.Phase.TASK)){
                if(charged<0)charged=Math.max(0,clock.getAsLong()-start);
                p.mailSpent+=Math.min(charged,callbackBudget-p.mailSpent);
            }
            ctx.active = false;
            callingPlugin = false;
        }
    }

    private void recordFault(Loaded p) {recordFault(p,false);}
    private void recordFault(Loaded p,boolean storageWindow) {
        long now = clock.getAsLong();
        while (!p.faults.isEmpty()) {
            long age=now-p.faults.peekFirst();
            if(age<faultWindow||!storageWindow&&age==faultWindow)break;
            p.faults.removeFirst();
        }
        p.faults.addLast(now);
        if (p.faults.size() >= faultLimit) disable(p, p.faults.size() + " recent faults");
    }

    private void disable(Loaded p, String reason) {
        if(!p.enabled)return;
        queueLifecycle(p,"faults",Integer.MAX_VALUE);
        p.enabled = false;
        changedTrustedLifecycle();
        p.localStorageAccount.disable();
        if(databaseQueries!=null)databaseQueries.retire(p);
        forgetLocalMail(p);
        permissions.removeOwner(p.descriptor.id);
        for (List<Subscription> subs : listeners.values()) subs.removeIf(s -> s.owner == p);
        for (Task task : List.copyOf(tasks.values())) if (task.owner == p) dropTask(task);
        emit("plugin " + p.descriptor.id + " disabled: " + reason);
        for (Loaded dependent : plugins.values())
            if (dependent.enabled && dependent.descriptor.requires.contains(p.descriptor.id))
                disable(dependent, "dependency " + p.descriptor.id + " disabled");
    }

    private void dropTask(Task task) {
        if (tasks.remove(task.id, task)) {
            queue.remove(task);
            task.owner.taskCount--;
        }
    }

    private boolean isEnabled(String id) {
        var p = plugins.get(id);
        return p != null && p.enabled;
    }

    private void emit(String message) {
        try { log.accept(message); }
        catch (RuntimeException ignored) { /* Logging failures cannot change plugin outcomes. */ }
    }

    private void requireOpen() {
        if (closed||closing) throw new IllegalStateException("plugin host closed or shutting down");
        if (callingPlugin||localMailRunning||retiringLocalMenus) throw new IllegalStateException("cannot re-enter the plugin host from a callback");
    }

    private static long positive(Duration duration) {
        long value = duration.toNanos();
        if (value <= 0) throw new IllegalArgumentException("duration must be positive");
        return value;
    }

    private static IOException add(IOException first, IOException later) {
        if (first == null) return later;
        first.addSuppressed(later);
        return first;
    }

    private record Call(PluginEvent event, Throwable error) {}

    private record Subscription(Loaded owner, String event, PluginContext.Priority priority,
                                PluginContext.Handler action) {}

    private record LocalMail(Subscription handler,int channel,byte[] payload){}

    private static final class Task {
        final Loaded owner;
        final long id, period;
        final PluginContext.Handler action;
        long due;
        Task(Loaded owner, long id, long due, long period, PluginContext.Handler action) {
            this.owner = owner; this.id = id; this.due = due; this.period = period; this.action = action;
        }
    }

    private static final class Loaded {
        final Descriptor descriptor;
        final URLClassLoader loader;
        final PluginDataStore data;
        final int order;
        final ArrayDeque<Long> faults = new ArrayDeque<>();
        CalcitePlugin entry;
        final CalciteV1StorageSession.Account localStorageAccount=new CalciteV1StorageSession.Account();
        boolean localStorageInUse;
        final Map<Object,HeldLocalMenu> localMenus=new LinkedHashMap<>();
        boolean retiringMenus;
        volatile boolean enabled = true,admitted;
        int taskCount;
        long mailSpent;
        boolean mailed,mailBehind;
        Loaded(Descriptor d, URLClassLoader l, PluginDataStore data, int order) {
            descriptor = d; loader = l; this.data = data; this.order = order;
        }
    }

    private final class Context implements PluginContext {
        private final Loaded owner;
        private final Phase phase;
        private final PluginEvent.Scope scope;
        private final Thread thread = Thread.currentThread();
        private final PluginEvent event;
        private final Priority priority;
        private final Map<String, byte[]> eventFields;
        private final Map<PluginDataKey, Optional<byte[]>> writes = new LinkedHashMap<>();
        private PluginPermissions stagedPermissions;
        private final List<Subscription> addedListeners = new ArrayList<>();
        private final Map<Long, Task> addedTasks = new LinkedHashMap<>();
        private final Set<Long> removedTasks = new LinkedHashSet<>();
        private boolean cancelled;
        private boolean active = true;
        private int logs;
        private int writeBytes;

        Context(Loaded owner, Phase phase, PluginEvent.Scope scope, PluginEvent event, Priority priority) {
            this.owner = owner;
            this.phase = phase;
            this.scope = scope;
            this.event = event;
            this.priority = priority;
            eventFields = event == null ? null : new TreeMap<>(event.fields());
            cancelled = event != null && event.cancelled();
        }

        @Override public String pluginId() { check(); return owner.descriptor.id; }
        @Override public Phase phase() { check(); return phase; }
        @Override public PluginEvent.Scope scope() { check(); return scope; }
        @Override public long tick() { check(); return tick; }

        @Override public Optional<StockWorldState> readWorldState(String dimension){
            check();require("events");
            if(stockWorldStateOwner==null||phase==Phase.LOAD||phase==Phase.UNLOAD||
                    (scope!=PluginEvent.Scope.GLOBAL&&scope!=PluginEvent.Scope.REGION))return Optional.empty();
            return stockWorldStateOwner.readStockWorldState(dimension);
        }

        @Override public Optional<String> readWorldGameRule(String dimension,String rule){
            check();require("events");
            if(stockWorldStateOwner==null||phase==Phase.LOAD||phase==Phase.UNLOAD||
                    (scope!=PluginEvent.Scope.GLOBAL&&scope!=PluginEvent.Scope.REGION))return Optional.empty();
            return stockWorldStateOwner.readStockWorldGameRule(dimension,rule);
        }

        @Override
        public void log(String message) {
            check();
            Objects.requireNonNull(message);
            if (message.length() > 4096 || ++logs > MAX_LOGS_PER_CALLBACK)
                throw new IllegalArgumentException("plugin callback log quota exceeded");
            emit("plugin " + owner.descriptor.id + ": " + message);
        }

        @Override
        public void subscribe(String eventName, Priority priority, Handler handler) {
            check();
            if (phase != Phase.LOAD) throw new IllegalStateException("event registration is load-only");
            require("events");
            PluginEvent.checkName(eventName);
            Objects.requireNonNull(priority);
            Objects.requireNonNull(handler);
            if (addedListeners.size() >= MAX_SUBSCRIPTIONS) throw new IllegalStateException("subscription quota");
            if (addedListeners.stream().anyMatch(s -> s.event.equals(eventName) && s.priority == priority))
                throw new IllegalArgumentException("duplicate subscription at priority");
            addedListeners.add(new Subscription(owner, eventName, priority, handler));
        }

        @Override
        public long schedule(long delay, long period, Handler handler) {
            check();
            if (phase == Phase.UNLOAD || (scope != PluginEvent.Scope.GLOBAL && scope != PluginEvent.Scope.REGION))
                throw new IllegalStateException("global tasks aren't available in this scope");
            Objects.requireNonNull(handler);
            if (delay < 0 || period < 0) throw new IllegalArgumentException("negative delay or period");
            if (owner.taskCount - removedTasks.size() + addedTasks.size() >= MAX_TASKS_PER_PLUGIN)
                throw new IllegalStateException("plugin task quota exceeded");
            long due = Math.addExact(tick, Math.max(1, delay));
            long id = nextTask;
            nextTask = Math.incrementExact(nextTask);
            addedTasks.put(id, new Task(owner, id, due, period, handler));
            return id;
        }

        @Override
        public boolean cancelTask(long id) {
            check();
            if (phase == Phase.UNLOAD || (scope != PluginEvent.Scope.GLOBAL && scope != PluginEvent.Scope.REGION))
                throw new IllegalStateException("task cancellation isn't available in this scope");
            if (addedTasks.remove(id) != null) return true;
            Task task = tasks.get(id);
            return task != null && task.owner == owner && removedTasks.add(id);
        }

        @Override public int registerPermission(String node, int defaultLevel) {
            return registerPermission(node, defaultLevel, false);
        }

        @Override public int registerPermissionNamespace(String prefix, int defaultLevel) {
            return registerPermission(prefix, defaultLevel, true);
        }

        private int registerPermission(String node, int defaultLevel, boolean namespace) {
            check();
            if (phase != Phase.LOAD) throw new IllegalStateException("permission registration is load-only");
            if (stagedPermissions == null) stagedPermissions = permissions.copy();
            return stagedPermissions.register(owner.descriptor.id,
                    new PluginPermissions.Registration(node, defaultLevel, namespace));
        }

        @Override public boolean hasPermission(UUID player, String node) {
            check();
            if (scope != PluginEvent.Scope.GLOBAL && scope != PluginEvent.Scope.REGION && scope != PluginEvent.Scope.NET)
                throw new IllegalStateException("permission checks aren't available in this scope");
            return checkPermission(player, node, stagedPermissions == null ? permissions : stagedPermissions);
        }

        @Override
        public PluginEvent currentEvent() {
            check();
            if (event == null) throw new IllegalStateException("not an event invocation");
            return eventValue();
        }

        @Override
        public void setCancelled(boolean value) {
            checkEventMutation();
            if (!event.cancellable()) throw new IllegalStateException("event is not cancellable");
            cancelled = value;
        }

        @Override
        public void replaceField(String name, byte[] bytes) {
            checkEventMutation();
            if (!event.mutableFields().contains(name)) throw new IllegalArgumentException("read-only field: " + name);
            Objects.requireNonNull(bytes);
            if (bytes.length > PluginEvent.MAX_EVENT_BYTES) throw new IllegalArgumentException("field exceeds limit");
            long total = bytes.length;
            for (var entry : eventFields.entrySet()) if (!entry.getKey().equals(name)) total += entry.getValue().length;
            if (total > PluginEvent.MAX_EVENT_BYTES) throw new IllegalArgumentException("event exceeds 1 MiB");
            eventFields.put(name, bytes.clone());
        }

        @Override
        public Optional<byte[]> read(PluginDataKey key) {
            checkData();
            Objects.requireNonNull(key);
            if (!writes.containsKey(key)) return owner.data.get(key);
            return writes.get(key).map(bytes -> bytes.clone());
        }

        @Override
        public void write(PluginDataKey key, byte[] bytes) {
            checkData();
            Objects.requireNonNull(key);
            Objects.requireNonNull(bytes);
            if (bytes.length > PluginDataStore.MAX_RECORD_BYTES)
                throw new IllegalArgumentException("plugin record exceeds 1 MiB");
            stage(key, Optional.of(bytes.clone()));
        }

        @Override
        public void remove(PluginDataKey key) {
            checkData();
            stage(Objects.requireNonNull(key), Optional.empty());
        }

        private void stage(PluginDataKey key, Optional<byte[]> value) {
            var old = writes.get(key);
            int newBytes = writeBytes + value.map(v -> v.length).orElse(0)
                    - (old == null ? 0 : old.map(v -> v.length).orElse(0));
            if (newBytes > MAX_CHANGES_PER_CALLBACK || (old == null && writes.size() >= MAX_RECORDS_PER_CALLBACK))
                throw new IllegalStateException("plugin staged data quota exceeded");
            writes.put(key, value);
            writeBytes = newBytes;
        }

        private void checkData() {
            check();
            require("persistence");
            if (scope != PluginEvent.Scope.GLOBAL && scope != PluginEvent.Scope.REGION)
                throw new IllegalStateException("plugin data isn't available in this scope");
        }

        private void checkEventMutation() {
            check();
            require("events");
            if (event == null || priority == Priority.OBSERVE)
                throw new IllegalStateException("event cannot be changed in this phase");
        }

        private void require(String capability) {
            if (!owner.descriptor.capabilities.contains(capability))
                throw new IllegalStateException("missing Java SPI capability: " + capability);
        }

        private void check() {
            if (Thread.currentThread() != thread || !active)
                throw new IllegalStateException("stale or cross-thread plugin context");
        }

        private PluginEvent eventValue() {
            return event == null ? null : new PluginEvent(event.name(), scope, event.cancellable(), cancelled,
                    eventFields, event.mutableFields());
        }

        private void commit() {
            if(phase==Phase.LOAD&&expectedReloadPermissions!=null
                    &&!expectedReloadPermissions.equals((stagedPermissions==null?permissions:stagedPermissions).registered()))
                throw new IllegalStateException("trusted local reload changes permission registrations");
            owner.data.apply(writes);
            if (stagedPermissions != null) permissions = stagedPermissions;
            for (long id : removedTasks) {
                var task = tasks.get(id);
                if (task != null) dropTask(task);
            }
            for (Task task : addedTasks.values()) {
                tasks.put(task.id, task);
                queue.add(task);
                owner.taskCount++;
            }
            for (Subscription sub : addedListeners) {
                var subs = listeners.computeIfAbsent(sub.event, key -> new ArrayList<>());
                subs.add(sub);
                subs.sort(Comparator.comparing(Subscription::priority).thenComparingInt(s -> s.owner.order));
            }
        }
    }

    private record Descriptor(Path jar, String id, String version, Set<String> capabilities,
                              Set<String> requires) {
        PluginInfo info(boolean enabled) { return new PluginInfo(id, version, capabilities, enabled); }
    }

    private static void checkPluginId(String id) {
        if (id == null || !id.matches("[a-z][a-z0-9_-]{0,63}") || id.equals("minecraft") || id.equals("calcite"))
            throw new IllegalArgumentException("invalid or reserved plugin ID: " + id);
    }

    private static Descriptor readDescriptor(Path jar) throws IOException {
        var path = Objects.requireNonNull(jar).toAbsolutePath().normalize();
        Path name = path.getFileName();
        if (name == null || !name.toString().endsWith(".jar") || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Expected a regular .jar file; native, .calcite, and Wasm are not supported by Java SPI");
        try (var archive = new JarFile(path.toFile(), false)) {
            if (archive.getJarEntry("META-INF/INDEX.LIST") != null)
                throw new IOException("Plugin JAR package index is disallowed");
            var entry = archive.getJarEntry(JarFile.MANIFEST_NAME);
            if (entry == null || entry.getSize() < 0 || entry.getSize() > MAX_MANIFEST)
                throw new IOException("Missing or oversized Java SPI JAR manifest");
            byte[] bytes;
            try (var input = archive.getInputStream(entry)) {
                bytes = input.readNBytes(MAX_MANIFEST + 1);
            }
            if (bytes.length > MAX_MANIFEST) throw new IOException("Oversized Java SPI manifest");
            var manifest = new Manifest(new java.io.ByteArrayInputStream(bytes)).getMainAttributes();
            if (!String.valueOf(SPI_VERSION).equals(manifest.getValue("Calcite-Java-SPI")))
                throw new IOException("Unsupported or missing Calcite-Java-SPI");
            // Reject standard Class-Path so a plugin load cannot pull in extra JARs implicitly.
            if (manifest.getValue("Class-Path") != null) throw new IOException("Plugin JAR Class-Path is disallowed");
            String id = manifest.getValue("Calcite-Plugin-Id");
            checkPluginId(id);
            String version = manifest.getValue("Calcite-Plugin-Version");
            if (version == null || !version.matches("(0|[1-9][0-9]*)(\\.(0|[1-9][0-9]*)){2}([-+][0-9A-Za-z.+-]+)?")
                    || version.length() > 64) throw new IOException("Invalid Calcite-Plugin-Version");
            Set<String> capabilities = csv(manifest.getValue("Calcite-Capabilities"));
            if (!Set.of("events", "persistence").containsAll(capabilities))
                throw new IOException("Unavailable Java SPI capabilities");
            Set<String> requires = csv(manifest.getValue("Calcite-Requires"));
            for (String dependency : requires) checkPluginId(dependency);
            if (requires.contains(id)) throw new IOException("Plugin requires itself");
            return new Descriptor(path, id, version, capabilities, requires);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid plugin manifest for " + path.getFileName(), e);
        }
    }

    private static Set<String> csv(String value) {
        if (value == null || value.isBlank()) return Set.of();
        var out = new LinkedHashSet<String>();
        for (String field : value.split(",", -1)) {
            String token = field.trim();
            if (token.isEmpty() || !out.add(token) || out.size() > 128)
                throw new IllegalArgumentException("invalid manifest token list");
        }
        return Collections.unmodifiableSet(out);
    }

    private static final class ApiParent extends ClassLoader {
        private static final Class<?>[] API = {CalcitePlugin.class, PluginContext.class, PluginEvent.class, StockWorldState.class,
                PluginDataKey.class,LocalStorageProvider.class};

        ApiParent() { super(ClassLoader.getPlatformClassLoader()); }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            for (Class<?> type : API) {
                if (name.equals(type.getName()) || name.startsWith(type.getName() + "$"))
                    return Class.forName(name, false, type.getClassLoader());
            }
            return super.loadClass(name, resolve);
        }
    }
}
