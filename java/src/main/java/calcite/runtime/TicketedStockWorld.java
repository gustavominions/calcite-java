package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.*;
import calcite.world.FreshStockLighting;
import calcite.world.SavedChunkTicks;
import calcite.world.ChunkPos;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldGeneration;
import calcite.world.WorldClockBanks;
import calcite.game.AuthoritativeMovement;
import java.io.IOException;
import java.util.Objects;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/** One dimension's ticket graph and scheduled work under the cohort's world lease. */
public final class TicketedStockWorld implements PreparedCohortService.TicketedWorld {
    @FunctionalInterface public interface HookFactory {
        TicketedStockSimulation.Hooks open(TicketedStockWorld owner) throws IOException;
    }
    @FunctionalInterface interface StopAction extends AutoCloseable {
        @Override void close()throws IOException;
    }

    public record Spec(String dimension, CompoundTag settings, SavedChunkTicks ticks,
                       TicketedStockChunks.Generate generation, HookFactory hooks,
                       int view, int simulation, boolean sky, int workers, int workPerTick,
                       BooleanSupplier runsNormally, LongConsumer dueFunctions) {
        /** Bind the storage comparison, generator and skylight to the same saved settings. */
        public Spec(StockWorldGeneration generation,SavedChunkTicks ticks,HookFactory hooks,
                    int view,int simulation,int workers,int workPerTick,BooleanSupplier runsNormally,
                    LongConsumer dueFunctions) {
            this(generation.dimension(),generation.settings(),ticks,generation,hooks,view,simulation,
                    generation.sky(),workers,workPerTick,runsNormally,dueFunctions);
        }
        public java.util.OptionalLong generationSeed(){
            return generation instanceof StockWorldGeneration stock
                    ?java.util.OptionalLong.of(stock.seed()):java.util.OptionalLong.empty();
        }
        public Spec {
            Objects.requireNonNull(dimension); Objects.requireNonNull(settings); Objects.requireNonNull(ticks);
            Objects.requireNonNull(generation); Objects.requireNonNull(hooks);
            Objects.requireNonNull(runsNormally); Objects.requireNonNull(dueFunctions);
            if (!dimension.matches("[a-z0-9_.-]+:[a-z0-9/._-]+") || dimension.startsWith("..:")
                    || java.util.List.of(dimension.substring(dimension.indexOf(':')+1).split("/",-1)).stream()
                    .anyMatch(p->p.isEmpty()||p.equals(".")||p.equals("..")))
                throw new IllegalArgumentException("invalid dimension identifier");
            if(generation instanceof StockWorldGeneration stock && (!dimension.equals(stock.dimension())
                    || !settings.equals(stock.settings()) || sky!=stock.sky()))
                throw new IllegalArgumentException("generation and dimension settings differ");
            if (workers < 1 || workers > 64 || workPerTick < 1) throw new IllegalArgumentException("invalid world work limits");
        }
    }

    private final Thread owner = Thread.currentThread();
    private final Spec spec;
    private final ExecutorService workers;
    private final java.util.concurrent.atomic.AtomicInteger liveWorkers=new java.util.concurrent.atomic.AtomicInteger();
    private volatile String shutdownPhase="";
    private final TicketedStockLevel level;
    private final TicketedStockSimulation simulation;
    private final TicketedStockSimulation.Hooks hooks;
    private final Timeline timeline;
    private java.util.function.DoubleSupplier localMoon;
    private final calcite.world.PreparedWorldBorder border;
    private LiveItemEntities items;
    private java.util.function.Consumer<StockBreedingStatistics.Parents> breedingStatistics;
    private StockNaturalAudit naturalAudit;
    private StockScoreboardCommands mobTeamConversions;
    private StockBlockLoot slimeDeathLoot;
    private StockBlockLoot chickenGiftLoot;
    private SavedWorldStart itemSave;
    private calcite.world.ManagedRuntimeLease privateManagedItems;
    private StockEntityIds privateManagedIds;
    private int itemTicks;
    private boolean stopping,closed;

    /** Exact FULL demand of accepted persistent tickets: native eight-neighbor
     * loading distances, centers first, without constructing generation holders. */
    public static List<ChunkPos> startupFullTicketDemand(calcite.wire.NbtCodec.CompoundTag data)throws IOException{
        return List.copyOf(startupDemand(TicketSavedData.stockTickets(data).tickets(),calcite.game.ChunkDistanceManager.FULL_LEVEL,Integer.MAX_VALUE));
    }
    public record StartupReadDemand(java.util.Set<ChunkPos> full,List<ChunkPos> reads){}
    /** FULL first, then precisely additional loading rings with an implemented
     * border/starts reader. No new ticket, worker, or holder is installed. */
    public static StartupReadDemand startupReadDemand(calcite.wire.NbtCodec.CompoundTag data,boolean starts)throws IOException{
        var restored=TicketSavedData.stockTickets(data).tickets();
        final int limit=512;
        var full=startupDemand(restored,calcite.game.ChunkDistanceManager.FULL_LEVEL,limit);
        int max=starts?calcite.game.ChunkDistanceManager.MAX_LOADED:calcite.game.ChunkDistanceManager.LIGHT_BORDER;
        var reads=new java.util.LinkedHashSet<>(full);
        if(reads.size()<limit)for(var at:startupDemand(restored,max,limit)){
            if(reads.size()>=limit)break;
            reads.add(at);
        }
        return new StartupReadDemand(java.util.Set.copyOf(full),List.copyOf(reads));
    }
    private static java.util.LinkedHashSet<ChunkPos> startupDemand(List<TicketSavedData.Restored> restored,int max,int limit){
        var demand=new java.util.LinkedHashSet<ChunkPos>();
        for(int ring=0;ring<=max-(calcite.game.ChunkDistanceManager.FULL_LEVEL-3);ring++)for(var source:restored){
            if(ring>max-source.ticket().level())continue;
            for(int dx=-ring;dx<=ring;dx++)for(int dz=-ring;dz<=ring;dz++)
                if(Math.max(Math.abs(dx),Math.abs(dz))==ring){
                    demand.add(new ChunkPos(source.position().x()+dx,source.position().z()+dz));
                    if(demand.size()>=limit)return demand;
                }
        }
        return demand;
    }
    public TicketedStockWorld(SavedWorldStart world, Spec spec) throws IOException {
        this(world,spec,new Timeline(world),false);
    }

    static final class Timeline {
        final LiveExperienceOrbs.Roster orbRoster=new LiveExperienceOrbs.Roster();
        SavedWorldStart.StockClockStart start;
        calcite.world.StockGameRules rules;
        volatile long gameTime;
        WorldClockBanks clocks;
        final java.util.Set<String> changed=new java.util.LinkedHashSet<>();
        final java.util.Set<String> changedLocals=new java.util.LinkedHashSet<>();
        calcite.wire.PlayJoinPackets.DifficultyChange difficulty;
        final boolean hardcore;
        boolean difficultyChanged;
        private SavedWorldStart.StockClockSave clockSave;
        private List<calcite.world.StockTimeMarker> timeMarkers;
        private List<calcite.world.StockClockTimeline> clockTimelines;
        private final java.util.Map<String,String> defaultClock=new java.util.HashMap<>();
        private record ClockNotice(String dimension,long age,List<PinnedJoinWire.NamedClock> readings){}
        private final java.util.List<ClockNotice> clockNotices=new java.util.ArrayList<>();
        private final java.util.List<StockGameRuleCommands.ClientChange> ruleNotices=new java.util.ArrayList<>();
        private final List<byte[]> mobTeamNotices=new ArrayList<>();
        List<byte[]> drainMobTeamNotices(){
            if(mobTeamNotices.isEmpty())return List.of();
            var result=List.copyOf(mobTeamNotices);mobTeamNotices.clear();return result;
        }
        Timeline(SavedWorldStart world)throws IOException {
            this(world.stockClockStart());
            clockSave=world.prepareStockClockSave();
            for(var realm:world.realms())world.stockDefaultClock(realm.name()).ifPresent(name->defaultClock.put(realm.name(),name));
        }
        long overworldClock(){
            String name=defaultClock.get("minecraft:overworld");
            if(name==null)return 0;
            return clocks.global().clocks().stream().filter(c->c.name().equals(name))
                    .mapToLong(calcite.world.SavedWorldClocks.Clock::totalTicks).findFirst().orElse(0);
        }
        java.util.Optional<PluginClock> pluginClock(String dimension){
            String name=defaultClock.get(dimension);
            if(name==null||clocks.global().clocks().stream().noneMatch(c->c.name().equals(name)))return java.util.Optional.empty();
            return java.util.Optional.of(ticks->{
                if(ticks<0)throw new IllegalArgumentException("negative realm time");
                var bank=clocks.effective(dimension);
                if(bank.clocks().stream().noneMatch(c->c.name().equals(name)))return;
                clockSave.authorizeClockOverride(dimension);
                var local=bank.withTime(name,ticks,true);
                var locals=new java.util.HashMap<>(clocks.overrides());locals.put(dimension,local);
                clocks=new WorldClockBanks(clocks.global(),locals);
                var changedClock=local.clocks().stream().filter(c->c.name().equals(name)).findFirst().orElseThrow();
                clockNotices.add(new ClockNotice(dimension,gameTime,List.of(clockWire(changedClock))));
            });
        }
        /** Native rule_changed(advance_time) sends the complete effective bank immediately.
         * Keep rule notices in the same ordered per-realm queue as old plugin time writes:
         * an earlier pending single-clock update must not undo the new rate afterwards. */
        boolean setGameRule(String name,int value,java.util.Collection<String> dimensions){return setGameRule(name,value,dimensions,false);}
        boolean setGameRule(String name,int value,java.util.Collection<String> dimensions,boolean screen){
            if(rules==null)throw new IllegalStateException("world game rules are not bound");
            boolean modified=rules.set(name,value);
            if((modified||screen)&&name.equals("advance_time"))for(String dimension:dimensions){
                var readings=clocks.effective(dimension).clocks().stream().map(this::clockWire).toList();
                clockNotices.add(new ClockNotice(dimension,gameTime,readings));
            }
            if(modified||screen) {
                var rule=StockGameRuleCommands.ClientRule.of(name);
                if(rule!=null)ruleNotices.add(new StockGameRuleCommands.ClientChange(rule,value!=0));
            }
            return modified;
        }
        List<StockGameRuleCommands.ClientChange> drainClientRuleUpdates() {
            var changes=List.copyOf(ruleNotices);
            ruleNotices.clear();
            return changes;
        }
        java.util.Map<String,List<byte[]>> drainPluginClocks(calcite.wire.PinnedVanillaRegistrySnapshot registry)throws IOException{
            if(clockNotices.isEmpty())return Map.of();
            var result=new LinkedHashMap<String,List<byte[]>>();
            for(var change:clockNotices){
                var packet=calcite.wire.PlayLevelInfoPackets.writeTime(PinnedJoinWire.time(registry,change.age(),change.readings()));
                result.computeIfAbsent(change.dimension(),key->new java.util.ArrayList<>()).add(packet);
            }
            clockNotices.clear();return result;
        }
        Timeline(SavedWorldStart.StockClockStart clocksAtStart){
            start=Objects.requireNonNull(clocksAtStart);gameTime=start.metadata().time();clocks=start.clocks();
            var saved=start.metadata().difficulty();
            difficulty=new calcite.wire.PlayJoinPackets.DifficultyChange(
                    calcite.wire.PlayJoinPackets.Difficulty.valueOf(saved.name().toUpperCase(java.util.Locale.ROOT)),saved.locked());
            hardcore=saved.hardcore();
        }
        boolean difficulty(calcite.wire.PlayJoinPackets.Difficulty wanted) {
            Objects.requireNonNull(wanted);
            if(difficulty.difficulty()==wanted)return false;
            difficulty=new calcite.wire.PlayJoinPackets.DifficultyChange(
                    hardcore?calcite.wire.PlayJoinPackets.Difficulty.HARD:wanted,difficulty.locked());
            difficultyChanged=true;return true;
        }
        boolean clientDifficulty(calcite.wire.PlayJoinPackets.Difficulty wanted){
            if(difficulty.locked())return false;
            difficulty(wanted);difficultyChanged=true;return true;
        }
        java.util.Optional<byte[]> drainDifficulty() {
            if(!difficultyChanged)return java.util.Optional.empty();
            difficultyChanged=false;
            return java.util.Optional.of(calcite.wire.PlayJoinPackets.writeDifficulty(difficulty));
        }
        void advance(boolean normal,LongConsumer functions){
            clocks=clocks.tick(normal,advanceTime());
            if(normal)functions.accept(++gameTime);
        }
        PreparedCohortService.TicketedWorld.ClockChange change(String name,boolean add,int amount) {
            var old=globalClock(name);
            if(!add&&amount<0)throw new IllegalArgumentException("negative clock time");
            if(!add&&old.totalTicks()==amount)
                return new PreparedCohortService.TicketedWorld.ClockChange(name,amount,false);
            long value=add?Math.max(0,old.totalTicks()+amount):amount;
            clocks=new WorldClockBanks(clocks.global().withTime(name,value,!add),clocks.overrides());
            changed.add(name);
            return new PreparedCohortService.TicketedWorld.ClockChange(name,value,true);
        }
        PreparedCohortService.TicketedWorld.MarkerMove marker(String name,String marker){
            if(timeMarkers==null)throw new IllegalStateException("stock time markers are unavailable");
            var old=globalClock(name);
            var selected=timeMarkers.stream().filter(m->m.clock().equals(name)&&m.name().equals(marker)).findFirst();
            var result=selected.isEmpty()?PreparedCohortService.TicketedWorld.MarkerMove.MISSING:
                    selected.orElseThrow().occursAt(old.totalTicks())?PreparedCohortService.TicketedWorld.MarkerMove.ALREADY:
                            PreparedCohortService.TicketedWorld.MarkerMove.MOVED;
            boolean move=result==PreparedCohortService.TicketedWorld.MarkerMove.MOVED;
            long value=move?selected.orElseThrow().resolveTo(old.totalTicks()):old.totalTicks();
            // Native move_to_marker always calls clock_changed, even for missing/already.
            clocks=new WorldClockBanks(clocks.global().withTime(name,value,move),clocks.overrides());
            changed.add(name);
            return result;
        }
        boolean pause(String name,boolean paused) {
            if(globalClock(name).paused()==paused)return false;
            clocks=new WorldClockBanks(clocks.global().withPause(name,paused),clocks.overrides());
            changed.add(name);
            return true;
        }
        boolean rate(String name,float rate) {
            if(globalClock(name).rate()==rate)return false;
            clocks=new WorldClockBanks(clocks.global().withRate(name,rate),clocks.overrides());
            changed.add(name);
            return true;
        }
        private calcite.world.SavedWorldClocks.Clock globalClock(String name) {
            return clocks.global().clocks().stream().filter(c->c.name().equals(name)).findFirst()
                    .orElseThrow(()->new IllegalArgumentException("unknown world clock"));
        }
        /** Native sleep_through_night resolves WAKE_UP_FROM_SLEEP on the
         * already selected stock default global clock. Explicit marker
         * moves also work on paused clocks; a pause is not advance_time. */
        boolean stockSleepWake(String dimension){
            String name="minecraft:overworld";
            if(!advanceTime()||timeMarkers==null||!name.equals(defaultClock.get(dimension))||
                    clocks.overrides().containsKey(dimension))return false;
            return marker(name,"minecraft:wake_up_from_sleep")==PreparedCohortService.TicketedWorld.MarkerMove.MOVED;
        }
        boolean skipNight(String dimension) {
            if(!advanceTime())return false;
            String name="minecraft:overworld";
            var bank=clocks.effective(dimension);
            var clock=bank.clocks().stream().filter(c->c.name().equals(name)).findFirst().orElse(null);
            if(clock==null||clock.paused())return false;
            long next=Math.addExact(clock.totalTicks(),24000-Math.floorMod(clock.totalTicks(),24000));
            var updated=bank.withTime(name,next,true);
            if(clocks.overrides().containsKey(dimension)){
                var locals=new java.util.HashMap<>(clocks.overrides());locals.put(dimension,updated);
                clocks=new WorldClockBanks(clocks.global(),locals);changedLocals.add(dimension);
            }else{clocks=new WorldClockBanks(updated,clocks.overrides());changed.add(name);}
            return true;
        }
        java.util.Map<String,byte[]> drain(calcite.wire.PinnedVanillaRegistrySnapshot registry,
                java.util.Collection<String> dimensions)throws IOException {
            if(changed.isEmpty()&&changedLocals.isEmpty())return java.util.Map.of();
            var packets=new LinkedHashMap<String,byte[]>();
            var named=clocks.global().clocks().stream().filter(c->changed.contains(c.name())).map(this::clockWire).toList();
            var packet=calcite.wire.PlayLevelInfoPackets.writeTime(PinnedJoinWire.time(registry,gameTime,named));
            for(String dimension:dimensions)if(!changed.isEmpty()&&!clocks.overrides().containsKey(dimension))packets.put(dimension,packet);
            for(String dimension:changedLocals)if(dimensions.contains(dimension))
                packets.put(dimension,calcite.wire.PlayLevelInfoPackets.writeTime(PinnedJoinWire.time(registry,gameTime,
                        clocks.effective(dimension).clocks().stream().map(this::clockWire).toList())));
            changed.clear();changedLocals.clear();
            return java.util.Map.copyOf(packets);
        }
        calcite.wire.PlayLevelInfoPackets.Time time(calcite.wire.PinnedVanillaRegistrySnapshot registry,String dimension)
                throws IOException {
            var named=clocks.effective(dimension).clocks().stream().map(this::clockWire).toList();
            return PinnedJoinWire.time(registry,gameTime,named);
        }
        boolean advanceTime(){return rules==null?start.advanceTime():rules.flag("advance_time");}
        private PinnedJoinWire.NamedClock clockWire(calcite.world.SavedWorldClocks.Clock clock) {
            return new PinnedJoinWire.NamedClock(clock.name(),clock.totalTicks(),clock.partialTick(),
                    advanceTime()&&!clock.paused()?clock.rate():0);
        }
    }

    private TicketedStockWorld(SavedWorldStart world,Spec spec,Timeline timeline,boolean standalone) throws IOException {
        this(world,spec,timeline,standalone,null);
    }
    private TicketedStockWorld(SavedWorldStart world,Spec spec,Timeline timeline,boolean standalone,
            calcite.world.ManagedRuntimeLease managed)throws IOException{
        this.spec = Objects.requireNonNull(spec);
        this.timeline=timeline;
        this.border=managed==null?world.liveBorder(spec.dimension()):managed.border();
        if(!standalone&&!spec.dimension().equals("minecraft:overworld"))
            throw new IOException("use MultiDimension or openDimension for another dimension");
        var clock = timeline.start;
        var storage = managed==null?world.openStockChunkStorage(spec.dimension(), spec.settings(), spec.ticks(), FreshStockLighting::project):managed;
        var threadFactory=Thread.ofPlatform().name("calcite-stock-worker-",0).factory();
        workers=Executors.newFixedThreadPool(spec.workers(),task->{
            var thread=threadFactory.newThread(()->{try{task.run();}finally{liveWorkers.decrementAndGet();}});
            liveWorkers.incrementAndGet();return thread;
        });
        try {
            level = new TicketedStockLevel(spec.view(), spec.simulation(), storage, spec.generation(), workers,
                    spec.sky(), spec.ticks(), this::gameTime,bounds(spec));
            hooks = Objects.requireNonNull(spec.hooks().open(this));
            simulation = new TicketedStockSimulation(level, clock.metadata(), clock.clocks().global(),
                    hooks,()->timeline.gameTime);
            if(managed==null)world.bindStockBootstrap(spec.dimension(),spec.generation(),storage,spec.ticks(),spec.sky(),()->timeline.gameTime);
        } catch (IOException | RuntimeException failure) {
            workers.shutdown();
            throw failure;
        }
    }

    /**
     * Existing FULL ticket/light/runtime publication for an explicitly bound
     * passive declared registry. No player admissions, generation, guest edits
     * or generic gameplay are enabled by this owner. Named physical states
     * and the exact stock appearance coexist for the same held column.
     */
    public static final class DeclaredTerrain implements AutoCloseable {
        private final Thread owner=Thread.currentThread();
        private final ChunkPos at;
        private final List<ChunkPos> positions;
        private final calcite.world.DeclaredBlockStorage epochOwner;
        private final calcite.world.DeclaredBlockStorage.TicketedColumn storage;
        private final ExecutorService workers;
        private final TicketedStockLevel level;
        private final SavedChunkViewSource view;
        private boolean closed,failed,published;
        private DeclaredTerrain(calcite.world.DeclaredBlockStorage source,ChunkPos at,int radius)throws IOException{
            this.at=Objects.requireNonNull(at);
            if(radius<0||radius>2)throw new IOException("declared terrain radius outside bounded footprint");
            var wanted=new ArrayList<ChunkPos>();
            for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++)
                wanted.add(new ChunkPos(Math.addExact(at.x(),dx),Math.addExact(at.z(),dz)));
            positions=List.copyOf(wanted);epochOwner=source;
            storage=source.openTicketedColumns(java.util.Set.copyOf(positions));
            workers=Executors.newSingleThreadExecutor(Thread.ofPlatform().name("calcite-declared-full").factory());
            try{
                var bounds=storage.bounds();
                level=new TicketedStockLevel(1,1,storage,
                        ignored->{throw new IOException("declared FULL cannot request generation");},
                        workers,bounds.hasSky(),SavedChunkTicks.stockOwner(),()->0L,bounds);
                view=level.view();
                view.projectWith(packet->{
                    try{return storage.projectHeld(held(packet.position()),packet);}
                    catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                });
                for(var position:positions)if(!level.holdPregen(position))throw new IOException("declared FULL ticket already owned");
            }catch(IOException|RuntimeException failure){workers.shutdownNow();storage.close();throw failure;}
        }
        private void active()throws IOException{
            if(Thread.currentThread()!=owner||closed||failed)throw new IOException("declared terrain owner retired, foreign or failed");
            storage.checkOwner();
        }
        /** Actual ticketed FULL and halo work. All admitted positions must
         * complete before the local footprint is available. */
        public boolean poll()throws IOException{
            active();
            try{
                level.settleBetweenTicks();
                for(var position:positions)level.startWork(position,true);
                level.settleBetweenTicks();active();
                return published=positions.stream().allMatch(level::fullResident);
            }catch(IOException|RuntimeException failure){failed=true;throw failure;}
        }
        private calcite.world.ChunkNbtDocument held()throws IOException{return held(at);}
        private calcite.world.ChunkNbtDocument held(ChunkPos position)throws IOException{
            active();if(!published||!positions.contains(position)||!level.fullResident(position))throw new IOException("declared FULL footprint not currently published");
            return level.full(position).orElseThrow(()->new IOException("declared FULL disappeared")).document();
        }
        private static ChunkPos chunk(calcite.game.BlockPos pos){return new ChunkPos(pos.x()>>4,pos.z()>>4);}
        public int typedState(calcite.game.BlockPos pos)throws IOException{
            return storage.typedState(held(chunk(pos)),pos.x(),pos.y(),pos.z());
        }
        public int stockPhysicsState(calcite.game.BlockPos pos)throws IOException{
            held(chunk(pos));return level.block(pos).orElseThrow(()->new IOException("outside declared FULL bounds"));
        }
        /** Exact, local pose source at an actually published typed FULL.
         * Only a centered dry stationary two-cell body over a proved full
         * stone/dirt support is admitted at this prerequisite boundary.
         * No movement, spawn search, inventory or player admission is implied. */
        public calcite.world.DeclaredBlockStorage.TicketedColumn.PoseCut captureSavedPose(
                calcite.world.DeclaredBlockStorage expected,SavedPlayerPosition pose)throws IOException{
            verifySavedPose(expected,pose);
            var p=pose.position().orElseThrow();
            return storage.capturePoseCut(held(ChunkPos.containing(p.x(),p.z())));
        }
        public void verifySavedPose(calcite.world.DeclaredBlockStorage expected,SavedPlayerPosition pose,
                calcite.world.DeclaredBlockStorage.TicketedColumn.PoseCut cut)throws IOException{
            verifySavedPose(expected,pose);
            var p=pose.position().orElseThrow();
            storage.verifyPoseCut(held(ChunkPos.containing(p.x(),p.z())),cut);
        }
        public void verifySavedPose(calcite.world.DeclaredBlockStorage expected,SavedPlayerPosition pose)throws IOException{
            active();
            if(pose.diagnostic().isPresent()||!pose.dimension().orElse("").equals("minecraft:overworld")
                    ||pose.position().isEmpty()||pose.rotation().isEmpty())throw new IOException("unsupported declared saved pose");
            var p=pose.position().orElseThrow();var r=pose.rotation().orElseThrow();
            if(!Double.isFinite(p.x())||!Double.isFinite(p.y())||!Double.isFinite(p.z())
                    ||!Float.isFinite(r.yaw())||!Float.isFinite(r.pitch())||Math.abs(r.pitch())>90
                    ||p.x()-Math.floor(p.x())!=.5||p.z()-Math.floor(p.z())!=.5||p.y()!=Math.floor(p.y())
                    ||Math.abs(p.x())>=29_999_984||Math.abs(p.z())>=29_999_984||p.y()<storage.bounds().minY()+1
                    ||p.y()+1>=storage.bounds().maxY())
                throw new IOException("declared saved pose is not bounded centered stock geometry");
            storage.checkPoseOwner(expected,p.x(),p.z());
            var feet=new calcite.game.BlockPos((int)Math.floor(p.x()),(int)p.y(),(int)Math.floor(p.z()));
            var head=new calcite.game.BlockPos(feet.x(),feet.y()+1,feet.z());
            var floor=new calcite.game.BlockPos(feet.x(),feet.y()-1,feet.z());
            var properties=calcite.world.ChunkProperties.vanilla26_4_1();
            var names=calcite.world.VanillaWorldRegistries.v26_4_1().blockStates();
            int support=stockPhysicsState(floor);
            if(support!=names.decode(new NbtCodec.StringTag("minecraft:stone"))
                    &&support!=names.decode(new NbtCodec.StringTag("minecraft:dirt")))
                throw new IOException("declared saved pose lacks proved passive support");
            if(!properties.air(stockPhysicsState(feet))||!properties.air(stockPhysicsState(head)))
                throw new IOException("declared saved pose body is blocked");
            // Check the physical epoch receipt as well as the fixed-ID shape
            // shadow. A stale physical edit must not lend a pose source.
            typedState(floor);typedState(feet);typedState(head);
        }

