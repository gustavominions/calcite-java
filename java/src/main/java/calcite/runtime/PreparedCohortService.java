package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PreparedCohortListener;
import calcite.wire.ProtocolException;
import calcite.world.SavedWorldStart;
import calcite.world.BlockPos;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/** Explicit loopback service with one world lease and one tick owner for all verified peers. */
public final class PreparedCohortService {
    private PreparedCohortService() {}

    public record Policy(String brand,UUID sessionId,int compressionThreshold,boolean verifyAddress,
                         TickRate rate,LongSupplier spawnRandom,int capacity,long tickBudget,Duration drainTimeout,
                         TickLoop.WatchPolicy watchdog) {
        public Policy(String brand,UUID sessionId,int compressionThreshold,boolean verifyAddress,
                      TickRate rate,LongSupplier spawnRandom,int capacity,long tickBudget,Duration drainTimeout){
            this(brand,sessionId,compressionThreshold,verifyAddress,rate,spawnRandom,capacity,tickBudget,drainTimeout,null);
        }
        public Policy {
            Objects.requireNonNull(brand);Objects.requireNonNull(sessionId);Objects.requireNonNull(rate);
            Objects.requireNonNull(spawnRandom);Objects.requireNonNull(drainTimeout);
            if(capacity<2||capacity>64||tickBudget<1||drainTimeout.isNegative()||drainTimeout.isZero()||
                    drainTimeout.compareTo(Duration.ofSeconds(30))>0)throw new IllegalArgumentException("invalid cohort policy");
        }
    }
    public record Player(UUID id,String name,int entity,String dimension,AuthoritativeMovement.Snapshot motion,int level,
                         int food,float saturation,int selectedSlot,float health) {
        public Player(UUID id,String name,int entity,String dimension,AuthoritativeMovement.Snapshot motion,int level){
            this(id,name,entity,dimension,motion,level,-1,0,-1,Float.NaN);
        }
        public Player(UUID id,String name,int entity,String dimension,AuthoritativeMovement.Snapshot motion){
            this(id,name,entity,dimension,motion,0);
        }
        public Player(UUID id,int entity,String dimension,AuthoritativeMovement.Snapshot motion){this(id,"",entity,dimension,motion,0);}
    }
    public record Interaction(Player source,Player target,calcite.wire.PlayPeerInteraction.Request request) {}
    public record ResidentInteraction(Player source,UUID target,calcite.wire.PlayPeerInteraction.Request request) {}
    public record BlockPlacement(Player player,calcite.game.BlockPos pos,calcite.game.BlockPos against,
                                 int state,boolean cancelled) {}
    public record PlacementDecision(int state,boolean cancelled) {}
    public record BlockBreak(Player player,calcite.game.BlockPos pos,int state,
                             List<calcite.wire.ScalarItemStacks.Stack> drops,boolean cancelled,boolean clearDrops) {
        public BlockBreak { drops=List.copyOf(drops); }
    }
    public record BreakDecision(boolean cancelled,boolean clearDrops) {}
    /** Short-lived owner-thread access for authorized stock command handlers. */
    @FunctionalInterface public interface CommandAccess {
        boolean give(List<UUID> players,calcite.wire.ScalarItemStacks.Stack item,int count)throws IOException;
        default void publishClockChanges()throws IOException {throw new IllegalStateException("no clock owner");}
        default void tickingStep(int steps){throw new IllegalStateException("no tick owner");}
        default void tickingState(TickRate.Snapshot state){throw new IllegalStateException("no tick owner");}
        default void sprintFinished(TickRate.Report report)throws IOException {throw new IllegalStateException("no tick owner");}
    }
    /** A trusted host request, prepared off the tick owner before changing the live player. */
    public record Transfer(UUID player,String dimension,BlockPos feet,AuthoritativeMovement.Angles facing,
                           Optional<PlayDimensionTransition.Rain> rain) {
        public Transfer { Objects.requireNonNull(player);Objects.requireNonNull(dimension);Objects.requireNonNull(feet);
            Objects.requireNonNull(facing);Objects.requireNonNull(rain); }
    }
    public record TransferResult(Transfer request,boolean moved,Optional<String> failure) {}
    public record Exit(Optional<UUID> player,boolean saved,Optional<String> failure) {}
    public record Completion(long ticks,List<Exit> exits) {
        public Completion {exits=List.copyOf(exits);}
    }
    @FunctionalInterface public interface AfterTick {
        boolean continuePlaying(long tick,List<Player> players)throws IOException;
        /** Called once on the tick owner after opening the shared world, before the first tick. */
        default void worldOpened(TicketedWorld world)throws IOException {}
        default void beforeTick(long tick)throws IOException {}
        default void stopped()throws IOException {}
        default boolean allowPlayer(UUID id){return true;}
        /** Trusted host operator level for an authenticated UUID. */
        default int operatorLevel(UUID id){return 0;}
        /** Runs on the world owner for a paired, in-range player interaction. */
        default void interacted(Interaction interaction)throws IOException {}
        /** Let cancellable plugin adapters settle the interaction before gameplay changes. */
        default boolean allowInteraction(Interaction interaction)throws IOException { interacted(interaction);return true; }
        default boolean allowResidentInteraction(ResidentInteraction interaction)throws IOException { return true; }
        /** Runs only for a valid changed hotbar selection before it reaches the stock owner. */
        default boolean allowHeldSelection(Player player,int oldSlot,int requested)throws IOException { return true; }
        /** Before food, effects or stock mutate when the owner's use actually completes. */
        default boolean allowConsumption(Player player,calcite.wire.ScalarItemStacks.Stack item)throws IOException {
            return true;
        }
        /** Runs before a validated live placement is committed. */
        default PlacementDecision blockPlacement(BlockPlacement event)throws IOException {
            return new PlacementDecision(event.state(),event.cancelled());
        }
        default BreakDecision blockBreak(BlockBreak event)throws IOException {
            return new BreakDecision(event.cancelled(),event.clearDrops());
        }
        /** Return false to let the projectile pass through the proposed hit. */
        default boolean allowProjectileHit(String dimension,LiveItemEntities.ProjectileImpact impact)throws IOException { return true; }
        default boolean allowNaturalSpawn(String dimension,LiveItemEntities.NaturalSpawn spawn)throws IOException { return true; }
        default boolean allowBreedingSpawn(String dimension,LiveItemEntities.NaturalSpawn spawn)throws IOException { return true; }
        default List<Transfer> transfers(long tick,List<Player> players)throws IOException { return List.of(); }
        default void transferred(TransferResult result)throws IOException {}
        /** Observe a committed realm change on the destination owner. */
        default void changedWorld(Player player,String from)throws IOException {}
        /** Execute an unsigned command for this verified player on the world owner. */
        default Optional<List<byte[]>> command(Player player,String command)throws IOException { return Optional.empty(); }
        /** The live, admitted players at the moment the command is dispatched. */
        default Optional<List<byte[]>> command(Player player,String command,List<Player> players)throws IOException {
            return command(player,command);
        }
        default Optional<List<byte[]>> command(Player player,String command,List<Player> players,
                CommandAccess access)throws IOException {
            return command(player,command,players);
        }
        /** Project the commands visible to a newly admitted player. Runs on the world owner. */
        default calcite.wire.CommandTreePacket.Tree commandTree(Player player,calcite.wire.CommandTreePacket.Tree stock) {
            return stock;
        }
    }

    /** Created, ticked and closed on the shared world owner thread. */
    public interface TicketedWorld extends AutoCloseable {
        TicketedStockLevel level();
        /** Resolve on the world owner when a verified player joins a saved dimension. */
        default TicketedStockLevel level(String dimension)throws IOException {
            if(!"minecraft:overworld".equals(dimension))throw new IOException("dimension is not available in this world owner");
            return level();
        }
        default calcite.wire.PlayLevelInfoPackets.Time time(PinnedVanillaRegistrySnapshot registry,String dimension,
                calcite.wire.PlayLevelInfoPackets.Time fallback)throws IOException { return fallback; }
        default Optional<calcite.world.SavedWorldClocks.Clock> commandClock(String dimension)throws IOException {
            return Optional.empty();
        }
        /** Resolve in the effective bank for a query or the global bank before a write. */
        default Optional<calcite.world.SavedWorldClocks.Clock> commandClock(String dimension,String name,boolean global)throws IOException {
            return Optional.empty();
        }
        record ClockChange(String name,long value,boolean changed) {}
        /** Mutate the global bank on the world owner, after command authorization. */
        default ClockChange changeClock(String name,boolean add,int amount)throws IOException {
            throw new IOException("world clock writes are unavailable");
        }
        default boolean pauseClock(String name,boolean paused)throws IOException {
            throw new IOException("world clock writes are unavailable");
        }
        default boolean rateClock(String name,float rate)throws IOException {
            throw new IOException("world clock writes are unavailable");
        }
        default void settleBeforeGlobalPhase(){level().settleBetweenTicks();}
        /** Periodic age-only broadcast, captured before this tick's world simulation. */
        default Optional<byte[]> periodicTime(long serverTick)throws IOException { return Optional.empty(); }
        /** Time packets for dimensions that share the changed global clock bank. */
        default java.util.Map<String,byte[]> drainClockUpdates(PinnedVanillaRegistrySnapshot registry)throws IOException {
            return java.util.Map.of();
        }
        default Optional<calcite.wire.PlayJoinPackets.DifficultyChange> difficulty(){return Optional.empty();}
        default Optional<calcite.world.PreparedOverworldEnvironment.Levels> weatherLevels(String dimension) {
            return Optional.empty();
        }
        default java.util.Map<String,List<byte[]>> drainWeatherUpdates(){return java.util.Map.of();}
        /** Apply an authorized difficulty command. False means the requested value was already set. */
        default boolean changeDifficulty(calcite.wire.PlayJoinPackets.Difficulty value)throws IOException {
            throw new IOException("difficulty writes are unavailable");
        }
        default Optional<byte[]> drainDifficultyUpdate(){return Optional.empty();}
        default Optional<LiveSimulationHooks> liveHooks(String dimension)throws IOException { return Optional.empty(); }
        /** Bind the cohort-wide entity ID allocator on the world owner before ticking. */
        default void bindEntityIds(java.util.function.IntSupplier ids)throws IOException {}
        default Optional<LiveItemEntities> liveItems(String dimension)throws IOException { return Optional.empty(); }
        default void flushItemTransfers(String dimension)throws IOException {}
        /** Optional verified stock crafting catalog shared by all admitted players. */
        default Optional<StockCraftingRecipes> crafting() { return Optional.empty(); }
        default Optional<StockBlockLoot> blockLoot() { return Optional.empty(); }
        default Optional<StockMiningTools> miningTools() { return Optional.empty(); }
        /** Advance simulation after the ticket graph settles and before the peer turns. */
        void tick() throws IOException;
        default void bringAutosaveForward(int interval) {}
        default boolean sprintReportToOperators(){return false;}
        /** Work due only after a successful, nonterminal server tick. */
        default void completedTick(int nextAutosaveInterval)throws IOException {}
        @Override void close() throws IOException;
    }