        public calcite.world.ChunkPacket stockPacket()throws IOException{return stockPacket(at);}
        public calcite.world.ChunkPacket stockPacket(ChunkPos position)throws IOException{
            held(position);
            try{return view.ready(position).orElseThrow(()->new IOException("declared stock packet not ready"));}
            catch(java.io.UncheckedIOException failure){throw failure.getCause();}
        }
        public calcite.world.DeclaredBlockStorage.Cell readCell(calcite.game.BlockPos pos)throws IOException{
            return storage.readCell(held(chunk(pos)),pos.x(),pos.y(),pos.z());
        }
        public calcite.world.DeclaredBlockStorage.Cell replace(calcite.world.DeclaredBlockStorage.Cell expected,
                calcite.wire.NbtCodec.Tag named)throws IOException{
            if(expected==null)throw new IOException("missing declared cell");
            return storage.replace(held(expected.chunk()),expected,named);
        }
        /** Real held FULL/light editor + ordinary stock inventory
         * prepublication intent. This consumes the local in-memory owner
         * (it must be closed), not the saved item or terrain. No Survival
         * network action is granted until coupled roll-forward exists. */
        public int stageSurvivalPlacement(SavedWorldStart.DeclaredStartup.PoseSource source,PlacementSite site)throws IOException{
            active();source.verify();
            if(!source.usesTerrain(this)||positions.size()!=25||!published)throw new IOException("foreign declared survival intent owner");
            var saved=source.presentation(false);var held=saved.inventory().slots().get(36+saved.selected());
            if(held==null||held.count()<1||held.count()>64||!held.patch().isEmpty())throw new IOException("invalid ordinary survival held stack");
            String name=calcite.world.StockItemData.name(held.item());
            if(!name.equals("minecraft:stone")&&!name.equals("minecraft:dirt"))throw new IOException("unsupported ordinary survival item");
            var click=site.clicked();var target=site.target();
            var names=calcite.world.VanillaWorldRegistries.v26_4_1().blockStates();
            int stone=names.decode(new NbtCodec.StringTag("minecraft:stone")),dirt=names.decode(new NbtCodec.StringTag("minecraft:dirt"));
            int clicked=typedState(click);
            var p=source.pose().position().orElseThrow();var feet=new calcite.game.Vec3(p.x(),p.y(),p.z());
            if(clicked!=stone&&clicked!=dirt||typedState(target)!=0||
                    !calcite.game.Mining.blockInReach(click,feet,calcite.game.PlayerPose.STANDING,1,4.5,1)||
                    !storage.poseBorder().contains(target.x()+.5,target.z()+.5)||
                    new calcite.game.Aabb(target.x(),target.y(),target.z(),target.x()+1,target.y()+1,target.z()+1)
                            .intersects(calcite.game.PlayerPose.STANDING.box(feet,1)))
                throw new IOException("declared survival intent site not ordinary held geometry");
            var center=chunk(target);var before=held(center);
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)held(new ChunkPos(center.x()+dx,center.z()+dz));
            var itemCandidate=source.stageSurvivalConsumption(held);
            try(var mutation=storage.beginOrdinaryEdit(before,target,name.equals("minecraft:stone")?stone:dirt)){
                try{
                    var change=level.lighting().replace(new calcite.world.BlockPos(target.x(),target.y(),target.z()),
                            name.equals("minecraft:stone")?stone:dirt).orElseThrow(()->new IOException("coupled live edit produced no change"));
                    for(var entry:change.changes())held(entry.position());
                    return storage.stageCoupledSurvival(change.changes(),itemCandidate);
                }finally{failed=true;} // retire mutated memory, never publish an unstaged/partial intent.
            }
        }
        /** Explicit local prepared dirt harvest. Build the actual stock
         * loot, native item constructor, live light editor, exact player
         * exhaustion and mined-statistic images, then retire the local
         * prospective owner. No wire digging or live entity publication
         * until the loaded sidecar/admission can be rebound. */
        public int stageSurvivalDirtBreak(SavedWorldStart.DeclaredStartup.PoseSource source,calcite.game.BlockPos target,
                PinnedVanillaRegistrySnapshot snapshot,java.nio.file.Path serverJar,java.util.random.RandomGenerator random)throws IOException{
            active();source.verify();
            if(!source.usesTerrain(this)||positions.size()!=25||!published||!snapshot.pristineVerifiedExport())
                throw new IOException("foreign declared dirt break owner");
            int dirt=calcite.world.VanillaWorldRegistries.v26_4_1().blockStates().decode(new NbtCodec.StringTag("minecraft:dirt"));
            var p=source.pose().position().orElseThrow();var feet=new calcite.game.Vec3(p.x(),p.y(),p.z());
            if(typedState(target)!=dirt||target.equals(new calcite.game.BlockPos((int)Math.floor(p.x()),(int)p.y()-1,(int)Math.floor(p.z())))
                    ||!calcite.game.Mining.blockInReach(target,feet,calcite.game.PlayerPose.STANDING,1,4.5,1)
                    ||!storage.poseBorder().contains(target.x()+.5,target.z()+.5))
                throw new IOException("declared dirt break outside exact ordinary supported geometry");
            var center=chunk(target);var before=held(center);
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)held(new ChunkPos(center.x()+dx,center.z()+dz));
            var player=source.stageSurvivalDirtBreak();var mined=storage.coupledMined(source.player());
            var loot=StockBlockLoot.load(serverJar,snapshot);
            var drops=loot.drops(dirt,null,random,new StockBlockLoot.BlockContext(true,
                    (dx,dy,dz)->level.block(target.offset(dx,dy,dz)),java.util.Optional.empty()));
            if(drops.size()!=1||drops.getFirst().item()!=calcite.world.StockItemData.id("minecraft:dirt")
                    ||drops.getFirst().count()!=1||!drops.getFirst().patch().isEmpty())
                throw new IOException("declared dirt loot not supported");
            var bounds=storage.bounds();var ids=RegionCounters.IdBlock.alone(1);
            var items=new LiveItemEntities(new LiveItemPhysics(level,calcite.game.MovementShapeCatalog.builtin(),bounds.minY(),bounds.maxY()),
                    storage.coupledDropStorage(),ids::take,java.util.UUID::randomUUID);
            items.bindBodySeeds(storage.coupledDropSeeds(),System::nanoTime);
            var reserved=items.prepareBlockDrops(target,drops,random).orElseThrow(()->new IOException("declared dirt drop not reserved"));
            var drop=reserved.prepareCoupledInline((int)java.time.Instant.now().getEpochSecond());
            try(var mutation=storage.beginOrdinaryEdit(before,target,0)){
                try{
                    var change=level.lighting().replace(new calcite.world.BlockPos(target.x(),target.y(),target.z()),0)
                            .orElseThrow(()->new IOException("coupled dirt edit produced no live change"));
                    for(var entry:change.changes())held(entry.position());
                    return storage.stageCoupledSurvivalBreak(change.changes(),player,drop,mined);
                }finally{failed=true;}
            }
        }
        /** A narrow actual ordinary light-editor turn on a proved vanilla
         * stone/dirt cell. It cannot touch a custom cell or unheld halo.
         * Each changed FULL saves through the typed physical reconstruction
         * before its updated stock packet is accepted by the ticket owner. */
        public calcite.world.LiveChunkEditor.Edit replaceOrdinary(calcite.game.BlockPos pos,int target)throws IOException{
            var center=chunk(pos);var before=held(center);
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                held(new ChunkPos(center.x()+dx,center.z()+dz));
            try(var mutation=storage.beginOrdinaryEdit(before,pos,target)){
                try{
                    var change=level.lighting().replace(new calcite.world.BlockPos(pos.x(),pos.y(),pos.z()),target)
                            .orElseThrow(()->new IOException("declared ordinary edit did not change a stock cell"));
                    for(var entry:change.changes())held(entry.position());
                    for(var entry:change.changes()){
                        var prior=level.full(entry.position()).orElseThrow();
                        level.save(entry.position(),new FreshStockLighting.Full(entry.packet(),prior.ticks(),entry.document()));
                    }
                    mutation.complete();return change;
                }catch(IOException|RuntimeException failure){
                    failed=true;throw storage.failedLiveEdit(failure);
                }
            }
        }
        /**
         * Explicit local read-only stock view of this already held column.
         * Takes a real accepted local connection and the ordinary direct
         * verifier's immutable CONFIG/PLAY receipts; no guest API, global
         * player session, permission elevation or world-startup gate change.
         * The peer receives one actual FULL batch, acknowledges it, and exits.
         */
        public LoginConfigurationSession.Result serveVerifiedPreview(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,java.util.UUID approved,
                calcite.game.BlockPos feet)throws IOException{
            Objects.requireNonNull(connection);
            try(connection){
                held();Objects.requireNonNull(approved);Objects.requireNonNull(feet);
                if(positions.size()!=1)throw new IOException("declared single-column preview does not grant multi-column play");
                if(!connection.declaredPreviewLoopback()||!session.matchesDeclaredStockPreview(snapshot))
                    throw new IOException("declared preview requires exact local stock direct verification");
                if(feet.x()>>4!=at.x()||feet.z()>>4!=at.z())
                    throw new IOException("declared preview outside held FULL");
                var facts=calcite.world.ChunkProperties.vanilla26_4_1();
                if(!facts.air(stockPhysicsState(feet))||!facts.air(stockPhysicsState(
                        new calcite.game.BlockPos(feet.x(),Math.addExact(feet.y(),1),feet.z()))))
                    throw new IOException("declared preview requires two clear stock cells");
                var presentation=storage.previewInfo(snapshot);
                var dimension=presentation.realm();
                int dimensionType=snapshot.networkId("minecraft:dimension_type",dimension.type()).orElseThrow();
                var mode=PlayJoinPackets.GameMode.SPECTATOR;
                var difficulty=presentation.metadata().difficulty();
                var spawn=new PlayJoinPackets.SpawnInfo(dimensionType,dimension.name(),mode,java.util.Optional.empty(),
                        dimension.flat(),java.util.Optional.empty(),0,dimension.seaLevel());
                var login=new PlayJoinPackets.Login(1,difficulty.hardcore(),List.of(dimension.name()),1,1,1,
                        false,true,false,spawn,true,false);
                var prefix=new PlayJoinPackets.Prefix(login,new PlayJoinPackets.DifficultyChange(
                        PlayJoinPackets.Difficulty.valueOf(difficulty.name().toUpperCase(java.util.Locale.ROOT)),difficulty.locked()),
                        PlayJoinPackets.Abilities.of(mode),0);
                var tab=new PlayRecipePackets.BookTab(false,false);
                var empty=PlayRecipePackets.RegistryEntries.empty();
                var root=new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),java.util.OptionalInt.empty());
                var position=new PlayJoinBootstrap.PlayerPosition(1,feet.x()+.5,feet.y(),feet.z()+.5,0,0,0,0,0,0);
                var bootstrap=new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),empty),
                        new PlayJoinBootstrap.EntityEvent(1,(byte)24),new CommandTreePacket.Tree(List.of(root),0),
                        new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true),
                        position,new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag(presentation.metadata().name()),java.util.Optional.empty()));
                return connection.runDeclaredPreview(session,new LoginConfigurationSession.VerifiedSpawnPreparation(){
                    private boolean used;
                    private void verified(LoginConfigurationSession.Result result)throws IOException{
                        storage.verifyHeld(held());
                        if(!approved.equals(result.profile().id())||result.forwardedAddress().isPresent()
                                ||result.clientBrand().filter(brand->!brand.equals("vanilla")).isPresent())
                            throw new IOException("declared preview profile or stock client is not approved");
                    }
                    @Override protected LoginConfigurationSession.VerifiedPreparedSpawn prepareVerified(
                            LoginConfigurationSession.VerifiedPreparation proof)throws IOException{
                        if(used)throw new IOException("declared preview receipt already used");
                        used=true;verified(proof.result());
                        return new LoginConfigurationSession.VerifiedPreparedSpawn(){
                            private LoginConfigurationSession.VerifiedFinish finish;
                            private boolean playing,retired;
                            private void valid(LoginConfigurationSession.VerifiedFinish actual)throws IOException{
                                if(retired||finish==null||finish!=actual)throw new IOException("foreign declared configuration ACK");
                                verified(actual.result());
                            }
                            @Override public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.VerifiedFinish actual)throws IOException{
                                if(retired||finish!=null||actual.preparation()!=proof)throw new IOException("foreign declared preparation");
                                verified(actual.result());finish=actual;return bootstrap;
                            }
                            @Override public java.util.Optional<PlayPreChunkJoin> preChunkTail(LoginConfigurationSession.VerifiedFinish actual)throws IOException{
                                valid(actual);var profile=actual.result().profile();
                                var self=new PlayPlayerListPacket.Entry(profile.id(),profile.name(),profile.properties(),
                                        java.util.Optional.empty(),mode,true,0,java.util.Optional.empty(),0,true);
                                return java.util.Optional.of(new PlayPreChunkJoin(List.of(),self,presentation.border(),presentation.time(),
                                        presentation.spawn(),List.of(),new PlayLevelInfoPackets.TickingState(20,true),0,
                                        new PlayWorldPackets.ChunkCenter(at.x(),at.z()),List.of(),
                                        new PlayLevelInfoPackets.Content(0,0,java.util.Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),
                                                PlayLevelInfoPackets.Stack.empty())));
                            }
                            @Override public void runPlay(LoginConfigurationSession.VerifiedPlay peer)throws IOException{
                                valid(peer.finish());if(playing)throw new IOException("declared preview already playing");playing=true;
                                // Same live view and batch control as the ordinary stock player owner.
                                var player=new PlayerChunkView(view,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
                                player.track(new PlayerChunkView.View(at,1),true);
                                player.sendNext(at,true,batch->{
                                    valid(peer.finish());
                                    if(!batch.chunks().equals(List.of(at)))throw new IOException("declared preview escaped its exact FULL");
                                    for(byte[] packet:batch.packets())peer.send(packet);
                                });
                                if(!player.sent(at))throw new IOException("declared FULL batch was not actually published");
                                boolean teleported=false,received=false;
                                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                                for(int n=0;n<128&&(!teleported||!received);n++){
                                    valid(peer.finish());
                                    long left=deadline-System.nanoTime();
                                    if(left<=0)throw new IOException("declared preview acknowledgement timed out");
                                    connection.declaredPreviewReadDeadline((int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(left)));
                                    byte[] body=peer.receive();if(body==null)throw new IOException("declared preview disconnected before acknowledgement");
                                    String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,
                                            new PacketReader(body).varInt());
                                    switch(name){
                                        case "accept_teleportation"->{
                                            var ack=(PlayMovementPackets.TeleportAccepted)PlayMovementPackets.read(body);
                                            if(teleported||ack.teleportId()!=position.teleportId()||ack.x()!=position.x()||ack.y()!=position.y()
                                                    ||ack.z()!=position.z()||ack.yaw()!=position.yaw()||ack.pitch()!=position.pitch())
                                                throw new IOException("declared preview invalid teleport acknowledgement");
                                            teleported=true;
                                        }
                                        case "chunk_batch_received"->{
                                            if(received)throw new IOException("declared preview duplicate batch acknowledgement");
                                            player.batchReceived(body);received=true;
                                        }
                                        case "player_loaded","client_tick_end"->PlayMovementPackets.read(body);
                                        default -> throw new IOException("declared preview refuses gameplay input");
                                    }
                                }
                                valid(peer.finish());
                                if(!teleported||!received)throw new IOException("declared preview acknowledgement budget exceeded");
                            }
                            @Override public void close(){retired=true;}
                        };
                    }
                });
            }
        }
        /** Actual clean verified actor departure; only this owner can mint
         * it after its native motion controller, accepted reader and roster
         * have drained. A caller cannot construct a saveable synthetic pose. */
        public static final class PoseDeparture {
            private final DeclaredTerrain terrain;
            private final SavedWorldStart.DeclaredStartup.PoseSource source;
            private final LoginConfigurationSession.VerifiedFinish finish;
            private final SavedPlayerPosition pose;
            private boolean used;
            private PoseDeparture(DeclaredTerrain terrain,SavedWorldStart.DeclaredStartup.PoseSource source,
                    LoginConfigurationSession.VerifiedFinish finish,SavedPlayerPosition pose){
                this.terrain=terrain;this.source=source;this.finish=finish;this.pose=pose;
            }
            public SavedPlayerPosition take(SavedWorldStart.DeclaredStartup.PoseSource expected,
                    LoginConfigurationSession.VerifiedFinish acknowledged)throws IOException{
                terrain.active();
                if(used||source!=expected||finish!=acknowledged)throw new IOException("foreign declared actor departure");
                used=true;return pose;
            }
        }
        public void verifyDeparturePose(SavedWorldStart.DeclaredStartup.PoseSource source,SavedPlayerPosition finalPose)throws IOException{
            if(!source.usesTerrain(this)||!ChunkPos.containing(finalPose.position().orElseThrow().x(),finalPose.position().orElseThrow().z()).equals(at))
                throw new IOException("declared local pose departure escaped held actor column");
            verifySavedPose(epochOwner,finalPose);
        }
        private static SavedPlayerPosition poseOf(AuthoritativeMovement.Snapshot snapshot){
            var p=snapshot.position();var a=snapshot.facing();
            return new SavedPlayerPosition(java.util.Optional.of("minecraft:overworld"),
                    java.util.Optional.of(new SavedPlayerPosition.Position(p.x(),p.y(),p.z())),
                    java.util.Optional.of(new SavedPlayerPosition.Rotation(a.yaw(),a.pitch())),java.util.Optional.empty());
        }
        /** One explicitly chosen local ordinary site. No general creative
         * inventory, break, plugin interaction or placement authority. */
        public record PlacementSite(calcite.game.BlockPos clicked,calcite.game.PlayerBlockUse.Face face){
            public PlacementSite{Objects.requireNonNull(clicked);Objects.requireNonNull(face);}
            calcite.game.BlockPos target(){return face.neighbor(clicked);}
        }
        public static final class PlacementReceipt {
            private final DeclaredTerrain terrain;
            private final SavedWorldStart.DeclaredStartup.PoseSource source;
            private final LoginConfigurationSession.VerifiedFinish finish;
            private final calcite.world.DeclaredBlockStorage.TicketedColumn.PoseCut next;
            private final PlayerSaveFiles.CoupledImages inventory;
            private boolean used;
            private PlacementReceipt(DeclaredTerrain terrain,SavedWorldStart.DeclaredStartup.PoseSource source,
                    LoginConfigurationSession.VerifiedFinish finish,calcite.world.DeclaredBlockStorage.TicketedColumn.PoseCut next,
                    PlayerSaveFiles.CoupledImages inventory){
                this.terrain=terrain;this.source=source;this.finish=finish;this.next=next;this.inventory=inventory;
            }
            public calcite.world.DeclaredBlockStorage.TicketedColumn.PoseCut take(
                    SavedWorldStart.DeclaredStartup.PoseSource expected,LoginConfigurationSession.VerifiedFinish acknowledged)throws IOException{
                terrain.active();
                if(inventory!=null)throw new IOException("coupled placement requires its inventory receipt");
                return takeOwned(expected,acknowledged);
            }
            public record SurvivalCut(calcite.world.DeclaredBlockStorage.TicketedColumn.PoseCut terrain,
                    PlayerSaveFiles.CoupledImages inventory){}
            public SurvivalCut takeSurvival(SavedWorldStart.DeclaredStartup.PoseSource expected,
                    LoginConfigurationSession.VerifiedFinish acknowledged)throws IOException{
                if(inventory==null)throw new IOException("ordinary placement lacks a coupled inventory receipt");
                return new SurvivalCut(takeOwned(expected,acknowledged),inventory);
            }
            private calcite.world.DeclaredBlockStorage.TicketedColumn.PoseCut takeOwned(
                    SavedWorldStart.DeclaredStartup.PoseSource expected,LoginConfigurationSession.VerifiedFinish acknowledged)throws IOException{
                if(used||source!=expected||finish!=acknowledged)throw new IOException("foreign declared placement receipt");
                used=true;return next;
            }
        }
        /** Uses the existing PlayerBlockUse engine (reach, hit, permission,
         * mode, hand, prediction/ACK) and exact stock face preflight. The
         * one ordinary creative full-cube transaction has no consumption or
         * drops, and its update reaches the actual same verified writer. */
        private final class LocalPlacement implements calcite.game.PlayerBlockUse.World<ScalarItemStacks.Stack,Void> {
            private final PlacementSite site;
            private final java.util.Set<ChunkPos> area;
            private final SavedWorldStart.DeclaredStartup.PoseSource source;
            private final LoginConfigurationSession.VerifiedFinish finish;
            private final AuthoritativeMovement actor;
            private ScalarItemStacks.Stack held;
            private final boolean survival,breaking,collect,toolMining,cycle;
            private final calcite.world.DeclaredStockHarvest family;
            private boolean placedCobble;private int recoveredSelected=-1;
            private final int itemDifficulty;
            private ChunkPos dropColumn;
            private long birthTick;
            private boolean picked;
            private final StockBlockLoot breakLoot;
            private final java.util.random.RandomGenerator breakRandom;
            private final LiveItemEntities breakItems;
            private final LiveItemTracker breakTracker;
            private final PlayerChunkView player;
            private final calcite.game.BlockRaycast.Border border;
            private final int stone,dirt;
            private final List<byte[]> output=new ArrayList<>();
            private final calcite.game.PlayBlockUseBinding<ScalarItemStacks.Stack,Void> binding;
            private final calcite.game.PlayDiggingBinding digging;
            private final calcite.game.PlayerDigging digOwner;
            private int ack=-1,last=-1,edits,deferredAck=-1;
            private long nextGameTick=System.nanoTime()+50_000_000L,gameTicks;
            private boolean placed;
            private LocalPlacement(PlacementSite site,java.util.Set<ChunkPos> area,PinnedVanillaRegistrySnapshot snapshot,
                    SavedWorldStart.DeclaredStartup.PoseSource source,LoginConfigurationSession.VerifiedFinish finish,
                    AuthoritativeMovement actor,ScalarItemStacks.Stack held,PlayerChunkView player,boolean survival,
                    java.nio.file.Path breakJar,java.util.random.RandomGenerator breakRandom,boolean collect,calcite.world.DeclaredStockHarvest family,boolean cycle)throws IOException{
                this.cycle=cycle;this.family=family;this.toolMining=family!=null;this.collect=collect;this.survival=survival;breaking=breakJar!=null;this.breakRandom=breakRandom;this.site=site;this.area=area;this.source=source;this.finish=finish;this.actor=actor;this.held=held;this.player=player;
                border=storage.poseBorder();
                var names=calcite.world.VanillaWorldRegistries.v26_4_1().blockStates();
                stone=names.decode(new NbtCodec.StringTag("minecraft:stone"));dirt=names.decode(new NbtCodec.StringTag("minecraft:dirt"));
                if(cycle&&source.presentation(false).inventory().slots().stream().filter(Objects::nonNull)
                        .anyMatch(stack->stack.item()==calcite.world.StockItemData.id(family.item())))
                    throw new IOException("declared recovered cobble cycle requires no prior cobblestone");
                if((breaking?(toolMining?!PlayerSaveFiles.coupledWoodPickaxe(held):held!=null):!blockItem(held))||site!=null&&(!chunk(site.clicked()).equals(at)||!chunk(site.target()).equals(at))
                        ||area!=null&&(area.isEmpty()||!positions.containsAll(area)))
                    throw new IOException("declared creative site/area/held stack not eligible");
                binding=new calcite.game.PlayBlockUseBinding<>(new calcite.game.PlayerBlockUse<>(this));
                if(breaking){
                    if(family!=null)family.verifyPinnedFacts();
                    itemDifficulty=PlayJoinPackets.Difficulty.valueOf(storage.previewInfo(snapshot).metadata().difficulty().name().toUpperCase(java.util.Locale.ROOT)).ordinal();
                    breakLoot=StockBlockLoot.load(breakJar,snapshot);
                    var bounds=storage.bounds();var ids=RegionCounters.IdBlock.alone(1);
                    breakItems=new LiveItemEntities(new LiveItemPhysics(level,calcite.game.MovementShapeCatalog.builtin(),bounds.minY(),bounds.maxY()),
                            storage.coupledDropStorage(),ids::take,java.util.UUID::randomUUID);
                    breakItems.bindBodySeeds(storage.coupledDropSeeds(),System::nanoTime);
                    breakTracker=new LiveItemTracker(StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:item"),64);
                }else{itemDifficulty=0;breakLoot=null;breakItems=null;breakTracker=null;}
                if(area==null||survival&&!breaking){digging=null;digOwner=null;}
                else{
                    var mining=calcite.game.Mining.Blocks.builtin();
                    var tool=StockMiningTools.load(snapshot).tool(held);
                    if(toolMining?(tool==null||tool.damagePerBlock()!=1||
                            !mining.correctTool(calcite.world.VanillaWorldRegistries.v26_4_1().blockType(family.sourceState()),tool)):tool!=null)
                        throw new IOException("declared local mining tool outside supported stock facts");
                    digOwner=new calcite.game.PlayerDigging(new calcite.game.PlayerDigging.World(){
                        @Override public calcite.game.PlayerDigging.View player(){
                            var m=actor.snapshot();return new calcite.game.PlayerDigging.View(1,0,m.loaded()&&!m.awaitingTeleport(),
                                    m.position(),m.profile().body().pose(),m.profile().body().scale(),4.5,m.profile().mode(),!breaking,true,0);
                        }
                        @Override public calcite.game.PlayerDigging.Equipment equipment(){
                            return new calcite.game.PlayerDigging.Equipment(true,tool,new calcite.game.Mining.Attributes(){
                                public double efficiency(){return 0;}public double breakSpeed(){return 1;}public double submergedSpeed(){return .2;}
                            },false,actor.snapshot().physics().onGround(),-1,-1,false);
                        }
                        @Override public calcite.game.PlayerDigging.Cell state(int dimension,calcite.game.BlockPos pos){
                            try{
                                if(!allowed(pos))return null;
                                int id=typedState(pos);
                                if(breaking?id!=0&&(toolMining?!family.matchesSource(id):id!=dirt):id!=0&&id!=dirt&&id!=stone)return null;
                                int type=calcite.world.VanillaWorldRegistries.v26_4_1().blockType(id);
                                return new calcite.game.PlayerDigging.Cell(id,type,mining.hardness(type),id==0,false);
                            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        @Override public int maximumY(int dimension){return LocalPlacement.this.maximumY(dimension);}
                        @Override public java.util.OptionalInt hiddenState(calcite.game.PlayerDigging.View view,int dimension,calcite.game.BlockPos pos){
                            try{
                                if(!player.sent(chunk(pos)))return java.util.OptionalInt.empty();
                                int id=typedState(pos);
                                int stock=calcite.world.VanillaWorldRegistries.v26_4_1().blockStates().size();
                                return id>=stock?java.util.OptionalInt.of(stockPhysicsState(pos)):java.util.OptionalInt.empty();
                            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        @Override public boolean spawnProtected(calcite.game.PlayerDigging.View view,calcite.game.BlockPos pos){return !allowed(pos);}
                        @Override public boolean withinBorder(calcite.game.PlayerDigging.View view,calcite.game.BlockPos pos){return LocalPlacement.this.withinBorder(0,pos);}
                        @Override public calcite.game.PlayerDigging.BreakOutcome breakBlock(calcite.game.PlayerDigging.Target target){
                            try{
                                var pos=target.block();int id=typedState(pos);
                                if(breaking&&placed||!allowed(pos)||protectActorSupport(pos)||id!=target.state().state()||
                                        (breaking?(toolMining?!family.matchesSource(id):id!=dirt):id!=stone&&id!=dirt))
                                    return calcite.game.PlayerDigging.BreakOutcome.NOT_BROKEN;
                                if(breaking){
                                    var actor=LocalPlacement.this.actor.snapshot();
                                    if((toolMining?!family.matchesSource(id):id!=dirt)||!target.correctTool()||target.player().instabuild()||
                                            (toolMining?!PlayerSaveFiles.coupledWoodPickaxe(held):held!=null)||
                                            !calcite.game.Mining.blockInReach(pos,actor.position(),actor.profile().body().pose(),
                                                    actor.profile().body().scale(),4.5,1))
                                        return calcite.game.PlayerDigging.BreakOutcome.NOT_BROKEN;
                                    if(collect&&((pos.x()&15)<3||(pos.x()&15)>12||(pos.z()&15)<3||(pos.z()&15)>12||
                                            !chunk(pos).equals(ChunkPos.containing(actor.position().x(),actor.position().z()))))
                                        return calcite.game.PlayerDigging.BreakOutcome.NOT_BROKEN;
                                    commitOrdinaryBreak(pos);
                                }else commit(pos,0);
                                return calcite.game.PlayerDigging.BreakOutcome.BROKEN;
                            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }
                        @Override public void sendUpdate(calcite.game.PlayerDigging.View view,calcite.game.BlockPos pos,int state){sendBlockIn(0,pos);}
                        @Override public void sendAck(calcite.game.PlayerDigging.View view,int sequence){acknowledge(sequence);}
                        @Override public long serverTick(){return gameTicks;}
                        @Override public void broadcastDestruction(calcite.game.PlayerDigging.View view,calcite.game.BlockPos pos,int stage){
                            if(breaking)output.add(calcite.game.PlayDiggingBinding.destruction(view.entity(),pos,stage));
                        }
                        @Override public void levelEvent(calcite.game.PlayerDigging.View view,int kind,calcite.game.BlockPos pos,int data){
                            if(breaking)output.add(calcite.game.PlayDiggingBinding.levelEvent(kind,pos,data,false));
                        }
                    },mining);
                    digging=new calcite.game.PlayDiggingBinding(digOwner);
                }
            }
            @Override public calcite.game.PlayerBlockUse.View player(){
                var current=actor.snapshot();var body=current.profile().body();
                return new calcite.game.PlayerBlockUse.View(0,current.loaded()&&body.alive(),current.position(),body.pose(),
                        body.scale(),4.5,current.profile().mode(),current.awaitingTeleport(),false,false);
            }
            @Override public ScalarItemStacks.Stack held(calcite.game.PlayerBlockUse.Hand hand){return hand==calcite.game.PlayerBlockUse.Hand.MAIN?held:null;}
            @Override public java.util.OptionalInt blockAt(int dimension,calcite.game.BlockPos pos){return level.block(pos);}
            @Override public int minimumY(int dimension){return storage.bounds().minY();}
            @Override public int maximumY(int dimension){return storage.bounds().maxY()-1;}
            @Override public String itemId(ScalarItemStacks.Stack stack){return stack==null?"":calcite.world.StockItemData.name(stack.item());}
            @Override public boolean blockItem(ScalarItemStacks.Stack stack){
                if(stack==null||stack.count()<1||stack.count()>64||!stack.patch().isEmpty())return false;
                String name=itemId(stack);
                return cycle&&picked&&!placedCobble?name.equals(family.item())&&stack.count()==1:
                        name.equals("minecraft:stone")||name.equals("minecraft:dirt");
            }
            @Override public boolean hidden(int dimension,calcite.game.BlockPos pos){return !player.sent(chunk(pos));}
            private boolean allowed(calcite.game.BlockPos pos){
                if(edits>=32||breaking&&placed&&!(cycle&&picked&&!placedCobble)||pos.y()<minimumY(0)||pos.y()>maximumY(0)||!player.sent(chunk(pos))||!withinBorder(0,pos))return false;
                if(site!=null)return !placed&&(site.clicked().equals(pos)||site.target().equals(pos));
                if(!area.contains(chunk(pos))||cycle&&picked&&!dropColumn.equals(chunk(pos)))return false;
                var middle=chunk(pos);
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                    if(!positions.contains(new ChunkPos(middle.x()+dx,middle.z()+dz)))return false;
                return true;
            }
            private boolean protectActorSupport(calcite.game.BlockPos pos){
                var current=actor.snapshot().position();var saved=source.pose().position().orElseThrow();
                return pos.equals(new calcite.game.BlockPos((int)Math.floor(current.x()),(int)current.y()-1,(int)Math.floor(current.z())))
                        ||pos.equals(new calcite.game.BlockPos((int)Math.floor(saved.x()),(int)saved.y()-1,(int)Math.floor(saved.z())));
            }
            private void commit(calcite.game.BlockPos target,int state)throws IOException{
                source.verifyAdmitted(finish);
                calcite.world.LiveChunkEditor.Edit changed;
                if(survival){
                    var images=source.stageSurvivalConsumption(held);
                    var center=chunk(target);var before=DeclaredTerrain.this.held(center);
                    try(var mutation=storage.beginOrdinaryEdit(before,target,state)){
                        try{
                            changed=level.lighting().replace(new calcite.world.BlockPos(target.x(),target.y(),target.z()),state)
                                    .orElseThrow(()->new IOException("coupled ordinary placement produced no live edit"));
                            for(var entry:changed.changes())DeclaredTerrain.this.held(entry.position());
                            storage.stageCoupledSurvival(changed.changes(),images);
                            for(var entry:changed.changes()){
                                var prior=level.full(entry.position()).orElseThrow();
                                level.save(entry.position(),new FreshStockLighting.Full(entry.packet(),prior.ticks(),entry.document()));
                            }
                            storage.completeCoupledSurvival();mutation.complete();
                            var cut=captureSavedPose(epochOwner,source.pose());
                            var saved=source.acceptSurvivalPlacement(new PlacementReceipt(DeclaredTerrain.this,source,finish,cut,images));
                            held=saved.inventory().slots().get(36+saved.selected());
                            output.add(PlayContainerPackets.writeSlot(new PlayContainerPackets.SlotUpdate<>(0,edits+1,
                                    (short)(36+saved.selected()),held),ScalarItemStacks.builtin().stockMapCodec()));
                        }catch(IOException|RuntimeException failure){failed=true;throw storage.failedLiveEdit(failure);}
                    }
                }else{
                    changed=replaceOrdinary(target,state);
                    var next=captureSavedPose(epochOwner,source.pose());
                    source.acceptOrdinaryPlacement(new PlacementReceipt(DeclaredTerrain.this,source,finish,next,null));
                }
                var publications=new LiveBlockPublications();publications.sink("minecraft:overworld").accept(changed);
                for(var packet:publications.drain())if(player.sent(packet.column()))output.add(packet.body());
                edits++;placed=true;
            }
            private void commitOrdinaryBreak(calcite.game.BlockPos target)throws IOException{
                source.verifyAdmitted(finish);
                var images=toolMining?source.stageSurvivalStoneBreak():source.stageSurvivalDirtBreak();
                boolean brokeTool=toolMining&&PlayerSaveFiles.coupledWoodPickaxeLastUse(held);
                var mined=toolMining?storage.coupledHarvestMine(source.player(),brokeTool,family):storage.coupledMined(source.player());
                int block=typedState(target);
                if(toolMining?!family.matchesSource(block):block!=dirt)throw new IOException("actual harvest state changed");
                String lootItem=toolMining?family.item():"minecraft:dirt";
                var drops=breakLoot.drops(block,held,breakRandom,new StockBlockLoot.BlockContext(true,
                        (dx,dy,dz)->level.block(target.offset(dx,dy,dz)),java.util.Optional.empty()));
                if(drops.size()!=1||drops.getFirst().item()!=calcite.world.StockItemData.id(lootItem)
                        ||drops.getFirst().count()!=1||!drops.getFirst().patch().isEmpty())
                    throw new IOException("declared ordinary mining loot not supported");
                var reserved=breakItems.prepareBlockDrops(target,drops,breakRandom).orElseThrow(()->new IOException("declared dirt drop not reserved"));
                var drop=reserved.prepareCoupledInline((int)java.time.Instant.now().getEpochSecond(),family!=null);
                var center=chunk(target);var before=DeclaredTerrain.this.held(center);
                try(var mutation=toolMining?storage.beginStockHarvest(before,target,family):storage.beginOrdinaryEdit(before,target,0)){
                    try{
                        var change=level.lighting().replace(new calcite.world.BlockPos(target.x(),target.y(),target.z()),0)
                                .orElseThrow(()->new IOException("coupled dirt break produced no live edit"));
                        for(var entry:change.changes())DeclaredTerrain.this.held(entry.position());
                        storage.stageCoupledSurvivalBreak(change.changes(),images,drop,mined);
                        for(var entry:change.changes()){
                            var prior=level.full(entry.position()).orElseThrow();
                            level.save(entry.position(),new FreshStockLighting.Full(entry.packet(),prior.ticks(),entry.document()));
                        }
                        storage.completeCoupledSurvivalBreak(drop);mutation.complete();
                        reserved.admitCoupledInline(drop);
                        var cut=captureSavedPose(epochOwner,source.pose());
                        var saved=source.acceptSurvivalPlacement(new PlacementReceipt(DeclaredTerrain.this,source,finish,cut,images));
                        if(toolMining){
                            held=saved.inventory().slots().get(36+saved.selected());
                            if(brokeTool){
                                if(held!=null)throw new IOException("coupled last wooden pickaxe did not retire");
                                output.add(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(1,(byte)47)));
                            }
                            output.add(PlayContainerPackets.writeSlot(new PlayContainerPackets.SlotUpdate<>(0,edits+1,
                                    (short)(36+saved.selected()),held),ScalarItemStacks.builtin().stockMapCodec()));
                        }
                        var publications=new LiveBlockPublications();publications.sink("minecraft:overworld").accept(change);
                        for(var packet:publications.drain())if(player.sent(packet.column()))output.add(packet.body());
                        output.addAll(breakTracker.refresh(breakItems.views(),actor.snapshot().position(),player::sent));
                        dropColumn=center;birthTick=gameTicks;
                        edits++;placed=true;
                    }catch(IOException|RuntimeException failure){failed=true;throw storage.failedLiveEdit(failure);}
                }
            }
            /** Mining advances only at real owner time, not client tick
             * framing or packet count. A delayed accepted STOP retains its
             * acknowledgement until the exact durable action completes. */
            private void advanceDigging(LoginConfigurationSession.VerifiedPlay peer)throws IOException{
                if(!breaking||placed&&(!collect||picked))return;
                long now=System.nanoTime();
                try{
                    while(now-nextGameTick>=0){
                        nextGameTick+=50_000_000L;gameTicks++;
                        if(!placed){
                            digging.tickGameMode();
                            if(placed)break; // publish the actual break ACK before item turns
                        }else if(collect&&!picked){
                            if(gameTicks-birthTick>60)throw new IOException("declared item pickup owner exceeded its bounded turns");
                            tickHarvestPickup();
                            if(picked)break;
                        }else break;
                    }
                }catch(java.io.UncheckedIOException failure){throw failure.getCause();}
                for(byte[] response:output)peer.send(response);output.clear();
                if(placed&&deferredAck>=0){peer.send(calcite.game.PlayDiggingBinding.ack(deferredAck));deferredAck=-1;}
            }
            private void tickHarvestPickup()throws IOException{
                source.verifyAdmitted(finish);
                var views=breakItems.views();
                if(views.size()!=1||!breakItems.loadedColumns().equals(java.util.Set.of(dropColumn)))
                    throw new IOException("declared sole-item pickup owner changed");
                var v=views.getFirst();var pos=v.position();
                // Native move remains within one admitted column; there
                // can be no additional unknown entity sidecar activation.
                if(!ChunkPos.containing(pos.x(),pos.z()).equals(dropColumn)||
                        pos.x()-dropColumn.x()*16<1||pos.x()-dropColumn.x()*16>15||
                        pos.z()-dropColumn.z()*16<1||pos.z()-dropColumn.z()*16>15||
                        Math.abs(v.velocity().x())>.5||Math.abs(v.velocity().z())>.5)
                    throw new IOException("declared item escaped bounded dry column");
                breakItems.tick(List.of(dropColumn),gameTicks,itemDifficulty);
                if(!breakItems.loadedColumns().equals(java.util.Set.of(dropColumn))||breakItems.views().size()!=1)
                    throw new IOException("declared native item turn escaped sole owner");
                var current=actor.snapshot();
                var reserved=breakItems.prepareCoupledHarvestPickup(source.player(),current.position(),current.box().inflate(1,.5,1),
                        (int)java.time.Instant.now().getEpochSecond(),toolMining?family.item():"minecraft:dirt").orElse(null);
                if(reserved==null){
                    output.addAll(breakTracker.refresh(breakItems.views(),current.position(),player::sent));
                    return;
                }
                var images=toolMining?source.stageSurvivalHarvestPickup(family):source.stageSurvivalDirtPickup();
                var statistic=toolMining?storage.coupledHarvestItem(source.player(),family,false):storage.coupledPickedDirt(source.player());
                try{
                    storage.publishCoupledPickup(images,reserved.images(),statistic,family);
                    var pickup=reserved.admitAfterDurable(1);
                    var cut=captureSavedPose(epochOwner,source.pose());
                    var saved=source.acceptSurvivalPlacement(new PlacementReceipt(DeclaredTerrain.this,source,finish,cut,images));
                    held=saved.inventory().slots().get(36+saved.selected());
                    var menu=PlayContainerPackets.writeContent(saved.inventory(),ScalarItemStacks.builtin().stockMapCodec());
                    output.addAll(breakTracker.refresh(breakItems,current.position(),player::sent,Map.of(pickup.serial(),List.of(menu))));
                    picked=true;
                }catch(IOException|RuntimeException failure){failed=true;throw failure instanceof IOException io?io:new IOException("declared live pickup failed",failure);}
            }
            private void selectRecoveredCobble(byte[] packet)throws IOException{
                source.verifyAdmitted(finish);
                if(!cycle||!picked||placedCobble||recoveredSelected>=0||!breakItems.views().isEmpty())
                    throw new IOException("declared actor has no recovered cobble selection");
                recoveredSelected=source.selectRecoveredHarvest(finish,packet,actor.snapshot(),family);
                var saved=source.presentation(false);
                held=saved.inventory().slots().get(36+recoveredSelected);
                if(held==null||held.item()!=calcite.world.StockItemData.id(family.item())||held.count()!=1||!held.patch().isEmpty())
                    throw new IOException("recovered cobble selection lost exact stack");
            }
            private void commitRecoveredCobblePlacement(calcite.game.BlockPos target,calcite.game.PlayerBlockUse.Face face)throws IOException{
                source.verifyAdmitted(finish);
                if(!cycle||!picked||placedCobble||recoveredSelected<0||!chunk(target).equals(dropColumn))
                    throw new IOException("declared placement is not the own recovered cobblestone");
                var images=source.stageRecoveredHarvestPlacement(recoveredSelected,family);var used=storage.coupledHarvestItem(source.player(),family,true);
                var center=chunk(target);var before=DeclaredTerrain.this.held(center);
                int state=family.placementState(face);
                try(var mutation=storage.beginRecoveredHarvestPlacement(before,target,family,face)){
                    try{
                        var change=level.lighting().replace(new calcite.world.BlockPos(target.x(),target.y(),target.z()),state)
                                .orElseThrow(()->new IOException("recovered cobblestone produced no live placement"));
                        for(var entry:change.changes())DeclaredTerrain.this.held(entry.position());
                        storage.stageRecoveredCobblePlacement(change.changes(),images,used);
                        for(var entry:change.changes()){
                            var prior=level.full(entry.position()).orElseThrow();
                            level.save(entry.position(),new FreshStockLighting.Full(entry.packet(),prior.ticks(),entry.document()));
                        }
                        storage.completeCoupledSurvival();mutation.complete();
                        var cut=captureSavedPose(epochOwner,source.pose());
                        var saved=source.acceptSurvivalPlacement(new PlacementReceipt(DeclaredTerrain.this,source,finish,cut,images));
                        held=saved.inventory().slots().get(36+saved.selected());
                        if(saved.selected()!=recoveredSelected||held!=null)throw new IOException("recovered cobblestone was not exactly consumed");
                        output.add(PlayContainerPackets.writeSlot(new PlayContainerPackets.SlotUpdate<>(0,edits+1,
                                (short)(36+saved.selected()),held),ScalarItemStacks.builtin().stockMapCodec()));
                        var publications=new LiveBlockPublications();publications.sink("minecraft:overworld").accept(change);
                        for(var packet:publications.drain())if(player.sent(packet.column()))output.add(packet.body());
                        edits++;placedCobble=true;
                    }catch(IOException|RuntimeException failure){failed=true;throw storage.failedLiveEdit(failure);}
                }
            }
            @Override public boolean spawnProtected(int dimension,calcite.game.BlockPos pos){return !allowed(pos)||site!=null&&!site.clicked().equals(pos);}
            @Override public boolean withinBorder(int dimension,calcite.game.BlockPos pos){return border.contains(pos.x()+.5,pos.z()+.5);}
            @Override public Void preparePlacement(calcite.game.PlayerBlockUse.Interaction<ScalarItemStacks.Stack> click){return null;}
            @Override public calcite.game.PlayerBlockUse.BlockResult useWithItem(calcite.game.PlayerBlockUse.Interaction<ScalarItemStacks.Stack> click,
                    Void unused,calcite.game.PlayerBlockUse.Effects<ScalarItemStacks.Stack> effects){
                return calcite.game.PlayerBlockUse.BlockResult.EMPTY;
            }
            @Override public calcite.game.PlayerBlockUse.BlockResult useWithoutItem(calcite.game.PlayerBlockUse.Interaction<ScalarItemStacks.Stack> click,
                    Void unused,calcite.game.PlayerBlockUse.Effects<ScalarItemStacks.Stack> effects){
                return calcite.game.PlayerBlockUse.BlockResult.PASS;
            }
            @Override public boolean useItem(calcite.game.PlayerBlockUse.Interaction<ScalarItemStacks.Stack> click,
                    Void unused,calcite.game.PlayerBlockUse.Effects<ScalarItemStacks.Stack> effects){
                try{
                    var hit=click.hit();var target=hit.face().neighbor(hit.pos());
                    if(!allowed(hit.pos())||!allowed(target)||site!=null&&(!site.clicked().equals(hit.pos())||site.face()!=hit.face()||!site.target().equals(target))
                            ||hit.hand()!=calcite.game.PlayerBlockUse.Hand.MAIN||!blockItem(click.held())||!Objects.equals(click.held(),held)
                            ||player().mode()!=(survival?AuthoritativeMovement.Mode.SURVIVAL:AuthoritativeMovement.Mode.CREATIVE)||!LiveBlockUseIngress.onFace(hit)||!withinBorder(0,target)
                            ||hidden(0,target)||target.y()<minimumY(0)||target.y()>maximumY(0)
                            ||new calcite.game.Aabb(target.x(),target.y(),target.z(),target.x()+1,target.y()+1,target.z()+1).intersects(actor.snapshot().box()))return false;
                    int clicked=typedState(hit.pos());
                    if(clicked!=stone&&clicked!=dirt||typedState(target)!=0)return false;
                    if(cycle&&picked){
                        if(recoveredSelected<0||!itemId(held).equals(family.item()))return false;
                        commitRecoveredCobblePlacement(target,hit.face());
                    }else{
                        int state=itemId(held).equals("minecraft:stone")?stone:dirt;
                        commit(target,state);
                    }
                    return true;
                }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            }
            @Override public void sendBlockIn(int dimension,calcite.game.BlockPos pos){
                if(!player.sent(chunk(pos)))return;
                level.block(pos).ifPresent(state->output.add(calcite.game.PlayDiggingBinding.blockUpdate(pos,state)));
            }
            @Override public void acknowledge(int sequence){ack=sequence;}
            private void receive(byte[] body,LoginConfigurationSession.VerifiedPlay peer)throws IOException{
                source.verifyAdmitted(finish);
                int sequence;
                int id=new PacketReader(body).varInt();boolean dig=calcite.game.PlayDiggingBinding.supports(id);
                if(breaking&&(deferredAck>=0||dig&&placed||!dig&&!(cycle&&picked&&!placedCobble&&recoveredSelected>=0)))
                    throw new IOException("declared harvest owner refuses unrelated or pending action");
                if(dig){
                    if(digging==null)throw new IOException("declared site does not grant digging");
                    var packet=PlayBlockActionPackets.readAction(body);sequence=packet.sequence();
                    if(packet.action()<0||packet.action()>calcite.game.PlayerDigging.Action.STOP_DESTROY_BLOCK.ordinal())
                        throw new IOException("declared area refuses nondigging actions");
                }else sequence=PlayBlockUsePackets.read(body).sequence();
                if(sequence<0||sequence<=last)throw new IOException("declared action prediction sequence stale");
                last=sequence;ack=-1;output.clear();
                try{if(dig){digging.receive(body);digging.beginNetworkTick();}else binding.receive(body);}
                catch(java.io.UncheckedIOException failure){throw failure.getCause();}
                if(ack!=sequence)throw new IOException("declared stock action did not own prediction ACK");
                for(byte[] response:output)peer.send(response);output.clear();
                if(breaking&&digOwner.snapshot().delayed()&&!placed)deferredAck=ack;
                else peer.send(calcite.game.PlayDiggingBinding.ack(ack));
            }
        }
        /**
         * Local, explicitly approved verified Survival pose session, on the
         * actual 25 owned FULLs and ordinary movement/collision controller.
         * Narrow horizontal centered, same-column, dry stone/dirt support;
         * no simulation, commands, inventory mutation, item use, custom
         * writes, generation, transfers, general player startup or fallback.
         * On clean framed EOF only, publish the actual accepted actor pose
         * through the early declared player's existing checkpoint source.
         */
        public LoginConfigurationSession.Result serveVerifiedPose(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,
                SavedWorldStart.DeclaredStartup.PoseSource source)throws IOException{
            return serveVerifiedActor(connection,session,snapshot,source,null,null,false,null,null,false,null,false);
        }
        public LoginConfigurationSession.Result serveVerifiedCreativePlacement(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,
                SavedWorldStart.DeclaredStartup.PoseSource source,PlacementSite site)throws IOException{
            return serveVerifiedActor(connection,session,snapshot,source,Objects.requireNonNull(site),null,false,null,null,false,null,false);
        }
        /** Explicit local area approval, a subset of the already owned
         * immutable FULL footprint; no new remote or generic permission. */
        public LoginConfigurationSession.Result serveVerifiedCreativeArea(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,
                SavedWorldStart.DeclaredStartup.PoseSource source,java.util.Set<ChunkPos> approved)throws IOException{
            return serveVerifiedActor(connection,session,snapshot,source,null,java.util.Set.copyOf(approved),false,null,null,false,null,false);
        }
        /** Exact local Survival placement approval; the genuine verified
         * stock actor consumes a plain selected item only after the coupled
         * intent is durable. Digging and every other gameplay action remain
         * outside this owner's admission. */
        public LoginConfigurationSession.Result serveVerifiedSurvivalArea(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,
                SavedWorldStart.DeclaredStartup.PoseSource source,java.util.Set<ChunkPos> approved)throws IOException{
            return serveVerifiedActor(connection,session,snapshot,source,null,java.util.Set.copyOf(approved),true,null,null,false,null,false);
        }
        /** Explicit local verified empty-hand dirt harvest owner.
         * One ordinary break into an existing empty inline entity slot;
         * no pickup, further item simulation or generic survival actions. */
        public LoginConfigurationSession.Result serveVerifiedSurvivalDirtBreak(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,
                SavedWorldStart.DeclaredStartup.PoseSource source,java.util.Set<ChunkPos> approved,
                java.nio.file.Path serverJar,java.util.random.RandomGenerator levelRandom)throws IOException{
            return serveVerifiedActor(connection,session,snapshot,source,null,java.util.Set.copyOf(approved),true,
                    Objects.requireNonNull(serverJar),Objects.requireNonNull(levelRandom),false,null,false);
        }
        /** Explicit single local dirt harvest and subsequent native item
         * turn/pickup, within the same owned interior column. */
        public LoginConfigurationSession.Result serveVerifiedSurvivalDirtPickup(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,
                SavedWorldStart.DeclaredStartup.PoseSource source,java.util.Set<ChunkPos> approved,
                java.nio.file.Path serverJar,java.util.random.RandomGenerator levelRandom)throws IOException{
            return serveVerifiedActor(connection,session,snapshot,source,null,java.util.Set.copyOf(approved),true,
                    Objects.requireNonNull(serverJar),Objects.requireNonNull(levelRandom),true,null,false);
        }
        /** One actual ordinary stone harvest with a plain wooden pickaxe,
         * exact tool wear and cobblestone drop, no further entity gameplay. */
        public LoginConfigurationSession.Result serveVerifiedSurvivalStoneMining(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,
                SavedWorldStart.DeclaredStartup.PoseSource source,java.util.Set<ChunkPos> approved,
                java.nio.file.Path serverJar,java.util.random.RandomGenerator levelRandom)throws IOException{
            return serveVerifiedActor(connection,session,snapshot,source,null,java.util.Set.copyOf(approved),true,
                    Objects.requireNonNull(serverJar),Objects.requireNonNull(levelRandom),false,calcite.world.DeclaredStockHarvest.STONE,false);
        }
        /** Exact local ordinary stone harvest and pickup of its own
         * cobblestone UUID. No arbitrary entity or generic item permission. */
        public LoginConfigurationSession.Result serveVerifiedSurvivalStonePickup(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,
                SavedWorldStart.DeclaredStartup.PoseSource source,java.util.Set<ChunkPos> approved,
                java.nio.file.Path serverJar,java.util.random.RandomGenerator levelRandom)throws IOException{
            return serveVerifiedActor(connection,session,snapshot,source,null,java.util.Set.copyOf(approved),true,
                    Objects.requireNonNull(serverJar),Objects.requireNonNull(levelRandom),true,calcite.world.DeclaredStockHarvest.STONE,false);
        }
        /** Exact local stone→own cobblestone→one ordinary placement cycle.
         * The only selection allowed is the uniquely recovered hotbar stack. */
        public LoginConfigurationSession.Result serveVerifiedSurvivalStoneCycle(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,
                SavedWorldStart.DeclaredStartup.PoseSource source,java.util.Set<ChunkPos> approved,
                java.nio.file.Path serverJar,java.util.random.RandomGenerator levelRandom)throws IOException{
            return serveVerifiedActor(connection,session,snapshot,source,null,java.util.Set.copyOf(approved),true,
                    Objects.requireNonNull(serverJar),Objects.requireNonNull(levelRandom),true,calcite.world.DeclaredStockHarvest.STONE,true);
        }
        /** Explicit finite stock family cycle, default source state only.
         * Native loot/tool/physics and physical owner are shared across families. */
        public LoginConfigurationSession.Result serveVerifiedSurvivalHarvestCycle(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,
                SavedWorldStart.DeclaredStartup.PoseSource source,java.util.Set<ChunkPos> approved,
                java.nio.file.Path serverJar,java.util.random.RandomGenerator levelRandom,calcite.world.DeclaredStockHarvest family)throws IOException{
            return serveVerifiedActor(connection,session,snapshot,source,null,java.util.Set.copyOf(approved),true,
                    Objects.requireNonNull(serverJar),Objects.requireNonNull(levelRandom),true,Objects.requireNonNull(family),true);
        }
        private LoginConfigurationSession.Result serveVerifiedActor(PreparedCohortListener.Connection connection,
                LoginConfigurationSession session,PinnedVanillaRegistrySnapshot snapshot,
                SavedWorldStart.DeclaredStartup.PoseSource source,PlacementSite site,java.util.Set<ChunkPos> area,boolean survival,
                java.nio.file.Path breakJar,java.util.random.RandomGenerator levelRandom,boolean collect,calcite.world.DeclaredStockHarvest family,boolean cycle)throws IOException{
            Objects.requireNonNull(connection);
            try(connection){
                active();source.verify();
                if(!source.usesTerrain(this)||positions.size()!=25||!published||
                        !connection.declaredPreviewLoopback()||!session.matchesDeclaredStockPreview(snapshot))
                    throw new IOException("declared local pose requires its exact verified 25 FULL owner");
                var initial=source.pose();
                var p=initial.position().orElseThrow();var r=initial.rotation().orElseThrow();
                verifyDeparturePose(source,initial);
                var presentation=storage.previewInfo(snapshot);
                boolean creative=!survival&&(site!=null||area!=null);
                if(area!=null&&(area.isEmpty()||!positions.containsAll(area)))throw new IOException("declared Creative approval escaped held footprint");
                var saved=source.presentation(creative);
                var mode=!creative?PlayJoinPackets.GameMode.SURVIVAL:PlayJoinPackets.GameMode.CREATIVE;
                var realm=presentation.realm();int type=snapshot.networkId("minecraft:dimension_type",realm.type()).orElseThrow();
                var difficulty=presentation.metadata().difficulty();
                var spawn=new PlayJoinPackets.SpawnInfo(type,realm.name(),mode,java.util.Optional.empty(),realm.flat(),java.util.Optional.empty(),0,realm.seaLevel());
                var login=new PlayJoinPackets.Login(1,difficulty.hardcore(),List.of(realm.name()),1,1,1,false,true,false,spawn,true,false);
                var prefix=new PlayJoinPackets.Prefix(login,new PlayJoinPackets.DifficultyChange(
                        PlayJoinPackets.Difficulty.valueOf(difficulty.name().toUpperCase(java.util.Locale.ROOT)),difficulty.locked()),
                        PlayJoinPackets.Abilities.of(mode),saved.selected());
                var shapes=calcite.game.MovementShapeCatalog.builtin();
                if(!shapes.pinnedStock())throw new IOException("declared local movement requires pinned stock shapes");
                var bounds=storage.bounds();
                var geometry=new LiveMovementGeometry(level::block,shapes,storage.poseBorder(),bounds.minY(),bounds.maxY());
                var controller=new AuthoritativeMovement(new calcite.game.MovementCollisionWorld(geometry),
                        new calcite.game.Vec3(p.x(),p.y(),p.z()),new AuthoritativeMovement.Angles(r.yaw(),r.pitch()));
                if(creative)controller.profile(new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.CREATIVE,
                        new AuthoritativeMovement.Abilities(false,true,.05f),AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER));
                var motion=new calcite.game.PlayMotionBinding(controller,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
                var commands=new CommandTreePacket.Tree(List.of(new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),java.util.OptionalInt.empty())),0);
                var profileMode=mode;
                return connection.runDeclaredPreview(session,new LoginConfigurationSession.VerifiedSpawnPreparation(){
                    @Override protected LoginConfigurationSession.VerifiedPreparedSpawn prepareVerified(LoginConfigurationSession.VerifiedPreparation proof)throws IOException{
                        if(proof.result().clientBrand().filter(brand->!brand.equals("vanilla")).isPresent())
                            throw new IOException("declared local pose requires stock client");
                        source.bindVerifiedPreparation(proof);
                        return new LoginConfigurationSession.VerifiedPreparedSpawn(){
                            private LoginConfigurationSession.VerifiedFinish finish;
                            private PlayJoinBootstrap.PlayerPosition teleport;
                            private boolean playing;
                            @Override public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.VerifiedFinish actual)throws IOException{
                                if(actual.result().clientBrand().filter(brand->!brand.equals("vanilla")).isPresent())
                                    throw new IOException("declared local pose requires stock client");
                                source.bindVerifiedFinish(actual);finish=actual;
                                controller.beginServerTick();
                                teleport=PlayJoinBootstrap.readPosition(calcite.game.PlayMotionBinding.encodeTeleport(
                                        controller.teleport(controller.snapshot().position(),controller.snapshot().facing())));
                                return new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),empty),
                                        new PlayJoinBootstrap.EntityEvent(1,(byte)24),commands,
                                        new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true),
                                        teleport,new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag(presentation.metadata().name()),java.util.Optional.empty()));
                            }
                            @Override public java.util.Optional<PlayPreChunkJoin> preChunkTail(LoginConfigurationSession.VerifiedFinish actual)throws IOException{
                                source.verifyAdmitted(actual);
                                var profile=actual.result().profile();
                                var self=new PlayPlayerListPacket.Entry(profile.id(),profile.name(),profile.properties(),java.util.Optional.empty(),
                                        profileMode,true,0,java.util.Optional.empty(),0,true);
                                return java.util.Optional.of(new PlayPreChunkJoin(List.of(),self,presentation.border(),presentation.time(),
                                        presentation.spawn(),List.of(),new PlayLevelInfoPackets.TickingState(20,true),0,
                                        new PlayWorldPackets.ChunkCenter(at.x(),at.z()),List.of(),
                                        new PlayLevelInfoPackets.Content(0,0,java.util.Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())));
                            }
                            @Override public java.util.Optional<PlayContainerPackets.ContentUpdate<ScalarItemStacks.Stack>> preChunkStockInventory(
                                    LoginConfigurationSession.VerifiedFinish actual)throws IOException{
                                source.verifyAdmitted(actual);return java.util.Optional.of(saved.inventory());
                            }
                            @Override public void runPlay(LoginConfigurationSession.VerifiedPlay peer)throws IOException{
                                source.verifyAdmitted(peer.finish());
                                if(playing||finish!=peer.finish())throw new IOException("declared local actor already playing or foreign");
                                playing=true;
                                var player=new PlayerChunkView(view,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
                                var expected=new PlayerChunkView.View(at,1);
                                if(!java.util.Set.copyOf(expected.chunks()).equals(java.util.Set.copyOf(positions)))
                                    throw new IOException("declared actual local view differs from held footprint");
                                boolean teleported=false,loaded=false,moved=false,clean=false;
                                var placement=!creative&&!survival?null:new LocalPlacement(site,area,snapshot,source,finish,controller,saved.inventory().slots().get(36+saved.selected()),player,survival,breakJar,levelRandom,collect,family,cycle);
                                level.enter(1,controller.snapshot());
                                try{
                                    level.settleBetweenTicks();player.track(expected,true);
                                    player.sendNext(at,true,batch->{source.verifyAdmitted(finish);for(byte[] packet:batch.packets())peer.send(packet);});
                                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                                    for(int n=0;n<512;n++){
                                        source.verifyAdmitted(finish);
                                        long left=deadline-System.nanoTime();
                                        if(left<=0)throw new IOException("declared local actor budget timed out");
                                        connection.declaredPreviewReadDeadline((int)Math.min(5000,Math.max(1,TimeUnit.NANOSECONDS.toMillis(left))));
                                        byte[] body=peer.receive();
                                        if(body==null){clean=true;break;}
                                        if(placement!=null&&teleported&&loaded&&player.unacknowledged()==0&&positions.stream().allMatch(player::sent))
                                            placement.advanceDigging(peer);
                                        String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,new PacketReader(body).varInt());
                                        if(name.equals("chunk_batch_received")){
                                            if(player.unacknowledged()==0)throw new IOException("unexpected declared local chunk acknowledgement");
                                            player.batchReceived(body);
                                            player.sendNext(at,true,batch->{source.verifyAdmitted(finish);for(byte[] packet:batch.packets())peer.send(packet);});
                                            continue;
                                        }
                                        if(cycle&&placement!=null&&name.equals("set_carried_item")){
                                            if(!teleported||!loaded||player.unacknowledged()!=0||!positions.stream().allMatch(player::sent))
                                                throw new IOException("declared recovered cobble selection before admission");
                                            placement.selectRecoveredCobble(body);continue;
                                        }
                                        if(placement!=null&&(name.equals("use_item_on")||(!survival||breakJar!=null)&&area!=null&&calcite.game.PlayDiggingBinding.supports(new PacketReader(body).varInt()))){
                                            if(!teleported||!loaded||player.unacknowledged()!=0||!positions.stream().allMatch(player::sent))
                                                throw new IOException("declared placement before actual chunk/teleport admission");
                                            placement.receive(body,peer);continue;
                                        }
                                        if(!calcite.game.PlayMotionBinding.supports(new PacketReader(body).varInt()))
                                            throw new IOException("declared local actor refuses non-movement gameplay");
                                        var incoming=PlayMovementPackets.read(body);
                                        if(incoming instanceof PlayMovementPackets.TeleportAccepted ack){
                                            if(teleported||ack.teleportId()!=teleport.teleportId()||ack.x()!=teleport.x()||ack.y()!=teleport.y()
                                                    ||ack.z()!=teleport.z()||ack.yaw()!=teleport.yaw()||ack.pitch()!=teleport.pitch())
                                                throw new IOException("invalid declared local teleport ACK");
                                            var reply=motion.receive(incoming);if(reply.disconnectKey()!=null||reply.snapshot().awaitingTeleport())
                                                throw new IOException("declared local teleport rejected by motion owner");
                                            teleported=true;continue;
                                        }
                                        if(incoming instanceof PlayMovementPackets.PlayerLoaded){motion.receive(incoming);loaded=true;continue;}
                                        if(incoming instanceof PlayMovementPackets.TickEnd){
                                            motion.receive(incoming);var reply=motion.endOwnerTick(loaded);
                                            if(reply.disconnectKey()!=null||reply.correctionPacket()!=null)throw new IOException("declared local actor tick rejected");
                                            motion.beginOwnerTick();continue;
                                        }
                                        if(!teleported||!loaded||player.unacknowledged()!=0||!positions.stream().allMatch(player::sent))
                                            throw new IOException("declared local movement before actual chunk/teleport admission");
                                        var before=controller.snapshot();
                                        double x=before.position().x(),y=before.position().y(),z=before.position().z();
                                        float yaw=before.facing().yaw(),pitch=before.facing().pitch();
                                        if(incoming instanceof PlayMovementPackets.Position move){x=move.x();y=move.y();z=move.z();}
                                        else if(incoming instanceof PlayMovementPackets.PositionRotation move){x=move.x();y=move.y();z=move.z();yaw=move.yaw();pitch=move.pitch();}
                                        else if(incoming instanceof PlayMovementPackets.Rotation turn){yaw=turn.yaw();pitch=turn.pitch();}
                                        if(y!=p.y()||Math.hypot(x-before.position().x(),z-before.position().z())>1.5)
                                            throw new IOException("declared local actor movement escaped bounded horizontal support");
                                        var wanted=new SavedPlayerPosition(java.util.Optional.of(realm.name()),
                                                java.util.Optional.of(new SavedPlayerPosition.Position(x,y,z)),
                                                java.util.Optional.of(new SavedPlayerPosition.Rotation(yaw,pitch)),java.util.Optional.empty());
                                        verifyDeparturePose(source,wanted);
                                        var reply=motion.receive(incoming);
                                        if(reply.disconnectKey()!=null||reply.correctionPacket()!=null||reply.snapshot().awaitingTeleport()
                                                ||!reply.snapshot().position().equals(new calcite.game.Vec3(x,y,z)))
                                            throw new IOException("declared actual motion owner rejected position");
                                        level.moved(1,reply.snapshot());
                                        moved|=!before.position().equals(reply.snapshot().position());
                                    }
                                }finally{level.leave(1);level.settleBetweenTicks();}
                                if(!clean||!teleported||!loaded||!moved||player.unacknowledged()!=0||!positions.stream().allMatch(player::sent)
                                        ||placement!=null&&(!placement.placed||collect&&!placement.picked||cycle&&!placement.placedCobble))
                                    throw new IOException("declared actor did not cleanly drain its accepted movement/placement");
                                var finalPose=poseOf(controller.snapshot());
                                verifyDeparturePose(source,finalPose);
                                source.commitVerifiedDeparture(new PoseDeparture(DeclaredTerrain.this,source,finish,finalPose));
                            }
                            @Override public void close(){}
                        };
                    }
                });
            }
        }
        @Override public void close()throws IOException{
            if(Thread.currentThread()!=owner)throw new IOException("foreign declared terrain owner");
            if(closed)return;closed=true;
            try{view.close();for(var position:positions)level.unholdPregen(position);level.close();}
            finally{
                workers.shutdownNow();
                try{if(!workers.awaitTermination(10,TimeUnit.SECONDS))throw new IOException("declared FULL worker did not retire");}
                catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("declared FULL worker retirement interrupted",interrupted);}
                finally{if(workers.isTerminated())storage.close();}
            }
        }
    }
    public static DeclaredTerrain openDeclaredTerrain(calcite.world.DeclaredBlockStorage storage,ChunkPos at)throws IOException{
        return new DeclaredTerrain(Objects.requireNonNull(storage),at,0);
    }

    /** The fixed local radius is not a player or generation admission. */
    public static DeclaredTerrain openDeclaredTerrain(calcite.world.DeclaredBlockStorage storage,ChunkPos at,int radius)throws IOException{
        return new DeclaredTerrain(Objects.requireNonNull(storage),at,radius);
    }

    /**
     * A separately owned dimension on the world's exclusive generation lease. This type cannot
     * be installed as a PreparedCohortService world, which currently routes all players to one level.
     */
    public static final class Dimension implements AutoCloseable {
        private final TicketedStockWorld world;
        private Dimension(SavedWorldStart save,Spec spec)throws IOException {
            world=new TicketedStockWorld(save,spec,new Timeline(save),true);
        }
        public String name() { return world.spec.dimension(); }
        public SavedChunkViewSource chunks() { return world.level.view(); }
        public TicketedStockSimulation simulation() { return world.simulation(); }
        public void enter(int entity,String dimension,AuthoritativeMovement.Snapshot motion) {
            requireDimension(dimension); world.level.enter(entity,motion);
        }
        public void moved(int entity,String dimension,AuthoritativeMovement.Snapshot motion) {
            requireDimension(dimension); world.level.moved(entity,motion);
        }
        public void leave(int entity) { world.level.leave(entity); }
        public void tick()throws IOException { world.level.settleBetweenTicks(); world.tick(); }
        private void requireDimension(String dimension) {
            if(!name().equals(dimension)) throw new IllegalArgumentException("player belongs to another dimension");
        }
        @Override public void close()throws IOException { world.close(); }
    }

    /** Open Nether or End generation under the existing exclusive world-storage lease. */
    public static Dimension openDimension(SavedWorldStart world,Spec spec)throws IOException {
        Objects.requireNonNull(spec);
        if(spec.dimension().equals("minecraft:overworld"))
            throw new IllegalArgumentException("use the prepared Overworld owner");
        return new Dimension(world,spec);
    }

    @Override public long gameTime() { return simulation == null ? 0 : simulation.gameTime(); }
    @Override public java.util.OptionalLong authoritativeGameTime(){
        check();return simulation==null?java.util.OptionalLong.empty():java.util.OptionalLong.of(simulation.gameTime());
    }
    public String dimension() { check(); return spec.dimension(); }
    @Override public TicketedStockLevel level() { return level; }
    /** Native TrialSpawner.canSpawnInLevel, on the current dimension and
     * current ordinary world rules rather than the startup difficulty. */
    public boolean stockTrialSpawning(){
        check();return timeline.rules!=null&&timeline.rules.flag("spawner_blocks_work")&&
                border.spawning(timeline.rules.flag("spawn_mobs"))&&
                border.difficulty(timeline.difficulty).difficulty()!=calcite.wire.PlayJoinPackets.Difficulty.PEACEFUL;
    }

    @Override public java.util.OptionalLong generationSeed(String dimension){
        check();
        return spec.dimension().equals(dimension)?spec.generationSeed():java.util.OptionalLong.empty();
    }
    @Override public java.util.Optional<calcite.wire.PlayJoinPackets.DifficultyChange> difficulty() {
        check();return java.util.Optional.of(timeline.difficulty);
    }
    @Override public java.util.Optional<PluginClock> pluginClock(String dimension){
        border(dimension);return timeline.pluginClock(dimension);
    }
    @Override public Map<String,List<byte[]>> drainPluginClocks(calcite.wire.PinnedVanillaRegistrySnapshot registry)throws IOException{
        check();return timeline.drainPluginClocks(registry);
    }
    @Override public calcite.world.PreparedWorldBorder border(String dimension) {
        check();if(!spec.dimension().equals(dimension))throw new IllegalArgumentException("dimension is not open: "+dimension);
        return border;
    }
    @Override public java.util.Optional<calcite.wire.PlayJoinPackets.DifficultyChange> difficulty(String dimension) {
        return java.util.Optional.of(border(dimension).difficulty(timeline.difficulty));
    }
    @Override public java.util.Optional<DifficultyPolicy> pluginDifficulty(String dimension) {
        border(dimension);return java.util.Optional.of(new DifficultyPolicy(timeline.hardcore,timeline.difficulty.locked()));
    }
    @Override public boolean changeDifficulty(calcite.wire.PlayJoinPackets.Difficulty value) {
        check();return timeline.difficulty(value);
    }
    @Override public java.util.Optional<byte[]> drainDifficultyUpdate(){
        check();return timeline.drainDifficulty().map(p->border.hasDifficulty()?
                calcite.wire.PlayJoinPackets.writeDifficulty(border.difficulty(timeline.difficulty)):p);
    }
    @Override public PreparedCohortService.TicketedWorld.ClockChange changeClock(String name,boolean add,int amount) {
        check();return timeline.change(name,add,amount);
    }
    @Override public java.util.Optional<byte[]> periodicTime(long serverTick)throws IOException {
        check();return PlayWorldAgeSync.packet(serverTick,timeline.gameTime);
    }
    @Override public boolean skipNight(String dimension) {
        check();if(!spec.dimension().equals(dimension))return false;return timeline.skipNight(dimension);
    }
    @Override public boolean pauseClock(String name,boolean paused) {
        check();return timeline.pause(name,paused);
    }
    @Override public boolean rateClock(String name,float rate) {
        check();return timeline.rate(name,rate);
    }
    @Override public Map<String,byte[]> drainClockUpdates(calcite.wire.PinnedVanillaRegistrySnapshot registry)throws IOException {
        check();return timeline.drain(registry,List.of(spec.dimension()));
    }
    @Override public Map<String,List<byte[]>> drainBorderUpdates()throws IOException {
        check();
        var updates=border.drainUpdates();
        return updates.isEmpty()?Map.of():Map.of(spec.dimension(),updates);
    }
    @Override public calcite.wire.PlayLevelInfoPackets.Time time(calcite.wire.PinnedVanillaRegistrySnapshot registry,
            String dimension,calcite.wire.PlayLevelInfoPackets.Time fallback)throws IOException {
        check();return timeline.time(registry,dimension);
    }
    public TicketedStockSimulation simulation() { check(); return simulation; }
    private final WeatherWorkCuts weatherCuts=new WeatherWorkCuts();
    void collectWeatherLoads(RegionLayout.Snapshot layout,int dimension,Map<Long,Long> loads){
        WeatherWorkCuts.collectLoads(layout,dimension,level,simulation,items,loads);
    }
    @Override public void publishWeatherWorkCut(RegionLayout.Snapshot layout,long tick){
        check();
        simulation.publishWeatherWorkCut(weatherCuts.barrier(layout,tick,()->{
            var loads=new java.util.HashMap<Long,Long>();collectWeatherLoads(layout,0,loads);return loads;
        }));
    }
    @Override public void completeResidentHomes(RegionLayout.Snapshot layout){check();if(items!=null)items.residentHomeBarrier(layout,0);}
    @Override public void publishRegionCut(RegionLayout.Snapshot layout){check();publishDimensionRegionCut(layout,0);}
    private void publishDimensionRegionCut(RegionLayout.Snapshot layout,int dimension){
        level.publishRegionCut(layout,dimension);
        simulation.publishWeatherRegionCut(layout,dimension,java.util.concurrent.ForkJoinPool.commonPool());
        if(items!=null)items.publishSpawnRegionCut(layout,dimension);
    }
    @Override public RegionScheduler.Placement regionPlacement() {
        check();return level.regionPlacement(0);
    }
    public java.util.Optional<LiveSimulationHooks> liveHooks() {
        check();return hooks instanceof LiveSimulationHooks live?java.util.Optional.of(live):java.util.Optional.empty();
    }

    @Override public void tick() throws IOException {
        check();boolean normal=spec.runsNormally().getAsBoolean();
        timeline.advance(normal,spec.dueFunctions());
        tickAt(normal);
    }

    @FunctionalInterface private interface EmptyTraderTurn{void tick(boolean normal)throws IOException;}
    private EmptyTraderTurn emptyTraderTurn;
    @FunctionalInterface private interface EmptyRaidTurn{void tick(boolean runs)throws IOException;}
    private EmptyRaidTurn emptyRaidTurn;

    private void tickAt(boolean normal)throws IOException {
        if(items!=null)items.finishRankedFullRetirement();
        if(normal)border.tick();
        // Native scheduled callbacks consume the held cut before aging or
        // admitting tickets; newly available work is acknowledged afterwards.
        var turn=simulation.prepareBeforeTickets(normal,timeline.gameTime);
        simulation.drainScheduled(turn);
        if(emptyRaidTurn!=null)emptyRaidTurn.tick(normal);
        simulation.advanceChunkPhase(turn,spec.workPerTick());
        if(items!=null)items.finishRankedFullRetirement();
        simulation.runNaturalSpawn(turn,this::runNaturalTurn);
        simulation.runWeather(turn);
        if(emptyTraderTurn!=null)emptyTraderTurn.tick(normal);
        simulation.runOwnerBodies(turn,this::runResidentTurn);
        simulation.runBlockEntities(turn,()->finishResidentTurn(normal));
        simulation.finishTurn(turn);
    }

    java.util.Optional<calcite.game.LocalDifficulty> localDifficulty(calcite.game.BlockPos at){
        check();return captureSpawnDifficulty(border.difficulty(timeline.difficulty).difficulty().ordinal()).apply(at);
    }
    private java.util.function.Function<calcite.game.BlockPos,java.util.Optional<calcite.game.LocalDifficulty>> captureSpawnDifficulty(int difficulty){
        check();if(localMoon==null)return at->java.util.Optional.empty();
        var base=calcite.game.LocalDifficulty.Base.values()[difficulty];
        long day=timeline.overworldClock();float moon=(float)localMoon.getAsDouble();
        return at->{
            check();var column=new calcite.world.ChunkPos(at.x()>>4,at.z()>>4);
            level.peekDifficultyFull(column);
            var inhabited=level.inhabitedTime(column);
            return java.util.Optional.of(calcite.game.LocalDifficulty.at(base,day,inhabited.orElse(0L),inhabited.isPresent()?moon:0F));
        };
    }

    private void runNaturalTurn(java.util.random.RandomGenerator random)throws IOException{
        var batch=level.spawnCandidates();var cut=level.inhabitCut(batch);
        if(items!=null)items.tickOwnedNatural(batch,level.entityTickingColumns(),level.entityListing(),
                timeline.gameTime,border.difficulty(timeline.difficulty).difficulty().ordinal(),random,cut::accept,publishedFullEntityCut(level));
        else for(var at:batch.ordered())cut.accept(at);
        cut.finish();
    }

    private void runResidentTurn()throws IOException{
        if(hooks instanceof LiveSimulationHooks h){
            if(h.world().lids.present())h.world().lids.runEvents(simulation.tickingNow());
            if(h.world().containers.present())h.world().containers.runEvents(simulation.tickingNow());
            h.blocks().notes.runEvents(simulation.tickingNow());
            h.blocks().bells.runEvents(simulation.tickingNow());
            h.stockGatewayEvents(simulation.tickingNow());
        }
        if(items!=null){
            if(items.pendingArrowLand())flushItems();
            items.tickAfterNatural(level.entityTickingColumns(),level.entityListing(),timeline.gameTime,border.difficulty(timeline.difficulty).difficulty().ordinal());
            // A proved projectile-land selector belongs to this owner turn,
            // not the ordinary 600-tick entity checkpoint.
            if(items.pendingArrowLand())flushItems();
        }
    }

    private void finishResidentTurn(boolean normal)throws IOException{
        if(normal&&hooks instanceof LiveSimulationHooks h&&h.world().lids.present())
            h.world().lids.animate(simulation.tickingNow());
        if(items==null)return;
        // Release only after persisting moved, merged or collected items.
        var held=new java.util.HashSet<>(level.fullDemand());
        if(items.hasColumnsOutside(held) || ++itemTicks>=600){
            flushItems();
            itemTicks=0;
            for(var pos:items.loadedColumns())if(!held.contains(pos))items.unload(pos);
        }
        // Native full-visibility entity storage advances separately from
        // body ticking. Only the proven empty physical subset is lent to
        // selector completeness here; normal admissions stay unchanged.
        items.inspectEmptySelectorFull(held);
    }

    private void bindItems(SavedWorldStart save,java.util.function.IntSupplier ids,StockConstructorReservations constructors)throws IOException {
        check();
        if(items!=null)throw new IllegalStateException("item owner already bound");
        var storage=save.stockEntityStorage(spec.dimension());
        var bounds=bounds(spec);
        int min=bounds.minY(),max=bounds.maxY();
        var grazingEdits=hooks instanceof LiveSimulationHooks live?live.world():null;
        var physics=new LiveItemPhysics(level,calcite.game.MovementShapeCatalog.builtin(),min,max,
                grazingEdits,()->timeline.rules==null||timeline.rules.flag("mob_griefing"),
                ()->timeline.rules==null||timeline.rules.flag("mob_drops"));
        physics.bindSlimeCramming(()->timeline.rules==null?24:timeline.rules.value("max_entity_cramming"));
        physics.growthBorder(border::bounds);
        physics.farmlandDraw(simulation::drawFarmlandFall);
        physics.mobFarmlandDraw(simulation::mobFarmlandFall);
        physics.livingHoneyDraws(simulation::drawLivingHoney);
        physics.oreStepDraws(simulation::drawOreStepFace);
        if(hooks instanceof LiveSimulationHooks live){
            physics.residentFluids(live.currents());
            physics.blockImpacts(live.blocks());
            physics.residentSoilPushUp(live::residentSoilPushUp);
            physics.honeySound(live::itemHoneySound);
            physics.rocketHoneySound(live::rocketHoneySound);
            if(live.ordinaryArrowSoundBound())physics.ordinaryArrowSound(live::ordinaryArrowSound);
            if(live.ordinaryArrowLandBound()){
                physics.ordinaryArrowLand(live::prepareOrdinaryArrowLand,live::commitOrdinaryArrowLand);
                physics.ordinaryEntityLand(live::prepareOrdinaryEntityLand);
                physics.ordinaryDamagingProjectileLand(live::prepareOrdinaryDamagingLand);
                physics.nativeGroundPosts(live::postBodyGround);
                physics.nativeResidentDamagePosts(live::postResidentDamage);
                physics.nativeProjectileSplashSound(live::residentIdleAmbient);
                physics.nativeSlimeReceiver(live::stockSlimeReceiver);
                physics.nativeProjectilePosts(live::postProjectileShoot);
                physics.nativeBouncePosts(live::postItemBounce);
            }
        }
        items=new LiveItemEntities(physics,storage,ids,java.util.UUID::randomUUID);
        if(constructors!=null&&hooks instanceof LiveSimulationHooks live){
            items.bindNativeSavedConstructorReservations(constructors);
            live.bindStockTrialDisplay(items);
            live.bindStockTrialTrackedResidents(items);
            // Existing ordinary exclusive vanilla nonrecording factory gate.
            items.bindEmptySelectorFull(level);
            if(level.rankedFullWaves())items.bindRankedFullRetirement(level,this::flushItems);
        }
        if(breedingStatistics!=null)items.bindBreedingStatistics(breedingStatistics);
        items.bindResidentTeams(save.stockScoreboard());
        if(mobTeamConversions!=null)items.bindStockMobTeamConversions(mobTeamConversions,timeline.mobTeamNotices::addAll);
        if(slimeDeathLoot!=null)items.bindStockSlimeDeathLoot(slimeDeathLoot,simulation::drawSlimeOrbPick);
        if(chickenGiftLoot!=null)items.bindStockChickenGiftLoot(chickenGiftLoot);
        if(naturalAudit!=null)items.bindNaturalAudit(naturalAudit);
        if(hooks instanceof LiveSimulationHooks live){
            live.world().bindPassiveFarmShapes(items::passiveFarmShapeChanged);
            live.world().lids.bodyPush(items::pushNativeLid);
            live.blocks().pistonBodyPush(items::pushNativePiston);
            live.blocks().bindFrameSignals(level,items);
            save.stockMapScaling().bindPhysicalFrames(items,spec.dimension());
            items.bindFixedFrameLoadSounds(live::fixedFrameLoadSound);
            items.bindSavedCreakingHomes(live.stockLevelSoundSeeds());
            if(live.stockLevelSoundSeeds()!=null){
                items.bindHeadlessCushionSupport(()->timeline.rules==null||timeline.rules.flag("entity_drops"),live.stockLevelSoundSeeds());
                items.bindResidentIdleAmbient(live::residentIdleAmbient);
                items.bindStockGroundRocketSounds(live.stockLevelSoundSeeds());
                items.bindMooshroomSoundSeeds(live.stockLevelSoundSeeds());
            }
        }
        items.sheepColors(StockSheepColors.stock(),simulation::nextSheepColor);
        items.sunWearRandom(simulation::nextSunWearFloat);
        items.bindOrbRoster(timeline.orbRoster,spec.dimension());
        items.universalAnger(()->timeline.rules!=null&&timeline.rules.flag("universal_anger"));
        items.spawnRules(()->border.spawning(timeline.rules==null||timeline.rules.flag("spawn_mobs")),
                ()->timeline.rules==null||timeline.rules.flag("spawn_monsters"));
        if(hooks instanceof LiveSimulationHooks live){
            live.stations().drops((pos,stacks)->{
                var reserved=items.prepareBlockDrops(pos,stacks,java.util.concurrent.ThreadLocalRandom.current());
                return reserved.isEmpty()?null:reserved.orElseThrow()::commit;
            });
            live.stations().bindNativeBrewingSpills(items);
            live.stations().bindNativeCampfireSpills(items);
        }
        level.onPlayerLeave(items::forgetPlayer);
        itemSave=save;
    }

    /** Only the existing detached stock farm constructor is kept for this PREGEN ticket.
     * It is never installed as a live resident/item owner or ticked. */
    private void bindPrivateManagedFarm(SavedWorldStart save,calcite.world.ManagedRuntimeLease lease)throws IOException{
        check();if(items!=null||!lease.farmPregen())throw new IOException("private farm PREGEN owner unavailable");
        var bounds=bounds(spec);
        var physics=new LiveItemPhysics(level,calcite.game.MovementShapeCatalog.builtin(),bounds.minY(),bounds.maxY(),null,()->false,()->false);
        var detached=new LiveItemEntities(physics,lease.farmStore(),new StockEntityIds(),java.util.UUID::randomUUID);
        detached.spawnRules(()->true,()->false);
        detached.bindNativeSavedConstructorReservations(new StockConstructorReservations(save.stockConstructorSeeds(),System.currentTimeMillis()));
        level.bindGenerationFarm(lease.farmSettings(),detached);
    }

    private void bindPrivateManagedItems(SavedWorldStart save,calcite.world.ManagedRuntimeLease lease)throws IOException{
        check();if(items!=null||!lease.residentMode())throw new IOException("private managed resident owner unavailable");
        var bounds=bounds(spec);
        var physics=new LiveItemPhysics(level,calcite.game.MovementShapeCatalog.builtin(),bounds.minY(),bounds.maxY(),
                null,()->false,()->false);
        if(lease.ordinaryMode()){
            physics.residentFluids(new ManagedResidentFluidReads(level,lease.generator().stockFluidFacts(),bounds.minY(),bounds.maxY()));
            physics.growthBorder(border::bounds);
        }
        var ids=new StockEntityIds();privateManagedIds=ids;
        items=new LiveItemEntities(physics,lease.entityStore(),ids,java.util.UUID::randomUUID);
        // This is existing saved item lifecycle, not natural spawning or an
        // admitted player. Unknown/active resident families were refused by
        // the exact managed physical/journal owner before this binding.
        items.spawnRules(()->false,()->false);
        if(lease.slimeMode()||lease.campfireMode()){
            // Same current exclusive world's constructor seed owner used by
            // the ordinary server. It is separate from generation seeds.
            items.bindNativeSavedConstructorReservations(new StockConstructorReservations(save.stockConstructorSeeds(),System.currentTimeMillis()));
            // An exclusively private world has no sound recipients; the real
            // cube owner still advances its native body draws on every turn.
            if(lease.slimeMode())items.bindResidentIdleAmbient(sound->{});
        }
        privateManagedItems=lease;
    }

    private static calcite.world.SavedChunkFeed.Dimension bounds(Spec spec) {
        if(spec.generation() instanceof StockWorldGeneration stock)
            return new calcite.world.SavedChunkFeed.Dimension(stock.level().minY(),stock.level().height()/16,spec.sky());
        return spec.dimension().equals("minecraft:overworld")
                ?new calcite.world.SavedChunkFeed.Dimension(-64,24,spec.sky())
                :new calcite.world.SavedChunkFeed.Dimension(0,16,spec.sky());
    }
    private void flushItems()throws IOException {
        if(items==null)return;
        if(items.hasEntityCheckpoint())items.collectEntityCheckpoint(itemSave,true);
        boolean[] started={false};
        try{
            if(privateManagedItems!=null&&privateManagedItems.hostileMode())items.requirePrivateManagedRoots();
            items.flushEntityRows((int)(System.currentTimeMillis()/1000),()->started[0]=true);
        }
        catch(IOException|RuntimeException failure){
            if(privateManagedItems!=null){privateManagedItems.fence();throw failure;}
            if(started[0])throw itemSave.fenceStockEntityWrite(failure);
            throw failure;
        }
        // The sensor row is a separate terrain-owned physical receipt.
        // Its refusal is not an uncertain *entity* sidecar write.
        items.publishArrowLands();
    }
    public void flushItemTransfers()throws IOException {
        check();if(items!=null){
            items.finishRankedFullRetirement();
            if(items.pendingTransfers())flushItems();
        }
    }
    /** Replace a fluid-displaceable block only after reserving its ordinary drops. */
    public boolean displaceFluid(calcite.game.BlockPos pos,int state,StockBlockLoot loot) {
        check();
        if(!(hooks instanceof LiveSimulationHooks live)||items==null)return false;
        var world=live.world();
        var before=world.state(pos);
        if(before.isEmpty()||calcite.world.VanillaWorldRegistries.v26_4_1().hasBlockEntity(before.getAsInt()))return false;
        var random=java.util.concurrent.ThreadLocalRandom.current();
        try {
            var drops=loot.drops(before.getAsInt(),null,random,new StockBlockLoot.BlockContext(false,
                    (dx,dy,dz)->world.state(new calcite.game.BlockPos(pos.x()+dx,pos.y()+dy,pos.z()+dz))));
            var reserved=drops.isEmpty()?null:items.prepareBlockDrops(pos,drops,random).orElse(null);
            if(!drops.isEmpty()&&reserved==null)return false;
            if(world.replace(pos,state).isEmpty())return false;
            if(reserved!=null)reserved.commit();
            return true;
        } catch(UnsupportedOperationException unsupported){return false;}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    /** Natural stock leaf decay: ordinary block loot, then native update and fluid restoration. */
    void decayLeaf(calcite.game.BlockPos pos,int before,int replacement,StockBlockLoot loot,
                   java.util.random.RandomGenerator random) {
        removeNaturalBlock(pos,before,replacement,loot,random);
    }

    /** Natural removal with the ordinary stock loot, reserved before the block edit. */
    boolean removeNaturalBlock(calcite.game.BlockPos pos,int before,int replacement,StockBlockLoot loot,
                               java.util.random.RandomGenerator random) {
        return removeNaturalBlock(pos,before,replacement,loot,random,null);
    }
    /** Existing stock natural loot path with optional empty-snow-only post receipt. */
    boolean removeNaturalSnow(calcite.game.BlockPos pos,int before,StockBlockLoot loot,
                              java.util.random.RandomGenerator random,Runnable after){
        if(!LiveThermalMelt.validSnowMelt(before,0))return false;
        return removeNaturalBlock(pos,before,0,loot,random,Objects.requireNonNull(after));
    }
    static boolean commitEmptyNaturalSnow(LivePlayWorld world,calcite.game.BlockPos pos,int before,List<calcite.wire.ScalarItemStacks.Stack> resolved,Runnable after)throws IOException{
        if(!resolved.isEmpty()||!LiveThermalMelt.validSnowMelt(before,0))return false;
        return world.replaceThermalSnow(pos,before,after);
    }
    private boolean removeNaturalBlock(calcite.game.BlockPos pos,int before,int replacement,StockBlockLoot loot,
                               java.util.random.RandomGenerator random,Runnable emptySnowAfter) {
        check();
        if(!(hooks instanceof LiveSimulationHooks live)||items==null)return false;
        var world=live.world();
        if(world.state(pos).orElse(-1)!=before)return false;
        try{
            // Passive banners carry patterns/name in their loot; use the
            // existing single-row removal owner, not a generic BE edit.
            var banner=LiveBannerSupport.handles(before)?world.blockEntity(pos):java.util.Optional.<calcite.wire.NbtCodec.CompoundTag>empty();
            if(LiveBannerSupport.handles(before)&&(replacement!=0||banner.isEmpty()||!world.canMineBanner(pos)))return false;
            var bell=calcite.world.StockBellShape.handles(before)?world.blockEntity(pos):java.util.Optional.<calcite.wire.NbtCodec.CompoundTag>empty();
            if(calcite.world.StockBellShape.handles(before)&&(replacement!=0||bell.isEmpty()||!world.canRemoveBellShape(pos)))return false;
            var drops=loot.drops(before,null,random,new StockBlockLoot.BlockContext(false,
                    (dx,dy,dz)->world.state(new calcite.game.BlockPos(pos.x()+dx,pos.y()+dy,pos.z()+dz)),banner));
            // Only an actually empty admitted ordinary stock loot result can
            // enter this durable post path. Suppression is not proof of empty loot.
            if(emptySnowAfter!=null&&drops.isEmpty())return commitEmptyNaturalSnow(world,pos,before,drops,emptySnowAfter);
            if(timeline.rules!=null&&!timeline.rules.flag("block_drops")){
                for(var stack:drops){random.nextDouble();random.nextDouble();random.nextDouble();}
                drops=List.of();
            }
            var reserved=drops.isEmpty()?null:items.prepareBlockDrops(pos,drops,random).orElse(null);
            if(!drops.isEmpty()&&reserved==null)return false;
            if((banner.isPresent()?world.removeBanner(pos,banner.orElseThrow()):bell.isPresent()?
                    world.removeBellShape(pos,bell.orElseThrow()):world.replace(pos,replacement,3)).isEmpty())return false;
            if(reserved!=null)reserved.commit();
            return true;
        }catch(UnsupportedOperationException unsupported){
            // A stock state without an admitted loot rule must remain in place.
            return false;
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    @Override public void bindStockMobTeamConversions(StockScoreboardCommands board){
        check();if(mobTeamConversions!=null)throw new IllegalStateException("mob team owner already bound");
        mobTeamConversions=Objects.requireNonNull(board);
        if(items!=null)items.bindStockMobTeamConversions(board,timeline.mobTeamNotices::addAll);
    }
    @Override public List<byte[]> drainStockMobTeamChanges(){check();return timeline.drainMobTeamNotices();}
    @Override public void bindStockBreedingStatistics(java.util.function.Consumer<StockBreedingStatistics.Parents> receipt){
        check();
        if(breedingStatistics!=null)throw new IllegalStateException("birth statistics owner already bound");
        breedingStatistics=Objects.requireNonNull(receipt);
        if(items!=null)items.bindBreedingStatistics(breedingStatistics);
    }
    @Override public void arrowVibrationPlayers(java.util.Set<java.util.UUID> online){
        check();if(items!=null)items.arrowFlightPlayers(online);liveHooks().ifPresent(h->h.arrowVibrationSources(items,online));
    }
    private void productionArrowVibrationPlayers(java.util.Set<java.util.UUID> online){
        check();if(items!=null)items.arrowReleasePlayers(online);liveHooks().ifPresent(h->h.productionArrowVibrationSources(items,online));
    }
    @Override public java.util.Optional<LiveItemEntities> liveItems(String dimension){
        check();
        return spec.dimension().equals(dimension)?java.util.Optional.ofNullable(items):java.util.Optional.empty();
    }

    @Override public java.util.OptionalLong selectorItemCount(){
        check();
        if(items==null)return java.util.OptionalLong.empty();
        // The published, currently demanded FULL holder is the existing
        // stock accessibility boundary; don't consult full()/block data
        // here (which may drain pending writes). If its resident rows
        // have not been admitted the item owner refuses the whole count.
        return items.selectorItemCount(publishedFullEntityCut(level));
    }
    @Override public Optional<StorageLensItemCut> storageLensItemCut(boolean first){
        check();return items==null?Optional.empty():items.storageLensItemCut(publishedFullEntityCut(level),first);
    }
    @Override public java.util.OptionalLong selectorPigCount(List<String> tags){
        return selectorLivingCount("minecraft:pig",tags);
    }
    @Override public java.util.OptionalLong selectorLivingCount(String family,List<String> tags){
        check();
        return items==null?java.util.OptionalLong.empty():items.selectorLivingCount(family,publishedFullEntityCut(level),tags);
    }
    @Override public java.util.OptionalLong selectorStockCount(String family,List<String> tags){
        check();
        return items==null?java.util.OptionalLong.empty():items.selectorStockCount(family,publishedFullEntityCut(level),tags);
    }
    @Override public java.util.OptionalLong selectorResidentArea(String dimension,String family,List<String> tags,StockResidentSelectorArea area){
        check();
        if(!spec.dimension().equals(dimension)||items==null)return java.util.OptionalLong.empty();
        return items.selectorResidentArea(family,publishedFullEntityCut(level),tags,area);
    }
    private Optional<List<StockResidentActor>> commandActors(List<StockResidentPick> picked,boolean withData){
        check();return items==null||picked.stream().anyMatch(p->!spec.dimension().equals(p.dimension()))?Optional.empty():
                items.commandActors(picked,publishedFullEntityCut(level),withData);
    }
    private Optional<List<StockResidentPick>> selectorLivingPicks(String family,List<String> tags,StockResidentSelectorArea area,java.util.function.Predicate<java.util.UUID> scoreboard){
        check();return items==null?Optional.empty():items.selectorLivingPicks(spec.dimension(),family,publishedFullEntityCut(level),tags,area,scoreboard);
    }
    private java.util.OptionalLong selectorScoredResident(String family,List<String> tags,StockResidentSelectorArea area,java.util.function.Predicate<java.util.UUID> scoreboard){
        check();return items==null?java.util.OptionalLong.empty():items.selectorScoredResident(family,publishedFullEntityCut(level),tags,area,scoreboard);
    }
    private java.util.OptionalLong selectorProjectileTypes(java.util.Set<String> families,List<String> tags,StockResidentSelectorArea area){return selectorProjectileTypes(families,tags,area,null);}
    private java.util.OptionalLong selectorProjectileTypes(java.util.Set<String> families,List<String> tags,StockResidentSelectorArea area,java.util.function.Predicate<java.util.UUID> scoreboard){
        check();return items==null?java.util.OptionalLong.empty():items.selectorProjectileTypes(families,publishedFullEntityCut(level),tags,area,scoreboard);
    }
    /** Published FULL holders in the current demand cut. Read only:
     * not a generation, storage drain, or resident admission. */
    static java.util.Set<calcite.world.ChunkPos> publishedFullEntityCut(TicketedStockLevel level){
        var accessible=new java.util.HashSet<calcite.world.ChunkPos>();
        for(var pos:level.fullDemand())if(level.entityAccessibleFull(pos))accessible.add(pos);
        return accessible;
    }

    /** Own all dimension frontiers and advance the global time once per server tick. */
    public static final class MultiDimension implements PreparedCohortService.TicketedWorld {
        private final Thread owner=Thread.currentThread();
        private final Timeline timeline;
        private final Map<String,TicketedStockWorld> dimensions=new LinkedHashMap<>();
        private final WeatherWorkCuts weatherCuts=new WeatherWorkCuts();
        private final List<TicketedStockWorld> shutdownOwners;
        private final SavedWorldStart save;
        private final Map<String,ManagedHeadless> managed=new LinkedHashMap<>();
        private volatile List<TicketedStockWorld> managedShutdownOwners=List.of();
        private java.util.function.BiConsumer<String,calcite.game.BlockPos> playerPushUp=(dimension,pos)->{};
        private boolean closed;
        private StockPregenTasks pregen;

        public MultiDimension(SavedWorldStart save,List<Spec> specs)throws IOException {
            this.save=Objects.requireNonNull(save);Objects.requireNonNull(specs);
            var ordered=new ArrayList<>(specs);
            ordered.sort(java.util.Comparator.comparingInt(s->switch(s.dimension()){
                case "minecraft:overworld" -> 0;
                case "minecraft:the_end" -> 1;
                default -> 2;
            }));
            if(ordered.isEmpty()||!ordered.getFirst().dimension().equals("minecraft:overworld")||
                    ordered.stream().map(Spec::dimension).distinct().count()!=ordered.size())
                throw new IllegalArgumentException("dimensions require one Overworld and unique names");
            timeline=new Timeline(save);
            try {
                for(var spec:ordered)dimensions.put(spec.dimension(),new TicketedStockWorld(save,spec,timeline,true));
            }catch(IOException|RuntimeException failure){
                for(var world:dimensions.values())try{world.close();}catch(IOException|RuntimeException close){failure.addSuppressed(close);}
                throw failure;
            }
            shutdownOwners=List.copyOf(dimensions.values());
            // Bulk reuse is allowed only when the whole actual server has
            // no admitted players, including spectators in another realm.
            for(var world:dimensions.values())world.level.bindPregenRoster(this::emptyPregenRoster);
        }

        /** Actual constructed stock owners, projected without running a turn.
         * Only the factory's pre-activation observation uses these immutable values. */
        public record BootProjection(long time,List<String> dimensions,int hookedWorlds){}
        public BootProjection bootProjection(){
            check();return new BootProjection(timeline.gameTime,List.copyOf(dimensions.keySet()),
                    (int)dimensions.values().stream().filter(w->w.hooks instanceof LiveSimulationHooks).count());
        }
        public void finishBootProjection(){
            check();var now=timeline.clockSave.start();
            if(timeline.clocks!=now.clocks()||timeline.gameTime!=now.metadata().time()
                    ||!timeline.start.metadata().difficulty().equals(now.metadata().difficulty()))
                throw new IllegalStateException("stock boot projection changed before activation");
            timeline.start=now;
        }

        /** No player or guest-facing world accessor. The caller already holds
         * the verified private save/journal lease; only its fixed PREGEN demand
         * enters the real ticket and worker owner. */
        /** Private dynamic realm-to-level context, distinct from the static
         * dimension list advertised to ordinary Prepared cohort players. */
        public record ManagedRealmProjection(String dimension,String dimensionType,int dimensionTypeId,
                calcite.world.SavedChunkFeed.Dimension bounds,long generationSeed,long gameTime){}
        public ManagedHeadless.LocalContext bindManagedLocalContext(String dimension,calcite.wire.PinnedVanillaRegistrySnapshot registries)throws IOException{
            check();var owner=managed.get(Objects.requireNonNull(dimension));
            if(owner==null||dimensions.containsKey(dimension))throw new IOException("selected private managed dimension is not owned");
            return owner.bindLocalContext(registries);
        }
        public final class ManagedHeadless implements AutoCloseable{
            private final calcite.world.ManagedRuntimeLease lease;
            private final TicketedStockWorld world;
            private final StockStateNotices localNotices=new StockStateNotices();
            private final StockWeatherCycle localWeather;
            private final StockLevelRandom weatherRandom;
            private boolean ended;
            private LocalContext localContext;
            private ManagedHeadless(calcite.world.ManagedRuntimeLease lease,TicketedStockWorld world,StockWeatherCycle localWeather,StockLevelRandom weatherRandom){this.lease=lease;this.world=world;this.localWeather=localWeather;this.weatherRandom=weatherRandom;}
            public boolean ready(){check();if(ended)throw new IllegalStateException("managed dimension retired");return lease.residentMode()?lease.residentCenters().stream().allMatch(world.level::entitiesTicking):world.level.available(lease.center());}
            public void residentTick()throws IOException{
                check();if(ended||localContext!=null||!lease.residentMode()||!ready())throw new IOException("managed resident holder not ready or reserved for local pose");
                // Reject a future unsupported due callback before advancing
                // the private timeline; earlier valid turns may still drain.
                var due=lease.beforeResidentTurn(world.timeline.gameTime+1);
                if(world.hooks instanceof ManagedScheduledBlocks scheduled)scheduled.prepare(due,world.timeline.gameTime+1);
                else if(!due.isEmpty())throw new IOException("private managed scheduled owner absent");
                // Actual local timeline and native owner bodies, not a
                // fabricated listing or input event. The root remains paused.
                try{
                    world.level.settleBetweenTicks();
                    if(lease.hostileMode()){
                        for(var center:lease.residentCenters()){
                            world.items.activate(center);
                            if(lease.slimeMode()){
                                // Existing cube control requires real resident
                                // absence in the full 3x3 receiver halo. The
                                // exclusive ledger admits a sole physical cube;
                                // activate only actual held FULL empty peers, no
                                // new tickets or entity-level ticking authority.
                                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                                    var at=new calcite.world.ChunkPos(center.x()+dx,center.z()+dz);
                                    if(!world.level.fullResident(at))throw new IOException("private stock cube halo not held");
                                    world.items.activate(at);
                                }
                            }
                        }
                        world.items.requirePrivateManagedRoots();
                    }
                    world.timeline.advance(true,time->{});
                    lease.acceptResidentClock(world.timeline.gameTime,world.timeline.clocks.effective(lease.generator().dimension()),world.timeline.advanceTime());
                    if(localWeather!=null){
                        String dim=lease.generator().dimension();
                        var randomBefore=weatherRandom.snapshot();
                        localWeather.advance(dim,true);
                        if(!randomBefore.equals(weatherRandom.snapshot()))throw new IOException("frozen managed weather consumed level random draws");
                        localWeather.drain(); // private empty audience, no accumulated packets
                    }
                    world.tickAt(true);
                    if(world.hooks instanceof ManagedScheduledBlocks scheduled)scheduled.completedTurn();
                    if(lease.hostileMode())world.items.requirePrivateManagedRoots();
                    lease.acceptResidentBorder(world.border.settings());
                }catch(IOException|RuntimeException failure){
                    // An incomplete owner turn cannot later be presented as
                    // an exact entity/clock checkpoint at shutdown.
                    lease.fence();throw failure;
                }
            }
            private LocalContext bindLocalContext(calcite.wire.PinnedVanillaRegistrySnapshot registries)throws IOException{
                requireLocalQuery();if(localContext!=null||!lease.adoptedOverworld()||!registries.pristineVerifiedExport()||
                        localState().weather().raining()||localState().weatherLevels().rainLevel()!=0f)
                    throw new IOException("private local pose requires current adopted stock Overworld and pristine dimension registry");
                String name=lease.generator().dimension(),type=lease.generator().dimensionType();
                int id=registries.networkId("minecraft:dimension_type",type).orElseThrow(()->new IOException("private managed stock dimension type unavailable"));
                localContext=new LocalContext(new ManagedRealmProjection(name,type,id,bounds(world.spec),lease.generator().seed(),world.gameTime()),registries);return localContext;
            }
            /** Actual selected current level context and pose preparation
             * owner. The static ordinary cohort list stays unchanged; only
             * the explicitly approved direct-local spectator may see this
             * exact held realm. No general player admission or save. */
            public final class LocalContext implements AutoCloseable {
                private final ManagedRealmProjection projection;
                private final calcite.wire.PinnedVanillaRegistrySnapshot registry;
                private final java.util.Set<ChunkPos> columns;
                private LocalPose pose;
                private boolean retired;
                private LocalContext(ManagedRealmProjection projection,calcite.wire.PinnedVanillaRegistrySnapshot registry){this.projection=projection;this.registry=registry;var all=new java.util.LinkedHashSet<ChunkPos>();for(var center:lease.residentCenters())all.addAll(new PlayerChunkView.View(center,1).chunks());columns=java.util.Set.copyOf(all); }
                private void verifyContext()throws IOException{
                    requireLocalQuery();if(retired||localContext!=this||managed.get(projection.dimension())!=ManagedHeadless.this||world.gameTime()!=projection.gameTime())
                        throw new IOException("managed local realm context retired or stale");
                }
                public ManagedRealmProjection projection()throws IOException{verifyContext();return projection;}
                private java.util.Set<ChunkPos> approvedColumns(){return columns;}
                private void positionBounds(calcite.game.Vec3 p,AuthoritativeMovement.Angles r)throws IOException{
                    verifyContext();if(!Double.isFinite(p.x())||!Double.isFinite(p.y())||!Double.isFinite(p.z())||!Float.isFinite(r.yaw())||!Float.isFinite(r.pitch())||Math.abs(r.pitch())>90||
                            Math.abs(p.x())>=29_999_984||Math.abs(p.z())>=29_999_984||p.y()<projection.bounds().minY()||p.y()+1.8>projection.bounds().maxY()||
                            !world.border.bounds().contains(new calcite.game.Aabb(p.x()-.3,p.y(),p.z()-.3,p.x()+.3,p.y()+1.8,p.z()+.3)))
                        throw new IOException("managed local movement outside held bounded realm");
                    var center=ChunkPos.containing(p.x(),p.z());if(!lease.residentCenters().contains(center)||!world.level.entitiesTicking(center))throw new IOException("managed local movement outside explicit resident center");
                    var allowed=approvedColumns();for(int x=(int)Math.floor(p.x()-.3)>>4;x<=(int)Math.floor(p.x()+.3)>>4;x++)for(int z=(int)Math.floor(p.z()-.3)>>4;z<=(int)Math.floor(p.z()+.3)>>4;z++){
                        var at=new ChunkPos(x,z);if(!allowed.contains(at)||!world.level.fullResident(at))throw new IOException("managed spectator body escaped exact held FULL");
                    }
                }
                private Map<ChunkPos,calcite.world.ChunkNbtDocument> held(SavedPlayerPosition saved)throws IOException{
                    verifyContext();if(saved.diagnostic().isPresent()||!saved.dimension().orElse("").equals(projection.dimension())||saved.position().isEmpty()||saved.rotation().isEmpty())
                        throw new IOException("managed pose does not select exact live realm");
                    var p=saved.position().orElseThrow();var r=saved.rotation().orElseThrow();positionBounds(new calcite.game.Vec3(p.x(),p.y(),p.z()),new AuthoritativeMovement.Angles(r.yaw(),r.pitch()));
                    verifyDrySupport(p.x()-.3,p.x()+.3,p.y(),p.z()-.3,p.z()+.3);
                    var held=new LinkedHashMap<ChunkPos,calcite.world.ChunkNbtDocument>();
                    for(var at:approvedColumns()){
                        if(!world.level.fullResident(at))throw new IOException("managed pose native view FULL unavailable");
                        var full=world.level.full(at).orElseThrow(()->new IOException("managed pose FULL disappeared"));
                        held.put(at,Objects.requireNonNull(full.document(),"managed FULL document"));
                    }
                    return held;
                }
                /** An ordinary pose-only actor has no damage, fluid, falling or
                 * action owner. For dry horizontal movement check the entire
                 * swept standing footprint, not just its destination. Geometry
                 * and collision response itself remain the normal stock owner. */
                private void verifyDrySupport(double minX,double maxX,double y,double minZ,double maxZ)throws IOException{
                    if(y!=Math.floor(y)||y<projection.bounds().minY()+1)throw new IOException("managed departure requires ordinary dry supported pose");
                    var names=calcite.world.VanillaWorldRegistries.v26_4_1().blockStates();var properties=calcite.world.ChunkProperties.vanilla26_4_1();
                    int stone=names.decode(new NbtCodec.StringTag("minecraft:stone")),dirt=names.decode(new NbtCodec.StringTag("minecraft:dirt"));
                    for(int x=(int)Math.floor(minX+1e-7);x<=(int)Math.floor(maxX-1e-7);x++)for(int z=(int)Math.floor(minZ+1e-7);z<=(int)Math.floor(maxZ-1e-7);z++){
                        var foot=new calcite.game.BlockPos(x,(int)y,z);var floor=foot.offset(0,-1,0);var head=foot.offset(0,1,0);
                        int support=world.level.block(floor).orElseThrow(()->new IOException("managed pose support not held"));
                        if(support!=stone&&support!=dirt||!properties.air(world.level.block(foot).orElseThrow(()->new IOException("managed pose feet not held")))||
                                !properties.air(world.level.block(head).orElseThrow(()->new IOException("managed pose head not held"))))throw new IOException("managed pose lacks dry passive support and headroom");
                    }
                }
                public LocalPose reservePose(java.util.UUID approved)throws IOException{
                    verifyContext();if(pose!=null)throw new IOException("private managed local pose already reserved");
                    var source=save.captureManagedPlayerSource(lease,approved);
                    try{var cut=lease.capturePoseCut(held(source.pose()));pose=new LocalPose(source,cut);return pose;}
                    catch(IOException|RuntimeException failure){source.close();throw failure;}
                }
                public final class LocalPose implements AutoCloseable {
                    private final SavedWorldStart.ManagedPlayerSource source;
                    private final calcite.world.ManagedRuntimeLease.PoseCut cut;
                    private calcite.wire.LoginConfigurationSession.VerifiedPreparation preparation;
                    private calcite.wire.LoginConfigurationSession.VerifiedFinish finish;
                    private boolean released;
                    private LocalPose(SavedWorldStart.ManagedPlayerSource source,calcite.world.ManagedRuntimeLease.PoseCut cut){this.source=source;this.cut=cut;}
                    public void verify()throws IOException{
                        verifyContext();if(released||pose!=this)throw new IOException("managed local pose retired or foreign");
                        source.verify();lease.verifyPoseCut(cut,held(source.pose()));
                    }
                    public java.util.UUID player(){return source.player();}
                    public SavedPlayerPosition savedPose()throws IOException{verify();return source.pose();}
                    public byte[] unchangedCheckpointCandidate()throws IOException{verify();return source.unchangedCheckpointCandidate();}
                    public void bindVerifiedPreparation(calcite.wire.LoginConfigurationSession.VerifiedPreparation proof)throws IOException{
                        verify();if(proof==null||preparation!=null||!proof.acceptedDirectLoopback()||!player().equals(proof.result().profile().id()))
                            throw new IOException("managed local pose requires exact accepted-loopback verified player");preparation=proof;
                    }
                    public void bindVerifiedFinish(calcite.wire.LoginConfigurationSession.VerifiedFinish proof)throws IOException{
                        verify();if(proof==null||preparation==null||proof.preparation()!=preparation||finish!=null||!player().equals(proof.result().profile().id())||proof.result().forwardedAddress().isPresent())
                            throw new IOException("foreign managed local CONFIG acknowledgement");finish=proof;
                    }
                    /** Exact current verified source for a future actual realm
                     * admission. No entity allocation, permission or save. */
                    public record VerifiedSource(ManagedRealmProjection realm,SavedPlayerPosition pose,SavedWorldStart.ManagedPlayerSource.StockPresentation stock){}
                    private void verifyAdmitted(calcite.wire.LoginConfigurationSession.VerifiedFinish proof)throws IOException{
                        verify();if(proof==null||finish!=proof)throw new IOException("managed local pose has no matching verified CONFIG acknowledgement");
                    }
                    public VerifiedSource verifiedSource(calcite.wire.LoginConfigurationSession.VerifiedFinish proof)throws IOException{
                        verifyAdmitted(proof);
                        return new VerifiedSource(projection,source.pose(),source.presentation());
                    }
                    public final class Departure {
                        private final calcite.wire.LoginConfigurationSession.VerifiedFinish admitted;
                        private final SavedPlayerPosition destination;
                        private boolean taken;
                        private Departure(calcite.wire.LoginConfigurationSession.VerifiedFinish admitted,SavedPlayerPosition destination){this.admitted=admitted;this.destination=destination;}
                        private void verifyOwned(SavedWorldStart.ManagedPlayerSource expected)throws IOException{
                            if(expected!=source)throw new IOException("foreign managed departure source");verifyAdmitted(admitted);lease.verifyPoseCut(cut,held(destination));
                        }
                        public SavedPlayerPosition take(SavedWorldStart.ManagedPlayerSource expected)throws IOException{
                            if(taken)throw new IOException("managed departure already consumed");verifyOwned(expected);taken=true;return destination;
                        }
                        public void verifyForPublish(SavedWorldStart.ManagedPlayerSource expected)throws IOException{
                            if(!taken)throw new IOException("managed departure not consumed");verifyOwned(expected);
                        }
                    }
                    private Departure depart(calcite.wire.LoginConfigurationSession.VerifiedFinish admitted,AuthoritativeMovement.Snapshot actual,boolean ordinary)throws IOException{
                        verifyAdmitted(admitted);if(!actual.loaded()||actual.awaitingTeleport()||actual.profile().mode()!=(ordinary?AuthoritativeMovement.Mode.SURVIVAL:AuthoritativeMovement.Mode.SPECTATOR)||ordinary&&!actual.physics().onGround())
                            throw new IOException("managed departure is not an acknowledged original local mode pose");
                        var p=actual.position();var r=actual.facing();var destination=new SavedPlayerPosition(Optional.of(projection.dimension()),Optional.of(new SavedPlayerPosition.Position(p.x(),p.y(),p.z())),Optional.of(new SavedPlayerPosition.Rotation(r.yaw(),r.pitch())),Optional.empty());
                        lease.verifyPoseCut(cut,held(destination));return new Departure(admitted,destination);
                    }
                    @Override public void close(){
                        if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign managed local pose owner");
                        if(released)return;source.close();released=true;if(pose==this)pose=null;
                    }
                }
                /** A bounded actual authenticated direct-local spectator
                 * joins the selected managed dimension, receives its native
                 * radius-one 25 FULLs and acknowledges them. No movement,
                 * game actions, generation, save or ordinary cohort exposure. */
                public LoginConfigurationSession.Result serveVerifiedPreview(PreparedCohortListener.Connection connection,
                        LoginConfigurationSession session,LocalPose source)throws IOException{return serveVerifiedLocal(connection,session,source,false,false);}
                /** Explicit local opt-in to actual spectator movement within
                 * unchanged preheld resident views and clean pose-only save. */
                public LoginConfigurationSession.Result serveVerifiedMovement(PreparedCohortListener.Connection connection,
                        LoginConfigurationSession session,LocalPose source)throws IOException{return serveVerifiedLocal(connection,session,source,true,false);}
                /** Explicit trusted local ordinary Survival walk. Actual collision,
                 * held inventory, native ticket distance source and clean pose
                 * checkpoint; time and other action/simulation owners remain paused. */
                public LoginConfigurationSession.Result serveVerifiedOrdinaryMovement(PreparedCohortListener.Connection connection,
                        LoginConfigurationSession session,LocalPose source)throws IOException{return serveVerifiedLocal(connection,session,source,true,true);}
                private LoginConfigurationSession.Result serveVerifiedLocal(PreparedCohortListener.Connection connection,
                        LoginConfigurationSession session,LocalPose source,boolean moving,boolean ordinary)throws IOException{
                    Objects.requireNonNull(connection);Objects.requireNonNull(session);
                    try(connection){
                        verifyContext();if(source==null||pose!=source||!connection.declaredPreviewLoopback()||!session.matchesDeclaredStockPreview(registry))
                            throw new IOException("managed preview requires exact private pose and local stock verifier");
                        source.verify();var saved=source.savedPose();var p=saved.position().orElseThrow();var rotation=saved.rotation().orElseThrow();
                        var center=ChunkPos.containing(p.x(),p.z());var expected=new PlayerChunkView.View(center,1);
                        var columns=approvedColumns();if(!held(saved).keySet().equals(columns)||!columns.containsAll(expected.chunks()))throw new IOException("managed preview FULL view differs from physical pose cut");
                        var knownDemand=java.util.Set.copyOf(world.level.fullDemand());
                        var mode=ordinary?PlayJoinPackets.GameMode.SURVIVAL:PlayJoinPackets.GameMode.SPECTATOR;
                        var stock=ordinary?source.source.presentation():null;
                        var difficulty=world.difficulty(projection.dimension()).orElseThrow(()->new IOException("managed preview difficulty missing"));
                        var shapes=calcite.game.MovementShapeCatalog.builtin();if(!shapes.pinnedStock())throw new IOException("managed preview requires stock movement shapes");
                        var geometry=new LiveMovementGeometry(world.level::block,shapes,world.border.bounds(),projection.bounds().minY(),projection.bounds().maxY());
                        var movement=new AuthoritativeMovement(new calcite.game.MovementCollisionWorld(geometry),new calcite.game.Vec3(p.x(),p.y(),p.z()),
                                new AuthoritativeMovement.Angles(rotation.yaw(),rotation.pitch()));
                        if(!ordinary)movement.profile(new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SPECTATOR,
                                new AuthoritativeMovement.Abilities(true,true,.05f),AuthoritativeMovement.Posture.ON_FOOT,new AuthoritativeMovement.Body(AuthoritativeMovement.Body.PLAYER.pose(),AuthoritativeMovement.Body.PLAYER.scale(),AuthoritativeMovement.Body.PLAYER.stepHeight(),true,false,false,false,0,AuthoritativeMovement.Body.PLAYER.gravity(),true)));
                        var motion=new calcite.game.PlayMotionBinding(movement,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
                        var commands=new CommandTreePacket.Tree(List.of(new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),java.util.OptionalInt.empty())),0);
                        return connection.runDeclaredPreview(session,new LoginConfigurationSession.VerifiedSpawnPreparation(){
                            @Override protected LoginConfigurationSession.VerifiedPreparedSpawn prepareVerified(LoginConfigurationSession.VerifiedPreparation proof)throws IOException{
                                if(proof.result().clientBrand().filter(brand->!brand.equals("vanilla")).isPresent())throw new IOException("managed preview requires stock client");
                                source.bindVerifiedPreparation(proof);
                                return new LoginConfigurationSession.VerifiedPreparedSpawn(){
                                    private LoginConfigurationSession.VerifiedFinish finish;
                                    private PlayJoinBootstrap.PlayerPosition teleport;
                                    private int entity;
                                    private boolean playing;
                                    private void valid(LoginConfigurationSession.VerifiedFinish actual)throws IOException{
                                        if(actual==null||finish!=actual||actual.result().clientBrand().filter(brand->!brand.equals("vanilla")).isPresent())
                                            throw new IOException("foreign managed preview CONFIG/player");
                                        source.verifyAdmitted(actual);
                                    }
                                    @Override public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.VerifiedFinish actual)throws IOException{
                                        if(finish!=null||actual.result().clientBrand().filter(brand->!brand.equals("vanilla")).isPresent())throw new IOException("managed preview requires fresh stock CONFIG");
                                        source.bindVerifiedFinish(actual);finish=actual;valid(actual);
                                        if(world.privateManagedIds==null)throw new IOException("managed entity ID owner unavailable");
                                        entity=world.privateManagedIds.getAsInt();
                                        movement.beginServerTick();teleport=PlayJoinBootstrap.readPosition(calcite.game.PlayMotionBinding.encodeTeleport(movement.teleport(movement.snapshot().position(),movement.snapshot().facing())));
                                        var spawn=new PlayJoinPackets.SpawnInfo(projection.dimensionTypeId(),projection.dimension(),mode,Optional.empty(),false,Optional.empty(),0,lease.generator().seaLevel());
                                        var login=new PlayJoinPackets.Login(entity,world.timeline.hardcore,List.of(projection.dimension()),1,1,1,false,true,false,spawn,true,false);
                                        var prefix=new PlayJoinPackets.Prefix(login,difficulty,PlayJoinPackets.Abilities.of(mode),ordinary?stock.selected():0);
                                        return new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),empty),new PlayJoinBootstrap.EntityEvent(entity,(byte)24),commands,
                                                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true),teleport,
                                                new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag(projection.dimension()),Optional.empty()));
                                    }
                                    @Override public Optional<PlayPreChunkJoin> preChunkTail(LoginConfigurationSession.VerifiedFinish actual)throws IOException{
                                        valid(actual);var profile=actual.result().profile();
                                        var self=new PlayPlayerListPacket.Entry(profile.id(),profile.name(),profile.properties(),Optional.empty(),mode,true,0,Optional.empty(),0,true);
                                        var time=world.time(registry,projection.dimension(),new PlayLevelInfoPackets.Time(projection.gameTime(),List.of()));
                                        // The anchor belongs to this private viewer, not the root
                                        // default spawn and never a persistent world spawn change.
                                        var anchor=new PlayLevelInfoPackets.Spawn(new PlayJoinPackets.GlobalPos(projection.dimension(),new calcite.world.BlockPos((int)Math.floor(p.x()),(int)p.y(),(int)Math.floor(p.z()))),rotation.yaw(),rotation.pitch());
                                        return Optional.of(new PlayPreChunkJoin(List.of(),self,world.border.packet(),time,anchor,List.of(),new PlayLevelInfoPackets.TickingState(20,true),0,
                                                new PlayWorldPackets.ChunkCenter(center.x(),center.z()),List.of(),new PlayLevelInfoPackets.Content(0,0,java.util.Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())));
                                    }
                                    @Override public Optional<PlayContainerPackets.ContentUpdate<ScalarItemStacks.Stack>> preChunkStockInventory(LoginConfigurationSession.VerifiedFinish actual)throws IOException{
                                        valid(actual);return ordinary?Optional.of(stock.inventory()):Optional.empty();
                                    }
                                    @Override public void runPlay(LoginConfigurationSession.VerifiedPlay peer)throws IOException{
                                        valid(peer.finish());if(playing||entity<=0||world.level.hasRegisteredPlayers())throw new IOException("managed local preview already active");playing=true;
                                        var actual=world.level.view();var player=new PlayerChunkView(at->columns.contains(at)?actual.ready(at):Optional.empty(),PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
                                        var view=new PlayerChunkView.View[]{expected};boolean loaded=false,teleported=false,clean=false,changed=false;
                                        LocalPose.Departure departure=null;
                                        if(ordinary)world.level.enterPrivateManagedWalk(entity,movement.snapshot());else world.level.enter(entity,movement.snapshot());
                                        try{
                                            world.level.settleBetweenTicks();if(!knownDemand.equals(java.util.Set.copyOf(world.level.fullDemand())))throw new IOException("managed spectator changed physical ticket demand");
                                            player.track(expected,true);
                                            PlayerChunkView.BatchSink sink=batch->{valid(peer.finish());
                                                for(var at:batch.chunks())if(!columns.contains(at)||!view[0].sees(at)||player.sent(at))throw new IOException("managed preview emitted foreign/duplicate FULL");
                                                for(byte[] packet:batch.packets())peer.send(packet);
                                            };
                                            player.sendNext(center,true,sink);
                                            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(moving?20:10);
                                            for(int n=0;n<512&&(moving||!loaded||!teleported||!view[0].chunks().stream().allMatch(player::sent)||player.unacknowledged()!=0);n++){
                                                long left=deadline-System.nanoTime();if(left<=0)throw new IOException("managed preview acknowledgement timed out");
                                                connection.declaredPreviewReadDeadline((int)Math.min(5000,Math.max(1,TimeUnit.NANOSECONDS.toMillis(left))));
                                                byte[] body=peer.receive();if(body==null){if(!moving)throw new IOException("managed preview disconnected before acknowledgement");clean=true;break;}
                                                String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,new PacketReader(body).varInt());
                                                switch(name){
                                                    case "accept_teleportation"->{
                                                        var ack=(PlayMovementPackets.TeleportAccepted)PlayMovementPackets.read(body);
                                                        if(teleported||ack.teleportId()!=teleport.teleportId()||ack.x()!=teleport.x()||ack.y()!=teleport.y()||ack.z()!=teleport.z()||ack.yaw()!=teleport.yaw()||ack.pitch()!=teleport.pitch())throw new IOException("invalid managed spectator teleport ACK");
                                                        var reply=motion.receive(ack);if(reply.disconnectKey()!=null||reply.snapshot().awaitingTeleport())throw new IOException("managed spectator teleport rejected by native movement owner");teleported=true;
                                                    }
                                                    case "player_loaded"->{
                                                        if(loaded||!teleported)throw new IOException("managed spectator load before teleport acknowledgement");
                                                        var reply=motion.receive(PlayMovementPackets.read(body));if(reply.disconnectKey()!=null||!reply.snapshot().loaded())throw new IOException("managed spectator load rejected by native movement owner");loaded=true;
                                                    }
                                                    case "chunk_batch_received"->{
                                                        if(player.unacknowledged()==0)throw new IOException("unexpected managed FULL batch acknowledgement");player.batchReceived(body);player.sendNext(view[0].center(),true,sink);
                                                    }
                                                    case "client_tick_end"->{
                                                        var incoming=PlayMovementPackets.read(body);
                                                        if(moving){motion.receive(incoming);var reply=motion.endOwnerTick(loaded);if(reply.disconnectKey()!=null||reply.correctionPacket()!=null)throw new IOException("managed spectator tick refused by native owner");motion.beginOwnerTick();}
                                                    }
                                                    case "move_player_pos","move_player_pos_rot","move_player_rot","move_player_status_only"->{
                                                        if(!moving)throw new IOException("managed spectator refuses gameplay input");
                                                        if(!loaded||!teleported||player.unacknowledged()!=0||!view[0].chunks().stream().allMatch(player::sent))throw new IOException("managed spectator movement before held FULL/teleport admission");
                                                        var incoming=(PlayMovementPackets.Movement)PlayMovementPackets.read(body);var before=movement.snapshot();var at=before.position();var look=before.facing();
                                                        switch(incoming){
                                                            case PlayMovementPackets.Position packet->at=new calcite.game.Vec3(packet.x(),packet.y(),packet.z());
                                                            case PlayMovementPackets.PositionRotation packet->{at=new calcite.game.Vec3(packet.x(),packet.y(),packet.z());look=new AuthoritativeMovement.Angles(packet.yaw(),packet.pitch());}
                                                            case PlayMovementPackets.Rotation packet->look=new AuthoritativeMovement.Angles(packet.yaw(),packet.pitch());
                                                            case PlayMovementPackets.StatusOnly ignored->{}
                                                        }
                                                        positionBounds(at,look);double dx=at.x()-before.position().x(),dy=at.y()-before.position().y(),dz=at.z()-before.position().z();
                                                        if((incoming.flags()&~3)!=0||dx*dx+dy*dy+dz*dz>(ordinary?2.25:16)||ordinary&&(dy!=0||(incoming.flags()&1)==0))
                                                            throw new IOException("managed movement exceeds exact local packet bounds");
                                                        var reply=motion.receive(incoming);var after=reply.snapshot();
                                                        if(reply.disconnectKey()!=null)throw new IOException("managed movement disconnected by native owner");
                                                        if(ordinary&&reply.correctionPacket()!=null){
                                                            // Send the actual collision owner's correction. No accepted
                                                            // move, ticket change or save until its exact ACK arrives.
                                                            teleport=PlayJoinBootstrap.readPosition(reply.correctionPacket());teleported=false;peer.send(reply.correctionPacket());continue;
                                                        }
                                                        if(reply.correctionPacket()!=null||after.awaitingTeleport()||!after.position().equals(at))throw new IOException("managed local movement refused by native owner");
                                                        positionBounds(after.position(),after.facing());
                                                        if(ordinary)verifyDrySupport(Math.min(before.position().x(),at.x())-.3,Math.max(before.position().x(),at.x())+.3,at.y(),
                                                                Math.min(before.position().z(),at.z())-.3,Math.max(before.position().z(),at.z())+.3);
                                                        world.level.moved(entity,after);
                                                        if(ordinary){world.level.settleBetweenTicks();if(!knownDemand.equals(java.util.Set.copyOf(world.level.fullDemand())))throw new IOException("managed ordinary player changed held FULL demand");}
                                                        changed|=!before.position().equals(after.position())||!before.facing().equals(after.facing());
                                                        var next=ChunkPos.containing(after.position().x(),after.position().z());
                                                        if(!next.equals(view[0].center())){
                                                            var nextView=new PlayerChunkView.View(next,1);if(!columns.containsAll(nextView.chunks()))throw new IOException("managed spectator view escaped exact physical union");
                                                            view[0]=nextView;var delta=player.track(nextView,true);valid(peer.finish());for(byte[] packet:delta.packets())peer.send(packet);player.sendNext(next,true,sink);
                                                        }
                                                    }
                                                    default->throw new IOException("managed spectator refuses gameplay input");
                                                }
                                            }
                                            valid(peer.finish());if(!loaded||!teleported||!view[0].chunks().stream().allMatch(player::sent)||player.unacknowledged()!=0||moving&&!clean)throw new IOException("managed local spectator incomplete clean FULL receipt: loaded="+loaded+", teleport="+teleported+", acknowledged="+player.unacknowledged()+", missing="+view[0].chunks().stream().filter(at->!player.sent(at)).toList()+", clean="+clean);
                                            if(moving&&changed)departure=source.depart(peer.finish(),movement.snapshot(),ordinary);
                                        }finally{player.retire();if(ordinary)world.level.leavePrivateManagedWalk(entity);else{world.level.leave(entity);world.level.settleBetweenTicks();}}
                                        if(world.level.hasRegisteredPlayers()||!knownDemand.equals(java.util.Set.copyOf(world.level.fullDemand())))throw new IOException("managed spectator cleanup changed holder demand");
                                        if(departure!=null)source.source.commitVerifiedDeparture(departure);
                                    }
                                    @Override public void close(){}
                                };
                            }
                        });
                    }finally{if(source!=null&&pose==source)source.close();}
                }
                @Override public void close(){
                    if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign managed local context owner");
                    if(retired)return;if(pose!=null)pose.close();retired=true;if(localContext==this)localContext=null;
                }
            }
            public long seed(){check();if(ended)throw new IllegalStateException("managed dimension retired");return lease.generator().seed();}
            /** Explicit local console read only. The already-authorized
             * exclusive runtime handle is the source; never construct a
             * player, grant guest permissions, or publish a new realm. */
            public record LocalQuery(java.util.OptionalInt result,byte[] packet){
                public LocalQuery{packet=packet.clone();}
                @Override public byte[] packet(){return packet.clone();}
            }
            /** Native state fields of the explicitly held private realm. This does not
             * advertise the realm or install a plugin listener. */
            public record LocalState(long seed,calcite.world.SavedWorldClocks.Clock clock,StockStateNotices.Row state,calcite.world.StockGameRules.Snapshot rules,calcite.world.PreparedOverworldEnvironment.Weather weather,calcite.world.PreparedOverworldEnvironment.Levels weatherLevels){}
            public LocalState localState()throws IOException{
                requireLocalQuery();
                String dim=lease.generator().dimension(),name=world.timeline.defaultClock.get(dim);
                var bank=world.timeline.clocks.overrides().get(dim);
                if(!lease.adoptedOverworld()||bank==null||world.timeline.rules==null)throw new IOException("private adopted world-state owner absent");
                var clock=bank.clocks().stream().filter(c->c.name().equals(name)).findFirst().orElseThrow(()->new IOException("private default clock absent"));
                var rules=world.timeline.rules;
                var weather=localWeather.snapshot();var own=weather.overrides().getOrDefault(dim,weather.shared());
                var row=new StockStateNotices.Row(clock.totalTicks(),(own.raining()?1:0)|(own.thundering()?2:0),world.difficulty(dim).orElseThrow().difficulty().ordinal(),
                        world.border.pvp(rules.flag("pvp")),world.border.spawning(rules.flag("spawn_mobs")),world.timeline.advanceTime()&&!clock.paused());
                return new LocalState(lease.generator().seed(),clock,row,rules.snapshot(),own,localWeather.levels(dim).orElseThrow());
            }
            /** Native host world_state's full typed read from the actual
             * local held realm. Named stock dimension type, not a guest ABI
             * handle; the verified asset supplies the day and moon tracks. */
            public calcite.plugin.StockWorldState localWorldState()throws IOException{
                var held=localState();var clock=held.clock();var row=held.state();
                var env=lease.stockEnvironment();String type=lease.generator().dimensionType();
                // overworld_day_of resolves the authenticated minecraft:day
                // timeline and matching registered clock, never a root clock.
                int dayLength=env.clockTimelines().stream().filter(t->t.name().equals("minecraft:day")&&
                        t.clock().equals(clock.name())&&t.period()!=null).mapToInt(calcite.world.StockClockTimeline::period).findFirst().orElse(0);
                long time=clock.totalTicks();var levels=held.weatherLevels();
                int flags=calcite.plugin.StockWorldState.HAS_CLOCK|calcite.plugin.StockWorldState.HAS_WEATHER|row.weather();
                if(row.timeRunning())flags|=calcite.plugin.StockWorldState.TIME_RUNNING;
                if(world.timeline.hardcore)flags|=calcite.plugin.StockWorldState.HARDCORE;
                if(row.pvp())flags|=calcite.plugin.StockWorldState.PVP;
                if(row.spawning())flags|=calcite.plugin.StockWorldState.SPAWNING;
                return new calcite.plugin.StockWorldState(time,dayLength==0?0:Math.floorDiv(time,dayLength),type,dayLength,
                        env.moonPhase(type,time,levels.rainLevel(),levels.thunderLevel()),row.difficulty(),flags);
            }
            /** Native host world_game_rule returns the local effective PVP
             * and spawn_mobs flags, other enabled minecraft rules read-only
             * from the already verified shared bank. */
            public Optional<String> localGameRule(String rule)throws IOException{
                var held=localState();if(rule==null)return Optional.empty();
                String name=rule.startsWith("minecraft:")?rule.substring(10):rule.startsWith(":")?rule.substring(1):rule;
                var rules=world.timeline.rules;if(!rules.known(name))return Optional.empty();
                return Optional.of(switch(name){case "pvp"->Boolean.toString(held.state().pvp());
                    case "spawn_mobs"->Boolean.toString(held.state().spawning());default->rules.shown(name);});
            }
            public void setLocalTime(int ticks)throws IOException{
                if(localContext!=null)throw new IOException("private local pose owns this cut");
                var before=localState();String dim=lease.generator().dimension();
                var banks=world.timeline.clocks;var next=lease.setOwnTime(before.clock().name(),banks.overrides().get(dim),ticks);
                var overrides=new java.util.HashMap<>(banks.overrides());overrides.put(dim,next);
                world.timeline.clocks=new WorldClockBanks(banks.global(),overrides);
                // Trusted console origin (STATE_CAUSE_COMMAND); TIME only. Native
                // coalescing cancels round trips, and ordinary ticks never enqueue.
                noteLocal(before,1);
            }
            private void noteLocal(LocalState before,int mask)throws IOException{
                String dim=lease.generator().dimension();
                localNotices.changed(Map.of(dim,before.state()),Map.of(dim,localState().state()),0,mask);
            }
            private LocalState beforeLocalOverride()throws IOException{
                if(localContext!=null)throw new IOException("private local pose owns this cut");
                return localState();
            }
            /** Native world_border projection; border mutations do not emit
             * world_state_change fields in the original source. */
            public record LocalBorder(double centerX,double centerZ,double diameter,double target,long remainingTicks){}
            public LocalBorder localBorder()throws IOException{
                requireLocalQuery();if(!lease.adoptedOverworld())throw new IOException("private adopted border owner absent");
                var current=world.border.settings();
                return new LocalBorder(current.x(),current.z(),current.size(),current.target(),current.lerpTime());
            }
            public void setLocalBorderSize(double diameter,int ticks)throws IOException{
                beforeLocalOverride();lease.setOwnBorderSize(world.border.settings(),diameter,ticks);
                world.border.setNativeLocalSize(diameter,ticks);lease.acceptResidentBorder(world.border.settings());
            }
            public void setLocalBorderCenter(double x,double z)throws IOException{
                beforeLocalOverride();lease.setOwnBorderCenter(world.border.settings(),x,z);
                world.border.setCenter(x,z);lease.acceptResidentBorder(world.border.settings());
            }
            public void setLocalPvp(boolean enabled)throws IOException{
                var before=beforeLocalOverride();lease.setOwnPvp(world.border.settings(),enabled);
                world.border.setPvp(enabled);lease.acceptResidentBorder(world.border.settings());noteLocal(before,1<<3);
            }
            public void setLocalSpawning(boolean enabled)throws IOException{
                var before=beforeLocalOverride();lease.setOwnSpawning(world.border.settings(),enabled);
                world.border.setSpawning(false);lease.acceptResidentBorder(world.border.settings());noteLocal(before,1<<4);
            }
            public void setLocalDifficulty(calcite.wire.PlayJoinPackets.Difficulty difficulty)throws IOException{
                var before=beforeLocalOverride();lease.setOwnDifficulty(world.border.settings(),difficulty,world.timeline.hardcore);
                world.border.setDifficulty(difficulty,world.timeline.hardcore,world.timeline.difficulty.locked());
                lease.acceptResidentBorder(world.border.settings());noteLocal(before,1<<2);
            }
            public void setLocalWeather(StockWeatherCommands.Kind kind,int duration)throws IOException{
                var before=beforeLocalOverride();
                if(kind==null||kind==StockWeatherCommands.Kind.THUNDER||duration<=0||before.weather().thundering()||
                        world.timeline.rules.flag("advance_weather"))throw new IOException("private managed weather requires frozen nonthundering owner");
                lease.setOwnFrozenWeather(world.border.settings(),duration,kind==StockWeatherCommands.Kind.RAIN);
                localWeather.pluginWeather(lease.generator().dimension(),kind,duration);
                var accepted=localState().weather();var expected=lease.initialOwnWeather().orElseThrow();
                if(!calcite.world.SavedWorldWeather.pack(accepted).equals(calcite.world.SavedWorldWeather.pack(expected))){
                    lease.fence();throw new IOException("private local weather differs from native frozen owner");
                }
                noteLocal(before,1<<1);
            }
            public List<calcite.plugin.PluginEvent> drainLocalNotices()throws IOException{requireLocalQuery();return localNotices.drain();}
            public LocalQuery query(String command)throws IOException{
                requireLocalQuery();
                if(!java.util.Set.of("seed","difficulty","time query time","time query gametime").contains(command))
                    throw new IOException("private runtime supports native read-only world queries only");
                String dimension=lease.generator().dimension(),type=lease.generator().dimensionType();
                long ownSeed=world.generationSeed(dimension).orElseThrow(()->new IOException("private generation seed absent"));
                var difficulty=world.difficulty(dimension).orElseThrow().difficulty();
                String difficultyName=difficulty.name().toLowerCase(java.util.Locale.ROOT);
                var clockName=save.stockDefaultClock(type);
                var clock=clockName.flatMap(name->world.timeline.clocks.effective(dimension).clocks().stream().filter(c->c.name().equals(name)).findFirst());
                var rootWorld=new StockPlayerCommands.World(save.commandSeed(),difficultyName);
                // Native QueryGameTime is the server's shared age; only
                // QueryTime reads the exact local clock override.
                long gameAge=timeline.gameTime;
                var bytes=StockPlayerCommands.execute(command,List.of(),1,true,4,rootWorld,gameAge,
                        command.startsWith("time query")&&clock.isEmpty()?type:dimension,clock,world).orElseThrow(()->new IOException("native private query declined"));
                if(bytes.size()!=1)throw new IOException("native private query reply differs");
                java.util.OptionalInt result=switch(command){
                    case "seed"->java.util.OptionalInt.of((int)ownSeed);
                    case "difficulty"->java.util.OptionalInt.of(difficulty.ordinal());
                    case "time query time"->clock.isEmpty()?java.util.OptionalInt.empty():java.util.OptionalInt.of((int)(clock.orElseThrow().totalTicks()%Integer.MAX_VALUE));
                    case "time query gametime"->clock.isEmpty()?java.util.OptionalInt.empty():java.util.OptionalInt.of((int)(gameAge%Integer.MAX_VALUE));
                    default->throw new IOException("private runtime query unsupported");
                };
                return new LocalQuery(result,bytes.getFirst());
            }
            /** Actual held own-seed Overworld center classification; not a
             * spawn request, player-admission path or claim of mob eligibility. */
            public boolean slimeChunk()throws IOException{
                requireLocalQuery();
                if(!lease.overworldPregen())throw new IOException("private slime classification requires paused stock Overworld");
                return lease.generator().slimeChunk(lease.center());
            }
            private void requireLocalQuery()throws IOException{
                check();if(ended||!ready()||!save.ownsManagedRuntime(lease))throw new IOException("private managed query owner unavailable");
                lease.verifyQuery();
            }
            @Override public void close()throws IOException{
                // MultiDimension.close revokes the public owner first; this
                // exact internal teardown still owns the generation worker.
                if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign managed dimension owner");
                if(ended)return;if(localContext!=null)localContext.close();ended=true;
                try(lease){
                    try{
                        if(lease.residentMode())for(var center:lease.residentCenters())world.level.releasePrivateManagedResident(center);
                        else world.level.unholdPregen(lease.center());
                    }finally{world.close();}
                }finally{
                    managed.remove(lease.generator().dimension(),this);
                    managedShutdownOwners=managed.values().stream().map(h->h.world).toList();
                }
            }
        }
        public ManagedHeadless openManaged(calcite.world.ManagedRuntimeLease lease)throws IOException{
            check();Objects.requireNonNull(lease);
            String name=lease.generator().dimension();
            if(!save.ownsManagedRuntime(lease)||dimensions.containsKey(name)||!managed.isEmpty()||!emptyPregenRoster())
                throw new IOException("managed runtime requires private unoccupied dimension");
            // Dynamic native Anvil publish_world seeds the live level
            // with its generator's seed and exact dimension identifier,
            // not the global world seed or a wall-clock seed.
            var privateRandom=lease.adoptedOverworld()?new StockLevelRandom(
                    StockLevelRandom.dimensionSeed(lease.generator().seed(),name)):null;
            var localRules=lease.adoptedOverworld()?save.stockGameRules():null;
            var spec=new Spec(lease.generator(),lease.ticks(),owner->lease.adoptedOverworld()?new ManagedScheduledBlocks(owner,lease,privateRandom,localRules):headlessHooks(lease,owner),2,2,lease.ordinaryMode()?2:1,8,()->false,time->{});
            TicketedStockWorld child=null;
            try{
                var privateTimeline=lease.residentMode()?new Timeline(save.stockClockStart()):timeline;
                if(lease.residentMode()&&lease.localClocks().isPresent()){
                    var bank=lease.localClocks().orElseThrow();
                    privateTimeline.clocks=new WorldClockBanks(privateTimeline.clocks.global(),Map.of(name,bank));
                    save.stockDefaultClock(lease.generator().dimensionType()).ifPresent(clock->privateTimeline.defaultClock.put(name,clock));
                }
                if(lease.adoptedOverworld()){
                    privateTimeline.rules=localRules;
                    privateTimeline.gameTime=Math.max(privateTimeline.gameTime,lease.residentTerrainAge());
                    lease.startResidentAge(privateTimeline.gameTime);
                }
                child=new TicketedStockWorld(save,spec,privateTimeline,true,lease);
                if(lease.adoptedOverworld())child.simulation.bindRandomTicks(()->0,privateRandom);
                if(lease.residentMode()){
                    child.bindPrivateManagedItems(save,lease);
                    for(var center:lease.residentCenters())if(!child.level.holdPrivateManagedResident(center))
                        throw new IOException("managed forced resident holder refused");
                }else {
                    if(lease.farmPregen())child.bindPrivateManagedFarm(save,lease);
                    if(!child.level.holdPregen(lease.center()))throw new IOException("managed PREGEN holder refused");
                }
                StockWeatherCycle weather=null;
                if(lease.adoptedOverworld()){
                    var shared=save.stockWeatherStart().shared();var own=lease.initialOwnWeather();
                    // Exact adopted sky owner; root weather/randoms are never
                    // modified. Already frozen by the physical admission gate.
                    weather=new StockWeatherCycle(new SavedWorldStart.StockWeatherStart(shared,own.map(w->Map.of(name,w)).orElseGet(Map::of),java.util.Set.of(name),false),Map.of(name,privateRandom));
                }
                if(weather!=null&&child.hooks instanceof ManagedScheduledBlocks scheduled){
                    final var ownedWeather=weather;
                    scheduled.bindManagedWeather(()->ownedWeather.levels(name).orElseThrow());
                }
                var handle=new ManagedHeadless(lease,child,weather,privateRandom);
                managed.put(name,handle);managedShutdownOwners=List.of(child);
                return handle;
            }catch(IOException|RuntimeException failure){
                if(child!=null)try{child.close();}catch(IOException|RuntimeException close){failure.addSuppressed(close);}
                try{lease.close();}catch(IOException close){failure.addSuppressed(close);}throw failure;
            }
        }
        /** This exact local no-player PREGEN owner cannot mutate scheduled
         * gameplay or invent resident rows. Any such work is an actual error. */
        public static TicketedStockSimulation.Hooks headlessHooks(){return headlessHooks(null,null); }
        private static TicketedStockSimulation.Hooks headlessHooks(calcite.world.ManagedRuntimeLease lease,TicketedStockWorld owner){
            return new TicketedStockSimulation.Hooks(){
                public void block(calcite.game.ScheduledBlockTicks.Owned tick){throw new IllegalStateException("private managed block simulation refused");}
                public void fluid(calcite.game.ScheduledBlockTicks.Owned tick){throw new IllegalStateException("private managed fluid simulation refused");}
                public void save(calcite.game.BlockPos.ChunkPos chunk,SavedChunkTicks.Queues queues,long gameTime)throws IOException{
                    if(lease!=null&&lease.adoptedOverworld()){lease.stageAdoptedQueues(chunk,queues,gameTime);return;}
                    if(lease!=null&&lease.overworldPregen()){lease.verifyPausedQueues(chunk,queues);return;}
                    if(!queues.blocks().isEmpty()||!queues.fluids().isEmpty())throw new IOException("headless managed owner refuses gameplay queues");
                }
                public void beforeUnpack(calcite.game.BlockPos.ChunkPos chunk){
                    if(lease==null||!lease.adoptedOverworld())return;
                    try{lease.adoptedUnpack(chunk,owner.timeline.gameTime);}
                    catch(IOException failure){lease.fence();throw new java.io.UncheckedIOException(failure);}
                }
                public void unavailable(calcite.world.ChunkPos chunk,IOException failure){throw new java.io.UncheckedIOException(failure);}
            };
        }

        private SavedWorldStart.StockWanderingTraderSave ordinaryTrader;
        private boolean ordinaryTraderRoster(){
            return managed.isEmpty()&&(pregen==null||!pregen.pending())&&emptyPregenRoster();
        }
        /** Run the exact independent empty-player custom spawner branch
         * after chunk weather/random work and before the resident turn. */
        public void bindOrdinaryWanderingTrader(SavedWorldStart.StockWanderingTraderSave owner){
            check();var overworld=dimensions.get("minecraft:overworld");
            if(overworld==null||ordinaryTrader!=null||overworld.emptyTraderTurn!=null)
                throw new IllegalStateException("ordinary wandering trader owner already bound");
            ordinaryTrader=Objects.requireNonNull(owner);
            overworld.emptyTraderTurn=normal->{
                if(!ordinaryTraderRoster()){owner.disable();return;}
                var rules=overworld.timeline.rules;
                owner.tickEmpty(normal,overworld.border.spawning(rules.flag("spawn_mobs")),rules.flag("spawn_wandering_traders"));
            };
        }
        public void checkpointOrdinaryWanderingTrader()throws IOException{
            check();
            if(ordinaryTrader==null)return;
            if(!ordinaryTraderRoster())ordinaryTrader.disable();
            ordinaryTrader.checkpoint();
        }

        private final Map<String,SavedWorldStart.StockEmptyRaidSave> ordinaryEmptyRaids=new LinkedHashMap<>();
        /** Native Raids.tick after the scheduled block/fluid cut and
         * before advancing tickets; no live raider/peer is admitted here. */
        public void restoreOrdinaryEmptyRaids()throws IOException{
            check();
            for(var entry:dimensions.entrySet()){
                var dimension=entry.getKey();var world=entry.getValue();
                if(ordinaryEmptyRaids.containsKey(dimension)||world.emptyRaidTurn!=null)
                    throw new IllegalStateException("ordinary empty raids owner already bound");
                var owner=save.prepareOrdinaryEmptyRaids(dimension).orElse(null);
                if(owner==null)continue;
                ordinaryEmptyRaids.put(dimension,owner);
                world.emptyRaidTurn=runs->{
                    if(!ordinaryTraderRoster()){owner.disable();return;}
                    owner.tick(runs);
                };
            }
        }
        public void checkpointOrdinaryEmptyRaids()throws IOException{
            check();
            if(ordinaryEmptyRaids.isEmpty())return;
            boolean eligible=ordinaryTraderRoster();
            for(var owner:ordinaryEmptyRaids.values()){
                if(!eligible)owner.disable();
                owner.checkpoint();
            }
        }

        private boolean ordinaryClosingTicketOrder;
        /** Same ordinary local owner: terminal save ordering only. */
        public void bindOrdinaryClosingTicketOrder(){
            check();ordinaryClosingTicketOrder=true;
        }
        private SavedWorldStart.StockInitialScoreboardSave ordinaryInitialScoreboard;
        public void restoreOrdinaryInitialScoreboard()throws IOException{
            check();if(ordinaryInitialScoreboard!=null)throw new IllegalStateException("initial scoreboard already bound");
            ordinaryInitialScoreboard=save.prepareOrdinaryInitialScoreboard().orElse(null);
        }
        private void retireInitialScoreboardOnUnsupportedRoster(){
            if(ordinaryInitialScoreboard!=null&&!ordinaryTraderRoster())ordinaryInitialScoreboard.disable();
        }
        public void checkpointOrdinaryInitialScoreboard()throws IOException{
            check();if(ordinaryInitialScoreboard==null)return;
            retireInitialScoreboardOnUnsupportedRoster();ordinaryInitialScoreboard.checkpoint();
        }

        private SavedWorldStart.StockPlainBossSave ordinaryPlainBoss;
        public void restoreOrdinaryPlainBossData()throws IOException{
            check();if(ordinaryPlainBoss!=null)throw new IllegalStateException("plaintext boss owner already bound");
            ordinaryPlainBoss=save.prepareOrdinaryPlainBossData().orElse(null);
        }
        private void retirePlainBossOnUnsupportedRoster(){
            if(ordinaryPlainBoss!=null&&!ordinaryTraderRoster())ordinaryPlainBoss.disable();
        }
        public void checkpointOrdinaryPlainBossData()throws IOException{
            check();if(ordinaryPlainBoss==null)return;
            retirePlainBossOnUnsupportedRoster();ordinaryPlainBoss.checkpoint();
        }

        private boolean emptyPregenRoster(){
            if(closed)return false;
            for(var world:dimensions.values())if(!world.closed&&world.level.hasRegisteredPlayers())return false;
            return true;
        }

        @Override public List<PreparedCohortService.DimensionShutdownWait> shutdownWaits(){
            var out=new ArrayList<PreparedCohortService.DimensionShutdownWait>();
            for(var world:shutdownOwners)out.addAll(world.shutdownWaits());
            for(var world:managedShutdownOwners)out.addAll(world.shutdownWaits());
            return List.copyOf(out);
        }
        @Override public TicketedStockLevel level(){return level("minecraft:overworld");}
        /** Only the explicit diagnostic recorder may bind here; full replay remains refused. */
        public void bindStockReadyCapture(ReplayInputTape tape){
            check();
            if((tape.mode()!=ReplayInputTape.Mode.RECORD&&!tape.stockAuditReplay())||!tape.stockViewAudit())
                throw new IllegalArgumentException("not a stock view diagnostic recorder");
            for(var entry:dimensions.entrySet()){
                entry.getValue().level.bindStockReadyAudit(tape,entry.getKey());
                entry.getValue().level.bindStockCompletionAudit();
                entry.getValue().naturalAudit=new StockNaturalAudit(tape,entry.getKey(),entry.getValue().level::naturalAuditHolder);
            }
        }
        public void bindRules(calcite.world.StockGameRules rules){
            check();timeline.rules=java.util.Objects.requireNonNull(rules);
            for(var world:dimensions.values())if(world.hooks instanceof LiveSimulationHooks live){
                live.vineSpread(()->timeline.rules.flag("spread_vines"));
                live.bindStockFluidSourceRules(rules);
            }
        }
        public void bindRandomTicks(Map<String,java.util.random.RandomGenerator> randoms) {
            check();
            for(var entry:dimensions.entrySet())entry.getValue().simulation.bindRandomTicks(
                    ()->timeline.rules==null?3:timeline.rules.value("random_tick_speed"),
                    Objects.requireNonNull(randoms.get(entry.getKey())));
        }
        @Override public calcite.world.StockGameRules stockGameRules(){check();return java.util.Objects.requireNonNull(timeline.rules);}
        @Override public boolean setGameRule(String name,int value){
            check();return timeline.setGameRule(name,value,dimensions.keySet());
        }
        @Override public boolean setClientGameRule(String name,int value){
            check();return timeline.setGameRule(name,value,dimensions.keySet(),true);
        }
        @Override public boolean changeClientDifficulty(calcite.wire.PlayJoinPackets.Difficulty value){
            check();return timeline.clientDifficulty(value);
        }
        @Override public List<StockGameRuleCommands.ClientChange> drainClientRuleUpdates(){
            check();return timeline.drainClientRuleUpdates();
        }
        @Override public TicketedStockLevel level(String dimension){return world(dimension).level;}
        @Override public java.util.OptionalLong generationSeed(String dimension){
            return world(dimension).generationSeed(dimension);
        }
        @Override public calcite.world.PreparedWorldBorder border(String dimension){return world(dimension).border;}
        @Override public Map<String,List<byte[]>> drainBorderUpdates()throws IOException {
            check();
            var packets=new LinkedHashMap<String,List<byte[]>>();
            for(var entry:dimensions.entrySet()){
                var updates=entry.getValue().border.drainUpdates();
                if(!updates.isEmpty())packets.put(entry.getKey(),updates);
            }
            return Map.copyOf(packets);
        }
        @Override public void arrowVibrationPlayers(java.util.Set<java.util.UUID> online){
            check();for(var world:dimensions.values())world.arrowVibrationPlayers(online);
        }
        /** Existing actual stock cohort roster, only for carried vibration
         * source resolution; do not enable a new projectile-flight cut. */
        public void productionArrowVibrationPlayers(java.util.Set<java.util.UUID> online){
            check();for(var world:dimensions.values())world.productionArrowVibrationPlayers(online);
        }
        public java.util.Optional<LiveSimulationHooks> liveHooks(String dimension){return world(dimension).liveHooks();}
        public void restoreSavedTickets(SavedWorldStart save)throws IOException {
            check();
            for(var entry:dimensions.entrySet()){
                var input=save.prepareStockChunkTickets(entry.getKey());
                var loaded=TicketSavedData.stockTickets(input.data());
                var owner=entry.getValue();
                owner.level.restoreTickets(loaded.tickets());
                owner.portalSave=TicketSavedData.portalSave(input,loaded).orElse(null);
                if(loaded.skipped()>0)System.err.println("Skipped "+loaded.skipped()+
                        " unsupported saved chunk ticket entries in "+entry.getKey());
            }
        }
        @Override public List<String> localStockPregen(String command)throws IOException{
            check();if(pregen==null||!managed.isEmpty())return List.of("Local stock pregen unavailable");
            var spawn=save.metadata().spawn().pos();
            return pregen.localAtNanos(command,spawn.x(),spawn.z(),System.nanoTime());
        }
        @Override public boolean stockPregenPending(){check();return pregen!=null&&pregen.pending();}
        public void checkpointNativeStockPregenAutosave()throws IOException{
            check();if(pregen!=null)pregen.autosaveNative(System.nanoTime(),!emptyPregenRoster()||!managed.isEmpty());
        }
        public void restoreStockPregen()throws IOException{restoreStockPregen(false);}
        public void restoreStockPregen(boolean ordinaryNativeCadence)throws IOException{
            check();var source=save.stockPregenSave();
            if(source.isEmpty())return;
            var levels=new LinkedHashMap<String,TicketedStockLevel>();
            dimensions.forEach((name,world)->levels.put(name,world.level));
            pregen=new StockPregenTasks(source.orElseThrow(),levels,System.nanoTime(),ordinaryNativeCadence);
        }
        private StockConstructorReservations constructors;
        private StockEntityIds playerConstructorIds;
        public void bindItems(SavedWorldStart save,java.util.function.IntSupplier ids)throws IOException {
            check();for(var world:dimensions.values())world.bindItems(save,ids,null);
        }
        /** Production-only tick clock receipt: one constructor source across
         * all ordinary dimensions and the admitted player, using the actual
         * shared cohort allocator. Detached fixture/recording keeps legacy. */
        public void bindItems(SavedWorldStart save,java.util.function.IntSupplier ids,long ownerMillis)throws IOException {
            check();if(!(ids instanceof StockEntityIds)||constructors!=null||dimensions.values().stream().anyMatch(w->!(w.hooks instanceof LiveSimulationHooks)))
                throw new IOException("native saved constructor reservations need the live stock cohort owner");
            constructors=new StockConstructorReservations(save.stockConstructorSeeds(),ownerMillis);
            playerConstructorIds=(StockEntityIds)ids;
            for(var world:dimensions.values())world.bindItems(save,ids,constructors);
        }
        @Override public boolean stockPlayerRandomOwner(){
            check();return constructors!=null&&constructors.precise();
        }
        @Override public java.util.OptionalLong stockPlayerRespawnSeed(){
            check();if(constructors==null||playerConstructorIds==null)return java.util.OptionalLong.empty();
            int made=playerConstructorIds.getAsInt();
            return constructors.selected(constructors.reserve(made),made);
        }
        public void handedConstructorMillis(long ownerMillis){check();if(constructors!=null)constructors.handed(ownerMillis);}
        public void bindStockChickenGiftLoot(StockBlockLoot loot){
            check();if(!loot.stockChickenGiftReady())return;
            for(var world:dimensions.values()){
                if(world.chickenGiftLoot!=null)throw new IllegalStateException("chicken gift already bound");
                world.chickenGiftLoot=loot;
                if(world.items!=null)world.items.bindStockChickenGiftLoot(loot);
            }
        }
        public void bindStockSlimeDeathLoot(StockBlockLoot loot){
            check();
            if(!loot.stockSlimeDeathReady())return;
            for(var world:dimensions.values()){
                if(world.slimeDeathLoot!=null)throw new IllegalStateException("slime loot already bound");
                world.slimeDeathLoot=loot;
                if(world.items!=null)world.items.bindStockSlimeDeathLoot(loot,world.simulation::drawSlimeOrbPick);
            }
        }
        public void bindSheepColors(StockCraftingRecipes crafting){
            check();var colors=StockSheepColors.compile(Objects.requireNonNull(crafting));
            for(var world:dimensions.values())world.items.sheepColors(colors,world.simulation::nextSheepColor);
        }
        public void spawnSettings(StockSpawnSettings settings){
            check();for(var world:dimensions.values()){
                world.items.spawnSettings(settings);
                world.level.bindGenerationFarm(settings,world.items);
            }
        }
        /** Route block displacement to the connected players of each dimension. */
        public void bindPlayerPushUp(java.util.function.BiConsumer<String,calcite.game.BlockPos> pushUp) {
            check();playerPushUp=Objects.requireNonNull(pushUp);
        }
        /** Only the existing verified vanilla-only pack selection owns these stock markers. */
        public void bindTimeMarkers(SavedWorldStart save,calcite.world.EnvironmentOracle environment){
            check();
            if(save.dataPacks().enabled().equals(List.of("vanilla"))){
                timeline.timeMarkers=environment.timeMarkers();
                timeline.clockTimelines=environment.clockTimelines();
            }
        }
        /** Only the existing ordinary unchanged vanilla pack owner may bind
         * the authenticated local painting-variant geometry table. */
        public void bindStockPaintings(SavedWorldStart save,calcite.world.EnvironmentOracle environment){
            check();
            if(!save.dataPacks().enabled().equals(List.of("vanilla"))||save.dataPacks().hasWorldChanges())return;
            var sizes=environment.stockPaintingSizes();
            if(sizes.isEmpty())return;
            for(var world:dimensions.values())world.items.bindHeadlessPaintings(sizes);
        }
        public void spawnSky(SavedWorldStart save,calcite.world.EnvironmentOracle environment,StockWeatherCycle weather,
                             StockSpawnSettings biomeWeather){
            check();
            for(var realm:save.realms()){
                var world=dimensions.get(realm.name());
                if(world==null)continue;
                var spawn=save.worldSpawn().pos();
                world.items.spawnArea(pos->world.border.bounds().contains(pos.x()+.5,pos.z()+.5),
                        spawn.dimension().equals(realm.name())?new calcite.game.BlockPos(spawn.pos().x(),spawn.pos().y(),spawn.pos().z()):null);
                java.util.function.LongSupplier clockTicks=()->{
                    var clocks=timeline.clocks.effective(realm.name()).clocks();
                    String clock=realm.type().equals("minecraft:the_end")?"minecraft:the_end":"minecraft:overworld";
                    return clocks.stream().filter(c->c.name().equals(clock)).findFirst().orElseThrow().totalTicks();
                };
                java.util.function.IntSupplier skyDarkening=()->{
                    long ticks=clockTicks.getAsLong();
                    var levels=weather.levels(realm.name()).orElse(null);
                    return environment.skyDarken(realm.type(),ticks,levels==null?0:levels.rainLevel(),
                            levels==null?0:levels.thunderLevel());
                };
                world.items.skyDarkening(skyDarkening);
                if(!save.dataPacks().hasWorldChanges()){
                    world.localMoon=()->environment.moonBrightness(realm.type(),timeline.clocks.effective(realm.name()).clocks()
                            .stream().filter(c->c.name().equals("minecraft:overworld"))
                            .mapToLong(calcite.world.SavedWorldClocks.Clock::totalTicks).findFirst().orElse(0));
                    world.items.spawnDifficulty(world::captureSpawnDifficulty);
                }
                world.items.spawnLight(realm.type(),()->weather.levels(realm.name())
                        .map(levels->(double)levels.thunderLevel()>.9).orElse(false));
                // Rain requires sky light 15, motion-blocking height and local precipitation.
                java.util.function.BooleanSupplier raining=()->weather.levels(realm.name()).map(levels->levels.raining()).orElse(false);
                var rainAt=world.level.stockRainAt(raining,biomeWeather,realm.seaLevel());
                java.util.function.Predicate<calcite.game.BlockPos> rains=pos->rainAt.test(pos,null);
                world.items.residentRain(rains);
                if(!save.dataPacks().hasWorldChanges()){
                    world.level.bindStockPlayerRain(raining,rainAt);
                    world.level.bindStockPlayerFreezeDamage(()->timeline.rules==null||timeline.rules.flag("freeze_damage"));
                }
                // Same live weather and pinned climate facts as resident
                // rain. Never infer rain from a test hook or custom pack.
                if(!save.dataPacks().hasWorldChanges())world.items.nativeSlimeRainFacts(
                        ()->weather.levels(realm.name()).map(levels->levels.raining()).orElse(false),biomeWeather,realm.seaLevel());
                world.items.sunBurning(()->{
                    long ticks=clockTicks.getAsLong();
                    var levels=weather.levels(realm.name()).orElse(null);
                    return environment.monstersBurn(realm.type(),ticks,levels==null?0:levels.rainLevel(),
                            levels==null?0:levels.thunderLevel());
                });
                if(world.hooks instanceof LiveSimulationHooks live) {
                    boolean stockClock=!save.dataPacks().hasWorldChanges();
                    // The verified 26.4.1 stock biome attributes don't override
                    // visual/sun_angle; custom world packs require biome sampling.
                    if(stockClock)live.bindDaylight(skyDarkening,()->{
                        var levels=weather.levels(realm.name()).orElse(null);
                        return environment.sunAngle(realm.type(),clockTicks.getAsLong(),levels==null?0:levels.rainLevel(),
                                levels==null?0:levels.thunderLevel());
                    });
                    if(stockClock)live.bindTurtleEggClock(()->{
                        long ticks=timeline.clocks.effective(realm.name()).clocks().stream().filter(c->c.name().equals("minecraft:overworld"))
                                .mapToLong(calcite.world.SavedWorldClocks.Clock::totalTicks).findFirst().orElse(0);
                        var levels=weather.levels(realm.name()).orElse(null);
                        return environment.turtleEggHatchChance(realm.type(),ticks,levels==null?0:levels.rainLevel(),levels==null?0:levels.thunderLevel());
                    });
                    live.bindEyeblossomClock(()->{
                        var clocks=timeline.clocks.effective(realm.name()).clocks();
                        var clock=clocks.stream().filter(c->c.name().equals("minecraft:overworld")).findFirst();
                        return clock.isEmpty()?0:LiveEyeblossoms.stockIntent(realm.type(),clock.get().totalTicks(),stockClock);
                    });
                    live.bindPrecipitation(biomeWeather,realm.seaLevel(),()->weather.levels(realm.name())
                            .map(calcite.world.PreparedOverworldEnvironment.Levels::raining).orElse(false),
                            ()->timeline.rules==null?1:timeline.rules.value("max_snow_accumulation_height"));
                    if(stockClock)live.stockPrecipitationReads();
                    live.randomEnvironment(rains,skyDarkening,pos->{
                        world.items.pushResidentMobsUp(pos);
                        world.items.pushUp(pos);
                        playerPushUp.accept(realm.name(),pos);
                    });
                    if(stockClock)live.stockFarmlandRain(rainAt);
                }
            }
        }
        @Override public void bindStockMobTeamConversions(StockScoreboardCommands board){
            check();for(var world:dimensions.values())world.bindStockMobTeamConversions(board);
        }
        @Override public List<byte[]> drainStockMobTeamChanges(){check();return timeline.drainMobTeamNotices();}
        @Override public void bindStockBreedingStatistics(java.util.function.Consumer<StockBreedingStatistics.Parents> receipt){
            check();
            for(var world:dimensions.values())world.bindStockBreedingStatistics(receipt);
        }
        @Override public java.util.Optional<LiveItemEntities> liveItems(String dimension){
            check();return world(dimension).liveItems(dimension);
        }
        @Override public Optional<StorageLensItemCut> storageLensItemCut(boolean first){
            check();
            if(!dimensions.keySet().equals(java.util.Set.of("minecraft:overworld","minecraft:the_end","minecraft:the_nether")))return Optional.empty();
            long count=0;calcite.wire.NbtCodec.CompoundTag selected=null;
            for(String name:List.of("minecraft:overworld","minecraft:the_end","minecraft:the_nether")){
                var realm=dimensions.get(name);
                var cut=realm.storageLensItemCut(first&&selected==null).orElse(null);if(cut==null)return Optional.empty();
                count=Math.addExact(count,cut.count());if(selected==null)selected=cut.first();
            }
            return Optional.of(new StorageLensItemCut(count,selected));
        }
        @Override public java.util.OptionalLong selectorItemCount(){
            check();
            long count=0;
            // A non-world-limited plain type=item selector visits all
            // currently owned levels. A partial owner list is not zero.
            for(var realm:dimensions.values()){
                var n=realm.selectorItemCount();
                if(n.isEmpty())return java.util.OptionalLong.empty();
                count=Math.addExact(count,n.getAsLong());
            }
            return java.util.OptionalLong.of(count);
        }
        @Override public java.util.OptionalLong selectorPigCount(List<String> tags){
            return selectorLivingCount("minecraft:pig",tags);
        }
        @Override public java.util.OptionalLong selectorLivingCount(String family,List<String> tags){
            check();
            if(LiveResidentMobs.type(family)==null)return java.util.OptionalLong.empty();
            long count=0;
            for(var realm:dimensions.values()){
                var n=realm.selectorLivingCount(family,tags);
                if(n.isEmpty())return java.util.OptionalLong.empty();
                count=Math.addExact(count,n.getAsLong());
            }
            return java.util.OptionalLong.of(count);
        }
        @Override public java.util.OptionalLong selectorStockCount(String family,List<String> tags){
            check();if(!LiveItemEntities.stockSelectorFamily(family))return java.util.OptionalLong.empty();
            long count=0;
            for(var realm:dimensions.values()){
                var n=realm.selectorStockCount(family,tags);
                if(n.isEmpty())return java.util.OptionalLong.empty();
                count=Math.addExact(count,n.getAsLong());
            }
            return java.util.OptionalLong.of(count);
        }
        @Override public java.util.OptionalLong selectorResidentArea(String dimension,String family,List<String> tags,StockResidentSelectorArea area){
            check();var realm=dimensions.get(dimension);
            return realm==null?java.util.OptionalLong.empty():realm.selectorResidentArea(dimension,family,tags,area);
        }
        public Optional<List<StockResidentActor>> commandActors(List<StockResidentPick> picked,boolean withData){
            check();if(picked.isEmpty())return Optional.of(List.of());
            String first=picked.getFirst().dimension();
            if(picked.stream().allMatch(p->first.equals(p.dimension()))){
                var realm=dimensions.get(first);return realm==null?Optional.empty():realm.commandActors(picked,withData);
            }
            var groups=new LinkedHashMap<String,List<StockResidentPick>>();
            for(var pick:picked)groups.computeIfAbsent(pick.dimension(),ignored->new ArrayList<>()).add(pick);
            var actors=new java.util.HashMap<StockResidentPick,StockResidentActor>();
            for(var group:groups.entrySet()){
                var realm=dimensions.get(group.getKey());if(realm==null)return Optional.empty();
                var batch=realm.commandActors(group.getValue(),withData);if(batch.isEmpty())return Optional.empty();
                for(var actor:batch.orElseThrow())if(actors.put(actor.pick(),actor)!=null)return Optional.empty();
            }
            return Optional.of(picked.stream().map(actors::get).toList());
        }
        public Optional<List<StockResidentPick>> selectorLivingPicks(String dimension,String family,List<String> tags,
                StockResidentSelectorArea area,java.util.function.Predicate<java.util.UUID> scoreboard){
            check();if(area!=null){
                var realm=dimensions.get(dimension);return realm==null?Optional.empty():realm.selectorLivingPicks(family,tags,area,scoreboard);
            }
            if(!dimensions.keySet().equals(java.util.Set.of("minecraft:overworld","minecraft:the_end","minecraft:the_nether")))return Optional.empty();
            var out=new ArrayList<StockResidentPick>();var uuids=new java.util.HashSet<java.util.UUID>();
            // Native Network.all_levels order, not Java spec load order.
            for(String name:List.of("minecraft:overworld","minecraft:the_end","minecraft:the_nether")){
                var picks=dimensions.get(name).selectorLivingPicks(family,tags,null,scoreboard);
                if(picks.isEmpty())return Optional.empty();
                for(var pick:picks.orElseThrow()){if(!uuids.add(pick.uuid()))return Optional.empty();out.add(pick);}
            }
            return Optional.of(List.copyOf(out));
        }
        public java.util.OptionalLong selectorScoredResident(String dimension,String family,List<String> tags,StockResidentSelectorArea area,java.util.function.Predicate<java.util.UUID> scoreboard){
            check();if(area!=null){
                var realm=dimensions.get(dimension);return realm==null?java.util.OptionalLong.empty():realm.selectorScoredResident(family,tags,area,scoreboard);
            }
            long count=0;
            for(var realm:dimensions.values()){
                var n=realm.selectorScoredResident(family,tags,null,scoreboard);if(n.isEmpty())return n;count=Math.addExact(count,n.getAsLong());
            }
            return java.util.OptionalLong.of(count);
        }
        public java.util.OptionalLong selectorProjectileTypes(String dimension,java.util.Set<String> families,List<String> tags,StockResidentSelectorArea area){
            return selectorProjectileTypes(dimension,families,tags,area,null);
        }
        public java.util.OptionalLong selectorProjectileTypes(String dimension,java.util.Set<String> families,List<String> tags,StockResidentSelectorArea area,java.util.function.Predicate<java.util.UUID> scoreboard){
            check();
            if(area!=null){
                var realm=dimensions.get(dimension);
                return realm==null?java.util.OptionalLong.empty():realm.selectorProjectileTypes(families,tags,area,scoreboard);
            }
            long count=0;
            for(var realm:dimensions.values()){
                var n=realm.selectorProjectileTypes(families,tags,null,scoreboard);
                if(n.isEmpty())return n;
                count=Math.addExact(count,n.getAsLong());
            }
            return java.util.OptionalLong.of(count);
        }
        public void flushItemTransfers(String dimension)throws IOException {world(dimension).flushItemTransfers();}
        public void checkpointTickets()throws IOException {
            check();
            for(var world:dimensions.values())if(world.portalSave!=null)
                world.portalSave.checkpoint(world.level.portalTicketTimers());
        }

        /** The existing entity lane has priority over small SavedData files. */
        public boolean hasOrdinaryEntityCheckpointWork(){
            check();for(var world:dimensions.values())if(world.items!=null&&world.items.hasEntityCheckpointWork())return true;
            return false;
        }

        /** Current settled ordinary active-player save can join only the
         * level bank when every other actual world save owner is idle. */
        public boolean ordinaryPlayerMixedIdle()throws IOException{
            check();
            if(!managed.isEmpty()||pregen!=null&&pregen.pending()||queuedEntityWorld!=null||!queuedTerrainWorlds.isEmpty()||
                    !save.ordinaryTerrainSidecarsIdle())return false;
            for(var world:dimensions.values())if(world.portalSave!=null&&world.portalSave.pending(world.level.portalTicketTimers())||
                    world.simulation.periodicTerrainWork(timeline.gameTime)||world.items!=null&&
                    (!world.items.mixedEntityAvailable()||world.items.hasEntityCheckpointWork()))return false;
            return true;
        }

        /** All unselected periodic owners must be demonstrably idle at the
         * same peer-free owner tick. Fixed data and ordinary POI repairs
         * are selected by the saved-data owner; terrain and entity work
         * must lend their exact complete admitted live captures. */
        public boolean ordinaryMixedMetadataIdle()throws IOException{
            return ordinaryMixedMetadataIdle(null);
        }
        public boolean ordinaryMixedMetadataIdle(SavedWorldStart.MixedPlayerRoster roster)throws IOException{
            check();return mixedRosterCurrent(roster)&&ordinaryMixedUnselectedIdle();
        }
        public boolean ordinaryMixedUnselectedIdle()throws IOException{
            check();
            if(!managed.isEmpty()||pregen!=null&&pregen.pending()||
                    queuedEntityWorld!=null||!queuedTerrainWorlds.isEmpty()||
                    !save.ordinaryMixedMapsIdle())return false;
            for(var world:dimensions.values())
                if(world.portalSave!=null&&world.portalSave.pending(world.level.portalTicketTimers()))return false;
            return true;
        }

        private boolean mixedRosterCurrent(SavedWorldStart.MixedPlayerRoster roster){
            check();
            if(roster==null)return emptyPregenRoster();
            if(!roster.current(save))return false;
            var matched=new java.util.HashSet<Integer>();
            for(var world:dimensions.values()){
                if(!world.level.matchesMixedRoster(roster.members(world.spec.dimension()),matched))return false;
            }
            return matched.size()==roster.size();
        }

        /** Complete selected live ordinary entity sources or no mixed
         * admission. A busy late callback/transfer stays on the old path. */
        public static final class MixedEntitySelection{
            private final MultiDimension owner;
            private final List<LiveItemEntities.MixedEntityImages> selected;
            private final SavedWorldStart.MixedPlayerRoster roster;
            private MixedEntitySelection(MultiDimension owner,List<LiveItemEntities.MixedEntityImages> selected,SavedWorldStart.MixedPlayerRoster roster){
                this.owner=owner;this.selected=List.copyOf(selected);this.roster=roster;
            }
            public boolean forRoster(SavedWorldStart.MixedPlayerRoster expected){return roster==expected;}
            public List<LiveItemEntities.MixedEntityImages> images(){return selected;}
            public boolean current(SavedWorldStart save){
                owner.check();if(owner.save!=save||!owner.mixedRosterCurrent(roster)||!owner.managed.isEmpty()||
                        owner.pregen!=null&&owner.pregen.pending()||owner.queuedEntityWorld!=null)return false;
                for(var image:selected)if(!image.current())return false;
                for(var world:owner.dimensions.values())if(world.items!=null){
                    if(!world.items.mixedEntityAvailable())return false;
                    if(world.items.hasEntityCheckpointWork()&&(world.privateManagedItems!=null||world.itemSave!=save||
                            selected.stream().noneMatch(image->image.dimension().equals(world.spec.dimension()))))return false;
                }
                return true;
            }
        }
        public MixedEntitySelection captureOrdinaryMixedEntities()throws IOException{
            return captureOrdinaryMixedEntities(null);
        }
        public MixedEntitySelection captureOrdinaryMixedEntities(SavedWorldStart.MixedPlayerRoster roster)throws IOException{
            check();if(!mixedRosterCurrent(roster))return null;
            var selected=new ArrayList<LiveItemEntities.MixedEntityImages>();int rows=0;
            for(var dim:List.of("minecraft:overworld","minecraft:the_end","minecraft:the_nether")){
                var world=dimensions.get(dim);
                if(world==null||world.items==null)continue;
                if(!world.items.mixedEntityAvailable())return null;
                if(!world.items.hasEntityCheckpointWork())continue;
                if(world.privateManagedItems!=null||world.itemSave!=save)return null;
                var cut=world.items.captureMixedEntity(dim);
                if(cut==null||(rows+=cut.before().size())>16)return null;
                selected.add(cut);
            }
            for(var world:dimensions.values())if(world.items!=null&&!List.of("minecraft:overworld","minecraft:the_end","minecraft:the_nether").contains(world.spec.dimension())
                    &&world.items.hasEntityCheckpointWork())return null;
            return new MixedEntitySelection(this,selected,roster);
        }

        private TicketedStockWorld queuedEntityWorld;
        /** Actual periodic stock checkpoint handoff. Only a single existing
         * ordinary dimension, no peer, managed owner or PREGEN, may lend its
         * already-owned immutable entity sidecar cut to the storage lane. */
        public boolean beginOrdinaryEntityCheckpoint(java.util.concurrent.ExecutorService lane)throws IOException{
            check();if(lane==null||!emptyPregenRoster()||!managed.isEmpty()||pregen!=null&&pregen.pending()
                    ||queuedEntityWorld!=null)return false;
            TicketedStockWorld candidate=null;
            for(var world:dimensions.values())if(world.items!=null&&world.items.hasEntityCheckpointWork()){
                if(candidate!=null)return false;
                candidate=world;
            }
            if(candidate==null||candidate.privateManagedItems!=null||candidate.itemSave!=save)return false;
            // All other ordinary sidecar owners keep their existing direct
            // phase including repair/late-event completion.
            for(var world:dimensions.values())if(world!=candidate)world.flushItems();
            if(!candidate.items.beginEntityCheckpoint(save,candidate.spec.dimension(),
                    (int)(System.currentTimeMillis()/1000),lane))return false;
            queuedEntityWorld=candidate;return true;
        }
        public boolean collectOrdinaryEntityCheckpoint(boolean wait)throws IOException{
            check();var world=queuedEntityWorld;if(world==null)return true;
            if(dimensions.get(world.spec.dimension())!=world||world.itemSave!=save)
                throw save.fenceStockEntityWrite(new IOException("stock entity checkpoint dimension changed"));
            if(!world.items.collectEntityCheckpoint(save,wait))return false;
            queuedEntityWorld=null;return true;
        }
        /** Save each owned dirty resident section before publishing a periodic level.dat snapshot. */
        public void checkpointEntities()throws IOException {
            check();
            for(var world:dimensions.values())world.flushItems();
        }
        public static final class MixedTerrainSelection{
            private final MultiDimension owner;
            private final long time;
            private final Map<TicketedStockWorld,TicketedStockChunks.PeriodicTerrain> staged;
            private final SavedWorldStart.MixedPlayerRoster roster;
            private boolean activated;
            private MixedTerrainSelection(MultiDimension owner,long time,Map<TicketedStockWorld,TicketedStockChunks.PeriodicTerrain> staged,
                    SavedWorldStart.MixedPlayerRoster roster){
                this.owner=owner;this.time=time;this.staged=new LinkedHashMap<>(staged);this.roster=roster;
            }
            public SavedWorldStart.MixedPlayerRoster roster(){return roster;}
            public List<TicketedStockChunks.Storage.PeriodicReceipt> receipts(){
                return staged.values().stream().map(TicketedStockChunks.PeriodicTerrain::receipt).toList();
            }
            public boolean current(SavedWorldStart save){
                owner.check();
                if(activated||owner.save!=save||owner.timeline.gameTime!=time||!owner.mixedRosterCurrent(roster)||
                        !owner.managed.isEmpty()||owner.pregen!=null&&owner.pregen.pending()||
                        !owner.queuedTerrainWorlds.isEmpty())return false;
                try{
                    for(var world:owner.dimensions.values()){
                        if(world.portalSave!=null&&world.portalSave.pending(world.level.portalTicketTimers()))return false;
                        var cut=staged.get(world);
                        if(cut==null){if(world.simulation.periodicTerrainWork(time))return false;}
                        else if(!world.level.mixedTerrainCurrent(cut))return false;
                    }
                    return true;
                }catch(IOException changed){return false;}
            }
            public boolean activate(SavedWorldStart save){
                if(!current(save))return false;
                var prior=new ArrayList<TicketedStockWorld>();
                try{
                    for(var entry:staged.entrySet()){
                        entry.getKey().level.activatePeriodicTerrain(entry.getValue());prior.add(entry.getKey());
                    }
                    activated=true;return true;
                }catch(RuntimeException|Error refused){
                    for(var world:prior)world.level.discardPeriodicTerrain(staged.get(world));
                    throw refused;
                }
            }
            public void discard(){
                if(!activated)return;
                for(var entry:staged.entrySet())entry.getKey().level.discardPeriodicTerrain(entry.getValue());
                activated=false;
            }
            public void collect()throws IOException{
                if(!activated)throw new IOException("mixed terrain holder selection not activated");
                Throwable failure=null;
                for(var world:staged.keySet()){
                    try{if(!world.level.collectPeriodicTerrain(true))throw new IOException("mixed terrain physical receipt not ready");}
                    catch(IOException|RuntimeException|Error next){if(failure==null)failure=next;else if(failure!=next)failure.addSuppressed(next);}
                }
                activated=false;
                if(failure instanceof IOException e)throw e;if(failure instanceof RuntimeException e)throw e;if(failure instanceof Error e)throw e;
            }
        }
        public MixedTerrainSelection captureOrdinaryMixedTerrain()throws IOException{
            return captureOrdinaryMixedTerrain(null);
        }
        public MixedTerrainSelection captureOrdinaryMixedTerrain(SavedWorldStart.MixedPlayerRoster roster)throws IOException{
            check();if(!mixedRosterCurrent(roster))return null;
            var staged=new LinkedHashMap<TicketedStockWorld,TicketedStockChunks.PeriodicTerrain>();
            int rows=TicketedStockChunks.Storage.PERIODIC_ROW_LIMIT;long bytes=TicketedStockChunks.Storage.PERIODIC_HELD_LIMIT;
            for(var dimension:List.of("minecraft:overworld","minecraft:the_end","minecraft:the_nether")){
                var world=dimensions.get(dimension);if(world==null||!world.simulation.periodicTerrainWork(timeline.gameTime))continue;
                var cut=world.simulation.stageMixedTerrain(timeline.gameTime,rows,bytes,roster).orElse(null);
                if(cut==null)return null;
                rows-=cut.receipt().rowCount();bytes-=cut.receipt().heldBytes();staged.put(world,cut);
            }
            for(var world:dimensions.values())if(!List.of("minecraft:overworld","minecraft:the_end","minecraft:the_nether").contains(world.spec.dimension())&&
                    world.simulation.periodicTerrainWork(timeline.gameTime))return null;
            return new MixedTerrainSelection(this,timeline.gameTime,staged,roster);
        }

        private List<TicketedStockWorld> queuedTerrainWorlds=List.of();
        public boolean beginOrdinaryTerrainCheckpoint(java.util.concurrent.ExecutorService lane)throws IOException{
            check();
            if(lane==null||!queuedTerrainWorlds.isEmpty()||queuedEntityWorld!=null||!emptyPregenRoster()
                    ||!managed.isEmpty()||pregen!=null&&pregen.pending()||hasOrdinaryEntityCheckpointWork()||
                    !save.ordinaryTerrainSidecarsIdle())return false;
            var staged=new LinkedHashMap<TicketedStockWorld,TicketedStockChunks.PeriodicTerrain>();
            int remainingRows=TicketedStockChunks.Storage.PERIODIC_ROW_LIMIT;
            long remainingBytes=TicketedStockChunks.Storage.PERIODIC_HELD_LIMIT;
            for(var world:dimensions.values()){
                if(world.portalSave!=null&&world.portalSave.pending(world.level.portalTicketTimers()))return false;
                if(!world.simulation.periodicTerrainWork(timeline.gameTime))continue;
                var cut=world.simulation.stagePeriodicTerrain(timeline.gameTime,remainingRows,remainingBytes).orElse(null);
                if(cut==null)return false; // no selected dimension has been submitted
                remainingRows-=cut.receipt().rowCount();remainingBytes-=cut.receipt().heldBytes();
                staged.put(world,cut);
            }
            if(staged.isEmpty())return false;
            var activated=new ArrayList<TicketedStockWorld>();boolean submitted=false;
            try{
                for(var entry:staged.entrySet()){
                    entry.getKey().level.activatePeriodicTerrain(entry.getValue());activated.add(entry.getKey());
                }
                if(!save.beginStockTerrainCheckpoint(staged.values().stream().map(TicketedStockChunks.PeriodicTerrain::receipt).toList(),lane))
                    return false;
                submitted=true;queuedTerrainWorlds=List.copyOf(activated);return true;
            }finally{
                if(!submitted)for(var world:activated)world.level.discardPeriodicTerrain(staged.get(world));
            }
        }
        public boolean collectOrdinaryTerrainCheckpoint(boolean wait)throws IOException{
            check();if(queuedTerrainWorlds.isEmpty())return true;
            Throwable failure=null;
            // Every stage belongs to the same physical task. A refusal in
            // one dimension must not hide already-durable holders in another.
            var retained=new ArrayList<TicketedStockWorld>();
            for(int i=0;i<queuedTerrainWorlds.size();i++){
                var world=queuedTerrainWorlds.get(i);
                try{
                    if(!world.level.collectPeriodicTerrain(wait)){
                        retained.addAll(queuedTerrainWorlds.subList(i,queuedTerrainWorlds.size()));break;
                    }
                }catch(IOException|RuntimeException|Error refused){
                    if(world.level.hasPeriodicTerrain())retained.add(world);
                    if(failure==null)failure=refused;else if(failure!=refused)failure.addSuppressed(refused);
                }
            }
            queuedTerrainWorlds=List.copyOf(retained);
            if(failure instanceof IOException e)throw e;if(failure instanceof RuntimeException e)throw e;if(failure instanceof Error e)throw e;
            return retained.isEmpty();
        }

        /** Persist the live block and fluid queues in every dimension at the same game time. */
        public void checkpointChunks()throws IOException {checkpointChunks(false);}
        public void checkpointChunks(boolean ordinaryPeriodic)throws IOException{
            check();
            boolean grouped=ordinaryPeriodic&&emptyPregenRoster()&&managed.isEmpty()&&(pregen==null||!pregen.pending());
            for(var world:dimensions.values())world.simulation.checkpoint(timeline.gameTime,grouped);
        }
        public boolean displaceFluid(String dimension,calcite.game.BlockPos pos,int state,StockBlockLoot loot) {
            return world(dimension).displaceFluid(pos,state,loot);
        }
        @Override public calcite.wire.PlayLevelInfoPackets.Time time(calcite.wire.PinnedVanillaRegistrySnapshot registry,
                String dimension,calcite.wire.PlayLevelInfoPackets.Time fallback)throws IOException {
            world(dimension);return timeline.time(registry,dimension);
        }
        public TicketedStockSimulation simulation(String dimension){return world(dimension).simulation;}
        @Override public long gameTime(){check();return timeline.gameTime;}
        @Override public java.util.OptionalLong authoritativeGameTime(){check();return java.util.OptionalLong.of(timeline.gameTime);}
        @Override public java.util.Optional<calcite.world.SavedWorldClocks.Clock> commandClock(String dimension){
            world(dimension);String name=timeline.defaultClock.get(dimension);
            return name==null?java.util.Optional.empty():commandClock(dimension,name,false);
        }
        @Override public java.util.Optional<calcite.world.SavedWorldClocks.Clock> commandClock(String dimension,String name,boolean global) {
            world(dimension);
            var bank=global?timeline.clocks.global():timeline.clocks.effective(dimension);
            return bank.clocks().stream().filter(c->c.name().equals(name)).findFirst();
        }
        public WorldClockBanks clocks(){check();return timeline.clocks;}
        @Override public java.util.Optional<calcite.wire.PlayJoinPackets.DifficultyChange> difficulty(){check();return java.util.Optional.of(timeline.difficulty);}
        @Override public java.util.Optional<calcite.wire.PlayJoinPackets.DifficultyChange> difficulty(String dimension){
            return world(dimension).difficulty(dimension);
        }
        @Override public java.util.Optional<PluginClock> pluginClock(String dimension){return world(dimension).pluginClock(dimension);}
        @Override public Map<String,List<byte[]>> drainPluginClocks(calcite.wire.PinnedVanillaRegistrySnapshot registry)throws IOException{
            check();return timeline.drainPluginClocks(registry);
        }
        @Override public java.util.Optional<DifficultyPolicy> pluginDifficulty(String dimension){
            return world(dimension).pluginDifficulty(dimension);
        }
        @Override public Map<String,List<byte[]>> drainDimensionDifficulties(){
            check();
            if(!timeline.difficultyChanged||dimensions.values().stream().noneMatch(w->w.border.hasDifficulty()))return Map.of();
            timeline.difficultyChanged=false;
            var out=new LinkedHashMap<String,List<byte[]>>();
            dimensions.forEach((name,w)->out.put(name,List.of(calcite.wire.PlayJoinPackets.writeDifficulty(w.border.difficulty(timeline.difficulty)))));
            return Map.copyOf(out);
        }
        public boolean changeDifficulty(calcite.wire.PlayJoinPackets.Difficulty value){check();return timeline.difficulty(value);}
        public java.util.Optional<byte[]> drainDifficultyUpdate(){check();return timeline.drainDifficulty();}
        public PreparedCohortService.TicketedWorld.ClockChange changeClock(String name,boolean add,int amount) {
            check();return timeline.change(name,add,amount);
        }
        @Override public boolean stockTimeMarkersAvailable(){check();return timeline.timeMarkers!=null;}
        @Override public List<String> shownTimeMarkers(String clock){
            check();
            return timeline.timeMarkers==null?List.of():timeline.timeMarkers.stream()
                    .filter(m->m.clock().equals(clock)&&m.shown()).map(calcite.world.StockTimeMarker::name).toList();
        }
        @Override public List<String> stockTimelineNames(){
            check();return timeline.clockTimelines==null?List.of():timeline.clockTimelines.stream()
                    .map(calcite.world.StockClockTimeline::name).toList();
        }
        @Override public java.util.Optional<PreparedCohortService.TicketedWorld.TimelineReading> stockTimeline(String name){
            check();
            if(timeline.clockTimelines==null)return java.util.Optional.empty();
            // Native timeline_at reads its own global clock, not the source's effective realm bank.
            return timeline.clockTimelines.stream().filter(t->t.name().equals(name)).findFirst().map(t->{
                long total=timeline.globalClock(t.clock()).totalTicks();
                return new PreparedCohortService.TicketedWorld.TimelineReading(t.clock(),t.currentTicks(total),t.periodCount(total));
            });
        }
        @Override public PreparedCohortService.TicketedWorld.MarkerMove moveTimeMarker(String clock,String marker){
            check();return timeline.marker(clock,marker);
        }
        @Override public boolean pauseClock(String name,boolean paused) {
            check();return timeline.pause(name,paused);
        }
        @Override public boolean rateClock(String name,float rate) {
            check();return timeline.rate(name,rate);
        }
        @Override public java.util.Optional<byte[]> periodicTime(long serverTick)throws IOException {
            check();return PlayWorldAgeSync.packet(serverTick,timeline.gameTime);
        }
        @Override public boolean skipNight(String dimension) {
            world(dimension);return timeline.skipNight(dimension);
        }
        public boolean stockSleepWake(String dimension){
            world(dimension);return timeline.stockSleepWake(dimension);
        }
        public Map<String,byte[]> drainClockUpdates(calcite.wire.PinnedVanillaRegistrySnapshot registry)throws IOException {
            check();return timeline.drain(registry,dimensions.keySet());
        }
        java.util.Optional<calcite.game.LocalDifficulty> localDifficulty(String dimension,calcite.game.BlockPos at){
            check();return world(dimension).localDifficulty(at);
        }
        private TicketedStockWorld world(String dimension){
            check();var result=dimensions.get(Objects.requireNonNull(dimension));
            if(result==null)throw new IllegalArgumentException("dimension is not open: "+dimension);
            return result;
        }
        @Override public void publishWeatherWorkCut(RegionLayout.Snapshot layout,long tick){
            check();
            var cut=weatherCuts.barrier(layout,tick,()->{
                var loads=new java.util.HashMap<Long,Long>();int dimension=0;
                for(var world:dimensions.values())world.collectWeatherLoads(layout,dimension++,loads);
                return loads;
            });
            for(var world:dimensions.values())world.simulation.publishWeatherWorkCut(cut);
        }
        @Override public void completeResidentHomes(RegionLayout.Snapshot layout){
            check();int dimension=0;
            for(var world:dimensions.values()){
                if(world.items!=null)world.items.residentHomeBarrier(layout,dimension);
                dimension++;
            }
        }
        @Override public void publishRegionCut(RegionLayout.Snapshot layout){
            check();int dimension=0;
            for(var world:dimensions.values())world.publishDimensionRegionCut(layout,dimension++);
        }
        @Override public RegionScheduler.Placement regionPlacement(){
            check();
            var players=new java.util.ArrayList<RegionLayout.Player>();
            var tickets=new java.util.ArrayList<RegionLayout.Ticket>();
            int dimension=0;
            for(var world:dimensions.values()){
                var placement=world.level.regionPlacement(dimension++);
                players.addAll(placement.players());
                tickets.addAll(placement.tickets());
            }
            return new RegionScheduler.Placement(players,tickets);
        }
        @Override public void settleBeforeGlobalPhase(){
            check();
            for(var world:dimensions.values())world.level.settleBetweenTicks();
            for(var handle:managed.values())handle.world.level.settleBetweenTicks();
        }
        @Override public void tick()throws IOException {
            settleBeforeGlobalPhase();
            tickSettled();
        }
        public void tickSettled()throws IOException {
            tickSettled((dimension,normal)->{});
        }
        /** Run the realm's environmental step at the start of its owner turn. */
        public void tickSettled(java.util.function.BiConsumer<String,Boolean> beforeLevel)throws IOException {
            check();
            retireInitialScoreboardOnUnsupportedRoster();
            retirePlainBossOnUnsupportedRoster();
            if(ordinaryClosingTicketOrder&&!ordinaryTraderRoster())ordinaryClosingTicketOrder=false;
            var overworld=dimensions.get("minecraft:overworld");
            boolean normal=overworld.spec.runsNormally().getAsBoolean();
            for(var entry:dimensions.entrySet()){
                var world=entry.getValue();
                boolean runs=normal&&(world==overworld||world.spec.runsNormally().getAsBoolean());
                beforeLevel.accept(entry.getKey(),runs);
                if(world==overworld)timeline.advance(normal,overworld.spec.dueFunctions());
                world.tickAt(runs);
            }
            for(var handle:managed.values())handle.world.tickAt(false);
            if(pregen!=null){
                boolean peerPresent=!emptyPregenRoster();
                pregen.stepNanos(System.nanoTime(),peerPresent,!peerPresent&&managed.isEmpty());
            }
        }
        private void check(){if(Thread.currentThread()!=owner||closed)throw new IllegalStateException("dimension owner scope");}
        /** Existing ordinary no-peer owner only; dynamic realms, active
         * PREGEN, in-flight command phases and busy simulation stay excluded. */
        public boolean canDrainHandedFunctionFault(){
            check();
            if(!managed.isEmpty()||pregen!=null&&pregen.pending()||!emptyPregenRoster())return false;
            for(var world:dimensions.values())if(!world.canDrainHandedFault())return false;
            return true;
        }
        private List<TicketedStockWorld> handedFaultOwners;
        public void freezeHandedFunctionFault()throws IOException{
            check();if(handedFaultOwners!=null||!canDrainHandedFunctionFault())throw new IOException("function fault owner changed");
            handedFaultOwners=List.copyOf(dimensions.values());
            RuntimeException failure=null;
            for(var world:handedFaultOwners)try{world.freezeHandedFault();}
            catch(RuntimeException refused){if(failure==null)failure=refused;else if(failure!=refused)failure.addSuppressed(refused);}
            if(failure!=null)throw failure;
        }
        public void drainHandedFunctionFault()throws IOException{
            check();var owners=handedFaultOwners;
            if(owners==null)throw new IOException("function fault owner was not frozen");
            Exception failure=!owners.equals(List.copyOf(dimensions.values()))||!managed.isEmpty()
                    ||pregen!=null&&pregen.pending()?new IOException("function fault owner changed"):null;
            for(var world:owners)try{world.drainHandedFault();}
            catch(IOException|RuntimeException refused){if(failure==null)failure=refused;else if(failure!=refused)failure.addSuppressed(refused);}
            closed=true;dimensions.clear();
            if(failure instanceof IOException io)throw io;
            if(failure instanceof RuntimeException runtime)throw runtime;
        }
        @Override public void close()throws IOException {
            check();
            if(ordinaryClosingTicketOrder&&ordinaryTraderRoster())for(var world:dimensions.values())world.ordinaryClosingTicketOrder=true;
            closed=true;Exception failure=null;
            if(pregen!=null)try{pregen.close();}catch(IOException error){failure=error;}
            for(var handle:List.copyOf(managed.values()))try{handle.close();}catch(IOException|RuntimeException error){
                if(failure==null)failure=error;else if(failure!=error)failure.addSuppressed(error);
            }
            for(var world:dimensions.values())try{world.stopLaunching();}catch(RuntimeException error){
                if(failure==null)failure=error;else if(failure!=error)failure.addSuppressed(error);
            }
            for(var world:dimensions.values()){
                try{world.close();}catch(IOException|RuntimeException error){
                    if(failure==null)failure=error;else if(failure!=error)failure.addSuppressed(error);
                }
            }
            dimensions.clear();
            if(failure instanceof IOException io)throw io;
            if(failure instanceof RuntimeException runtime)throw runtime;
        }
    }

    private void check() {
        if (Thread.currentThread() != owner || closed) throw new IllegalStateException("ticketed world owner scope");
    }

    private SavedWorldStart.StockTicketSave portalSave;
    private boolean ordinaryClosingTicketOrder;

    @Override public List<PreparedCohortService.DimensionShutdownWait> shutdownWaits(){
        String phase=shutdownPhase;
        if(phase.isEmpty())return List.of();
        return List.of(new PreparedCohortService.DimensionShutdownWait(spec.dimension(),phase,
                workers.isTerminated()?0:liveWorkers.get()));
    }

    private void stopLaunching(){
        check();if(stopping)return;
        // A failing owner cut must not be attempted again by the subsequent store drain.
        stopping=true;shutdownPhase="chunk owner withdrawal";
        try{level.stopLaunching();workers.shutdown();shutdownPhase="generation worker drain";}
        catch(RuntimeException|Error failure){
            // Revoking detached permits does not consume receipts, admit results or
            // replace the first error. Interrupt outstanding generation before waiting.
            try{level.abortLaunching();}catch(RuntimeException|Error cleanup){
                if(cleanup!=failure)failure.addSuppressed(cleanup);
            }finally{
                try{workers.shutdownNow();}catch(RuntimeException|Error cleanup){
                    if(cleanup!=failure)failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    private boolean canDrainHandedFault(){
        check();return !stopping&&privateManagedItems==null&&level.canDrainHandedFault()&&simulation.canDrainHandedFault();
    }
    private void freezeHandedFault(){
        check();stopping=true;shutdownPhase="handed function fault workers";
        try{level.freezeHandedFault();}finally{workers.shutdown();}
    }
    private void drainHandedFault()throws IOException{
        check();boolean interrupted=false;
        try{
            shutdownPhase="handed function fault region receipt";
            try{level.drainHandedFault();}
            finally{
                // Already launched worker calls can still finish their exact
                // physical accepted operations. Do not release the lease below
                // an I/O worker or observe/admit its new detached body.
                shutdownPhase="handed function fault worker drain";
                while(!workers.isTerminated())try{workers.awaitTermination(1,TimeUnit.SECONDS);}
                catch(InterruptedException waiting){interrupted=true;}
            }
        }finally{
            try{simulation.discardHandedFault();}finally{
                try{level.discardHandedFault();}finally{
                    closed=true;shutdownPhase="";if(interrupted)Thread.currentThread().interrupt();
                }
            }
        }
    }

    @Override public void close() throws IOException {
        check();
        boolean interrupted=false;
        var portalTimers=portalSave==null?null:level.portalTicketTimers();
        var closingTickets=portalSave!=null&&ordinaryClosingTicketOrder?level.ordinaryClosingPersistentSnapshot().orElse(null):null;
        StopAction stores=()->drainStores(()->{shutdownPhase="chunk simulation checkpoint";simulation.close();},
                ()->{shutdownPhase="entity chunks";flushItems();},
                ()->{shutdownPhase="chunk storage close";level.close();});
        try(stores) {
            try{stopLaunching();}
            finally{
                // Even a rejected cut must fence its real workers before stores/lease close.
                shutdownPhase="generation worker drain";
                while(!workers.isTerminated()) {
                    try{workers.awaitTermination(1,TimeUnit.SECONDS);}
                    catch(InterruptedException stop){interrupted=true;}
                }
            }
        } finally{
            try{shutdownPhase="entity owner detachment";if(items!=null)items.detachFrameMaps();}
            finally{closed=true;shutdownPhase="";if(interrupted)Thread.currentThread().interrupt();}
        }
        if(portalSave!=null){
            shutdownPhase="saved chunk tickets";
            try{
                if(closingTickets!=null)portalSave.checkpointClosing(portalTimers,closingTickets);
                else portalSave.checkpoint(portalTimers);
            }finally{shutdownPhase="";}
        }
    }

    static void drainStores(StopAction chunks,StopAction residents,StopAction detach)throws IOException {
        try(detach;residents){chunks.close();}
    }
}