    @FunctionalInterface public interface TicketedWorldFactory {
        TicketedWorld open(SavedWorldStart world) throws IOException;
    }

    private static final class Slot {
        final long sequence;
        final PreparedCohortListener.Connection connection;
        volatile PreparedWorldPlay owner;
        volatile boolean finished;
        volatile Throwable failure;
        boolean closed;
        Future<Boolean> write;
        Transfer transfer;
        Future<SavedWorldStart.Landing> landing;
        Slot(long sequence,PreparedCohortListener.Connection connection){this.sequence=sequence;this.connection=connection;}
        void closeOwner(){closeOwner(false);}

        void closeOwner(boolean serverStop){
            if(closed||owner==null)return;
            closed=true;
            try{
                if(serverStop)owner.closeForServerStop();else owner.close();
            }catch(RuntimeException error){failure=error;}
        }
    }

    private static final class Gates {
        final LinkedHashMap<Long,Slot> slots=new LinkedHashMap<>();
        boolean stopping;
        long next;
        synchronized Slot add(PreparedCohortListener.Connection connection){
            if(stopping)return null;
            var slot=new Slot(++next,connection);
            slots.put(slot.sequence,slot);
            return slot;
        }
        synchronized void publish(Slot slot,PreparedWorldPlay owner){
            if(stopping||slot.owner!=null)throw new IllegalStateException("cohort owner is no longer available");
            slot.owner=owner;
        }
        synchronized List<Slot> snapshot(){return List.copyOf(slots.values());}
        synchronized void remove(Slot slot){slots.remove(slot.sequence);}
        synchronized List<Slot> stop(){stopping=true;return snapshot();}
        synchronized boolean stopping(){return stopping;}
    }

    public static Completion run(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick)throws IOException,InterruptedException {
        return run(listener,path,registries,verifier,policy,presentation,afterTick,null,null);
    }

    /** Route every admitted peer through one ticketed world and its simulation owner. */
    public static Completion runWithTicketedWorld(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,TicketedWorldFactory factory)throws IOException,InterruptedException {
        return run(listener,path,registries,verifier,policy,presentation,afterTick,Objects.requireNonNull(factory),null);
    }

    /** Publish live block and lighting changes to the players who have the affected columns. */
    public static Completion runWithTicketedWorld(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,TicketedWorldFactory factory,LiveBlockPublications publications)throws IOException,InterruptedException {
        return run(listener,path,registries,verifier,policy,presentation,afterTick,Objects.requireNonNull(factory),
                Objects.requireNonNull(publications));
    }

    private static Completion run(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,TicketedWorldFactory worldFactory,LiveBlockPublications publications)throws IOException,InterruptedException {
        Objects.requireNonNull(listener);Objects.requireNonNull(verifier);Objects.requireNonNull(policy);
        Objects.requireNonNull(presentation);Objects.requireNonNull(afterTick);
        var gates=new Gates();
        var permits=new Semaphore(policy.capacity());
        var ids=new AtomicInteger();
        var acceptFailure=new AtomicReference<IOException>();
        var tickFailure=new AtomicReference<IOException>();
        var loop=new AtomicReference<TickLoop>();
        var freezeSent=new java.util.concurrent.atomic.AtomicLong(policy.rate().freezeRevision());
        var exits=new ArrayList<Exit>();
        var tracking=new PreparedPeerTracking();
        var plates=new LivePressurePlates();
        var tickSamples=new TickDebugSamples<Slot>();
        var ticketed=new CompletableFuture<TicketedWorld>();
        try(listener;var world=SavedWorldStart.openWithPlayerPoseContinuity(path);
            var storage=Executors.newSingleThreadExecutor(Thread.ofPlatform().name("calcite-cohort-storage").factory());
            var peers=Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("calcite-cohort-connection-",0).factory())) {
            var config=world.configuration(registries,policy.brand());
            var packets=new PreparedJoinPresentation(registries,(ack,placed)->{
                var view=presentation.capture(ack,placed);
                if(!policy.rate().snapshot().equals(view.ticking())||!view.effects().active().isEmpty()||
                        !calcite.game.PlayerEffects.read(placed.savedData()).effects().isEmpty())
                    throw new ProtocolException("cohort presentation requires matching ticks and no active effects");
                return view;
            });
            Thread accept=Thread.ofVirtual().name("calcite-cohort-accept").start(()->{
                while(!gates.stopping()){
                    try{
                        permits.acquire();
                    }catch(InterruptedException stop){Thread.currentThread().interrupt();return;}
                    PreparedCohortListener.Connection connection;
                    try{connection=listener.accept();}
                    catch(SocketTimeoutException timeout){permits.release();continue;}
                    catch(PreparedCohortListener.RejectedConnection rejected){permits.release();continue;}
                    catch(IOException failure){
                        permits.release();
                        if(!gates.stopping()){
                            acceptFailure.set(failure);
                            var ticks=loop.get();if(ticks!=null)ticks.requestStop();
                        }
                        return;
                    }
                    var slot=gates.add(connection);
                    if(slot==null){
                        try{connection.close();}catch(IOException ignored){}
                        permits.release();return;
                    }
                    peers.submit(()->{
                        try{
                            var session=new LoginConfigurationSession(verifier,config,policy.sessionId(),
                                    policy.compressionThreshold(),policy.verifyAddress());
                            var factory=PreparedWorldPlay.verifiedPreparation(receipt->storageResult(storage.submit(()->{
                                var owner=PreparedWorldPlay.prepare(world,receipt.result(),policy.spawnRandom(),
                                        ()->ids.updateAndGet(Math::incrementExact),packets);
                                if(worldFactory!=null){
                                    try{owner.withTicketedWorld(storageResult(ticketed),registries);}
                                    catch(IOException|RuntimeException failure){owner.close();throw failure;}
                                }
                                owner.withCohortCollision(box->clearOfPlayers(gates,owner,box));
                                owner.withCohortRealmChange((from,peer)->afterTick.changedWorld(player(peer),from));
                                owner.withCohortConsumption((peer,item)->afterTick.allowConsumption(player(peer),item));
                                owner.withCohortHeldSelection((peer,oldSlot,requested)->
                                        afterTick.allowHeldSelection(player(peer),oldSlot,requested));
                                owner.withCohortBlockPlacement((pos,against,state)->{
                                    var source=owner.peerState().orElse(null);
                                    if(source==null)return new PlacementDecision(state,true);
                                    return afterTick.blockPlacement(new BlockPlacement(player(source),pos,against,state,false));
                                });
                                owner.withCohortBlockBreak((pos,state,drops)->{
                                    var source=owner.peerState().orElse(null);
                                    if(source==null)return new BreakDecision(true,false);
                                    return afterTick.blockBreak(new BlockBreak(player(source),pos,state,drops,false,false));
                                });
                                owner.withCohortTrackingOutput((source,body,transientPacket)->{
                                    for(var slotView:gates.snapshot()){
                                        var viewer=slotView.owner;
                                        if(viewer==null||viewer==owner||slotView.closed||slotView.finished)continue;
                                        if(tracking.paired(viewer.listedEntity().orElse(-1),source.entity())&&viewer.seesPeer(source)){
                                            if(transientPacket)viewer.sendTransientPeer(body);
                                            else viewer.sendPeer(List.of(body));
                                        }
                                    }
                                });
                                owner.withCohortSound((source,body)->{
                                    for(var slotView:gates.snapshot()){
                                        var viewer=slotView.owner;
                                        if(viewer==null||viewer==owner||slotView.closed||slotView.finished)continue;
                                        var listeningPeer=viewer.peerState().orElse(null);
                                        if(listeningPeer==null||!source.dimension().equals(listeningPeer.dimension()))continue;
                                        var at=source.motion().position();var ear=listeningPeer.motion().position();
                                        double dx=at.x()-ear.x(),dy=at.y()-ear.y(),dz=at.z()-ear.z();
                                        if(dx*dx+dy*dy+dz*dz<16*16)viewer.sendTransientPeer(body);
                                    }
                                });
                                owner.withCohortInput((source,request)->{
                                    var resident=owner.residentTarget(request.entity());
                                    if(resident.isPresent()){
                                        if(afterTick.allowResidentInteraction(new ResidentInteraction(
                                                player(source),resident.orElseThrow(),request))){
                                            if(request.kind()==calcite.wire.PlayPeerInteraction.Kind.ATTACK)
                                                owner.attackResident(request.entity());
                                            else {
                                                var sound=owner.interactResident(request.entity(),request.hand());
                                                if(sound!=null)for(var viewingSlot:gates.snapshot()){
                                                    if(viewingSlot.owner==null||viewingSlot.closed||viewingSlot.owner==owner)continue;
                                                    var peer=viewingSlot.owner.peerState().orElse(null);
                                                    if(peer!=null&&peer.dimension().equals(source.dimension())&&sound.audible(peer.motion().position()))
                                                        viewingSlot.owner.sendPeer(List.of(sound.packet()));
                                                }
                                            }
                                        }
                                        return;
                                    }
                                    if(!tracking.paired(source.entity(),request.entity()))return;
                                    for(var other:gates.snapshot()){
                                        if(other.owner==null||other.closed)continue;
                                        var target=other.owner.peerState().orElse(null);
                                        if(target==null||target.entity()!=request.entity()||
                                                !target.dimension().equals(source.dimension()))continue;
                                        if(inReach(source.motion(),target.motion())){
                                            var interaction=new Interaction(player(source),player(target),request);
                                            if(afterTick.allowInteraction(interaction)){
                                                var hurt=owner.attackPlayer(other.owner,request);
                                                if(hurt.isPresent())for(var viewer:gates.snapshot())if(viewer.owner!=null&&!viewer.closed&&
                                                        viewer.owner!=other.owner&&viewer.owner.seesPeer(target))
                                                    viewer.owner.sendPeer(List.of(hurt.orElseThrow()));
                                            }
                                        }
                                        return;
                                    }
                                });
                                owner.withCohortCommand(command->{
                                    var source=owner.peerState().orElse(null);
                                    if(source==null)return Optional.empty();
                                    var present=new ArrayList<Player>();
                                    var owners=new LinkedHashMap<UUID,PreparedWorldPlay>();
                                    for(var candidate:gates.snapshot())if(candidate.owner!=null&&!candidate.closed&&!candidate.finished)
                                        candidate.owner.peerState().ifPresent(state->{
                                            var p=player(state);present.add(p);owners.put(p.id(),candidate.owner);
                                        });
                                    boolean[] active={true};
                                    Thread caller=Thread.currentThread();
                                    CommandAccess access=new CommandAccess(){
                                        private void check() {
                                            if(!active[0]||Thread.currentThread()!=caller)
                                                throw new IllegalStateException("command access expired");
                                        }
                                        @Override public boolean give(List<UUID> targets,calcite.wire.ScalarItemStacks.Stack item,
                                                int count)throws IOException {
                                            check();
                                            var work=new ArrayList<PreparedWorldPlay.GiveWork>();
                                            for(var id:new java.util.LinkedHashSet<>(targets)){
                                                var target=owners.get(id);
                                                if(target==null)return false;
                                                var plan=target.prepareCommandGive(item,count);
                                                if(plan.isEmpty())return false;
                                                work.add(plan.orElseThrow());
                                            }
                                            for(var plan:work)plan.commit();
                                            return true;
                                        }
                                        @Override public void publishClockChanges()throws IOException {
                                            check();
                                            var worldOwner=Objects.requireNonNull(ticketed.getNow(null),"world not opened");
                                            sendClockChanges(worldOwner.drainClockUpdates(registries),owners.values(),afterTick);
                                        }
                                        @Override public void sprintFinished(TickRate.Report report)throws IOException {
                                            check();
                                            reportSprint(report,ticketed.getNow(null),afterTick,gates);
                                        }
                                        @Override public void tickingState(TickRate.Snapshot state) {
                                            check();
                                            var packet=List.of(calcite.wire.PlayLevelInfoPackets.writeTickingState(
                                                    new calcite.wire.PlayLevelInfoPackets.TickingState(state.rate(),state.frozen())));
                                            for(var target:owners.values())target.sendPeer(packet);
                                            freezeSent.set(policy.rate().freezeRevision());
                                        }
                                        @Override public void tickingStep(int steps) {
                                            check();
                                            var packet=List.of(calcite.wire.PlayLevelInfoPackets.writeTickingStep(steps));
                                            for(var target:owners.values())target.sendPeer(packet);
                                        }
                                    };
                                    try{return afterTick.command(player(source),command,List.copyOf(present),access);}
                                    finally{active[0]=false;}
                                });
                                owner.withCohortCommandTree(afterTick::commandTree);
                                return owner;
                            })),owner->gates.publish(slot,owner));
                            connection.run(session,factory);
                        }catch(IOException|RuntimeException failure){slot.failure=failure;}
                        finally{slot.finished=true;}
                    });
                }
            });
            try(var ticks=new TickLoop(policy.rate(),now->{
                var current=loop.get();
                try{
                    if(acceptFailure.get()!=null)throw acceptFailure.get();
                    long number=current.completedTicks()+1;
                    if(worldFactory!=null){
                        if(!ticketed.isDone()){
                            try{
                                var opened=Objects.requireNonNull(worldFactory.open(world));
                                try{opened.bindEntityIds(()->ids.updateAndGet(Math::incrementExact));}
                                catch(IOException|RuntimeException failure){try{opened.close();}catch(IOException close){failure.addSuppressed(close);}throw failure;}
                                ticketed.complete(opened);
                            }
                            catch(IOException|RuntimeException failure){ticketed.completeExceptionally(failure);throw failure;}
                            afterTick.worldOpened(ticketed.getNow(null));
                        }
                    }
                    var report=policy.rate().takeCompletedSprint();
                    if(report!=null){
                        var worldOwner=ticketed.getNow(null);
                        reportSprint(report,worldOwner,afterTick,gates);
                        var state=policy.rate().snapshot();
                        var packet=List.of(calcite.wire.PlayLevelInfoPackets.writeTickingState(
                                new calcite.wire.PlayLevelInfoPackets.TickingState(state.rate(),state.frozen())));
                        broadcastActive(gates,afterTick,packet);
                        freezeSent.set(policy.rate().freezeRevision());
                        if(worldOwner!=null)worldOwner.bringAutosaveForward(policy.rate().autosaveInterval(false));
                    }
                    afterTick.beforeTick(number);
                    // Retire exits that arrived between ticks before levels use their previous positions.
                    for(var slot:gates.snapshot())if(slot.finished)slot.closeOwner();
                    if(worldFactory!=null)tickSamples.begin(now,current.previousWorkNanos(),
                            slot->eligibleTickDebug(slot,afterTick),(slot,packet)->slot.owner.sendPeer(packet));
                    if(worldFactory!=null){
                        var tickWorld=ticketed.getNow(null);
                        runWorldPhase(tickWorld,number,age->broadcastActive(gates,afterTick,age));
                        sendWeatherChanges(tickWorld.drainWeatherUpdates(),gates,afterTick);
                    }
                    var live=new ArrayList<PreparedWorldPlay>();
                    for(var slot:gates.snapshot()){
                        if(slot.landing!=null&&(slot.finished||slot.closed||slot.landing.isDone())){
                            var request=slot.transfer;boolean moved=false;String failure=null;String from=null;
                            if(slot.finished||slot.closed){slot.landing.cancel(false);failure="player left before transfer";}
                            else try{
                                var state=slot.owner.peerState().orElse(null);
                                if(state==null)failure="player is not in Play";
                                else {
                                    from=state.dimension();
                                    moved=slot.owner.transferTicketed(request,storageResult(slot.landing),tracking.spawnedFor(state.entity()));
                                    if(moved)tracking.resetSpawned(state.entity());
                                    else failure="transfer is not available for this player";
                                }
                            }catch(IOException|RuntimeException rejected){failure=Objects.toString(rejected.getMessage(),"transfer failed");}
                            slot.landing=null;slot.transfer=null;
                            if(moved)slot.owner.publishedRealmChange(from);
                            afterTick.transferred(new TransferResult(request,moved,Optional.ofNullable(failure)));
                        }
                        if(slot.finished){
                            slot.closeOwner();
                            if(slot.write==null){
                                var owner=slot.owner;
                                boolean allowed=slot.failure==null;
                                slot.write=storage.submit(()->owner!=null&&owner.flushVerifiedPose(allowed));
                            }
                            if(slot.write.isDone()){
                                try{collect(slot,exits);}
                                catch(InterruptedException interrupted){
                                    Thread.currentThread().interrupt();
                                    throw new IOException("cohort storage collection interrupted",interrupted);
                                }
                                gates.remove(slot);permits.release();
                            }
                        }else if(slot.owner!=null&&!slot.closed){
                            try{
                                if(!afterTick.allowPlayer(slot.owner.peerId())){slot.closeOwner();continue;}
                                slot.owner.tick(TimeUnit.NANOSECONDS.toMillis(now));live.add(slot.owner);
                            }
                            catch(RuntimeException failure){
                                if(failure instanceof calcite.plugin.CalciteV1WorldBlocks.CommitFailure)throw failure;
                                slot.failure=failure;slot.closeOwner();
                            }
                        }
                    }
                    if(publications!=null){
                        var changes=publications.drain();
                        for(var owner:live){
                            var publishedPackets=LiveBlockPublications.packetsFor(changes,owner::seesChunk);
                            if(!publishedPackets.isEmpty())owner.sendPeer(publishedPackets);
                        }
                    }
                    if(worldFactory!=null) {
                        sendClockChanges(ticketed.getNow(null).drainClockUpdates(registries),live,afterTick);
                        var difficulty=ticketed.getNow(null).drainDifficultyUpdate();
                        if(difficulty.isPresent())for(var owner:live)owner.sendPeer(List.of(difficulty.orElseThrow()));
                    }
                    long freezeRevision=policy.rate().freezeRevision();
                    if(freezeSent.getAndSet(freezeRevision)!=freezeRevision){
                        var rate=policy.rate().snapshot();
                        var state=List.of(calcite.wire.PlayLevelInfoPackets.writeTickingState(
                                new calcite.wire.PlayLevelInfoPackets.TickingState(rate.rate(),rate.frozen())));
                        for(var owner:live)owner.sendPeer(state);
                    }
                    tracking.update(live);
                    var players=new ArrayList<Player>();
                    for(var owner:live)owner.peerState().ifPresent(p->players.add(
                            new Player(p.tab().id(),p.tab().name(),p.entity(),p.dimension(),p.motion(),p.level(),
                                    p.food(),p.saturation(),p.selectedSlot(),p.health())));
                    if(worldFactory!=null)plates.update(ticketed.getNow(null),players);
                    for(var request:List.copyOf(afterTick.transfers(number,List.copyOf(players)))){
                        Slot selected=null;
                        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.finished&&!slot.closed&&slot.owner.peerId().equals(request.player())){
                            selected=slot;break;
                        }
                        if(selected==null||selected.landing!=null){
                            afterTick.transferred(new TransferResult(request,false,Optional.of("player unavailable or transfer already pending")));
                        }else{
                            var owner=selected.owner;selected.transfer=request;
                            selected.landing=storage.submit(()->owner.prepareTicketedLanding(request));
                        }
                    }
                    finishChunkBarrier(()->tracking.tickPlayerList(live),live,
                            owner->worldFactory!=null&&afterTick.allowPlayer(owner.peerId()),PreparedWorldPlay::sendChunksAtBarrier);
                    if(!afterTick.continuePlaying(number,List.copyOf(players)))current.requestStop();
                    else if(number>=policy.tickBudget())throw new IOException("cohort tick budget exhausted");
                    else if(worldFactory!=null){
                        ticketed.getNow(null).completedTick(policy.rate().autosaveInterval(true));
                        tickSamples.finish(gates.snapshot().stream().filter(slot->eligibleTickDebug(slot,afterTick)).toList());
                    }
                    return true;
                }catch(IOException|RuntimeException failure){
                    tickFailure.set(failure instanceof IOException io?io:new IOException("cohort owner failed",failure));
                    current.requestStop();return false;
                }
            },ignored->{},()->{
                var slots=gates.stop();
                // A listener or stopping callback failure does not invalidate a healthy player's snapshot.
                var failureBeforeStop=tickFailure.get();
                boolean publishPlayers=failureBeforeStop==null||failureBeforeStop==acceptFailure.get();
                try{listener.stopAccepting();}catch(IOException failure){acceptFailure.compareAndSet(null,failure);}
                try{afterTick.stopped();}
                catch(IOException|RuntimeException failure){tickFailure.compareAndSet(null,
                        failure instanceof IOException io?io:new IOException("cohort stop callback failed",failure));}
                for(var slot:slots){
                    if(slot.landing!=null){
                        slot.landing.cancel(false);
                        try{afterTick.transferred(new TransferResult(slot.transfer,false,Optional.of("world stopped before transfer")));}
                        catch(IOException|RuntimeException failure){tickFailure.compareAndSet(null,
                                failure instanceof IOException io?io:new IOException("transfer callback failed",failure));}
                        slot.landing=null;slot.transfer=null;
                    }
                    slot.closeOwner(publishPlayers&&!slot.finished&&slot.failure==null);
                }
                if(worldFactory!=null&&!ticketed.isDone())
                    ticketed.completeExceptionally(new IOException("cohort stopped before world initialization"));
                try{
                    drainPlayers(slots,storage,policy.drainTimeout(),exits,publishPlayers);
                }catch(InterruptedException interrupted){
                    Thread.currentThread().interrupt();
                    tickFailure.compareAndSet(null,new IOException("cohort player drain interrupted",interrupted));
                }catch(IOException failed){tickFailure.compareAndSet(null,failed);}
                finally{
                    if(worldFactory!=null&&!ticketed.isCompletedExceptionally()){
                        try{ticketed.getNow(null).close();}
                        catch(IOException|RuntimeException failure){tickFailure.compareAndSet(null,
                                failure instanceof IOException io?io:new IOException("ticketed world close failed",failure));}
                    }
                }
            },policy.watchdog())){
                loop.set(ticks);ticks.start();ticks.awaitStopped();
                if(ticks.failure().isPresent())throw new IOException("cohort owner stopped unexpectedly",ticks.failure().orElseThrow());
                if(tickFailure.get()!=null)throw tickFailure.get();
                if(acceptFailure.get()!=null)throw acceptFailure.get();
                accept.interrupt();accept.join();
                return new Completion(ticks.completedTicks(),exits);
            }finally{
                gates.stop();accept.interrupt();
                try{listener.close();}finally{accept.join();}
            }
        }
    }

    /** Save each detached player in admission order before the shared world flush (CAL-1416). */
    @FunctionalInterface interface BeforeChunks {void run()throws IOException;}

    static <Peer> void finishChunkBarrier(BeforeChunks listPhase,List<Peer> peers,
            java.util.function.Predicate<Peer> eligible,java.util.function.Consumer<Peer> publishChunks)throws IOException {
        listPhase.run();
        for(var peer:peers)if(eligible.test(peer))publishChunks.accept(peer);
    }

    private static void sendClockChanges(java.util.Map<String,byte[]> updates,
            java.util.Collection<PreparedWorldPlay> peers,AfterTick actions) {
        if(updates.isEmpty())return;
        for(var peer:peers)if(actions.allowPlayer(peer.peerId())){
            var state=peer.peerState().orElse(null);
            if(state==null)continue;
            var packet=updates.get(state.dimension());
            if(packet!=null)peer.sendPeer(List.of(packet));
        }
    }

    private static void sendWeatherChanges(java.util.Map<String,List<byte[]>> updates,Gates gates,AfterTick actions) {
        if(updates.isEmpty())return;
        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished&&actions.allowPlayer(slot.owner.peerId())){
            var state=slot.owner.peerState().orElse(null);
            if(state==null)continue;
            var packets=updates.get(state.dimension());
            if(packets!=null)slot.owner.sendPeer(packets);
        }
    }

    private static boolean eligibleTickDebug(Slot slot,AfterTick actions) {
        if(slot.owner==null||slot.finished||slot.closed||!slot.owner.requestsTickTime())return false;
        var id=slot.owner.peerId();
        return actions.allowPlayer(id)&&actions.operatorLevel(id)>0;
    }

    private static void broadcastActive(Gates gates,AfterTick actions,List<byte[]> packets) {
        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished
                &&actions.allowPlayer(slot.owner.peerId())&&slot.owner.peerState().isPresent())
            slot.owner.sendPeer(packets);
    }

    static void runWorldPhase(TicketedWorld world,long number,java.util.function.Consumer<List<byte[]>> broadcastAge)
            throws IOException {
        world.settleBeforeGlobalPhase();
        var age=world.periodicTime(number);
        if(age.isPresent())broadcastAge.accept(List.of(age.orElseThrow()));
        world.tick();
    }

    private static void reportSprint(TickRate.Report report,TicketedWorld world,AfterTick actions,Gates gates)throws IOException {
        System.out.println("Sprint completed with "+report.ticksPerSecond()+" ticks per second, or "
                +report.millisecondsPerTick()+" ms per tick");
        if(world==null||!world.sprintReportToOperators())return;
        byte[] body=StockPlayerCommands.sprintAdminReport(report);
        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished){
            var peer=slot.owner.peerState().orElse(null);
            if(peer!=null&&actions.operatorLevel(peer.tab().id())>0&&actions.allowPlayer(peer.tab().id()))
                slot.owner.sendSystemChat(body);
        }
    }

    private static void drainPlayers(List<Slot> slots,ExecutorService storage,Duration timeout,List<Exit> exits,
                                     boolean publishPlayers)
            throws InterruptedException,IOException {
        long deadline=System.nanoTime()+timeout.toNanos();
        for(var slot:slots){
            while(!slot.finished&&System.nanoTime()-deadline<0)Thread.sleep(1);
            if(!slot.finished){
                var timeoutFailure=new IOException("cohort connection did not drain");
                slot.failure=timeoutFailure;
                try{slot.connection.close();}
                catch(IOException close){timeoutFailure.addSuppressed(close);}
            }
        }
        long closedDeadline=deadline+TimeUnit.SECONDS.toNanos(5);
        IOException unfinished=null;
        for(var slot:slots){
            while(!slot.finished&&System.nanoTime()-closedDeadline<0)Thread.sleep(1);
            if(!slot.finished){
                var failure=new IOException("cohort connection did not stop after close");
                if(unfinished==null)unfinished=failure;else unfinished.addSuppressed(failure);
                continue;
            }
            if(slot.write==null){
                var owner=slot.owner;
                // Native saves these players before sending the shutdown notification.
                boolean allowed=publishPlayers&&owner!=null&&(slot.failure==null||owner.hasVerifiedServerStopSnapshot());
                slot.write=storage.submit(()->owner!=null&&owner.flushVerifiedPose(allowed));
            }
            collect(slot,exits);
        }
        if(unfinished!=null)throw unfinished;
    }

    private static void collect(Slot slot,List<Exit> exits)throws InterruptedException {
        boolean saved=false;
        try{saved=slot.write.get();}
        catch(ExecutionException failure){slot.failure=failure.getCause();}
        var state=slot.owner==null?Optional.<UUID>empty():Optional.of(slot.owner.peerId());
        exits.add(new Exit(state,saved,Optional.ofNullable(slot.failure).map(Throwable::getMessage)));
    }

    private static Player player(PreparedWorldPlay.PeerState state){
        return new Player(state.tab().id(),state.tab().name(),state.entity(),state.dimension(),state.motion(),state.level(),
                state.food(),state.saturation(),state.selectedSlot(),state.health());
    }

    /** Called on the world owner, using only authoritative player boxes in the same dimension. */
    private static boolean clearOfPlayers(Gates gates,PreparedWorldPlay source,calcite.game.Aabb box) {
        var actor=source.peerState().orElse(null);
        if(actor==null)return false;
        for(var slot:gates.snapshot()){
            if(slot.owner==null||slot.owner==source||slot.closed)continue;
            var other=slot.owner.peerState().orElse(null);
            if(other!=null&&other.dimension().equals(actor.dimension())&&other.motion().box().intersects(box))return false;
        }
        return true;
    }

    private static boolean inReach(AuthoritativeMovement.Snapshot source,AuthoritativeMovement.Snapshot target){
        var p=source.position();var body=source.profile().body();var b=target.box();
        double eye=p.y()+body.pose().eyeHeight(body.scale());
        double x=Math.max(0,Math.max(b.minX()-p.x(),p.x()-b.maxX()));
        double y=Math.max(0,Math.max(b.minY()-eye,eye-b.maxY()));
        double z=Math.max(0,Math.max(b.minZ()-p.z(),p.z()-b.maxZ()));
        return x*x+y*y+z*z<36;
    }

    private static <T> T storageResult(Future<T> future)throws IOException {
        boolean interrupted=false;
        try{
            for(;;)try{return future.get();}
            catch(InterruptedException stop){interrupted=true;}
            catch(ExecutionException failure){
                if(failure.getCause() instanceof IOException io)throw io;
                throw new IOException("cohort storage preparation failed",failure.getCause());
            }
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }
}
