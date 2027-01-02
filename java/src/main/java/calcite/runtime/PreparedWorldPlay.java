package calcite.runtime;

import calcite.wire.SharedPlayPackets;

import calcite.game.PlayerInventory;
import calcite.game.AnimalGrowth;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockRaycast;
import calcite.game.MovementCollisionWorld;
import calcite.game.MovementShapeCatalog;
import calcite.game.PlayMotionBinding;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerEffects;
import calcite.game.Vec3;
import calcite.wire.ConfigurationPackets.ClientInformation;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginConfigurationSession.VerifiedFinish;
import calcite.wire.LoginConfigurationSession.VerifiedPlay;
import calcite.wire.LoginConfigurationSession.VerifiedPreparation;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PinnedStockRecipeBook;
import calcite.wire.PinnedStockRecipeUpdate;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayPreChunkJoin;
import calcite.wire.PlaySoundPackets;
import calcite.wire.PlayWorldPackets;
import calcite.wire.ProtocolException;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemUseData;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.BiFunction;

/** One explicit headless admission to a prepared saved Overworld. It never opens a listener. */
public final class PreparedWorldPlay implements AutoCloseable {
    private java.util.random.RandomGenerator replayRandom;
    private BoundedPlayTranscript.PlayChannels playChannels,configurationChannels;
    private Consumer<byte[]> tabHatAudience;
    private ClientInformation clientAppearance=ClientInformation.defaults();
    private int dirtyAppearance;
    private List<PlayEntityMetadata.Field> pairedAppearance=List.of();
    void withCohortHat(Consumer<byte[]> audience){
        if(peerUsed.get()||tabHatAudience!=null)throw new IllegalStateException("tab hat audience already bound");
        tabHatAudience=Objects.requireNonNull(audience);
    }

    private byte[] updateAppearance(ClientInformation received)throws IOException{
        boolean wasHat=(clientAppearance.modelCustomisation()&64)!=0;
        dirtyAppearance|=PlayClientOptions.appearanceChanges(clientAppearance,received);
        clientAppearance=received;
        boolean next=(received.modelCustomisation()&64)!=0;
        if(next==wasHat)return null;
        var subject=entry.tail().self().withHat(next);
        var packet=calcite.wire.PlayPlayerListPacket.writeUpdate(new calcite.wire.PlayPlayerListPacket.Update(
                calcite.wire.PlayPlayerListPacket.HAT,List.of(subject)));
        tabHatAudience.accept(packet);
        return packet;
    }
    byte[] takeDirtyAppearance()throws IOException{
        if(dirtyAppearance==0||!entityInLevel())return null;
        var fields=PlayClientOptions.appearanceFields(clientAppearance,dirtyAppearance);
        pairedAppearance=PlayClientOptions.appearanceFields(clientAppearance,
                PlayClientOptions.appearanceChanges(ClientInformation.defaults(),clientAppearance));
        dirtyAppearance=0;
        return PlayEntityMetadata.write(new PlayEntityMetadata.Update(entry.join().entityId(),fields));
    }

    void withCohortReadTurns(java.util.function.Consumer<Runnable> turns){
        if(peerUsed.get())throw new IllegalStateException("Play already started");
        play.withGlobalReadTurns(turns);
    }
    void withCohortChannels(BoundedPlayTranscript.PlayChannels listener){
        if(peerUsed.get()||playChannels!=null)throw new IllegalStateException("play channels already bound");
        playChannels=Objects.requireNonNull(listener);
    }
    void withCohortConfigurationChannels(BoundedPlayTranscript.PlayChannels listener){
        if(peerUsed.get()||configurationChannels!=null)throw new IllegalStateException("configuration channels already bound");
        configurationChannels=Objects.requireNonNull(listener);
    }
    private Consumer<calcite.wire.ConfigurationPackets.ResourcePackReply> resourcePackStatus;
    private java.util.function.BooleanSupplier listensWear;
    private Consumer<List<PreparedCohortService.StockWear>> wearObserver;
    void withCohortWear(java.util.function.BooleanSupplier listens,Consumer<List<PreparedCohortService.StockWear>> observer){
        if(peerUsed.get()||wearObserver!=null)throw new IllegalStateException("wear observer already bound");
        listensWear=Objects.requireNonNull(listens);wearObserver=Objects.requireNonNull(observer);
    }
    private java.util.function.BooleanSupplier listensCrafts;
    private StockPlayInventoryOwner.CraftObserver craftObserver;
    void withCohortCommittedCrafts(java.util.function.BooleanSupplier listens,StockPlayInventoryOwner.CraftObserver observer){
        if(peerUsed.get()||craftObserver!=null)throw new IllegalStateException("craft observer already bound");
        listensCrafts=Objects.requireNonNull(listens);craftObserver=Objects.requireNonNull(observer);
    }
    private LoginConfigurationSession.ResourcePackObserver registryPackStatus;
    private AuthoritativeMovement.MoveGate cohortMovement;
    private calcite.plugin.CalciteV1AdmissionView.Net cohortConnection;

    void withCohortConnection(calcite.plugin.CalciteV1AdmissionView.Net connection){
        if(peerUsed.get()||cohortConnection!=null||connection.peer()==null||connection.state()==null||
                connection.protocolState()!=calcite.plugin.CalciteV1AdmissionView.PLAY)
            throw new IllegalStateException("connection already bound, started or not in play");
        cohortConnection=connection;
    }

    private ReplayInputTape stockViewAudit;
    private long stockViewConnection;

    /** Bind the tape before publishing the prepared peer to its owner. */
    void withCohortReplay(ReplayInputTape tape,long connection){
        if(peerUsed.get()||replayRandom!=null)throw new IllegalStateException("replay already bound or started");
        Objects.requireNonNull(tape);
        if(tape.stockViewAudit()&&(tape.mode()==ReplayInputTape.Mode.RECORD||tape.stockAuditReplay())){
            stockViewAudit=tape;stockViewConnection=connection;
            play.withStockPlayOpening(tape,connection);
        }
        replayRandom=tape::randomLong;
        play.observeOwnerPackets(packet->tape.playPacket(connection,packet));
        play.observeOwnerOutput(packet->{
            try{tape.sent(connection,packet);}
            catch(ProtocolException malformed){throw new IllegalStateException("invalid outbound Play packet",malformed);}
        });
    }
    private void stockPlay(StockPlayReceipt.Kind kind,byte[] fields)throws IOException{
        if(stockViewAudit!=null)stockViewAudit.stockPlay(new StockPlayReceipt(stockViewConnection,admitted.profile().id(),kind,fields));
    }
    private Optional<StockPlayReceipt> peekStockPlay(StockPlayReceipt.Kind kind)throws IOException{
        return stockViewAudit.peekStockPlay(stockViewConnection,admitted.profile().id(),kind);
    }
    // Bound to the actual Ready.spawn constructor receipt once. Ordinary
    // view/realm moves keep this owner; a successful native replacement
    // consumes a new constructor. A replay retains its recorded stream.
    private StockPlayerRandom stockPlayerRandom;
    private java.util.random.RandomGenerator gameplayRandom(){
        if(replayRandom!=null)return replayRandom;
        return stockPlayerRandom!=null&&stockPlayerRandom.available()
                ?stockPlayerRandom:java.util.concurrent.ThreadLocalRandom.current();
    }
    private java.util.random.RandomGenerator unprovedPlayerRandom(){
        if(stockPlayerRandom!=null)stockPlayerRandom.unproved();
        return gameplayRandom();
    }
    // Sound packet seeds are a level publication owner's draws, not
    // Living's private random. Detached/replay output behavior stays put.
    private long gameplaySoundSeed(){
        if(replayRandom!=null)return replayRandom.nextLong();
        if(stockPlayerRandom!=null&&ticketWorld!=null&&entry!=null){
            try{
                var seeds=ticketWorld.liveHooks(currentDimension(entry.join().dimension()))
                        .map(LiveSimulationHooks::stockLevelSoundSeeds).orElse(null);
                if(seeds!=null)return seeds.getAsLong();
            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        return java.util.concurrent.ThreadLocalRandom.current().nextLong();
    }
    private List<java.security.PublicKey> cohortChatKeys;
    private PlaySignedChatAudience cohortChatAudience;

    /** Bind the shared world-owner chat audience before the verified Play handoff. */
    void withCohortChat(List<java.security.PublicKey> keys,PlaySignedChatAudience audience) {
        if(peerUsed.get()||cohortChatAudience!=null)throw new IllegalStateException("cohort chat already bound");
        cohortChatKeys=List.copyOf(keys);
        if(cohortChatKeys.isEmpty())throw new IllegalArgumentException("chat certificate authorities required");
        cohortChatAudience=Objects.requireNonNull(audience);
    }
    void deliverSignedCommand(UUID sender,calcite.wire.AuthenticatedPlayChat.MessageAccepted message,
            UUID recipient,String chatType,calcite.wire.NbtCodec.Tag senderName,
            Optional<calcite.wire.NbtCodec.Tag> targetName,Optional<calcite.wire.NbtCodec.Tag> shown)throws IOException {
        if(cohortChatAudience==null)throw new IllegalStateException("no signed chat audience");
        cohortChatAudience.deliverCommand(sender,message,recipient,chatType,senderName,targetName,shown);
    }
    public static final int VIEW_RADIUS = 2;
    private static final Duration WAIT = Duration.ofSeconds(5);

    @FunctionalInterface public interface JoinPackets {
        /** The caller supplies presentation data using the session's final options. */
        Presentation snapshot(Result connection, SavedWorldStart.Prepared saved, PlayerPlacement.Join joined,
                              PlayJoinBootstrap.PlayerPosition position) throws IOException;
    }

    public record Presentation(PlayJoinBootstrap.Bootstrap bootstrap,PlayPreChunkJoin tail,List<byte[]> initialState,
                               PreparedSavedRecipeBook liveBook) {
        public Presentation(PlayJoinBootstrap.Bootstrap bootstrap,PlayPreChunkJoin tail){this(bootstrap,tail,List.of(),null);}
        public Presentation(PlayJoinBootstrap.Bootstrap bootstrap,PlayPreChunkJoin tail,List<byte[]> initialState){
            this(bootstrap,tail,initialState,null);
        }
        public Presentation { Objects.requireNonNull(bootstrap); Objects.requireNonNull(tail);initialState=List.copyOf(initialState); }
    }

    public interface LocalPeer extends BoundedPlayTranscript.PacketChannel {
        void acknowledgePreparedSpawn() throws IOException;
        /** The complete join bodies are ready before this callback; chunk streaming starts after it returns. */
        void joined(PlayJoinBootstrap.Bootstrap bootstrap, List<byte[]> beforeChunks) throws IOException;
    }

    /** Only trusted prepared callers may settle a changed slot inside this owner's active turn. */
    @FunctionalInterface interface LocalSlotVeto {
        boolean keep(UUID player, int entity, AuthoritativeMovement.Snapshot snapshot, int oldSlot, int requested);
    }

    @FunctionalInterface public interface VerifiedOwner {
        /** The caller stages storage preparation from this existing verifier-bound receipt. */
        PreparedWorldPlay prepare(VerifiedPreparation preparation) throws IOException;
    }

    private record Entry(PlayerPlacement.Join join, AuthoritativeMovement motion, PlayPreChunkJoin tail,
                         PlayContainerPackets.ContentUpdate<Stack> stock, List<byte[]> beforeChunks,
                         PreparedFreshRecipeBook freshBook, PreparedOrdinaryHelp ordinaryHelp) {}
    private record FreshRecipes(PinnedStockRecipeUpdate update, PinnedStockRecipeBook catalog) {}
    private record Regeneration(BooleanSupplier tracker, Consumer<PlayerEffects.Changed<Void>> criteria) {}
    private record SavedRecipes(PinnedStockRecipeUpdate update, PinnedStockRecipeBook catalog) {}
    private enum VerifiedInput { NONE, CLIENT_OPTIONS, ORDINARY_HELP }
    private record VerifiedJoin(VerifiedFinish finish, VerifiedInput input) {
        Result result() { return finish.result(); }
    }

    private final Result admitted;
    private final IntSupplier replayEntityIds;
    private final JoinPackets replayPackets;
    private PlayerPlacement replayPlacement;
    private Result replayFinal;
    private ReplayInputTape replayTape;
    private long replayConnection;
    private boolean replayStarted;
    private final SavedWorldStart world;
    private final SavedWorldStart.PlayerSession lease;
    private final SavedWorldStart.Prepared prepared;
    private final PreparedWorldEdit editable;
    private final boolean dryWalking;
    private final boolean peerPlacement;
    private final FreshRecipes freshRecipes;
    private SavedRecipes savedRecipes; // Assigned only on the storage lane, before publishing this owner.
    private PreparedSavedRecipeBook savedRecipeBook; // Owner-only.
    private PreparedLocalPresence localPresence; // Configured only before local admission.
    @FunctionalInterface interface RealmChange {
        void published(String from,PeerState player)throws IOException;
    }
    private RealmChange realmChange;
    @FunctionalInterface interface HeldSelection {
        boolean allow(PeerState player,int oldSlot,int desiredSlot)throws IOException;
    }
    private HeldSelection heldSelection;
    @FunctionalInterface interface Consumption {
        boolean allow(PeerState player,Stack item)throws IOException;
    }
    private Consumption consumption;
    @FunctionalInterface interface DirectItemUse {
        PreparedCohortService.DirectUseDecision decide(PeerState player,calcite.game.PlayerBlockUse.Hand hand,
                                                        Stack item,boolean sneaking)throws IOException;
    }
    private java.util.function.BooleanSupplier listensForDirectItemUse;
    private DirectItemUse directItemUse;
    @FunctionalInterface interface HealCallback {
        LiveItemEntities.HealDecision offer(PeerState player,float amount,String reason)throws IOException;
    }
    private java.util.function.BooleanSupplier listensForPlayerHeal;
    private HealCallback cohortHeal;
    private java.util.function.BooleanSupplier listensEffectRemoval;
    private java.util.function.Consumer<calcite.game.MobEffects.Kind> effectRemoval;

    private PeerInput peerInput;
    private TrackedOutput trackedOutput;
    private java.util.function.BiConsumer<PeerState,LiveSnowballs.View> peerStockSnowball;
    void withCohortStockSnowball(java.util.function.BiConsumer<PeerState,LiveSnowballs.View> audience){
        if(peerUsed.get()||peerStockSnowball!=null)throw new IllegalStateException("stock snowball audience already bound");
        peerStockSnowball=Objects.requireNonNull(audience);
    }
    private List<byte[]> pairStockSnowballPackets(PeerState source,LiveSnowballs.View shot){
        bindOwner();
        var viewer=peerState().orElse(null);
        if(viewer==null||ticketLevel==null||snowballTracker==null||!viewer.dimension().equals(source.dimension())
                ||!shot.nativeLaunch()||!Objects.equals(shot.owner(),source.tab().id()))return List.of();
        try{
            var items=ticketWorld.liveItems(viewer.dimension()).orElse(null);
            if(items==null)return List.of();
            var bursts=items.snowballBursts();
            long currentBurst=bursts.isEmpty()?0:bursts.getLast().serial();
            return snowballTracker.pairStockLaunch(shot,viewer.motion().position(),play.preparedViewRadius(),
                    play::preparedViewContains,ticketLevel::entitiesListed,source.entity(),currentBurst);
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    void pairStockSnowball(PeerState source,LiveSnowballs.View shot){
        var packets=pairStockSnowballPackets(source,shot);
        if(!packets.isEmpty())play.emitPreparedPeer(packets);
    }
    /** One phase of an actual same-realm conversion. Use this viewer's
     * normal sent/listed chunks and existing trackers, never another peer's
     * visibility or the acting peer's tracking authority. */
    void presentMooshroomConversion(PeerState source,LiveItemEntities.MooshroomPublication receipt,int phase)throws IOException{
        bindOwner();var viewer=peerState().orElse(null);
        if(viewer==null||!entityInLevel()||!viewer.dimension().equals(source.dimension())||ticketWorld==null||ticketLevel==null)return;
        var items=ticketWorld.liveItems(viewer.dimension()).orElse(null);
        if(items==null)return;
        List<byte[]> packets=List.of();int drops=receipt.drops().size();
        if(phase>=0&&phase<drops&&itemTracker!=null)
            packets=itemTracker.pairMooshroomDrop(items,receipt,phase,viewer.motion().position(),play.preparedViewRadius(),
                    play::preparedViewContains,ticketLevel::entitiesListed);
        else if(phase==drops&&residentMobTracker!=null)
            packets=residentMobTracker.pairConvertedMooshroom(items,receipt,viewer.motion().position(),play.preparedViewRadius(),
                    play::preparedViewContains,ticketLevel::entitiesListed);
        else if(phase==drops+1&&residentMobTracker!=null)packets=residentMobTracker.removeConvertedMooshroom(items,receipt);
        if(!packets.isEmpty())sendPeer(packets);
    }
    private java.util.function.BiConsumer<PeerState,LiveFireworks.View> peerStockRocket;
    void withCohortStockRocket(java.util.function.BiConsumer<PeerState,LiveFireworks.View> audience){
        if(peerUsed.get()||peerStockRocket!=null)throw new IllegalStateException("stock ground rocket audience already bound");
        peerStockRocket=Objects.requireNonNull(audience);
    }
    private List<byte[]> pairStockRocketPackets(PeerState source,LiveFireworks.View shot){
        bindOwner();var viewer=peerState().orElse(null);
        if(viewer==null||ticketLevel==null||fireworkTracker==null||!viewer.dimension().equals(source.dimension())||
                !shot.nativeLaunch()||!Objects.equals(source.tab().id(),shot.owner()))return List.of();
        try{
            var items=ticketWorld.liveItems(viewer.dimension()).orElse(null);if(items==null)return List.of();
            var events=items.fireworkEvents();long latest=events.isEmpty()?0:events.getLast().serial();
            return fireworkTracker.pairStockLaunch(shot,viewer.motion().position(),play.preparedViewRadius(),play::preparedViewContains,
                    ticketLevel::entitiesListed,source.entity(),latest);
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    void pairStockRocket(PeerState source,LiveFireworks.View shot){
        var packets=pairStockRocketPackets(source,shot);if(!packets.isEmpty())play.emitPreparedPeer(packets);
    }
    private java.util.function.BiConsumer<PeerState,calcite.wire.PlayParticlePackets.Update> peerMeleeParticles;
    void withCohortMeleeParticles(java.util.function.BiConsumer<PeerState,calcite.wire.PlayParticlePackets.Update> audience){
        if(peerUsed.get()||peerMeleeParticles!=null)throw new IllegalStateException("stock melee audience already bound");
        peerMeleeParticles=Objects.requireNonNull(audience);
    }
    private java.util.function.BiConsumer<PeerState,LiveItemEntities.StockPrimaryStrike> peerResidentStrike;
    void withCohortResidentStrike(java.util.function.BiConsumer<PeerState,LiveItemEntities.StockPrimaryStrike> audience){
        if(peerUsed.get()||peerResidentStrike!=null)throw new IllegalStateException("resident strike audience already bound");
        peerResidentStrike=Objects.requireNonNull(audience);
    }
    void presentStockResidentStrike(PeerState source,LiveItemEntities.StockPrimaryStrike hit){
        bindOwner();var viewer=peerState().orElse(null);
        if(viewer==null||!viewer.dimension().equals(source.dimension())||residentMobTracker==null||
                !residentMobTracker.primaryStrike(hit))return;
        var packets=new ArrayList<byte[]>();
        try{
            if(hit.full()){
                int type=ticketRegistries.networkId("minecraft:damage_type","minecraft:player_attack").orElseThrow();
                packets.add(new calcite.wire.PlayCombatPackets.Damage(hit.target().entity(),type,OptionalInt.of(source.entity()),
                        OptionalInt.of(source.entity()),Optional.empty()).encode());
            }
            if(hit.afterHealth()<=0)packets.add(PlayJoinBootstrap.writeEntityEvent(
                    new PlayJoinBootstrap.EntityEvent(hit.target().entity(),(byte)3)));
        }catch(ProtocolException failure){throw new java.io.UncheckedIOException(failure);}
        if(!packets.isEmpty())sendPeer(packets);
    }
    private java.util.function.BiConsumer<PeerState,byte[]> peerSound;
    private LiveBlockPublications consumePublications;
    void withConsumablePublications(LiveBlockPublications publications){
        if(peerUsed.get()||consumePublications!=null)throw new IllegalStateException("consumption publication already bound");
        consumePublications=Objects.requireNonNull(publications);
    }
    @FunctionalInterface interface PeerSweep {
        void sweep(PeerState source,calcite.game.Aabb primary,int excluded,float damage)throws IOException;
    }
    private PeerSweep peerSweep;
    void withCohortSweep(PeerSweep sweep) {
        if(peerUsed.get()||peerSweep!=null)throw new IllegalStateException("sweep already bound");
        peerSweep=Objects.requireNonNull(sweep);
    }
    private PeerCommand peerCommand;
    private BlockPlacementHandler blockPlacement;
    private BlockBreakHandler blockBreak;
    private java.util.function.BooleanSupplier listensForInventoryClick;
    private StockPlayInventoryOwner.ClickGate inventoryClick;
    private java.util.function.BooleanSupplier listensForStockMenuDrop;
    private StockPlayInventoryOwner.StockMenuDropGate stockMenuDrop;
    private BiFunction<PreparedCohortService.Player,calcite.wire.CommandTreePacket.Tree,calcite.wire.CommandTreePacket.Tree> commandTree;
    private PreparedCohortService.TicketedWorld ticketWorld;
    private TicketedStockLevel ticketLevel;
    private StockPlayInventoryOwner stockInventory;
    private boolean journaledGuestDeparture;
    private StockLockedMapDelivery.Carrier mapCarrier;
    private StockLockedMapDelivery.FrameDrawGuard mapFrameDrawGuard;
    private java.util.Set<Integer> mapHiddenEquipment;
    private PlayerAdvancementLedger advancementLedger;
    private long advancementTime=System.currentTimeMillis();
    private LiveStockItemUseWorld itemUseWorld;
    private StockShieldDefense stockShieldDefense;
    private LiveItemTracker itemTracker;
    private FixedFrameTracker fixedFrameTracker;
    private LiveOrbTracker orbTracker;
    private LiveFireworkTracker fireworkTracker;
    private LiveSnowballTracker snowballTracker;
    private LiveArrowTracker arrowTracker;
    private java.util.Map<UUID,Integer> arrowOwners=java.util.Map.of();
    void arrowTrackingOwners(java.util.Map<UUID,Integer> current){bindOwner();arrowOwners=current;}
    private LiveBlazeFireballTracker blazeFireballTracker;
    private LiveResidentMobTracker residentMobTracker;
    private final LiveFireworkDamage fireworkDamage=new LiveFireworkDamage();
    private final LiveMobDamage mobDamage=new LiveMobDamage();
    private int experiencePickupDelay, playerTicks, lastLevelUp;
    private TicketedStockLevel.SpawnHold deathHold;
    private PlayerBedSpawn deathBed;
    private record SleepingBed(String dimension,PlayerBedUse.Bed bed,LivePlayWorld world,Vec3 previous) {}
    private SleepingBed sleepingBed;
    private int sleepTicks;
    private boolean deathSettled,deathCheckpointReady,savedDeadPending,respawnRequested;
    private Boolean liveScalarDeathKeep; // exact new ordinary death cut, not a saved-dead guess
    private static final java.util.concurrent.atomic.AtomicLong BODY_IDS=new java.util.concurrent.atomic.AtomicLong();
    private long orbBody=BODY_IDS.incrementAndGet();
    private Optional<PlayJoinPackets.GameMode> changedPreviousMode;

    /** Apply a server-authorized game mode change on the player owner. */
    private PlayJoinPackets.Abilities pluginAbilityState;

    /** The plugin ABI numbers hotbar, main inventory, armor, then offhand. */
    Optional<List<Optional<calcite.wire.ScalarItemStacks.Stack>>> pluginInventory() {
        bindOwner();
        if(stockInventory==null||entry==null||!play.hasActivePreparedPlay())return Optional.empty();
        var inventory=stockInventory.inventory();
        int selected=stockInventory.selected();
        var slots=new ArrayList<Optional<calcite.wire.ScalarItemStacks.Stack>>(41);
        for(int slot=0;slot<41;slot++) {
            // PlayerInventory uses command slot IDs for equipment.
            int id=pluginSlot(slot);
            slots.add(Optional.ofNullable(inventory.slot(id,selected)));
        }
        return Optional.of(List.copyOf(slots));
    }

    private static int pluginSlot(int slot){return slot<36?slot:slot==40?99:100+slot-36;}
    Optional<PreparedCohortService.PluginInventoryWriter> pluginInventoryWriter(){
        bindOwner();var session=entry;
        if(session==null||stockInventory==null)return Optional.empty();
        return pluginInventoryWriterLease(stockInventory,()->{
            bindOwner();return entry==session&&play.preparedEntityInLevel();
        },play::emitPreparedPeer);
    }
    static Optional<PreparedCohortService.PluginInventoryWriter> pluginInventoryWriterLease(StockPlayInventoryOwner owner,
            java.util.function.BooleanSupplier present,java.util.function.Consumer<List<byte[]>> send){
        if(!present.getAsBoolean()||!owner.pluginSlotsReady())return Optional.empty();
        return Optional.of(slots->{
            if(!present.getAsBoolean()||!owner.pluginSlotsReady())return;
            var inventory=owner.inventory();long mask=0;
            for(var change:slots.entrySet()){
                int slot=change.getKey();
                inventory.setSlot(pluginSlot(slot),owner.selected(),change.getValue().orElse(null));
                mask|=1L<<slot;
            }
            var packets=new ArrayList<byte[]>();owner.syncPluginInventory(mask,packets::add);
            if(!packets.isEmpty())send.accept(packets);
        });
    }

    Optional<PreparedCohortService.PluginBook> pluginBook(){
        bindOwner();var session=entry;
        if(session==null||stockInventory==null)return Optional.empty();
        return pluginBookLease(stockInventory,()->{
            bindOwner();return entry==session&&play.preparedEntityInLevel();
        },play::emitPreparedPeer);
    }
    static Optional<PreparedCohortService.PluginBook> pluginBookLease(StockPlayInventoryOwner inventory,
            java.util.function.BooleanSupplier present,java.util.function.Consumer<List<byte[]>> send){
        if(!present.getAsBoolean())return Optional.empty();
        return Optional.of(book->{if(present.getAsBoolean())send.accept(book.packets(inventory.selected(),inventory.held()));});
    }

    record PluginLevelSound(String dimension,Vec3 position,byte[] packet) {}
    Optional<PreparedCohortService.PluginVelocity> pluginVelocity(String dimension,PreparedCohortService.PluginRegionPoint region){
        bindOwner();
        var session=entry;
        if(session==null)return Optional.empty();
        return pluginVelocityLease(session.motion(),session.join().entityId(),()->{
            bindOwner();
            return entry==session&&play.preparedEntityInLevel()&&currentDimension(session.join().dimension()).equals(dimension);
        },region,packet->play.emitPreparedPeer(List.of(packet)));
    }

    static Optional<PreparedCohortService.PluginVelocity> pluginVelocityLease(AuthoritativeMovement motion,int entity,
            java.util.function.BooleanSupplier present,PreparedCohortService.PluginRegionPoint region,
            java.util.function.Consumer<byte[]> send) {
        var at=motion.snapshot().position();
        if(!present.getAsBoolean()||!region.contains(at.x(),at.z()))return Optional.empty();
        return Optional.of(value->{
            var now=motion.snapshot().position();
            if(!present.getAsBoolean()||!region.contains(now.x(),now.z()))return;
            var packet=calcite.wire.PlayEntityPackets.write(new calcite.wire.PlayEntityPackets.Velocity(entity,false,
                    new calcite.wire.PackedVelocity.Vec(value.x(),value.y(),value.z())));
            motion.applyPluginVelocity(value);send.accept(packet);
        });
    }
    Optional<PreparedCohortService.PluginHealing> pluginHealing(){
        bindOwner();return entry!=null&&vitals!=null&&play.preparedEntityInLevel()&&vitals.hasPluginHealthCap()
                ?Optional.of(vitals::pluginHeal):Optional.empty();
    }
    boolean hasPluginExperience(){bindOwner();return entry!=null&&vitals!=null&&play.hasActivePreparedPlay();}
    PluginLevelSound givePluginExperience(int points,LiveBlockPublications publications)throws ProtocolException {
        if(!hasPluginExperience()||points==0)return null;
        int before=vitals.status().experience().level();
        vitals.givePluginExperience(points);
        var at=entry.motion().snapshot().position();
        String dimension=currentDimension(entry.join().dimension());
        var packet=levelUpSound(before,vitals.status().experience().level(),at,publications.soundSeeds(dimension));
        return packet==null?null:new PluginLevelSound(dimension,at,packet);
    }

    void setPluginFood(int food,float saturation) {
        bindOwner();
        if(entry==null||vitals==null||!play.hasActivePreparedPlay())return;
        vitals.setPluginFood(food,saturation).ifPresent(packet->play.emitPreparedPeer(List.of(packet)));
    }

    Optional<PlayJoinPackets.Abilities> pluginAbilities() {
        bindOwner();
        if(entry==null||!play.hasActivePreparedPlay()||pluginAbilityState==null)return Optional.empty();
        var motion=entry.motion().snapshot().profile().abilities();
        var state=pluginAbilityState;
        return Optional.of(new PlayJoinPackets.Abilities(state.invulnerable(),motion.flying(),motion.mayFly(),
                state.instantBuild(),motion.flyingSpeed(),state.walkingSpeed()));
    }

    /** Apply the movement abilities represented by the live player controller. */
    boolean setPluginAbilities(PlayJoinPackets.Abilities next)throws IOException {
        bindOwner();Objects.requireNonNull(next);
        var prior=pluginAbilities().orElse(null);
        if(prior==null||prior.invulnerable()!=next.invulnerable()||prior.instantBuild()!=next.instantBuild()
                ||Float.compare(prior.walkingSpeed(),next.walkingSpeed())!=0||next.flying()&&!next.mayFly()
                ||!Float.isFinite(next.flyingSpeed())||next.flyingSpeed()<0||next.flyingSpeed()>1)return false;
        var motion=entry.motion();var profile=motion.snapshot().profile();
        motion.profile(new AuthoritativeMovement.Profile(profile.mode(),new AuthoritativeMovement.Abilities(
                next.flying(),next.mayFly(),next.flyingSpeed()),profile.posture(),profile.body()));
        pluginAbilityState=next;
        play.emitPreparedPeer(List.of(PlayJoinPackets.writeAbilities(next)));
        return true;
    }

    boolean changeGameMode(PlayJoinPackets.GameMode next)throws IOException {
        bindOwner();Objects.requireNonNull(next);
        if(entry==null||!play.hasActivePreparedPlay())return false;
        var motion=entry.motion();var state=motion.snapshot();var profile=state.profile();
        var old=PlayerModes.fromMovement(profile.mode());
        if(old==next)return false;
        if(sleepingBed!=null)wakeFromSleep();
        profile=motion.snapshot().profile();var body=profile.body();
        var abilities=PlayJoinPackets.Abilities.of(next);
        var previous=pluginAbilities().orElse(abilities);
        boolean flying=abilities.flying()||next==PlayJoinPackets.GameMode.CREATIVE&&profile.abilities().flying();
        motion.profile(new AuthoritativeMovement.Profile(PlayerModes.toMovement(next),
                new AuthoritativeMovement.Abilities(flying,abilities.mayFly(),previous.flyingSpeed()),profile.posture(),
                new AuthoritativeMovement.Body(body.pose(),body.scale(),body.stepHeight(),
                        next==PlayJoinPackets.GameMode.SPECTATOR,body.gliding(),body.spinning(),body.levitation(),
                        body.impulseGrace(),body.gravity(),body.alive())));
        changedPreviousMode=Optional.of(old);
        var sent=new PlayJoinPackets.Abilities(abilities.invulnerable(),flying,abilities.mayFly(),
                abilities.instantBuild(),previous.flyingSpeed(),previous.walkingSpeed());
        pluginAbilityState=sent;
        play.emitPreparedPeer(List.of(PlayJoinPackets.writeAbilities(sent),
                PlayLevelInfoPackets.writeGameEvent(new PlayLevelInfoPackets.GameEvent(3,next.ordinal()))));
        publishBedPose(null);
        return true;
    }
    private String deathDimension;
    private Vec3 deathPosition;
    private StockPlayVitals vitals;
    private StockPassiveScoreCriteria passiveScoreCriteria;
    private StockScoreboardCommands deathScoreBoard;
    private java.util.function.Consumer<List<byte[]>> deathScorePublication;
    private java.util.function.BooleanSupplier deathScoreActive;
    private record StockDirectLethalHit(PreparedWorldPlay attacker,calcite.game.PlayerStatus victimBody){}
    private StockDirectLethalHit stockDirectLethalHit;
    private int playDifficulty;
    private boolean naturalRegeneration;
    private LivePlayerCombat combat;
    private LivePlayerPunch punch;
    private PreparedWorldPlay combatTarget;
    private Predicate<calcite.game.Aabb> clearOfPlayers = box -> false;
    private MovementShapeCatalog ticketShapes;
    private PinnedVanillaRegistrySnapshot ticketRegistries;
    private boolean stockLavaVerified;
    private StockPlayerFireDamage.Facts stockFireDamageFacts;
    private ResidentHostileSight.Masks residentMasks;
    private PlayJoinBootstrap.Bootstrap ticketBootstrap;
    private volatile boolean localPlayDrained;
    private final ConfigSpawnBridge spawn;
    private final BoundedPlayTranscript play;
    private final AtomicBoolean peerUsed = new AtomicBoolean();
    private final AtomicReference<VerifiedJoin> finalized = new AtomicReference<>();
    private volatile boolean verifiedPlayDrained;
    private volatile boolean verifiedOwnerShutdownSnapshot;
    private volatile boolean verifiedTransportFailureSnapshot;
    private volatile boolean verifiedPeerEofSnapshot;
    private volatile boolean stopped;
    private final AtomicReference<Thread> owner = new AtomicReference<>();
    private Entry entry;
    private Regeneration regeneration;
    private SavedWorldStart.Prepared.StatusAdmission stagedRegeneration;

    /** Reserve and decode on the caller's storage lane, before starting any owner or peer work. */
    public static PreparedWorldPlay prepare(SavedWorldStart world, Result admitted, LongSupplier random,
                                            IntSupplier entityIds, JoinPackets packets) throws IOException {
        return prepare(world, admitted, random, entityIds, packets, null, false, false);
    }

    public static PreparedWorldPlay preparePendingReconnect(SavedWorldStart world,
            LoginConfigurationSession.VerifiedPreparation verified,SavedWorldStart.PendingReconnect handoff,
            LongSupplier random,IntSupplier entityIds,JoinPackets packets)throws IOException{
        Objects.requireNonNull(random);Objects.requireNonNull(entityIds);Objects.requireNonNull(packets);
        var lease=handoff.reserveAfterWrite(verified);
        return prepareWithLease(world,verified.result(),random,entityIds,packets,null,false,false,null,lease);
    }

    static PreparedWorldPlay prepareWithLocalPresence(SavedWorldStart world, Result admitted, LongSupplier random,
            IntSupplier entityIds, JoinPackets packets, Consumer<PreparedLocalPresence.Event> observer) throws IOException {
        var presence = new PreparedLocalPresence(admitted, observer);
        var play = prepare(world, admitted, random, entityIds, packets);
        play.localPresence = presence;
        return play;
    }

    /** Local-only proof: admit finite regeneration and let the level owner select eligible tracker turns. */
    static PreparedWorldPlay prepareLocalRegeneration(SavedWorldStart world, Result admitted, LongSupplier random,
            IntSupplier entityIds, JoinPackets packets, BooleanSupplier tracker,
            Consumer<PlayerEffects.Changed<Void>> criteria) throws IOException {
        var mode=new Regeneration(Objects.requireNonNull(tracker),Objects.requireNonNull(criteria));
        var play=prepare(world,admitted,random,entityIds,packets);
        play.regeneration=mode;
        return play;
    }

    /** Check the fixed cohort before admitting dry on-foot input for this pose-only session. */
    public static PreparedWorldPlay prepareDryWalking(SavedWorldStart world, Result admitted, LongSupplier random,
                                                       IntSupplier entityIds, JoinPackets packets) throws IOException {
        return prepare(world, admitted, random, entityIds, packets, null, true, false);
    }

    /** One headless lease owns both join and editing. The caller supplies an empty inventory envelope with state 1. */
    public static PreparedWorldPlay prepareEditable(SavedWorldStart world, Result admitted, LongSupplier random,
                                                    IntSupplier entityIds, JoinPackets packets,
                                                    SavedOrdinaryPlacement.Site approvedSite) throws IOException {
        return prepare(world, admitted, random, entityIds, packets, Objects.requireNonNull(approvedSite), false, false);
    }

    /** Opt in the already admitted prepared peer to one fixed-stock block use per owner turn. */
    public static PreparedWorldPlay prepareEditableWithPeerPlacement(SavedWorldStart world, Result admitted,
            LongSupplier random, IntSupplier entityIds, JoinPackets packets, SavedOrdinaryPlacement.Site approvedSite)
            throws IOException {
        return prepare(world, admitted, random, entityIds, packets, Objects.requireNonNull(approvedSite), false, true);
    }

    /** Single explicitly authorized local selection lane. It cannot accept peer or staged block use. */
    static PreparedWorldPlay prepareEditableWithLocalSlot(SavedWorldStart world, Result admitted, LongSupplier random,
            IntSupplier entityIds, JoinPackets packets, LocalSlotVeto veto) throws IOException {
        Objects.requireNonNull(veto);
        var prepared = prepareEditable(world, admitted, random, entityIds, packets, (click, to, box) -> false);
        prepared.editable.optIntoLocalSlot(veto);
        return prepared;
    }

    private static PreparedWorldPlay prepare(SavedWorldStart world, Result admitted, LongSupplier random,
                                             IntSupplier entityIds, JoinPackets packets,
                                             SavedOrdinaryPlacement.Site approvedSite, boolean dryWalking,
                                             boolean peerPlacement) throws IOException {
        return prepare(world, admitted, random, entityIds, packets, approvedSite, dryWalking, peerPlacement, null);
    }

    static PreparedWorldPlay prepareWithSavedRecipes(SavedWorldStart world, Result admitted, LongSupplier random,
            IntSupplier entityIds, JoinPackets packets, PinnedStockRecipeUpdate update, PinnedStockRecipeBook catalog)
            throws IOException {
        var assets = new SavedRecipes(Objects.requireNonNull(update), Objects.requireNonNull(catalog));
        var owner = prepare(world, admitted, random, entityIds, packets);
        owner.savedRecipes = assets;
        return owner;
    }

    /** Scope the initial book and its first save to this explicitly prepared ordinary local peer. */
    static PreparedWorldPlay prepareLocalFreshRecipeBook(SavedWorldStart world, Result admitted, LongSupplier random,
            IntSupplier entityIds, JoinPackets packets, PinnedStockRecipeUpdate update, PinnedStockRecipeBook catalog)
            throws IOException {
        return prepare(world, admitted, random, entityIds, packets, null, false, false,
                new FreshRecipes(Objects.requireNonNull(update), Objects.requireNonNull(catalog)));
    }

    private static PreparedWorldPlay prepare(SavedWorldStart world, Result admitted, LongSupplier random,
            IntSupplier entityIds, JoinPackets packets, SavedOrdinaryPlacement.Site approvedSite, boolean dryWalking,
            boolean peerPlacement, FreshRecipes freshRecipes) throws IOException {
        Objects.requireNonNull(random); Objects.requireNonNull(entityIds); Objects.requireNonNull(packets);
        var lease = approvedSite == null ? world.reservePlayer(admitted) : world.reserveEditablePlayer(admitted);
        return prepareWithLease(world,admitted,random,entityIds,packets,approvedSite,dryWalking,peerPlacement,freshRecipes,lease);
    }

    private static PreparedWorldPlay prepareWithLease(SavedWorldStart world,Result admitted,LongSupplier random,
            IntSupplier entityIds,JoinPackets packets,SavedOrdinaryPlacement.Site approvedSite,boolean dryWalking,
            boolean peerPlacement,FreshRecipes freshRecipes,SavedWorldStart.PlayerSession lease)throws IOException{
        try {
            var prepared=lease.prepare();
            if(dryWalking)prepared.requireDryWalkingCohort();
            return new PreparedWorldPlay(world, admitted, lease, prepared, random, entityIds, packets, approvedSite,
                    dryWalking, peerPlacement, freshRecipes);
        }
        catch (IOException | RuntimeException e) { lease.close(); throw e; }
    }

    private PreparedWorldPlay(SavedWorldStart world, Result admitted, SavedWorldStart.PlayerSession lease, SavedWorldStart.Prepared prepared,
                              LongSupplier random, IntSupplier entityIds, JoinPackets packets, SavedOrdinaryPlacement.Site approvedSite,
                              boolean dryWalking, boolean peerPlacement, FreshRecipes freshRecipes) {
        this.world = world;
        this.admitted = admitted;
        this.replayEntityIds=entityIds;
        this.replayPackets=packets;
        this.lease = lease;
        this.prepared = prepared;
        this.dryWalking = dryWalking;
        this.peerPlacement = peerPlacement;
        this.freshRecipes = freshRecipes;
        editable = approvedSite == null ? null : new PreparedWorldEdit(world, admitted, lease, prepared, approvedSite);
        spawn = new ConfigSpawnBridge(new ConfigSpawnBridge.Host() {
            @Override public PlayerPlacement begin(Result source) throws IOException {
                if(stockViewAudit!=null)stockPlay(StockPlayReceipt.Kind.BEGIN,new byte[0]);return prepared.begin(source,random);
            }
            @Override public void beforePlacementPoll(Result initial)throws IOException{
                if(stockViewAudit!=null)stockPlay(StockPlayReceipt.Kind.POLL,new byte[0]);
            }
            @Override public void afterPlacementPoll(Result initial,PlayerPlacement.State state)throws IOException{
                if(stockViewAudit!=null)stockPlay(StockPlayReceipt.Kind.POLLED,new byte[]{(byte)state.ordinal()});
            }
            @Override public void recheckAdmission(Result source) throws IOException {
                var acknowledged = finalized.get();
                if (source != (acknowledged == null ? admitted : acknowledged.result()))
                    throw new IOException("placement changed admission");
            }
            @Override public int nextEntityId() { return entityIds.getAsInt(); }
            @Override public PlayJoinBootstrap.Bootstrap bootstrap(Result source, PlayerPlacement.Join joined) throws IOException {
                if(stockViewAudit!=null)stockPlay(StockPlayReceipt.Kind.COMMIT,StockPlayReceipt.commit(source,joined));
                return bindPlacement(source, joined, packets);
            }
        }, 1, WAIT);
        play = new BoundedPlayTranscript(new BoundedPlayTranscript.Host() {
            @Override public BoundedPlayTranscript.Session open(Result source) throws IOException { return openPlay(source); }
            @Override public void closing(Result source,BoundedPlayTranscript.CloseInfo close,long selector,boolean ticketHeld)throws IOException{
                if(stockInventory==null||entry==null||ticketWorld==null||!ticketHeld
                        ||close.snapshot().awaitingTeleport()
                        ||!entry.motion().snapshot().equals(close.snapshot()))return;
                var pending=stockInventory.pendingGuestDeath();
                boolean ordinaryDeparture=close.failure().isEmpty()&&(close.reason()==BoundedPlayTranscript.CloseReason.PEER_EOF
                        ||close.reason()==BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN);
                if(pending!=null&&(pending.mustDropBeforeDetach()||ordinaryDeparture)){
                    // Native removes the dead body's cursor on departure even
                    // when its retained inventory could accept it. Only the
                    // actual held body can make this physical item. A known
                    // preflight refusal may still return a fitting cursor;
                    // an attempted publication or full bag must never do so.
                    finishGuestDeathMenu(pending,close.snapshot(),true,false,!pending.mustDropBeforeDetach());return;
                }
                if(vitals.health()<=0||!close.snapshot().loaded()||!close.snapshot().profile().body().alive()||close.failure().isPresent()
                        ||close.reason()!=BoundedPlayTranscript.CloseReason.PEER_EOF
                        &&close.reason()!=BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN)return;
                var saveOwner=sameStockRegistry==null?source:finalized.get().result();
                if(!lease.canCoupleGuestDeparture(admitted))return;
                var leave=stockInventory.prepareGuestLeave(peerId(),selector,close.reason()==BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN);if(leave==null)return;
                String dimension=currentDimension(entry.join().dimension());
                // Native tracked_menu_gone precedes its player's save. A
                // refused journal preflight still leaves the cursor returnable.
                leave.gone();if(!leave.current())return;
                var items=ticketWorld.liveItems(dimension).orElse(null);if(items==null)return;
                ticketWorld.flushItemTransfers(dimension);
                var motion=close.snapshot();var p=motion.position();var body=motion.profile().body();
                var eye=new Vec3(p.x(),p.y()+body.pose().eyeHeight(body.scale()),p.z());
                var toss=LiveItemTransfers.guestDeathCursor(eye,motion.facing().yaw(),motion.facing().pitch(),unprovedPlayerRandom());
                var drop=items.prepareGuestDeparture(leave.stack(),toss);if(drop.isEmpty()||!leave.current())return;
                if(lease.coupledGuestDeparture(admitted,saveOwner,close,stockInventory.inventory(),stockInventory.selected(),vitals,
                        savedRecipeBook,entry.freshBook(),drop.orElseThrow())){
                    // The paired durable frame is accepted. A later transport/menu
                    // resource failure must not discard this exact pending player save.
                    journaledGuestDeparture=true;leave.transferred();
                }
            }
            @Override public void closed(Result source, BoundedPlayTranscript.CloseInfo close) throws IOException {
                try {
                    if (stockInventory != null) {
                        if(vitals.health()<=0&&!deathSettled)finishDeath(false);
                        releaseDeathHold();
                        if(ticketWorld!=null&&entry!=null)ticketWorld.flushItemTransfers(currentDimension(entry.join().dimension()));
                        // Registry reentry changes connection settings, not the verifier receipt or player-save lease.
                        var saveOwner=sameStockRegistry==null?source:finalized.get().result();
                        if(!journaledGuestDeparture)stockInventory.drained(lease, saveOwner, close, vitals, savedRecipeBook, entry==null?null:entry.freshBook());
                    }
                    else if (savedRecipeBook != null) lease.drainedSavedRecipeBook(source, close, savedRecipeBook);
                    else if (entry.freshBook() != null) lease.drainedFreshRecipeBook(source, close, entry.freshBook());
                    else if (editable == null) lease.drained(source, close);
                    else editable.drainPlayback(source, close);
                    // Progress writes use the exact reservation; source is the final Play acknowledgement.
                    if(advancementLedger!=null&&lease.hasDetachedWrite()) {
                        byte[] snapshot=advancementLedger.snapshot();
                        if(snapshot!=null)lease.stageAdvancements(admitted,snapshot);
                    }
                    if(preparedStatistics!=null&&statisticsWritable&&lease.hasDetachedWrite())
                        lease.stageStatistics(admitted,preparedStatistics.saveJson());
                    if((finalized.get()!=null||replayFinal!=null)&&close.reason()==BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN
                            &&close.failure().isEmpty()&&lease.hasDetachedWrite())verifiedOwnerShutdownSnapshot=true;
                    if((finalized.get()!=null||replayFinal!=null)&&close.reason()==BoundedPlayTranscript.CloseReason.TRANSPORT_FAILURE
                            &&close.failure().isPresent()&&lease.hasDetachedWrite())verifiedTransportFailureSnapshot=true;
                    if((finalized.get()!=null||replayFinal!=null)&&close.reason()==BoundedPlayTranscript.CloseReason.PEER_EOF
                            &&close.failure().isEmpty()&&lease.hasDetachedWrite())verifiedPeerEofSnapshot=true;
                } finally {
                    if (localPresence != null) localPresence.closed(source, close);
                }
            }
        }, 8, 8, WAIT);
    }

    private PlayJoinBootstrap.Bootstrap bindPlacement(Result source, PlayerPlacement.Join joined, JoinPackets packets) throws IOException {
        var expected = PlayJoinPackets.Abilities.of(joined.mode());
        var abilities = joined.abilities();
        if (entry != null || (ticketWorld==null && !joined.dimension().equals("minecraft:overworld")) ||
                abilities.invulnerable()!=expected.invulnerable()||abilities.mayFly()!=expected.mayFly()||
                abilities.instantBuild()!=expected.instantBuild()||
                joined.mode()!=PlayJoinPackets.GameMode.CREATIVE&&abilities.flying()!=expected.flying()||
                !Float.isFinite(abilities.flyingSpeed())||abilities.flyingSpeed()<0||
                !Float.isFinite(abilities.walkingSpeed())||abilities.walkingSpeed()<0)
            throw new IOException("headless placement requires valid game-mode abilities in an available dimension");
        pluginAbilityState=abilities;
        if(ticketWorld!=null)ticketLevel=Objects.requireNonNull(ticketWorld.level(joined.dimension()));
        var p = joined.position();
        var pos = new Vec3(p.x(), p.y(), p.z());
        var rotation = new AuthoritativeMovement.Angles(joined.rotation().yaw(), joined.rotation().pitch());
        var collision = ticketLevel==null ? prepared.collision(source, joined) : ticketCollision(joined.dimension(),ticketLevel);
        var motion = ticketLevel==null&&joined.mode()==PlayJoinPackets.GameMode.SURVIVAL
                ? new AuthoritativeMovement(collision, pos, rotation)
                : SavedPlayerPosition.stockJoinMotion(collision,pos,rotation,joined.savedData(),joined.mode(),abilities);
        if(cohortMovement!=null)motion.moveGate(cohortMovement);
        if(dryWalking) {
            var at=motion.snapshot();
            var standing=at.box().deflate(1.0e-7);
            if(!collision.boxFree(at,standing)||collision.boxFree(at,standing.move(0,-1.0e-5,0)))
                throw new IOException("dry walking requires a clear supported standing position");
        }
        var teleport = motion.teleport(pos, rotation);
        var position = PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(teleport));
        var presentation = Objects.requireNonNull(packets.snapshot(source, prepared, joined, position));
        var bootstrap = presentation.bootstrap();
        if(presentation.liveBook()!=null){
            if(ticketWorld==null||(finalized.get()==null&&replayFinal==null)||savedRecipes!=null||freshRecipes!=null
                    ||!presentation.liveBook().ticketed()||!presentation.liveBook().matches(source))
                throw new ProtocolException("live recipe book requires the same ticketed admission");
            savedRecipeBook=presentation.liveBook();
        }
        if(ticketWorld!=null) {
            var difficulty=ticketWorld.difficulty(joined.dimension());
            var oldPrefix=bootstrap.prefix();
            var login=oldPrefix.login();
            try { login=StockGameRuleCommands.currentLogin(login,ticketWorld.stockGameRules()); }
            catch(UnsupportedOperationException unavailable) { /* Detached owners retain saved flags. */ }
            if(difficulty.isPresent()||login!=oldPrefix.login()) {
                var prefix=new calcite.wire.PlayJoinPackets.Prefix(login,difficulty.orElse(oldPrefix.difficulty()),oldPrefix.abilities(),oldPrefix.heldSlot());
                bootstrap=new PlayJoinBootstrap.Bootstrap(prefix,bootstrap.recipes(),bootstrap.permissions(),bootstrap.commands(),
                        bootstrap.bookSettings(),bootstrap.book(),bootstrap.position(),bootstrap.data());
            }
        }
        if(commandTree!=null){
            var player=new PreparedCohortService.Player(source.profile().id(),source.profile().name(),joined.entityId(),
                    joined.dimension(),motion.snapshot(),0,-1,0,-1,Float.NaN,cohortConnection);
            var tree=Objects.requireNonNull(commandTree.apply(player,bootstrap.commands()));
            bootstrap=new PlayJoinBootstrap.Bootstrap(bootstrap.prefix(),bootstrap.recipes(),bootstrap.permissions(),tree,
                    bootstrap.bookSettings(),bootstrap.book(),bootstrap.position(),bootstrap.data());
        }
        if (savedRecipes != null) {
            if (finalized.get() == null) throw new ProtocolException("saved recipe continuity requires verified Play");
            savedRecipeBook = PreparedSavedRecipeBook.restore(prepared, source, joined, savedRecipes.catalog());
            var recipes = savedRecipeBook.packets(savedRecipes.update());
            bootstrap = new PlayJoinBootstrap.Bootstrap(bootstrap.prefix(), recipes.update(), bootstrap.permissions(),
                    bootstrap.commands(), recipes.settings(), recipes.book(), bootstrap.position(), bootstrap.data());
        }
        PreparedFreshRecipeBook freshBook = null;
        if (freshRecipes != null) {
            if (finalized.get() != null) throw new IOException("fresh recipe continuity is local only");
            freshBook = PreparedFreshRecipeBook.fromNoFiles(freshRecipes.update(), freshRecipes.catalog(),
                    prepared, source, joined).orElseThrow(()->new IOException("fresh recipe continuity needs an absent save"));
            var recipes = freshBook.packets();
            bootstrap = new PlayJoinBootstrap.Bootstrap(bootstrap.prefix(), recipes.update(), bootstrap.permissions(),
                    bootstrap.commands(), recipes.settings(), recipes.book(), bootstrap.position(), bootstrap.data());
        }
        if (!position.equals(bootstrap.position()) || bootstrap.prefix().login().chunkRadius() != VIEW_RADIUS ||
                bootstrap.prefix().login().spawn().mode() != joined.mode() ||
                !bootstrap.prefix().abilities().equals(joined.abilities()) || bootstrap.prefix().heldSlot() != joined.selectedSlot())
            throw new IOException("headless bootstrap differs from the committed placement");
        var tail = presentation.tail();
        var center = joined.chunk();
        var worldSpawn = world.worldSpawn();
        if (!tail.view().equals(new PlayWorldPackets.ChunkCenter(center.x(), center.z())) ||
                !tail.border().equals(prepared.border(source, joined)) || !tail.spawn().equals(worldSpawn) ||
                !insideSavedBorder(worldSpawn) ||
                !matchesSavedTime(tail.time()) || !tail.others().isEmpty() || tail.self().mode() != joined.mode())
            throw new IOException("headless pre-chunk presentation differs from the prepared level");
        if(ticketWorld!=null){
            var liveTime=ticketWorld.time(ticketRegistries,joined.dimension(),tail.time());
            var weather=ticketWorld.weatherLevels(joined.dimension()).map(PreparedJoinPresentation::joiningWeather)
                    .orElse(tail.weather());
            tail=new PlayPreChunkJoin(tail.others(),tail.self(),tail.border(),liveTime,tail.spawn(),weather,
                    tail.ticking(),tail.steps(),tail.view(),tail.activeEffects(),tail.postEffects(),tail.inventory());
        }
        var acknowledged = finalized.get();
        if (acknowledged != null && acknowledged.input() == VerifiedInput.CLIENT_OPTIONS &&
                (editable != null || tail.self().hat() != ((source.clientInformation().modelCustomisation() & 64) != 0)))
            throw new IOException("prepared client options require a pose-only join with the acknowledged hat");
        if (regeneration != null) {
            if (acknowledged != null || !tail.activeEffects().isEmpty() || !tail.postEffects().isEmpty())
                throw new IOException("prepared regeneration requires a local owner and an empty effect envelope");
            stagedRegeneration = prepared.stagePreparedRegeneration(source, joined, regeneration.criteria());
            var effects = stagedRegeneration.status().initialEffects(stagedRegeneration.anchor());
            tail = new PlayPreChunkJoin(tail.others(),tail.self(),tail.border(),tail.time(),tail.spawn(),tail.weather(),
                    tail.ticking(),tail.steps(),tail.view(),effects.active(),effects.post(),tail.inventory());
        }
        PlayContainerPackets.ContentUpdate<Stack> stock = null;
        if (ticketWorld != null) {
            stockInventory = new StockPlayInventoryOwner(joined.savedData(), joined.selectedSlot(),
                    () -> motion.snapshot().loaded() && motion.snapshot().profile().body().alive(),
                    ticketWorld.crafting().orElse(null), world.stockMapScaling(),world.stockPlayerInventory());
            try {
                var rules=ticketWorld.stockGameRules();
                stockInventory.bindCraftUsability(()->rules.flag("limited_crafting"),
                        key->savedRecipeBook!=null&&savedRecipeBook.usableForLimitedCrafting(key));
            } catch(UnsupportedOperationException unavailable) { /* Detached owner. */ }
            stockInventory.withMode(()->motion.snapshot().profile().mode());
            if(inventoryClick!=null)stockInventory.withClickGate(listensForInventoryClick,inventoryClick);
            if(stockMenuDrop!=null)stockInventory.withStockMenuDropGate(listensForStockMenuDrop,stockMenuDrop);
            stockInventory.withItemTransfers(this::itemTransfers);
            itemTracker=new LiveItemTracker(StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:item"),64);
            fixedFrameTracker=new FixedFrameTracker();
            orbTracker=new LiveOrbTracker(StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:experience_orb"));
            fireworkTracker=new LiveFireworkTracker(StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:firework_rocket"));
            snowballTracker=new LiveSnowballTracker(StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:snowball"));
            arrowTracker=new LiveArrowTracker();
            blazeFireballTracker=new LiveBlazeFireballTracker();
            residentMobTracker=new LiveResidentMobTracker(ticketRegistries);
            vitals = new StockPlayVitals(joined.savedData(),new LivePlayerEnvironment.Rules(
                    prepared.environmentalDamage("drowning_damage"),prepared.environmentalDamage("fire_damage"),
                    prepared.environmentalDamage("fall_damage")),()->motion.snapshot().profile().mode());
            if(replayRandom==null&&joined.constructorRandom()!=null&&ticketWorld.stockPlayerRandomOwner()){
                stockPlayerRandom=new StockPlayerRandom(joined.constructorRandom());
                vitals.initializeSavedXpSeed(joined.savedData(),stockPlayerRandom);
            }
            vitals.bindEnvironmentRules(ticketWorld::stockEnvironmentalDamageRules);
            if(stockFireDamageFacts!=null)vitals.bindStockFireDamage(stockFireDamageFacts);
            vitals.bindOtherStockDamage(()->stockDirectCombatInterval.other(playerTicks));
            if(vitals.health()<=0){
                var mode=motion.snapshot().profile().mode();
                if(mode!=AuthoritativeMovement.Mode.SURVIVAL&&mode!=AuthoritativeMovement.Mode.ADVENTURE)
                    throw new ProtocolException("unsupported saved dead player mode");
                // NBT with zero health is already dead, not a fresh lethal hit.
                // Block gameplay as soon as this admitted body's initial view is built.
                motion.die();savedDeadPending=true;
            }
            if(cohortHeal!=null)vitals.bindGameHeal(listensForPlayerHeal,this::gameHeal);
            if(effectRemoval!=null)vitals.effects().bindRemovalReceipt(listensEffectRemoval,effectRemoval);
            stockInventory.bindDamageRandom(()->ticketWorld.commandLootRandom(
                    currentDimension(joined.dimension())).orElseThrow(()->new IllegalStateException("durability level random unavailable")));
            stockInventory.bindStationAwards(()->ticketWorld.commandLootRandom(
                    currentDimension(joined.dimension())).orElseThrow(()->new IllegalStateException("station level random unavailable")),
                    this::awardFurnaceCooked);
            playDifficulty = prepared.playDifficulty().ordinal();
            naturalRegeneration = prepared.naturalHealthRegeneration();
            combat = new LivePlayerCombat(new Fighter(), id->combatTarget==null||combatTarget.entry.join().entityId()!=id
                    ?Optional.empty():Optional.of(combatTarget.new Fighter(true)));
            stock = stockInventory.initialContent();
            var envelope = tail.inventory();
            if (envelope.container() != 0 || envelope.carried().count() != 0
                    || envelope.slots().stream().anyMatch(s -> s.count() != 0))
                throw new ProtocolException("ticketed join requires an empty inventory envelope");
            var initial = new PlayLevelInfoPackets.Content(0, stock.state(), envelope.slots(), envelope.carried());
            tail = new PlayPreChunkJoin(tail.others(),tail.self(),tail.border(),tail.time(),tail.spawn(),tail.weather(),
                    tail.ticking(),tail.steps(),tail.view(),vitals.effects().initialEffects(),tail.postEffects(),initial);
        } else if (editable != null) {
            editable.prepareCommitted(joined, motion);
            stock = editable.initialStock();
        }
        List<byte[]> beforeChunks = List.of();
        if (acknowledged == null) {
            var encoded = new ArrayList<>(bootstrap.encode());
            encoded.addAll(tail.encode(source.profile(), joined.entityId(), stock));
            encoded.addAll(presentation.initialState());
            beforeChunks = List.copyOf(encoded);
        }
        PreparedOrdinaryHelp help = null;
        if (acknowledged != null && acknowledged.input() == VerifiedInput.ORDINARY_HELP) {
            if (editable != null) throw new ProtocolException("ordinary help requires a prepared pose-only owner");
            help = PreparedOrdinaryHelp.bind(source, joined.entityId(), bootstrap.permissions(), bootstrap.commands(),
                    world.commandFeedback());
        }
        entry = new Entry(joined, motion, tail, stock, beforeChunks, freshBook, help);
        if(ticketWorld!=null&&stockInventory!=null){
            // Observe actual admitted hand state even before the first
            // ordinary map carrier tick. This is not a recipient lease.
            mapFrameDrawGuard=world.stockMapScaling().observeFrameDraw(stockInventory,
                    ()->!stopped&&!deathSettled&&vitals!=null&&vitals.health()>0&&play.hasActivePreparedPlay(),
                    this::stockMapPose);
        }
        if(ticketWorld!=null)ticketBootstrap=bootstrap;
        return bootstrap;
    }

    private boolean insideSavedBorder(PlayLevelInfoPackets.Spawn spawn) {
        var border = world.border(spawn.pos().dimension());
        var point = spawn.pos().pos();
        double half = border.oldSize() / 2.0;
        double reach = border.absoluteMaxSize();
        // A spawn that needs border adjustment needs the level's motion-blocking height.
        return point.x() >= Math.max(-reach, border.x() - half) && point.x() < Math.min(reach, border.x() + half) &&
                point.z() >= Math.max(-reach, border.z() - half) && point.z() < Math.min(reach, border.z() + half);
    }

    private boolean matchesSavedTime(PlayLevelInfoPackets.Time time) {
        var saved = world.clocks();
        if (time.gameTime() != world.metadata().time() || time.clocks().size() != saved.size()) return false;
        var ids = new HashSet<Integer>();
        for (int i = 0; i < saved.size(); i++) {
            var named = saved.get(i);
            var sent = time.clocks().get(i);
            if (sent.id() < 0 || !ids.add(sent.id()) || named.totalTicks() != sent.totalTicks() ||
                    Float.compare(named.partialTick(), sent.partial()) != 0 || Float.compare(named.rate(), sent.rate()) != 0)
                return false;
        }
        return true;
    }

    @FunctionalInterface interface ScoreboardJoinSource {List<byte[]> snapshot()throws IOException;}
    private ScoreboardJoinSource scoreboardJoin;
    private LoginConfigurationSession.Configuration sameStockRegistry;
    private IntSupplier stockPermission;
    private java.util.function.Supplier<TickRate.Snapshot> stockRate;
    private BooleanSupplier registryPeerAllowed;
    private java.util.function.Supplier<List<PeerState>> registryRoster;
    private java.util.function.BiConsumer<Integer,List<PeerState>> registryViewerReset;
    boolean refreshingStockRegistry(){return play.registryInFlight();}
    void bindSameStockRegistry(LoginConfigurationSession.Configuration config,IntSupplier permission,BooleanSupplier allowed,java.util.function.Supplier<TickRate.Snapshot> rate,
            java.util.function.Supplier<List<PeerState>> roster,java.util.function.BiConsumer<Integer,List<PeerState>> resetViewer){
        if(peerUsed.get()||sameStockRegistry!=null||!config.supportsSameStockReload())throw new IllegalStateException("invalid stock registry binding");
        sameStockRegistry=config;stockPermission=Objects.requireNonNull(permission);registryPeerAllowed=Objects.requireNonNull(allowed);stockRate=Objects.requireNonNull(rate);registryRoster=Objects.requireNonNull(roster);registryViewerReset=Objects.requireNonNull(resetViewer);
    }
    boolean canRefreshStockRegistry(PreparedCohortService.Player receipt){
        bindOwner();
        if(sameStockRegistry==null||entry==null||ticketBootstrap==null||stockInventory==null||vitals==null||
                changedPreviousMode!=null||!peerId().equals(receipt.id())||entry.join().entityId()!=receipt.entity()
                ||!currentDimension(entry.join().dimension()).equals(entry.join().dimension())||!entry.motion().snapshot().equals(receipt.motion())
                ||vitals.health()<=0||sleepingBed!=null||deathSettled||stockViewAudit!=null)return false;
        return play.canRequestRegistryReload();
    }
    boolean refreshStockRegistry(PreparedCohortService.Player receipt){
        return canRefreshStockRegistry(receipt)&&play.requestRegistryReload();
    }
    private PlayRegistryResume.TicketedWorld stockRegistryWorld(VerifiedPlay peer){
        return new PlayRegistryResume.TicketedWorld(){
            public List<byte[]> pendingPackPackets()throws IOException{return peer.pendingLocalPackPackets();}
            public List<calcite.wire.PlayAttributePackets.Attribute> attributes(){
                return vitals.presentation(entry.motion().snapshot()).attributes();
            }
            public List<byte[]> scoreboard()throws IOException{return scoreboardJoin==null?List.of():scoreboardJoin.snapshot();}
            public PlayRegistryResume.State snapshot(Result current,AuthoritativeMovement.Snapshot motion)throws IOException{
                if(!registryPeerAllowed.getAsBoolean()||!current.profile().equals(admitted.profile())||!entry.motion().snapshot().equals(motion))
                    throw new ProtocolException("different admitted registry player");
                var boot=ticketBootstrap;var old=boot.prefix();var dim=entry.join().dimension();
                var login=StockGameRuleCommands.currentLogin(old.login(),ticketWorld.stockGameRules());
                var prefix=new PlayJoinPackets.Prefix(login,ticketWorld.difficulty(dim).orElse(old.difficulty()),pluginAbilityState,stockInventory.selected());
                var tail=entry.tail();var center=calcite.world.ChunkPos.containing(motion.position().x(),motion.position().z());
                var liveTime=ticketWorld.time(ticketRegistries,dim,world.time(ticketRegistries));
                var ticking=stockRate.get();
                var roster=registryRoster.get();
                registryViewerReset.accept(entry.join().entityId(),roster);
                var level=new PlayPreChunkJoin(roster.stream().map(PeerState::tab).toList(),tabEntry(current.latencyMillis()).withHat((current.clientInformation().modelCustomisation()&64)!=0),
                        world.border(dim),liveTime,world.worldSpawn(),ticketWorld.weatherLevels(dim).map(PreparedJoinPresentation::joiningWeather).orElse(tail.weather()),
                        new PlayLevelInfoPackets.TickingState(ticking.rate(),ticking.frozen()),ticking.stepsRemaining(),new PlayWorldPackets.ChunkCenter(center.x(),center.z()),vitals.effects().initialEffects(),tail.postEffects(),tail.inventory());
                clientAppearance=current.clientInformation();
                var recipes=savedRecipeBook==null?new PreparedJoinPresentation.Recipes(boot.recipes(),boot.bookSettings(),boot.book()):savedRecipeBook.packets(boot.recipes());
                if(itemTracker!=null)itemTracker.reset();if(fixedFrameTracker!=null)fixedFrameTracker.reset();if(orbTracker!=null)orbTracker.reset();
                if(fireworkTracker!=null)fireworkTracker.reset();if(snowballTracker!=null)snowballTracker.reset();if(arrowTracker!=null)arrowTracker.reset();
                if(blazeFireballTracker!=null)blazeFireballTracker.reset();if(residentMobTracker!=null)residentMobTracker.reset();
                int permission=stockPermission.getAsInt();
                if(permission<0||permission>4)throw new ProtocolException("invalid current player permission");
                var status=vitals.status();
                var actor=new PreparedCohortService.Player(current.profile().id(),current.profile().name(),entry.join().entityId(),dim,
                        motion,status.experience().level(),status.food(),status.saturation(),stockInventory.selected(),vitals.health(),cohortConnection);
                var base=calcite.command.StockCommandTree.player(permission);
                var commands=commandTree==null?base:commandTree.apply(actor,base);
                status.invalidateRegistryListener();
                return new PlayRegistryResume.State(prefix,recipes.update(),new PlayJoinBootstrap.EntityEvent(entry.join().entityId(),(byte)(24+permission)),commands,recipes.settings(),recipes.book(),level,
                        PlayRegistryResume.View.ticketed(ticketLevel,VIEW_RADIUS));
            }
        };
    }
    void withScoreboardJoin(ScoreboardJoinSource source){
        if(peerUsed.get()||scoreboardJoin!=null)throw new IllegalStateException("scoreboard join source already bound");
        scoreboardJoin=Objects.requireNonNull(source);
    }

    private java.util.function.LongSupplier selectorEntryClock;
    void withSelectorEntryClock(java.util.function.LongSupplier clock){
        if(peerUsed.get()||selectorEntryClock!=null)throw new IllegalStateException("selector entry clock already bound");
        selectorEntryClock=Objects.requireNonNull(clock);
    }
    long selectorEntryOrder(){bindOwner();return play.selectorEntryOrder();}

    private BoundedPlayTranscript.Session openPlay(Result source) throws IOException {
        var joined = entry.join();
        var motion = entry.motion();
        var columns = ticketLevel == null ? prepared.distanceCohort(joined) : null;
        var center = columns == null ? null : columns.get(joined.chunk());
        if (ticketLevel == null && center == null) throw new IOException("prepared view has no admitted center");
        var chunks = ticketLevel == null ? new SavedChunkViewSource(p -> Optional.ofNullable(columns.get(p)), 1)
                : ticketLevel.view();
        BoundedPlayTranscript.Session session = null;
        try {
            var view = new PlayerChunkView(chunks, ticketLevel==null?PlayerChunkView.Rate.vanilla():ticketLevel.chunkSendRate(), PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            var anchor = stagedRegeneration != null ? stagedRegeneration.anchor()
                    : editable == null ? prepared.realmAnchor(source, joined) : editable.activate(joined);
            var binding = editable == null ? new PlayMotionBinding(motion, () -> AuthoritativeMovement.Rules.DEFAULT, () -> true, dryWalking)
                    : editable.movement();
            session = new BoundedPlayTranscript.Session(binding, view, chunks, VIEW_RADIUS, 1, motion.snapshot(),
                    (ignored, reply) -> {}, null, null, null, null, anchor);
            if(selectorEntryClock!=null)session.withSelectorEntryClock(selectorEntryClock);
            session.playChannels=playChannels;session.configurationChannels=configurationChannels;
            if(tabHatAudience!=null){
                clientAppearance=source.clientInformation();
                dirtyAppearance=PlayClientOptions.appearanceChanges(ClientInformation.defaults(),clientAppearance);
                pairedAppearance=PlayClientOptions.appearanceFields(clientAppearance,dirtyAppearance);
                session.appearance=this::updateAppearance;
            }
            if (resourcePackStatus != null) session.withResourcePackStatus(resourcePackStatus);
            if(registryPackStatus!=null)session.withRegistryPackStatus(registryPackStatus);
            if (ticketLevel != null) {
                if(stockViewAudit!=null){
                    chunks.audit(new StockViewReceipt.Writer(stockViewAudit,stockViewConnection,joined.dimension()));
                    if(stockViewAudit.stockAuditReplay())session.withStockAuditChunkBarrier();
                }
                session.withTicketedPlayer(ticketLevel, joined.entityId());
                if (stockInventory != null) {
                    fireworkDamage.bind(ticketWorld.liveItems(joined.dimension()).orElse(null));
                    mobDamage.bindPlayer(peerId());
                    session.withTicketedStock(stockInventory);
                    if(wearObserver!=null&&finalized.get()!=null&&world.dataPacks().enabled().equals(List.of("vanilla"))
                            &&!world.dataPacks().hasWorldChanges())stockInventory.bindWearObserver(listensWear);
                    if(craftObserver!=null&&finalized.get()!=null&&ticketWorld.crafting().isPresent()
                            &&world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges())
                        stockInventory.bindCommittedCrafts(listensCrafts,craftObserver);
                    if(heldSelection!=null)session.withTicketedHeldSelection((oldSlot,requested)->
                            heldSelection.allow(peerState().orElseThrow(),oldSlot,requested));
                    punch=new LivePlayerPunch(joined.entityId(),stockInventory,vitals,combat,this::publishSwing);
                    session.withTicketedPunch(punch);
                    Consumer<byte[]> itemOutput=packet->play.emitPreparedPeer(List.of(packet));
                    itemUseWorld=new LiveStockItemUseWorld(stockInventory,vitals,joined.entityId(),itemOutput,
                            consumption==null?null:this::allowConsumption,
                            ()->stockInventory.ingress().repair(itemOutput),
                            ()->motion.snapshot().profile().mode(),this::publishTracked);
                    itemUseWorld.bindConsumptionOwner(this::gameplayRandom,request->{
                        if(consumePublications!=null)consumePublications.stockConsumeSound(
                                currentDimension(joined.dimension()),motion.snapshot().position(),request);
                    });
                    if(ticketRegistries.pristineVerifiedExport()&&consumePublications!=null&&
                            world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges()){
                        itemUseWorld.bindStockTimedUse(StockTimedUse.load(ticketRegistries),
                                ()->!stopped&&!deathSettled&&play.hasActivePreparedPlay()&&ticketRegistries.pristineVerifiedExport(),
                                use->consumePublications.stockHornSound(currentDimension(joined.dimension()),motion.snapshot().position(),joined.entityId(),use),
                                instrument->{try{ticketWorld.liveHooks(currentDimension(joined.dimension())).ifPresent(hooks->
                                        hooks.postStockTimedUse(peerId(),motion.snapshot().position(),instrument,play.residentShift()));}
                                    catch(IOException failure){throw new java.io.UncheckedIOException(failure);}});
                    }
                    if(directItemUse!=null)itemUseWorld.bindDirectUse(listensForDirectItemUse,
                            ()->new LiveStockItemUseWorld.UsePlayer(currentDimension(joined.dimension()),motion.nextTeleportId(),
                                    motion.snapshot().profile().mode(),!stopped&&!deathSettled&&play.hasActivePreparedPlay()
                                    &&motion.snapshot().profile().body().alive()&&vitals.health()>0),
                            this::directItemUse);
                    itemUseWorld.onConsumed(stack->{
                        if(advancementLedger!=null)applyAdvancementRewards(advancementLedger.consumed(stack,advancementTime));
                    });
                    // Keep the same held, ordinary vanilla damage owner; no
                    // external or custom death_protection descriptors admitted.
                    if(world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges())
                        vitals.bindStockTotem(new StockTotemOwner(stockInventory,
                                ()->!stopped&&!deathSettled&&play.hasActivePreparedPlay(),this::gameplayRandom,
                                stack->{if(advancementLedger!=null)applyAdvancementRewards(advancementLedger.usedTotem(stack,advancementTime));},
                                ()->{try{ticketWorld.liveHooks(currentDimension(joined.dimension())).ifPresent(hooks->
                                        hooks.postStockTotemUse(peerId(),motion.snapshot().position(),play.residentShift()));}
                                    catch(IOException failure){throw new java.io.UncheckedIOException(failure);}},()->{
                                    // Effect-origin lethal hits do not have an inventory packet loop.
                                    try{stockInventory.broadcastCommandInventory(itemOutput);}
                                    catch(ProtocolException failure){throw new java.io.UncheckedIOException(failure);}
                                    var event=PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(joined.entityId(),(byte)35));
                                    itemOutput.accept(event);publishTracked(event);
                                }));
                    stockShieldDefense=new StockShieldDefense(stockInventory,vitals,itemUseWorld,joined.entityId(),
                            ()->ticketWorld.commandLootRandom(currentDimension(joined.dimension())).orElseThrow(
                                    ()->new IllegalStateException("stock shield level random unavailable")),itemOutput,this::publishTracked);
                    session.withItemUse(itemUseWorld);
                    session.withGliding(new LiveGliding(stockInventory,vitals,()->ticketWorld.liveItems(
                            currentDimension(joined.dimension())).orElse(null),joined.entityId()).withWake(this::wakeFromSleep)
                            .withNativeCadence(this::gameplayRandom,at->ticketWorld.liveHooks(currentDimension(joined.dimension()))
                                    .ifPresent(hooks->hooks.postStockElytraGlide(peerId(),at))));
                    var blocks=blockInput(joined.dimension());
                    if(blocks!=null)session.withTicketedBlocks(blocks,digInput(joined.dimension(),blocks));
                }
            }
            if(peerInput!=null)session.withPreparedPeerInput(request->peerInput.receive(
                    peerState().orElseThrow(),request));
            if(peerCommand!=null)session.withPreparedPeerCommand(peerCommand);
            if (editable != null) {
                if (editable.localSlotEnabled() && (finalized.get() != null || source != admitted
                        || !source.profile().id().equals(joined.player())))
                    throw new ProtocolException("local selected slot does not belong to the prepared admission");
                session.withPreparedLocalEdit(editable, peerPlacement);
            }
            var acknowledged = finalized.get();
            if (acknowledged != null) {
                if (acknowledged.result()!=source) throw new ProtocolException("saved statistics lost their verified admission");
                if(ticketWorld!=null && ticketWorld.advancements().isPresent()) {
                    advancementLedger=new PlayerAdvancementLedger(ticketWorld.advancements().orElseThrow(),
                            prepared.savedAdvancements(source,joined).orElse(null));
                    if(vitals!=null)vitals.completedFall((start,end)->
                            applyAdvancementRewards(advancementLedger.fell(start,end,advancementTime)));
                    if(vitals!=null&&world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges())
                        vitals.bindEnteredWater(advancementLedger::hasWaterEntryListeners,()->
                                advancementLedger.enteredWater(advancementTime,reward->applyAdvancementRewards(List.of(reward))));
                    if(stockInventory!=null&&world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges())
                        stockInventory.bindBrewedReceipts(stack->
                                applyAdvancementRewards(advancementLedger.brewed(stack,advancementTime)));
                    if(stockInventory!=null&&world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges())
                        stockInventory.bindInventoryReceipts((stack,output)->advancementLedger.inventoryChanged(
                                stockInventory.inventory(),stack,advancementTime,reward->applyInventoryAdvancementReward(reward,output)));
                    if(stockInventory!=null&&ticketWorld.crafting().isPresent()&&
                            world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges()){
                        stockInventory.enableVerifiedStockTrim();
                        stockInventory.bindCraftReceipts(receipt->
                                applyAdvancementRewards(advancementLedger.crafted(receipt,advancementTime)));
                    }
                }
                preparedStatistics=readStatistics(source,joined);
                session.withPreparedStatistics(acknowledged.finish(),joined,preparedStatistics);
            } else if(replayFinal!=null) {
                preparedStatistics=readStatistics(source,joined);
                session.withReplayStatistics(replayFinal,joined,preparedStatistics);
            }
            if (acknowledged != null && acknowledged.input() == VerifiedInput.CLIENT_OPTIONS)
                session.withPreparedClientOptions(acknowledged.finish(), joined);
            if (entry.ordinaryHelp() != null) session.withPreparedOrdinaryHelp(entry.ordinaryHelp());
            if(savedRecipeBook!=null){
                if(savedRecipeBook.ticketed())session.withTicketedRecipes(savedRecipeBook);
                else session.withPreparedSavedRecipes(savedRecipeBook);
            }
            if (ticketLevel == null) chunks.seedPrepared(center);
            if (stagedRegeneration != null) {
                session.withPreparedRegeneration(stagedRegeneration.status(),regeneration.tracker());
                prepared.activatePreparedRegeneration(source,joined,stagedRegeneration);
            }
            if (localPresence != null) localPresence.arm(source, joined, anchor);
            if(ticketLevel==null)session.stampSelectorEntry();
            if(scoreboardJoin!=null)session.withScoreboardJoin(scoreboardJoin.snapshot());
            if(ticketLevel!=null&&stockInventory!=null)registerMapCarrier();
            return session;
        } catch (IOException | RuntimeException e) {
            if (session == null) chunks.close(); else session.close();
            throw e;
        }
    }

    private PlayerStatistics preparedStatistics;
    private boolean statisticsWritable;

    private PlayerStatistics readStatistics(Result source,PlayerPlacement.Join joined)throws ProtocolException {
        var logger = System.getLogger(PreparedWorldPlay.class.getName());
        String label = "players/stats/" + joined.player() + ".json";
        try {
            var document = prepared.savedStatistics(source,joined).orElse(null);
            // The explicit dry-walking loopback owns only an admitted
            // pose and read-only statistics view. Ordinary/cohort Play
            // still stages valid UUID-bound progress on clean drain.
            if (document == null) {
                statisticsWritable=!dryWalking;
                return new PlayerStatistics(false);
            }
            if (document.fallback()!=calcite.world.HistoricalPlayerProgress.Fallback.NONE)
                logger.log(System.Logger.Level.WARNING,label + " was read without upgrading: " + document.fallback());
            var decoded = PlayerStatistics.fromTree(document.data(),label,false);
            decoded.diagnostics().forEach(message -> logger.log(System.Logger.Level.WARNING,message));
            statisticsWritable=!dryWalking&&document.fallback()==calcite.world.HistoricalPlayerProgress.Fallback.NONE
                    && document.version()!=null && document.version()<=calcite.wire.MinecraftProtocol.DATA_VERSION
                    && decoded.diagnostics().isEmpty();
            return decoded.stats();
        } catch (ProtocolException notOwner) {
            throw notOwner;
        } catch (IOException unreadable) {
            logger.log(System.Logger.Level.WARNING,"Couldn't read " + label + "; using an empty statistics view");
            return new PlayerStatistics(false);
        }
    }

    /** The single local peer runs off the owner lane. No login, credentials or registry exchange. */
    public void runLocal(LocalPeer peer) throws IOException {
        Objects.requireNonNull(peer);
        claimPeer();
        try (var pending = spawn.prepare(admitted)) {
            peer.acknowledgePreparedSpawn();
            // The bridge's completed acknowledgement publishes the owner's complete presentation.
            var bootstrap = pending.admit(admitted);
            peer.joined(bootstrap, entry.beforeChunks());
            play.run(admitted, peer);
            localPlayDrained = true;
        }
    }

    /** Prepare one owner for the existing wire session. The session alone writes the join bodies. */
    public static LoginConfigurationSession.VerifiedSpawnPreparation verifiedPreparation(
            VerifiedOwner factory, Consumer<PreparedWorldPlay> publishOwner) {
        return verifiedPreparation(factory, publishOwner, VerifiedInput.NONE);
    }

    /** Opt in only this verified pose-only peer to settings updates within its fixed saved view. */
    public static LoginConfigurationSession.VerifiedSpawnPreparation verifiedPreparationWithClientOptions(
            VerifiedOwner factory, Consumer<PreparedWorldPlay> publishOwner) {
        return verifiedPreparation(factory, publishOwner, VerifiedInput.CLIENT_OPTIONS);
    }

    /** The verified loopback service runs read-only help with its already advertised stock tree. */
    static LoginConfigurationSession.VerifiedSpawnPreparation verifiedPreparationWithOrdinaryHelp(
            VerifiedOwner factory, Consumer<PreparedWorldPlay> publishOwner) {
        return verifiedPreparation(factory, publishOwner, VerifiedInput.ORDINARY_HELP);
    }

    /** An admission barrier selected only after verification. The caller owns
     * its immutable pending receipt until either ACK or cancellation. */
    public record DeferredVerifiedOwner(VerifiedOwner owner,Runnable dispose) {
        public DeferredVerifiedOwner { Objects.requireNonNull(owner);Objects.requireNonNull(dispose); }
    }
    @FunctionalInterface public interface VerifiedBarrier {
        Optional<DeferredVerifiedOwner> stage(VerifiedPreparation verified)throws IOException;
    }

    public static LoginConfigurationSession.VerifiedSpawnPreparation verifiedPreparationWithBarrier(
            VerifiedOwner immediate,VerifiedBarrier barrier,Consumer<PreparedWorldPlay> publishOwner){
        return verifiedPreparation(immediate,publishOwner,VerifiedInput.NONE,Objects.requireNonNull(barrier));
    }

    private static LoginConfigurationSession.VerifiedSpawnPreparation verifiedPreparation(
            VerifiedOwner factory, Consumer<PreparedWorldPlay> publishOwner, VerifiedInput input) {
        return verifiedPreparation(factory,publishOwner,input,null);
    }

    private static LoginConfigurationSession.VerifiedSpawnPreparation verifiedPreparation(
            VerifiedOwner factory,Consumer<PreparedWorldPlay> publishOwner,VerifiedInput input,VerifiedBarrier barrier){
        Objects.requireNonNull(factory);Objects.requireNonNull(publishOwner);
        return new LoginConfigurationSession.VerifiedSpawnPreparation(){
            private final AtomicBoolean used=new AtomicBoolean();
            @Override public boolean prepareOffThread(){return true;}
            @Override protected LoginConfigurationSession.VerifiedPreparedSpawn prepareVerified(VerifiedPreparation verified)throws IOException{
                if(!used.compareAndSet(false,true))throw new IOException("verified preparation already used");
                if(barrier!=null){
                    var staged=barrier.stage(verified);
                    if(staged.isPresent())return deferredAdmission(verified,staged.orElseThrow(),publishOwner,input);
                }
                return openVerified(verified,factory,publishOwner,input);
            }
        };
    }

    private static LoginConfigurationSession.VerifiedPreparedSpawn openVerified(VerifiedPreparation verified,
            VerifiedOwner factory,Consumer<PreparedWorldPlay> publishOwner,VerifiedInput input)throws IOException{
        var play=Objects.requireNonNull(factory.prepare(verified));
        try{
            if(play.admitted!=verified.result())throw new IOException("prepared owner did not use the verified admission");
            if(play.editable!=null&&play.editable.localSlotEnabled())throw new IOException("prepared selected slot requires a local peer");
            if(play.localPresence!=null)throw new IOException("prepared player presence requires a local peer");
            play.claimPeer();
            publishOwner.accept(play);
            return play.joinHandle(verified,play.spawn.prepare(play.admitted),input);
        }catch(IOException|RuntimeException failure){
            play.lease.close();
            throw failure;
        }
    }

    // Finish Configuration can be sent while no fresh player reservation,
    // world read or entity exists. Only the exact real ACK opens the owner;
    // close before that ACK disposes the receipt without starting a save.
    private static LoginConfigurationSession.VerifiedPreparedSpawn deferredAdmission(VerifiedPreparation verified,
            DeferredVerifiedOwner staged,Consumer<PreparedWorldPlay> publishOwner,VerifiedInput input){
        return new LoginConfigurationSession.VerifiedPreparedSpawn(){
            private LoginConfigurationSession.VerifiedPreparedSpawn ready;
            private boolean acknowledged,closed,disposed;
            private void dispose(){
                if(!disposed){disposed=true;staged.dispose().run();}
            }
            @Override public PlayJoinBootstrap.Bootstrap admit(VerifiedFinish finish)throws IOException{
                if(closed||acknowledged||finish.preparation()!=verified)throw new IOException("wrong or repeated verified finish");
                acknowledged=true;
                try{
                    ready=openVerified(verified,staged.owner(),publishOwner,input);
                    return ready.admit(finish);
                }finally{dispose();}
            }
            private LoginConfigurationSession.VerifiedPreparedSpawn requireReady()throws IOException{
                if(closed||ready==null)throw new IOException("verified pending reconnect is not admitted");
                return ready;
            }
            @Override public Optional<PlayPreChunkJoin> preChunkTail(VerifiedFinish finish)throws IOException{
                return requireReady().preChunkTail(finish);
            }
            @Override public Optional<PlayContainerPackets.ContentUpdate<Stack>> preChunkStockInventory(VerifiedFinish finish)throws IOException{
                return requireReady().preChunkStockInventory(finish);
            }
            @Override public void runPlay(VerifiedPlay peer)throws IOException{requireReady().runPlay(peer);}
            @Override public void close()throws IOException{
                if(closed)return;closed=true;
                try{if(ready!=null)ready.close();}finally{dispose();}
            }
        };
    }

    private LoginConfigurationSession.VerifiedPreparedSpawn joinHandle(
            VerifiedPreparation verified, LoginConfigurationSession.PreparedSpawn pending, VerifiedInput input) {
        return new LoginConfigurationSession.VerifiedPreparedSpawn() {
            private VerifiedFinish committed;
            private final AtomicBoolean playUsed = new AtomicBoolean();
            @Override public PlayJoinBootstrap.Bootstrap admit(VerifiedFinish finish) throws IOException {
                if (finish.preparation() != verified || !finalized.compareAndSet(null, new VerifiedJoin(finish, input)))
                    throw new IOException("wrong or repeated verified finish");
                var bootstrap = pending.admit(finish.result());
                committed = finish;
                return bootstrap;
            }
            private Entry acknowledged(VerifiedFinish finish) throws IOException {
                if (finish != committed || entry == null)
                    throw new IOException("verified join is not committed");
                return entry;
            }
            @Override public Optional<PlayPreChunkJoin> preChunkTail(VerifiedFinish finish) throws IOException {
                return Optional.of(acknowledged(finish).tail());
            }
            @Override public Optional<PlayContainerPackets.ContentUpdate<Stack>> preChunkStockInventory(VerifiedFinish finish)
                    throws IOException {
                return Optional.ofNullable(acknowledged(finish).stock());
            }
            @Override public void runPlay(VerifiedPlay peer) throws IOException {
                acknowledged(peer.finish());
                if (!playUsed.compareAndSet(false, true)) throw new IOException("verified Play already used");
                var channel = new BoundedPlayTranscript.PacketChannel() {
                    @Override public byte[] receive() throws IOException { return peer.receive(); }
                    @Override public void send(byte[] body) throws IOException { peer.send(body); }
                    @Override public void sendShared(SharedPlayPackets packets) throws IOException { peer.sendShared(packets); }
                    @Override public void stopReading() throws IOException { peer.stopReading(); }
                    @Override public boolean resourcePackRequired(){return peer.resourcePackRequired();}
                    @Override public void localPackAnswered(calcite.wire.ConfigurationPackets.ResourcePackReply reply){peer.localPackAnswered(reply);}
                    @Override public LoginConfigurationSession.ModListReceiver modList(){return peer.modList();}
                };
                if(sameStockRegistry!=null) {
                    var machine=peer.bindSameStockRegistry(sameStockRegistry);
                    play.run(peer.finish().result(),channel,new PlayRegistryResume(machine,entry.join().entityId(),stockRegistryWorld(peer)));
                } else if(cohortChatAudience!=null) {
                    var chat=peer.bindChat(cohortChatKeys);
                    play.runWithSignedChat(peer.finish().result(),channel,chat,cohortChatAudience);
                } else if (input == VerifiedInput.CLIENT_OPTIONS && dryWalking && peer.finish().result().forwardedAddress().isEmpty())
                    play.runWithPreparedLatency(peer.finish(),channel);
                else play.run(peer.finish().result(),channel);
                verifiedPlayDrained = true;
            }
            @Override public void close() throws IOException {
                try { pending.close(); }
                finally { lease.close(); }
            }
        };
    }

    private void claimPeer() throws IOException {
        if (Thread.currentThread() == owner.get()) throw new IllegalStateException("peer cannot wait on its owner");
        if (stopped || !peerUsed.compareAndSet(false, true)) throw new IOException("prepared peer unavailable");
    }

    private boolean ordinaryMapRealm(String dimension,boolean ceiling){
        // The only terrain capability is this actual player's current
        // held stock level; never resolve another realm or load a
        // chunk for a map. Verify the real dimension type/ceiling.
        if(ticketWorld==null||ticketLevel==null||entry==null||
                !dimension.equals(currentDimension(entry.join().dimension()))||world.dataPacks().hasWorldChanges())return false;
        if(!ceiling&&!dimension.equals("minecraft:overworld")&&!dimension.equals("minecraft:the_end"))return false;
        return world.realms().stream().anyMatch(r->r.name().equals(dimension)&&
                r.type().equals(dimension)&&r.ceiling()==ceiling);
    }
    private Optional<calcite.world.WorldChunk.DryMapPixel> stockMapDryPixel(String dimension,int x,int z,int scale){
        boolean ceiling=dimension.equals("minecraft:the_nether");
        if(!ordinaryMapRealm(dimension,ceiling))return Optional.empty();
        return ceiling?ticketLevel.stockCeilingMapPixel(x,z,scale):ticketLevel.stockMapPixel(x,z,scale);
    }
    private final StockDryMapRaster.Read stockMapTerrain=new StockDryMapRaster.Read(){
        @Override public boolean bannerChecks(){return true;}
        @Override public Optional<calcite.world.WorldChunk.DryMapPixel> pixel(String dimension,int x,int z,int scale){
            return stockMapDryPixel(dimension,x,z,scale);
        }
        @Override public StockDryMapRaster.BannerMatch banner(String dimension,StockDryMapRaster.Banner banner){
            if(!ordinaryMapRealm(dimension,false))return StockDryMapRaster.BannerMatch.UNKNOWN;
            return ticketLevel.stockMapBanner(banner);
        }
    };

    private void registerMapCarrier()throws IOException{
        if(mapCarrier!=null)throw new IllegalStateException("map carrier life is already registered");
        mapHiddenEquipment=StockLockedMapDelivery.hiddenEquipment(ticketRegistries);
        mapCarrier=world.stockMapScaling().carrier(stockInventory,
                ()->!stopped&&play.hasActivePreparedPlay()&&!deathSettled&&vitals.health()>0,
                this::stockMapPose,stockMapTerrain,()->!stopped&&play.hasActivePreparedPlay());
        mapCarrier.bindFramePublisher(play::emitPreparedPeer);
    }

    /** Drive at the caller's recorded owner time in milliseconds. */
    private StockLockedMapDelivery.Pose stockMapPose(){
        if(mapHiddenEquipment==null||entry==null||stockInventory==null)return null;
        boolean hidden=false;
        var inv=stockInventory.inventory();
        for(var slot:calcite.game.PlayerInventory.Equipment.values()){
            if(slot==calcite.game.PlayerInventory.Equipment.MAINHAND||slot==calcite.game.PlayerInventory.Equipment.OFFHAND)continue;
            var stack=inv.worn(slot);
            if(stack!=null&&mapHiddenEquipment.contains(stack.item())){hidden=true;break;}
        }
        var motion=entry.motion().snapshot();var pos=motion.position();
        return new StockLockedMapDelivery.Pose(admitted.profile().name(),currentDimension(entry.join().dimension()),pos.x(),pos.z(),
                motion.facing().yaw(),hidden,ticketWorld.authoritativeGameTime());
    }

    public void tick(long now) {
        int difficulty=beginPlayerTick(now);
        play.tick(now);
        endPlayerTick(difficulty);
    }
    void bindGlobalIngressOrder(BoundedPlayTranscript.GlobalIngressOrder order){play.withGlobalIngressOrder(order);}
    record GlobalTick(PreparedWorldPlay peer,BoundedPlayTranscript.TickTurn turn,int difficulty){
        long headSequence(){return turn==null?Long.MAX_VALUE:turn.headSequence();}
        boolean canDrain(){return peer.play.canDrain(turn);}
        boolean drainOne(){return peer.play.drainOne(turn);}
        void finish(){peer.play.endTick(turn);peer.endPlayerTick(difficulty);}
    }
    GlobalTick beginGlobalTick(long now,long cut){
        int difficulty=beginPlayerTick(now);return new GlobalTick(this,play.beginTick(now,cut),difficulty);
    }
    private int beginPlayerTick(long now){
        bindOwner();
        advancementTime=System.currentTimeMillis();
        if (localPresence != null) localPresence.rejectReentry();
        if (stopped) throw new IllegalStateException("headless owner stopped");
        // Native tick_play flushes the prior accumulated wear before this
        // player's next ordinary play turn (including orb Mending since wear).
        if(wearObserver!=null&&stockInventory!=null&&play.hasActivePreparedPlay()){
            var worn=stockInventory.flushWear();
            if(!worn.isEmpty())wearObserver.accept(worn);
        }
        if(sleepingBed!=null){
            try{
                sleepTicks=Math.min(100,sleepTicks+1);
                long time=ticketWorld.commandClock(sleepingBed.dimension(),"minecraft:overworld",false).map(c->c.totalTicks()).orElse(0L);
                int day=(int)Math.floorMod(time,24000L);
                if(day<12542||day>23460||vitals.health()<=0||PlayerBedUse.resolve(sleepingBed.world(),sleepingBed.bed().head()).isEmpty())
                    wakeFromSleep();
            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        spawn.tick(now);
        if(stockInventory!=null&&vitals!=null&&entry!=null&&play.hasActivePreparedPlay()){
            try{if(vitals.health()<=0&&!deathSettled)finishDeath(true);}
            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        int difficulty=ticketWorld==null||entry==null?playDifficulty:ticketWorld.difficulty(currentDimension(entry.join().dimension()))
                .map(d->d.difficulty().ordinal()).orElse(playDifficulty);
        if(combat!=null&&play.hasActivePreparedPlay()){
            playerTicks++;
            stockDirectCombatInterval.tick(playerTicks,vitals.health()>0,packet->sendPeer(List.of(packet)));
            combat.tick();
            if(advancementLedger!=null && stockInventory!=null) {
                stockInventory.startInventoryReceipts(packet->play.emitPreparedPeer(List.of(packet)));
                applyAdvancementRewards(advancementLedger.tick(advancementTime));
                if(stockInventory.pollsInventoryAdvancements())
                    applyAdvancementRewards(advancementLedger.inventory(stockInventory.inventory(),advancementTime));
            }
            boolean regenerates=ticketWorld==null?naturalRegeneration:ticketWorld.stockNaturalRegeneration(naturalRegeneration);
            int drowningType=ticketLevel!=null&&entry!=null&&stockInventory!=null&&ticketRegistries!=null&&ticketRegistries.pristineVerifiedExport()
                    &&world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges()
                    &&cohortMovement==null&&cohortHeal==null&&replayRandom==null&&stockViewAudit==null
                    ?ticketRegistries.networkId("minecraft:damage_type","minecraft:drown").orElse(-1):-1;
            try{if(drowningType>=0)vitals.bindStockRespiration(ticketRegistries);}
            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            boolean deferDrowning=drowningType>=0&&vitals.canDeferStockDrownFood(difficulty,regenerates,stockInventory,entry.motion().snapshot());
            boolean deferBreathing=drowningType>=0&&vitals.canDeferStockBreathing(difficulty,regenerates,stockInventory,entry.motion().snapshot());
            boolean deferLava=drowningType>=0&&stockLavaVerified&&vitals.canDeferStockLava(difficulty,regenerates,stockInventory,entry.motion().snapshot(),
                    ticketLevel,true);
            vitals.tick(difficulty,regenerates,deferDrowning,deferBreathing,deferLava).ifPresent(packet->play.emitPreparedPeer(List.of(packet)));
            var pluginExperience=vitals.takePluginExperience(entry.join().entityId());
            if(!pluginExperience.isEmpty())play.emitPreparedPeer(pluginExperience);
            if(ticketLevel!=null&&entry!=null&&stockInventory!=null){
                StockPlayerTravel.Source travel=null;
                var dimension=currentDimension(entry.join().dimension());
                try{if(play.preparedEntityInLevel()&&!play.residentShift()&&ticketShapes.pinnedStock()
                        &&world.dataPacks().enabled().equals(List.of("vanilla"))
                        &&ticketWorld.liveHooks(dimension).map(h->h.world().stablePassiveSupport()).orElse(false)
                        &&(cohortMovement==null||!cohortMovement.listensForMove()&&!cohortMovement.listensForMoveBlock())){
                    var items=ticketWorld.liveItems(dimension).orElse(null);
                    var hooks=ticketWorld.liveHooks(dimension).orElse(null);
                    if(items!=null&&hooks!=null)travel=new StockPlayerTravel.Source(entry.motion(),ticketLevel,items,
                            world.liveBorder(dimension).bounds(),p->{publishOrbBody(items,p);followResidents(items,p);},
                            hooks.stockPlayerStep(),stockPlayerRandom,hooks.stockPlayerCurrents(),drowningType,hooks.stockPlayerSurfaceBubbles());
                }}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                if(travel==null){
                    entry.motion().retireStockWaterPose();
                    if(entry.motion().snapshot().loaded())entry.motion().retireDryServerEmission();
                    if(stockPlayerRandom!=null&&play.preparedEntityInLevel())stockPlayerRandom.unproved();
                }
                var packets=vitals.environmentTick(entry.join().entityId(),entry.motion().snapshot(),ticketLevel,stockInventory,
                        this::publishTracked,travel);
                if(stockPlayerRandom!=null&&!entry.motion().knownDryServerEmission())stockPlayerRandom.unproved();
                if(!packets.isEmpty())play.emitPreparedPeer(packets);
                var motion=entry.motion().snapshot();
                if(motion.loaded()&&!motion.awaitingTeleport()&&motion.profile().body().alive()
                        &&!motion.profile().body().noPhysics()&&motion.profile().mode()!=AuthoritativeMovement.Mode.CREATIVE
                        &&motion.profile().mode()!=AuthoritativeMovement.Mode.SPECTATOR&&vitals.health()>0){
                    double x=motion.position().x(),z=motion.position().z();
                    float damage=world.liveBorder(currentDimension(entry.join().dimension())).damage(motion.box(),x,z);
                    if(damage>0){
                        var hit=vitals.environmentHit(damage,stockInventory,false,false);
                        if(hit.full()){
                            try {
                                var animation=new calcite.wire.PlayCombatPackets.HurtAnimation(entry.join().entityId(),0).encode();
                                play.emitPreparedPeer(List.of(animation));publishTracked(animation);
                            } catch (ProtocolException failure) { throw new java.io.UncheckedIOException(failure); }
                        }
                        if(hit.accepted())play.emitPreparedPeer(List.of(vitals.healthPacket()));
                    }
                }
                if(vitals.health()<=0&&!deathSettled)try{finishDeath(true);}
                catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            }
            if(advancementLedger!=null&&ticketLevel!=null&&entry!=null&&stockInventory!=null&&playerTicks%20==0) {
                var physics=entry.motion().snapshot().physics();
                applyAdvancementRewards(advancementLedger.location(playerTicks,currentDimension(entry.join().dimension()),
                        physics,stockInventory.inventory(),ticketLevel,advancementTime));
            }
        }
        return difficulty;
    }
    private void endPlayerTick(int difficulty){
        if(deathSettled&&play.hasActivePreparedPlay()){
            try{
                if(play.takeTicketRespawnRequest()||immediateRespawn())respawnRequested=true;
                if(respawnRequested)tryTicketRespawn();
                if(deathSettled){
                    int deathTime=vitals.tickDeath();
                    if(deathTime>=20)finishGuestDeathMenu();
                    play.tickPreparedDeath(deathTime,()->publishDeathEvent((byte)60));
                }
            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        if(stockInventory!=null&&ticketWorld!=null&&entry!=null&&vitals!=null&&play.hasActivePreparedPlay()&&!deathSettled&&vitals.health()>0){
            try{
                if(mapCarrier==null)registerMapCarrier();
                mapCarrier.tick(play::emitPreparedPeer);
            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        if(ticketWorld!=null&&stockInventory!=null&&entry!=null){
            String dimension=currentDimension(entry.join().dimension());
            try{
                var items=ticketWorld.liveItems(dimension).orElse(null);
                if(items!=null&&play.hasActivePreparedPlay()){
                    items.finishRankedFullRetirement();
                    var motion=entry.motion().snapshot();
                    publishOrbBody(items,motion);
                    followResidents(items,motion);
                    var mobHits=mobDamage.tick(items,entry.motion(),vitals,stockInventory,ticketRegistries,
                            entry.join().entityId(),difficulty,canHandleDeath(),this::publishTracked);
                    if(!mobHits.isEmpty())play.emitPreparedPeer(mobHits);
                    var fireworkHits=fireworkDamage.tick(items,motion,ticketLevel,ticketShapes,ticketRegistries,
                            vitals,stockInventory,entry.join().entityId(),canHandleDeath(),this::publishTracked);
                    if(!fireworkHits.isEmpty())play.emitPreparedPeer(fireworkHits);
                    if(experiencePickupDelay>0)experiencePickupDelay--;
                    java.util.Map<Long,List<byte[]>> itemMenuChanges=java.util.Map.of();
                    List<byte[]> orbEffects=List.of();
                    byte[] levelUpSound=null;
                    if(motion.loaded()&&!motion.awaitingTeleport()&&motion.profile().body().alive()&&vitals.health()>0){
                        itemMenuChanges=collectItems(items,peerId(),entry.join().entityId(),
                                motion.box().inflate(1,.5,1),stockInventory);

                        if(experiencePickupDelay==0){
                            var picked=items.pickupOrb(motion.box().inflate(1,0.5,1),entry.join().entityId());
                            if(picked.isPresent()){
                                var orb=picked.orElseThrow();experiencePickupDelay=2;
                                var repaired=stockInventory.repairExperience(orb.value(),gameplayRandom());
                                int left=repaired.remaining();
                                var packets=new ArrayList<byte[]>();
                                if(repaired.changed())packets.add(stockInventory.contentPacket());
                                if(left>0){
                                    int priorLevel=vitals.status().experience().level();
                                    byte[] experience=vitals.giveExperience(left);
                                    levelUpSound=orbLevelUpSound(priorLevel,vitals.status().experience().level(),motion.position());
                                    if(levelUpSound!=null)packets.add(levelUpSound);
                                    packets.add(experience);
                                }
                                orbEffects=packets;
                            }
                        }
                    }
                    ticketWorld.flushItemTransfers(dimension);
                    if(itemTracker!=null){
                        var packets=itemTracker.refresh(items,motion.position(),
                                play::preparedViewContains,itemMenuChanges);
                        if(!packets.isEmpty())play.emitPreparedPeer(packets);
                    }
                    if(fixedFrameTracker!=null&&ticketLevel!=null){
                        var packets=fixedFrameTracker.refresh(items,motion.position(),play.preparedViewRadius(),
                                play::preparedViewContains,ticketLevel::entitiesListed);
                        if(!packets.isEmpty())play.emitPreparedPeer(packets);
                    }
                    if(!orbEffects.isEmpty())play.emitPreparedPeer(orbEffects);
                    if(levelUpSound!=null&&peerSound!=null){
                        var source=peerState().orElse(null);
                        if(source!=null)peerSound.accept(source,levelUpSound);
                    }
                    if(orbTracker!=null){
                        var packets=orbTracker.refresh(items.orbViews(),items.orbCollections(),motion.position(),play::preparedViewContains);
                        if(!packets.isEmpty())play.emitPreparedPeer(packets);
                    }
                    if(fireworkTracker!=null){
                        var packets=fireworkTracker.refresh(items.fireworkViews(),items.fireworkEvents(),motion.position(),play.preparedViewRadius(),
                                play::preparedViewContains,ticketLevel::entitiesListed,uuid->uuid.equals(peerId())?entry.join().entityId():arrowOwners.getOrDefault(uuid,0));
                        if(!packets.isEmpty())play.emitPreparedPeer(packets);
                    }
                    if(snowballTracker!=null){
                        var packets=ticketLevel==null?snowballTracker.refresh(items.snowballViews(),items.snowballBursts(),motion.position(),play::preparedViewContains):
                                snowballTracker.refresh(items.snowballViews(),items.snowballBursts(),motion.position(),play.preparedViewRadius(),
                                        play::preparedViewContains,ticketLevel::entitiesListed,
                                        uuid->uuid.equals(peerId())?entry.join().entityId():arrowOwners.getOrDefault(uuid,0));
                        if(!packets.isEmpty())play.emitPreparedPeer(packets);
                    }
                    if(arrowTracker!=null&&ticketLevel!=null){
                        var packets=arrowTracker.refresh(items,motion.position(),play.preparedViewRadius(),
                                play::preparedViewContains,ticketLevel::entitiesListed,
                                uuid->uuid.equals(peerId())?entry.join().entityId():
                                        (arrowOwners.containsKey(uuid)?arrowOwners.get(uuid):items.embeddedArrowOwnerEntity(uuid)));
                        if(!packets.isEmpty())play.emitPreparedPeer(packets);
                    }
                    if(blazeFireballTracker!=null){
                        var packets=blazeFireballTracker.refresh(items.blazeFireballViews(),items.blazeFireballShots(),
                                motion.position(),play::preparedViewContains);
                        if(!packets.isEmpty())play.emitPreparedPeer(packets);
                    }
                    if(residentMobTracker!=null){
                        var packets=residentMobTracker.refresh(items,motion.position(),play.preparedViewRadius(),play::preparedViewContains);
                        if(!packets.isEmpty())play.emitPreparedPeer(packets);
                    }
                }else ticketWorld.flushItemTransfers(dimension);
            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        if (localPresence != null && play.hasActivePreparedPlay()) localPresence.joined(entry.motion().snapshot());
    }

    private boolean immediateRespawn()throws IOException {
        if(ticketWorld!=null)try{return ticketWorld.gameRule("immediate_respawn")!=0;}
        catch(UnsupportedOperationException unavailable){ /* Detached owner. */ }
        return prepared.immediateRespawn();
    }

    private void awardFurnaceCooked(StockStationMenu.Cooked receipt)throws IOException {
        var dimension=currentDimension(entry.join().dimension());
        var feet=entry.motion().snapshot().position();
        var items=ticketWorld.liveItems(dimension).orElseThrow(()->new IOException("station experience owner unavailable"));
        StockFurnaceAwards.complete(receipt,items,feet,()->{
            ticketWorld.flushItemTransfers(dimension);
            if(orbTracker!=null) {
                var packets=orbTracker.refresh(items.orbViews(),items.orbCollections(),feet,play::preparedViewContains);
                if(!packets.isEmpty())sendPeer(packets);
            }
        },keys->{
            var grant=savedRecipeBook!=null?savedRecipeBook.grantCooked(keys,this::recipeUnlocked):
                    entry.freshBook()!=null?entry.freshBook().grantCooked(keys,this::recipeUnlocked):null;
            if(grant==null)return;
            if(!grant.packets().isEmpty())sendPeer(grant.packets());

        });
    }

    private void recipeUnlocked(String key){
        if(advancementLedger!=null)applyAdvancementRewards(advancementLedger.recipe(key,advancementTime));
    }

    /** Keep stock inventory listener rewards at their actual slot callback's
     * packet position; nested recipe events settle before the outer packet. */
    private void applyInventoryAdvancementReward(PlayerAdvancementLedger.Reward reward,Consumer<byte[]> output){
        if(reward.experience()>0)output.accept(vitals.giveExperience(reward.experience()));
        java.util.function.Consumer<String> learned=key->{
            for(var nested:advancementLedger.recipe(key,advancementTime))applyInventoryAdvancementReward(nested,output);
        };
        for(String recipe:reward.recipes())try{
            var result=savedRecipeBook!=null?savedRecipeBook.edit(true,recipe,learned):
                    entry.freshBook()!=null?entry.freshBook().edit(true,recipe,learned):null;
            if(result!=null)result.packets().forEach(output);
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    private void applyAdvancementRewards(List<PlayerAdvancementLedger.Reward> rewards) {
        for(var reward:rewards) {
            if(reward.experience()>0)play.emitPreparedPeer(List.of(vitals.giveExperience(reward.experience())));
            for(String recipe:reward.recipes()) {
                try { editCommandRecipes(true,recipe); }
                catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            }
        }
    }

    private byte[] orbLevelUpSound(int priorLevel,int level,Vec3 at)throws ProtocolException {
        return levelUpSound(priorLevel,level,at,this::gameplaySoundSeed);
    }
    private byte[] levelUpSound(int priorLevel,int level,Vec3 at,java.util.function.LongSupplier seeds)throws ProtocolException {
        byte[] packet=levelUpPacket(priorLevel,level,lastLevelUp,playerTicks,at,seeds);
        if(packet!=null)lastLevelUp=playerTicks;
        return packet;
    }
    static byte[] levelUpPacket(int priorLevel,int level,int lastLevelUp,int playerTicks,Vec3 at,
                                java.util.function.LongSupplier seeds)throws ProtocolException {
        if((float)lastLevelUp>=(float)playerTicks-100F)return null;
        long first=((long)Math.max(0,priorLevel)/5+1)*5;
        if(first>level)return null;
        int id=ScalarItemStacks.builtin().stockSoundId("minecraft:entity.player.levelup");
        var sound=new PlaySoundPackets.At(new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.PLAYERS,
                PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),Math.min(first/30F,1F)*.75F,1F,
                seeds.getAsLong());
        return sound.encode();
    }

    static java.util.Map<Long,List<byte[]>> collectItems(LiveItemEntities items,UUID player,int entity,
            calcite.game.Aabb contact,StockPlayInventoryOwner inventory)throws ProtocolException {
        var changes=new java.util.HashMap<Long,List<byte[]>>();
        items.pickup(player,entity,contact,inventory,pickup->{
            var packets=new ArrayList<byte[]>();
            inventory.broadcastCommandInventory(packets::add);
            changes.put(pickup.serial(),List.copyOf(packets));
            // The completion is not emitted for a partial transfer (CAL-1109).
            inventory.countPickup(pickup.itemId(),pickup.amount());
        });
        return changes;
    }

    public boolean playing() { return play.connected(); }

    void requireLocalClockCohort() throws IOException {
        if (regeneration != null)
            throw new IOException("prepared clock preview cannot share the regeneration owner");
        prepared.requireLocalClockCohort();
    }

    void requireIndependentLocalPair(PreparedWorldPlay other) throws IOException {
        prepared.requireDisjointLocalOverworld(other.prepared);
    }

    boolean hasLocalPoseToSave() { return localPlayDrained&&lease.hasDetachedWrite(); }

    boolean hasActiveLocalPlay() { return play.hasActivePreparedPlay(); }

    java.util.OptionalInt listedLatency(){return entry==null?java.util.OptionalInt.empty():play.listedLatency();}

    java.util.OptionalInt listedEntity(){
        return listedLatency().isPresent()?java.util.OptionalInt.of(entry.join().entityId()):java.util.OptionalInt.empty();
    }

    calcite.wire.PlayPlayerListPacket.Entry tabEntry(int latency){
        var tab=entry.tail().self().withLatency(latency);
        return tabHatAudience==null?tab:tab.withHat((clientAppearance.modelCustomisation()&64)!=0);
    }


    void emitLocalWorldAge(byte[] body) throws IOException { play.emitPreparedWorldAge(body); }

    boolean belongsTo(SavedWorldStart save) { return world == save; }

    /** Stage a trusted local action for the next owner turn, not a peer packet route. */
    public void placeOnNextTick(PlayBlockUsePackets.UseItemOn use) {
        if (Thread.currentThread() != owner.get() || stopped || editable == null || peerPlacement || editable.localSlotEnabled())
            throw new IllegalStateException("placement requires the active local editable owner");
        editable.stage(use);
    }

    public Optional<AuthoritativeMovement.Snapshot> snapshot() {
        if (Thread.currentThread() != owner.get()) throw new IllegalStateException("headless snapshot is owner only");
        return Optional.ofNullable(entry).map(e -> e.motion().snapshot());
    }

    /** Capture a fully owned living or settled death-screen player at the tick barrier. */
    Optional<SavedWorldStart.PlayerCheckpoint> checkpointSnapshot()throws IOException {
        bindOwner();
        var verified=finalized.get();
        Result checkpointAdmission=verified==null?replayFinal:verified.result();
        if(stopped||entry==null||ticketWorld==null||stockInventory==null||vitals==null||checkpointAdmission==null||
                !play.hasActivePreparedPlay())return Optional.empty();
        var motion=entry.motion().snapshot();
        boolean dead=vitals.health()<=0;
        // A lethal hit from a later peer may precede this player's own death settlement.
        // Never save zero health with still-live stock, or an uncertain partial death.
        if(dead){
            if(motion.profile().body().alive()||!motion.profile().posture().waitingForRespawn()
                    ||!deathSettled||!deathCheckpointReady)return Optional.empty();
        }else if(!motion.profile().body().alive())return Optional.empty();
        var realm=play.currentSavedRealm();
        if(realm.isEmpty())return Optional.empty();
        var inventory=stockInventory.checkpointInventory();
        if(inventory.isEmpty())return Optional.empty();
        var close=new BoundedPlayTranscript.CloseInfo(BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN,
                motion,Optional.empty(),realm);
        String statistics=preparedStatistics!=null&&statisticsWritable?preparedStatistics.saveJson():null;
        byte[] advancements=advancementLedger==null?null:advancementLedger.snapshot();
        return Optional.of(lease.checkpointLiveStockSnapshot(checkpointAdmission,close,inventory.orElseThrow(),
                stockInventory.selected(),vitals,savedRecipeBook,entry.freshBook(),statistics,advancements));
    }

    /** Read without a checkpoint write or menu-close simulation. Match both the current body and realm. */
    Optional<calcite.wire.NbtCodec.CompoundTag> pluginNbt(int expectedEntity,String expectedDimension)throws IOException {
        bindOwner();
        var verified=finalized.get();
        Result admission=verified==null?replayFinal:verified.result();
        if(stopped||entry==null||ticketWorld==null||stockInventory==null||vitals==null||admission==null
                ||!play.hasActivePreparedPlay()||entry.join().entityId()!=expectedEntity)return Optional.empty();
        var realm=play.currentSavedRealm();
        if(realm.isEmpty()||!realm.orElseThrow().dimension().equals(expectedDimension))return Optional.empty();
        var close=new BoundedPlayTranscript.CloseInfo(BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN,
                entry.motion().snapshot(),Optional.empty(),realm);
        var tag=lease.checkpointLiveStock(admission,close,pluginReadInventory(stockInventory),
                stockInventory.selected(),vitals);
        return Optional.of(pluginSelectedItem(tag,stockInventory.held()));
    }

    static PlayerInventory<Stack> pluginReadInventory(StockPlayInventoryOwner owner){
        // Read only real carried slots. A checkpoint simulates returning the cursor and crafting
        // inputs; those virtual transfers are not part of the live entity NBT.
        var snapshot=owner.inventory().snapshot(owner.selected());
        return PlayerInventory.restore(snapshot.items(),snapshot.equipment());
    }

    static calcite.wire.NbtCodec.CompoundTag pluginSelectedItem(calcite.wire.NbtCodec.CompoundTag tag,Stack held)throws IOException {
        var fields=new java.util.LinkedHashMap<>(tag.children());
        fields.remove("SelectedItem");
        fields.remove("id");
        if(held!=null){
            var item=calcite.world.StockItemData.toSavedPlay(held);
            if(item==null)throw new IOException("live selected stack could not be saved");
            fields.put("SelectedItem",item);
        }
        return new calcite.wire.NbtCodec.CompoundTag(fields);
    }

    /** Run only on the serialized storage lane. */
    void writeCheckpoint(SavedWorldStart.PlayerCheckpoint snapshot)throws IOException {
        lease.writeCheckpoint(snapshot);
    }

    java.util.concurrent.Future<Void> enqueueCheckpoint(SavedWorldStart.PlayerCheckpoint snapshot,
            java.util.concurrent.ExecutorService storage)throws IOException {
        return lease.queueCheckpoint(snapshot,storage);
    }

    record PeerState(int entity,String dimension,calcite.wire.PlayPlayerListPacket.Entry tab,
                     AuthoritativeMovement.Snapshot motion,java.util.Map<calcite.game.PlayerInventory.Equipment,Stack> equipment,
                     LiveConsumableEffects.Presentation presentation,int level,int food,float saturation,int selectedSlot,float health,
                     calcite.plugin.CalciteV1AdmissionView.Net connection,List<PlayEntityMetadata.Field> pairedAppearance) {
        PeerState(int entity,String dimension,calcite.wire.PlayPlayerListPacket.Entry tab,AuthoritativeMovement.Snapshot motion,
                  java.util.Map<calcite.game.PlayerInventory.Equipment,Stack> equipment,LiveConsumableEffects.Presentation presentation,
                  int level,int food,float saturation,int selectedSlot,float health){
            this(entity,dimension,tab,motion,equipment,presentation,level,food,saturation,selectedSlot,health,null,List.of());
        }
        PeerState { equipment=java.util.Map.copyOf(equipment);Objects.requireNonNull(presentation);pairedAppearance=List.copyOf(pairedAppearance); }
        PeerState(int entity,String dimension,calcite.wire.PlayPlayerListPacket.Entry tab,AuthoritativeMovement.Snapshot motion){
            this(entity,dimension,tab,motion,java.util.Map.of(),LiveConsumableEffects.Presentation.EMPTY,0,-1,0,-1,Float.NaN);
        }
    }

    @FunctionalInterface interface PeerInput {
        void receive(PeerState source,calcite.wire.PlayPeerInteraction.Request request)throws IOException;
    }
    @FunctionalInterface interface TrackedOutput {
        void send(PeerState source,byte[] body,boolean transientPacket);
    }
    @FunctionalInterface interface PeerCommand {
        Optional<List<byte[]>> execute(String command)throws IOException;
        default Optional<String> preprocess(String command)throws IOException{return Optional.of(command);}
        default int permission(){return 0;}
        default boolean clientStateScreens(){return false;}
        default List<byte[]> clientStateScreen(calcite.wire.PlayGameRulePackets.Request request)throws IOException{return List.of();}
        default java.util.Set<String> commandRegistryNames(String registry){return null;}
        default calcite.wire.PlayCommandSuggestions.Response suggestions(
                calcite.wire.PlayCommandSuggestions.Request request)throws IOException {
            return calcite.wire.PlayCommandSuggestions.empty(request);
        }
        default Optional<List<byte[]>> executeValidated(calcite.wire.AuthenticatedPlayChat.CommandAccepted command)
                throws IOException {
            if(!command.arguments().isEmpty())return Optional.empty();
            return execute(command.command());
        }
    }

    void withCohortCommand(PeerCommand command){
        if(peerUsed.get()||peerCommand!=null)throw new IllegalStateException("cohort command already bound");
        peerCommand=Objects.requireNonNull(command);
    }

    private java.util.function.BooleanSupplier listensCommittedPlacement;
    private LiveBlockUseIngress.PlacementObserver committedPlacement;
    void withCohortCommittedPlacement(java.util.function.BooleanSupplier listens,LiveBlockUseIngress.PlacementObserver observer){
        if(peerUsed.get()||committedPlacement!=null)throw new IllegalStateException("placement observer already bound");
        listensCommittedPlacement=Objects.requireNonNull(listens);committedPlacement=Objects.requireNonNull(observer);
    }
    @FunctionalInterface interface BlockPlacementHandler {
        PreparedCohortService.PlacementDecision decide(calcite.game.BlockPos pos,calcite.game.BlockPos against,int state)throws IOException;
    }
    void withCohortBlockPlacement(BlockPlacementHandler handler){
        if(peerUsed.get()||blockPlacement!=null)throw new IllegalStateException("block placement already bound");
        blockPlacement=Objects.requireNonNull(handler);
    }
    @FunctionalInterface interface BlockBreakHandler {
        PreparedCohortService.BreakDecision decide(calcite.game.BlockPos pos,int state,List<Stack> drops)throws IOException;
    }
    void withCohortInventoryClick(java.util.function.BooleanSupplier listens,StockPlayInventoryOwner.ClickGate click){
        if(peerUsed.get()||inventoryClick!=null)throw new IllegalStateException("inventory click already bound");
        listensForInventoryClick=Objects.requireNonNull(listens);inventoryClick=Objects.requireNonNull(click);
    }
    void withCohortStockMenuDrop(java.util.function.BooleanSupplier listens,StockPlayInventoryOwner.StockMenuDropGate gate){
        if(peerUsed.get()||stockMenuDrop!=null)throw new IllegalStateException("stock menu drop already bound");
        listensForStockMenuDrop=Objects.requireNonNull(listens);stockMenuDrop=Objects.requireNonNull(gate);
    }
    void withCohortBlockBreak(BlockBreakHandler handler){
        if(peerUsed.get()||blockBreak!=null)throw new IllegalStateException("block break already bound");
        blockBreak=Objects.requireNonNull(handler);
    }

    void withCohortCommandTree(BiFunction<PreparedCohortService.Player,calcite.wire.CommandTreePacket.Tree,
            calcite.wire.CommandTreePacket.Tree> tree){
        if(peerUsed.get()||commandTree!=null)throw new IllegalStateException("cohort command tree already bound");
        commandTree=Objects.requireNonNull(tree);
    }

    void withCohortConsumption(Consumption callback){
        if(peerUsed.get()||consumption!=null)throw new IllegalStateException("cohort consumption already bound");
        consumption=Objects.requireNonNull(callback);
    }

    void withCohortDirectItemUse(java.util.function.BooleanSupplier listens,DirectItemUse callback){
        if(peerUsed.get()||directItemUse!=null)throw new IllegalStateException("direct item use already bound");
        listensForDirectItemUse=Objects.requireNonNull(listens);directItemUse=Objects.requireNonNull(callback);
    }

    private PreparedCohortService.DirectUseDecision directItemUse(calcite.game.PlayerBlockUse.Hand hand,Stack stack,boolean sneaking){
        bindOwner();
        var peer=peerState().orElse(null);
        if(peer==null)return PreparedCohortService.DirectUseDecision.CANCELLED;
        try{return directItemUse.decide(peer,hand,stack,sneaking);}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    void withCohortEffectRemoval(java.util.function.BooleanSupplier listens,
            java.util.function.Consumer<calcite.game.MobEffects.Kind> receipt){
        if(peerUsed.get()||effectRemoval!=null)throw new IllegalStateException("effect removal already bound");
        listensEffectRemoval=Objects.requireNonNull(listens);effectRemoval=Objects.requireNonNull(receipt);
    }

    /** Sample only after the cohort proves this exact peer is still listed. */
    Optional<Boolean> stockEffectActive(calcite.game.MobEffects.Kind effect){
        bindOwner();
        return stopped||entry==null||vitals==null||deathSettled?Optional.empty():
                Optional.of(vitals.effects().chain().has(effect));
    }

    void withCohortHeal(java.util.function.BooleanSupplier listens,HealCallback callback){
        if(peerUsed.get()||cohortHeal!=null)throw new IllegalStateException("player heal already bound");
        listensForPlayerHeal=Objects.requireNonNull(listens);cohortHeal=Objects.requireNonNull(callback);
    }

    private LiveItemEntities.HealDecision gameHeal(float amount,String reason){
        bindOwner();
        var peer=peerState().orElse(null);
        if(peer==null)return new LiveItemEntities.HealDecision(false,amount);
        try{return cohortHeal.offer(peer,amount,reason);}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    private boolean allowConsumption(Stack stack){
        bindOwner();
        var peer=peerState().orElse(null);
        if(peer==null)return false;
        try{return consumption.allow(peer,stack);}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    void withCohortResourcePack(Consumer<calcite.wire.ConfigurationPackets.ResourcePackReply> listener) {
        if (peerUsed.get() || resourcePackStatus != null) throw new IllegalStateException("resource pack already bound");
        resourcePackStatus = Objects.requireNonNull(listener);
    }

    void withCohortRegistryPack(LoginConfigurationSession.ResourcePackObserver listener){
        if(peerUsed.get()||registryPackStatus!=null||sameStockRegistry==null)throw new IllegalStateException("registry pack hook not bound to stock owner");
        registryPackStatus=Objects.requireNonNull(listener);
    }
    void withCohortMovement(AuthoritativeMovement.MoveGate gate) {
        if (peerUsed.get() || entry != null || cohortMovement != null)
            throw new IllegalStateException("cohort movement already bound or started");
        cohortMovement=Objects.requireNonNull(gate);
    }

    void withCohortHeldSelection(HeldSelection callback){
        if(peerUsed.get()||heldSelection!=null)throw new IllegalStateException("cohort held selection already bound");
        heldSelection=Objects.requireNonNull(callback);
    }

    void withCohortRealmChange(RealmChange callback){
        if(peerUsed.get()||realmChange!=null)throw new IllegalStateException("cohort realm change already bound");
        realmChange=Objects.requireNonNull(callback);
    }

    private void publishOrbBody(LiveItemEntities items,AuthoritativeMovement.Snapshot motion) {
        var body=motion.profile().body();
        items.orbViewer(new calcite.game.ExperienceOrb.Player(entry.join().entityId(),orbBody,
                motion.position(),(float)body.pose().eyeHeight(body.scale()),
                motion.profile().mode()==AuthoritativeMovement.Mode.SPECTATOR,!body.alive()||vitals.health()<=0));
    }

    void publishedRealmChange(String from)throws IOException {
        bindOwner();
        if(entry!=null&&vitals!=null&&ticketWorld!=null&&play.hasActivePreparedPlay())
            ticketWorld.liveItems(currentDimension(entry.join().dimension()))
                    .ifPresent(items->publishOrbBody(items,entry.motion().snapshot()));
        if(realmChange==null)return;
        var peer=peerState().orElse(null);
        if(peer!=null&&!peer.dimension().equals(from))realmChange.published(from,peer);
    }

    void withCohortInput(PeerInput input){
        if(peerUsed.get())throw new IllegalStateException("cohort input must be installed before admission");
        peerInput=Objects.requireNonNull(input);
    }

    void withCohortTrackingOutput(TrackedOutput output){
        if(peerUsed.get()||trackedOutput!=null)throw new IllegalStateException("tracking output already bound");
        trackedOutput=Objects.requireNonNull(output);
    }

    private void publishSwing(byte[] body){
        if(trackedOutput!=null)peerState().ifPresent(state->trackedOutput.send(state,body,true));
    }

    private void publishTracked(byte[] body){
        if(trackedOutput!=null)peerState().ifPresent(state->trackedOutput.send(state,body,false));
    }

    private void publishDeathEvent(byte event){
        var source=peerState().orElse(null);
        if(source==null)return;
        byte[] body=PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(source.entity(),event));
        sendPeer(List.of(body));
        if(trackedOutput!=null)trackedOutput.send(source,body,false);
    }

    void sendTransientPeer(byte[] body){
        bindOwner();
        var viewer=play.swingViewer();
        if(stockViewAudit==null||stockViewAudit.mode()==ReplayInputTape.Mode.REPLAY&&!stockViewAudit.recordedTransient()){
            viewer.ifPresent(v->v.offer(body));return;
        }
        try{
            if(stockViewAudit.mode()==ReplayInputTape.Mode.RECORD){
                boolean accepted=viewer.map(v->v.offer(body)).orElse(false);
                stockViewAudit.stockTransient(stockViewConnection,admitted.profile().id(),body,accepted);
            }else if(stockViewAudit.stockTransient(stockViewConnection,admitted.profile().id(),body,false)&&
                    !viewer.map(v->v.offer(body)).orElse(false)){
                throw new ProtocolException("recorded transient recipient is no longer active");
            }
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    void withCohortSound(java.util.function.BiConsumer<PeerState,byte[]> sound){
        if(peerUsed.get()||peerSound!=null)throw new IllegalStateException("sound output already bound");
        peerSound=Objects.requireNonNull(sound);
    }

    void withCohortCollision(Predicate<calcite.game.Aabb> clear) {
        if(peerUsed.get())throw new IllegalStateException("cohort collision must be installed before admission");
        clearOfPlayers=Objects.requireNonNull(clear);
    }

    /** Restrict lethal hits to deaths whose stock, XP and destination can be represented. */
    private boolean canHandleDeath(){
        if(ticketWorld==null||entry==null||prepared.hardcore())return false;
        if(vitals.respawn().filter(p->p.forced()||!(p.dimension().equals("minecraft:overworld")
                ||p.dimension().equals("minecraft:the_nether"))).isPresent())return false;
        var spawn=world.worldSpawn().pos();
        return world.realms().stream().anyMatch(r->r.name().equals(spawn.dimension())&&!r.ceiling());
    }
    private TicketedStockLevel.SpawnHold reserveDeathSpawn()throws IOException{
        deathBed=vitals.respawn().orElse(null);
        var spawn=world.worldSpawn().pos();
        String destination=deathBed==null?spawn.dimension():deathBed.dimension();
        var at=deathBed==null?spawn.pos():deathBed.position();
        return ticketWorld.level(destination).holdSpawn(new calcite.world.ChunkPos(at.x()>>4,at.z()>>4));
    }

    private void finishDeath(boolean prepareSpawn)throws IOException{
        if(!savedDeadPending){settleDeath(prepareSpawn);return;}
        if(!canHandleDeath())throw new IOException("unsupported saved survival death state");
        var motion=entry.motion().snapshot();
        deathDimension=currentDimension(entry.join().dimension());deathPosition=motion.position();
        var prior=vitals.lastDeathLocation().filter(location->world.realms().stream().anyMatch(r->r.name().equals(location.dimension())));
        if(prior.isPresent()){
            var location=prior.orElseThrow();var at=location.pos();
            deathDimension=location.dimension();deathPosition=new Vec3(at.x(),at.y(),at.z());
        }
        deathHold=prepareSpawn?reserveDeathSpawn():null;
        savedDeadPending=false;deathSettled=true;deathCheckpointReady=true;stockDirectLethalHit=null;
        liveScalarDeathKeep=null;
        // Already-dead saves neither spawn drops again nor increment death statistics.
        if(prepareSpawn)play.emitPreparedPeer(List.of(vitals.healthPacket()));
    }

    private void settleDeath(boolean prepareSpawn)throws IOException {
        if(deathSettled)return;
        if(sleepingBed!=null)wakeFromSleep();
        if(!canHandleDeath())throw new IOException("unsupported survival death state");
        var motion=entry.motion().snapshot();
        String dimension=currentDimension(entry.join().dimension());
        var items=ticketWorld.liveItems(dimension).orElseThrow(()->new IOException("missing death item owner"));
        var liveKeep=ticketWorld.stockKeepInventory();
        boolean scalarLive=liveKeep.isPresent()&&(stockInventory.scalarClosedInventory()||stockInventory.scalarGuestDeathInventory());
        boolean keep=scalarLive?liveKeep.orElseThrow():prepared.keepInventory();
        var plan=stockInventory.prepareDeath(keep);
        var drops=items.preparePlayerDeathDrops(motion.position(),plan.drops(),unprovedPlayerRandom())
                .orElseThrow(()->new IOException("death items cannot be reserved"));
        LiveItemEntities.BlockDrops guestCursor=null;
        if(plan.guestCursor()!=null){
            var p=motion.position();var body=motion.profile().body();
            var eye=new Vec3(p.x(),p.y()+body.pose().eyeHeight(body.scale()),p.z());
            var toss=LiveItemTransfers.guestDeathCursor(eye,motion.facing().yaw(),motion.facing().pitch(),unprovedPlayerRandom());
            guestCursor=items.prepareMenuDrops(List.of(plan.guestCursor()),toss)
                    .orElseThrow(()->new IOException("guest death cursor cannot be reserved"));
        }
        var experience=items.prepareExperience(motion.position(),vitals.deathExperience(keep));
        TicketedStockLevel.SpawnHold hold=prepareSpawn?reserveDeathSpawn():null;
        try{
            plan.validate();
            drops.commit();
            experience.run();
            if(guestCursor!=null)guestCursor.commit();
            plan.commit(packet->play.emitPreparedPeer(List.of(packet)));
            deathDimension=dimension;deathPosition=motion.position();
            vitals.died(dimension,deathPosition,keep);
            liveScalarDeathKeep=scalarLive?keep:null;
            if(motion.profile().body().alive())entry.motion().die();
            deathSettled=true;deathHold=hold;hold=null;
            ticketWorld.flushItemTransfers(dimension);
            if(prepareSpawn)publishDeathEvent((byte)3);
            stockDirectCombatInterval.tick(playerTicks,false,packet->{if(prepareSpawn)sendPeer(List.of(packet));});
            plan.completeProgress();
            deathCheckpointReady=stockInventory.pendingGuestDeath()==null;
            // This is a newly settled ordinary stock death, not the
            // saved-dead admission branch above. Persist all matching
            // scores before the existing cohort can publish them.
            var direct=stockDirectLethalHit;stockDirectLethalHit=null;
            if(deathScoreBoard!=null){
                var profile=admitted.profile();
                var scores=deathScoreBoard.recordStockDeath(profile.id(),profile.name());
                if(!scores.isEmpty())deathScorePublication.accept(scores);
                // A primary direct lethal hit was already accepted by the
                // existing paired combat owner; only this exact body and still
                // admitted attacker can receive the native player kill criteria.
                if(direct!=null&&direct.victimBody()==vitals.status()&&vitals.health()<=0)
                    direct.attacker().recordStockDirectPlayerKill(deathScoreBoard,profile.id(),profile.name());
            }
        }finally{if(hold!=null)hold.close();}
    }
    /** Native remove_dead's held-body menu removal, before ticket retirement or
     * a successful early respawn. The ordinary death checkpoint is fenced until
     * this exact cursor's physical writer has settled. */
    private void finishGuestDeathMenu()throws IOException {
        var pending=stockInventory.pendingGuestDeath();
        if(pending==null)return;
        finishGuestDeathMenu(pending,entry.motion().snapshot(),play.preparedEntityInLevel(),true,false);
    }
    private void finishGuestDeathMenu(StockPlayInventoryOwner.GuestDeath pending,AuthoritativeMovement.Snapshot motion,
                                      boolean held,boolean notify,boolean allowReturn)throws IOException {
        pending.validate();
        String dimension=currentDimension(entry.join().dimension());
        if(!deathSettled||vitals.health()>0||motion.profile().body().alive()||!held
                ||!Objects.equals(dimension,deathDimension))
            throw new IOException("guest death cursor lost its exact held body");
        if(pending.stack()!=null){
            var items=ticketWorld.liveItems(dimension).orElse(null);
            if(items==null){if(allowReturn)return;throw new IOException("missing guest death item owner");}
            var p=motion.position();var body=motion.profile().body();
            var eye=new Vec3(p.x(),p.y()+body.pose().eyeHeight(body.scale()),p.z());
            var toss=LiveItemTransfers.guestDeathCursor(eye,motion.facing().yaw(),motion.facing().pitch(),unprovedPlayerRandom());
            var drop=items.prepareMenuDrops(List.of(pending.stack()),toss);
            if(drop.isEmpty()){if(allowReturn)return;throw new IOException("guest death cursor cannot be reserved at removal");}
            pending.validate();drop.orElseThrow().commit();
        }
        pending.finish(packet->play.emitPreparedPeer(List.of(packet)),notify);
        ticketWorld.flushItemTransfers(dimension);
        deathCheckpointReady=true;
    }

    private void releaseDeathHold(){if(deathHold!=null){deathHold.close();deathHold=null;}}

    /** Lift a player out of the newly raised top of a tilled block on the world owner. */
    void liftFromBlock(String dimension,calcite.game.BlockPos at) {
        bindOwner();
        if(entry==null||!play.hasActivePreparedPlay()||!currentDimension(entry.join().dimension()).equals(dimension))return;
        var motion=entry.motion();var state=motion.snapshot();var p=state.position();
        if(!state.profile().body().alive()||state.profile().body().noPhysics()||p.y()>=at.y()+1.0
                ||p.y()<at.y()+0.9375-1.0e-7||state.awaitingTeleport())return;
        var slab=new calcite.game.Aabb(at.x(),at.y()+0.9375,at.z(),at.x()+1,at.y()+1,at.z()+1);
        if(!state.box().intersects(slab))return;
        var destination=new Vec3(p.x(),at.y()+1.0,p.z());
        var correction=motion.teleport(destination,state.facing());
        play.emitPreparedPeer(List.of(calcite.game.PlayMotionBinding.encodeTeleport(correction)));
    }
    private void tryTicketRespawn()throws IOException {
        if(deathHold==null)return;
        var spawn=world.worldSpawn();
        var global=deathBed==null?spawn.pos():new PlayJoinPackets.GlobalPos(deathBed.dimension(),deathBed.position());
        var pos=global.pos();
        var target=ticketWorld.level(global.dimension());
        var realm=world.realms().stream().filter(r->r.name().equals(global.dimension())).findFirst()
                .orElseThrow(()->new IOException("missing respawn realm"));
        Vec3 destination;float respawnYaw=spawn.yaw(),respawnPitch=spawn.pitch();
        var collision=ticketCollision(global.dimension(),target);
        var snapshot=entry.motion().snapshot();
        calcite.world.SavedAnchorDismount.Stand anchorStand=null;
        if(deathBed!=null){
            if(pos.y()-2<realm.bounds().minY()||pos.y()+4>=realm.bounds().maxY()){
                fallbackBedRespawn();return;
            }
            for(int x=pos.x()-3;x<=pos.x()+3;x++)for(int z=pos.z()-3;z<=pos.z()+3;z++)
                if(target.block(new calcite.game.BlockPos(x,pos.y(),z)).isEmpty())return;
            var bounds=world.liveBorder(global.dimension()).bounds();
            Optional<calcite.world.SavedBedDismount.Stand> stand;
            try{
                var states=(calcite.world.SavedBedDismount.States)(x,y,z)->target.block(new calcite.game.BlockPos(x,y,z)).orElseThrow();
                var border=new calcite.world.SavedBedDismount.Border(bounds.west(),bounds.north(),bounds.east(),bounds.south());
                if(global.dimension().equals("minecraft:the_nether")){
                    var selected=calcite.world.SavedAnchorDismount.select(states,ticketShapes,border,pos);
                    anchorStand=selected.orElse(null);
                    stand=selected.map(calcite.world.SavedAnchorDismount.Stand::landing);
                }else stand=calcite.world.SavedBedDismount.select(states,ticketShapes,border,pos,deathBed.yaw());
            }catch(IOException unsupported){stand=Optional.empty();}
            if(stand.isEmpty()){fallbackBedRespawn();return;}
            destination=stand.orElseThrow().point();respawnYaw=stand.orElseThrow().yaw();respawnPitch=0;
        }else{
        var surface=target.spawnSurface(pos.x(),pos.z());
        if(surface.isEmpty())return;
        int y=surface.getAsInt();destination=new Vec3(pos.x()+.5,y,pos.z()+.5);
        var standing=calcite.game.PlayerPose.STANDING.box(destination,1).deflate(1.0e-7);
        if(y<=realm.bounds().minY()||y+2>=realm.bounds().maxY()||!blockBorder(global.dimension()).test(
                new calcite.game.BlockPos(pos.x(),y,pos.z()))||!collision.boxFree(snapshot,standing)
                ||collision.boxFree(snapshot,standing.move(0,-1.0e-5,0)))
            throw new IOException("unsafe world respawn surface");
        var below=target.block(new calcite.game.BlockPos(pos.x(),y-1,pos.z()));
        if(below.isEmpty())return;
        String floor=calcite.world.VanillaWorldRegistries.v26_4_1().commandText(below.getAsInt());
        if(floor.contains("water")||floor.contains("lava")||floor.contains("magma_block")||floor.contains("cactus")
                ||floor.contains("campfire")||floor.contains("powder_snow")||floor.contains("fire"))
            throw new IOException("hazardous world respawn surface");
        }
        int type=ticketRegistries.networkId("minecraft:dimension_type",realm.type())
                .orElseThrow(()->new IOException("unregistered respawn dimension"));
        var overworld=world.realms().stream().filter(r->r.name().equals("minecraft:overworld")).findFirst().orElseThrow();
        var last=new PlayJoinPackets.GlobalPos(deathDimension,new calcite.world.BlockPos((int)Math.floor(deathPosition.x()),
                (int)Math.floor(deathPosition.y()),(int)Math.floor(deathPosition.z())));
        var mode=PlayerModes.fromMovement(snapshot.profile().mode());
        var info=new PlayJoinPackets.SpawnInfo(type,global.dimension(),mode,
                changedPreviousMode==null?entry.join().previousMode():changedPreviousMode,overworld.flat(),Optional.of(last),0,realm.seaLevel());
        boolean changeLevel=target!=ticketLevel;
        var blocks=changeLevel?blockInput(global.dimension()):null;
        var digging=blocks==null?null:digInput(global.dimension(),blocks);
        if(changeLevel&&blocks==null&&ticketWorld.liveHooks(deathDimension).isPresent())
            throw new IOException("respawn destination has no live block owner");
        if(anchorStand!=null){
            var hooks=ticketWorld.liveHooks(global.dimension()).orElseThrow(()->new IOException("missing anchor block owner"));
            var at=new calcite.game.BlockPos(pos.x(),pos.y(),pos.z());
            if(hooks.world().state(at).orElse(-1)!=anchorStand.before()
                    ||hooks.world().replace(at,anchorStand.after()).isEmpty())
                throw new IOException("respawn anchor changed before charge consumption");
        }
        // All respawn landing/realm/anchor gates have passed; remove the old
        // held body's guest menu before transferring or reviving its inventory.
        finishGuestDeathMenu();
        int warp=entry.motion().nextTeleportId();
        var packets=new ArrayList<byte[]>();
        packets.add(PlayJoinPackets.writeAbilities(PlayJoinPackets.Abilities.of(mode)));
        packets.add(calcite.wire.PlayRespawnPackets.writeRespawn(calcite.wire.PlayRespawnPackets.Respawn.afterDeath(info)));
        packets.add(PlayJoinBootstrap.writePosition(new PlayJoinBootstrap.PlayerPosition(warp,destination.x(),destination.y(),
                destination.z(),0,0,0,respawnYaw,respawnPitch,0)));
        packets.add(PlayLevelInfoPackets.writeSpawn(spawn));
        packets.add(PlayWorldPackets.writeChunkCenter(new PlayWorldPackets.ChunkCenter((int)Math.floor(destination.x())>>4,(int)Math.floor(destination.z())>>4)));
        BoundedPlayTranscript.RespawnCommit commit=null;
        if(liveScalarDeathKeep!=null){
            var keepNow=ticketWorld.stockKeepInventory();
            // The established current-rule scope must still be provable at
            // respawn. Do not discard newly unsupported/nested old stock.
            boolean scalar=keepNow.isPresent()&&stockInventory.scalarClosedInventory();
            boolean keeps=scalar?keepNow.orElseThrow():liveScalarDeathKeep;
            if(scalar)commit=out->{
                if(!keeps&&!stockInventory.discardProvenScalarRespawnInventory())
                    throw new IOException("scalar respawn inventory changed");
                vitals.reviveStockScalar(keeps);
                out.add(vitals.experiencePacket());out.add(vitals.healthPacket());out.add(stockInventory.contentPacket());
            };
            else vitals.revive(keeps);
        }else vitals.revive(prepared.keepInventory());
        if(commit==null){
            packets.add(vitals.experiencePacket());packets.add(vitals.healthPacket());packets.add(stockInventory.contentPacket());
        }
        if(stockPlayerRandom!=null){
            var afterInventory=commit;
            commit=out->{
                var seed=ticketWorld.stockPlayerRespawnSeed();
                if(seed.isPresent())stockPlayerRandom.replace(StockPlayerRandom.construct(seed.getAsLong()).state());
                else stockPlayerRandom.retire(); // never continue the dead player's old cursor
                if(afterInventory!=null)afterInventory.finish(out);
            };
        }
        String from=currentDimension(entry.join().dimension());
        if(!play.respawnTicketed(target,collision,global.dimension(),destination,
                new AuthoritativeMovement.Angles(respawnYaw,respawnPitch),packets,commit))
            throw new IOException("respawn owner unavailable");
        orbBody=BODY_IDS.incrementAndGet();
        ticketLevel=target;
        if(changeLevel&&blocks!=null)play.replaceTicketedBlocks(blocks,digging);
        releaseDeathHold();deathBed=null;deathSettled=false;deathCheckpointReady=false;respawnRequested=false;stockDirectLethalHit=null;
        liveScalarDeathKeep=null;
        if(itemTracker!=null)itemTracker.reset();
        if(fixedFrameTracker!=null)fixedFrameTracker.reset();
        if(orbTracker!=null)orbTracker.reset();
        if(fireworkTracker!=null)fireworkTracker.reset();
        if(snowballTracker!=null)snowballTracker.reset();
        if(arrowTracker!=null)arrowTracker.reset();
        if(blazeFireballTracker!=null)blazeFireballTracker.reset();
        if(residentMobTracker!=null)residentMobTracker.reset();
        if(mapCarrier!=null){mapCarrier.close();mapCarrier=null;}
        if(stockInventory!=null)registerMapCarrier();
        experiencePickupDelay=0;playerTicks=0;lastLevelUp=0;
        publishedRealmChange(from);
    }

    private void fallbackBedRespawn()throws IOException {
        releaseDeathHold();deathBed=null;vitals.setRespawn(null);
        var spawn=world.worldSpawn().pos();var p=spawn.pos();
        deathHold=ticketWorld.level(spawn.dimension()).holdSpawn(new calcite.world.ChunkPos(p.x()>>4,p.z()>>4));
        play.emitPreparedPeer(List.of(PlayLevelInfoPackets.writeGameEvent(new PlayLevelInfoPackets.GameEvent(0,0))));
    }

    private LiveItemTransfers itemTransfers(){
        if(ticketWorld==null||entry==null)return null;
        var motion=entry.motion().snapshot();
        if(!motion.loaded()||motion.awaitingTeleport()||!motion.profile().body().alive())return null;
        try{
            var items=ticketWorld.liveItems(currentDimension(entry.join().dimension())).orElse(null);
            if(items==null)return null;
            return new LiveItemTransfers(items,peerId(),()->{
                var m=entry.motion().snapshot();var p=m.position();var body=m.profile().body();
                var eye=new Vec3(p.x(),p.y()+body.pose().eyeHeight(body.scale()),p.z());
                return LiveItemTransfers.forward(eye,m.facing().yaw(),m.facing().pitch(),unprovedPlayerRandom());
            });
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    private LiveBlockUseIngress blockInput(String dimension)throws IOException {
        if(ticketWorld==null||stockInventory==null||entry==null)return null;
        var hooks=ticketWorld.liveHooks(dimension).orElse(null);
        if(hooks==null)return null;
        var realm=world.realms().stream().filter(r->r.name().equals(dimension)).findFirst()
                .orElseThrow(()->new IOException("unknown block dimension"));
        var use=new LiveBlockUseIngress(hooks.world(),hooks.blocks(),stockInventory,entry.motion()::snapshot,
                ()->entry.motion().snapshot().profile().body().pose()==calcite.game.PlayerPose.CROUCHING,
                realm.bounds().minY(),realm.bounds().maxY(),blockBorder(dimension),p->false,clearOfPlayers,hand->{},
                ticketWorld.liveItems(dimension).orElse(null),dimension.equals("minecraft:the_nether"),ticketShapes,peerId());
        use.withPlayerEntity(entry.join().entityId());
        use.withStations(hooks.stations());
        if(!world.dataPacks().hasWorldChanges()&&realm.type().equals(dimension)&&
                realm.ceiling()==dimension.equals("minecraft:the_nether")&&
                (dimension.equals("minecraft:overworld")||dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end")))
            use.withMapBannerUse(world.stockMapScaling(),dimension,ticketWorld::authoritativeGameTime);
        var mapSoundSeeds=hooks.stockLevelSoundSeeds();
        var snowballRandom=ticketWorld.commandLootRandom(dimension).orElse(null);
        if(mapSoundSeeds!=null&&punch!=null&&peerStockSnowball!=null&&snowballRandom!=null&&
                world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges())
            use.withStockSnowballLaunch(snowballRandom,mapSoundSeeds,()->{
                        var online=new java.util.HashSet<>(arrowOwners.keySet());online.add(peerId());return java.util.Set.copyOf(online);
                    },body->{if(peerSound!=null)peerState().ifPresent(state->peerSound.accept(state,body));},
                    (shot,send)->peerState().ifPresent(state->{
                        // Same current user's output buffer: sound, then
                        // projectile pairing, then the inventory receipt.
                        pairStockSnowballPackets(state,shot).forEach(send);
                        peerStockSnowball.accept(state,shot);
                    }),
                    hand->punch.feed(hand,false,entry.motion().snapshot().profile().body().alive(),ignored->{}));
        if(mapSoundSeeds!=null&&punch!=null&&peerStockRocket!=null&&
                world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges())
            use.withStockGroundRocket(()->{
                        var online=new java.util.HashSet<>(arrowOwners.keySet());online.add(peerId());return java.util.Set.copyOf(online);
                    },(shot,send)->peerState().ifPresent(state->{
                        pairStockRocketPackets(state,shot).forEach(send);peerStockRocket.accept(state,shot);
                    }),hand->punch.feed(hand,false,entry.motion().snapshot().profile().body().alive(),ignored->{}));
        if(punch!=null&&world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges()
                &&realm.type().equals(dimension)&&realm.ceiling()==dimension.equals("minecraft:the_nether")
                &&(dimension.equals("minecraft:overworld")||dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end")))
            use.withStockBoneMeal(origin->hooks.postStockTimedUse(peerId(),origin,false,play.residentShift()),
                    (hand,send)->punch.feed(hand,true,entry.motion().snapshot().profile().body().alive(),send));
        if(mapSoundSeeds!=null&&punch!=null&&consumePublications!=null&&
                world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges()){
            var bucketRandom=ticketWorld.commandLootRandom(dimension).orElse(null);
            if(bucketRandom!=null)use.withStockBucket(bucketRandom,consumePublications,dimension,
                    (at,pickup,state)->hooks.postStockBucketFluid(at,pickup,state,peerId()),
                    hand->punch.feed(hand,false,entry.motion().snapshot().profile().body().alive(),ignored->{}));
        }
        if(mapSoundSeeds!=null&&punch!=null)use.withEmptyMapUse(world.stockMapScaling(),dimension,mapSoundSeeds,
                body->{if(peerSound!=null)peerState().ifPresent(state->peerSound.accept(state,body));},
                hand->punch.feed(hand,false,entry.motion().snapshot().profile().body().alive(),ignored->{}));
        use.onPlaced((at,state)->{
            if(advancementLedger==null)return;
            // Neighbor-dependent stock advancements have a reference only for the
            // verified ordinary vanilla realm, never a selected custom predicate.
            if(world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges()&&
                    realm.type().equals(dimension)&&realm.ceiling()==dimension.equals("minecraft:the_nether")&&
                    (dimension.equals("minecraft:overworld")||dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end")))
                applyAdvancementRewards(advancementLedger.placedAt(at,state,hooks.world(),advancementTime));
            else applyAdvancementRewards(advancementLedger.placed(state,advancementTime));
        });
        if(blockPlacement!=null)use.withPlacement(blockPlacement);
        if(committedPlacement!=null&&finalized.get()!=null&&world.dataPacks().enabled().equals(List.of("vanilla"))
                &&!world.dataPacks().hasWorldChanges()&&realm.type().equals(dimension)
                &&realm.ceiling()==dimension.equals("minecraft:the_nether")
                &&(dimension.equals("minecraft:overworld")||dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end")))
            use.withCommittedPlacement(listensCommittedPlacement,committedPlacement);
        if(vitals!=null)use.withCakeVitals(()->vitals);
        ticketWorld.blockLoot().ifPresent(loot->use.withCakeLoot(loot,()->ticketWorld.stockGameRules().flag("block_drops")));
        if(finalized.get()!=null&&replayTape==null&&world.dataPacks().enabled().equals(List.of("vanilla"))&&!world.dataPacks().hasWorldChanges()&&
                realm.type().equals(dimension)&&realm.ceiling()==dimension.equals("minecraft:the_nether")&&
                (dimension.equals("minecraft:overworld")||dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end"))&&
                ticketWorld.advancements().filter(StockAdvancementCatalog::quietSeededStockChests).isPresent())
            ticketWorld.blockLoot().ifPresent(use::withStockPendingChestLoot);
        use.withBedUse(click->useBed(dimension,hooks,click.hit().pos()));
        use.withAnchorUse(click->useAnchor(dimension,hooks,click));
        return use;
    }

    private boolean useAnchor(String dimension,LiveSimulationHooks hooks,
                              calcite.game.PlayerBlockUse.Interaction<calcite.wire.ScalarItemStacks.Stack> click) {
        if(!dimension.equals("minecraft:the_nether")||entry==null||vitals==null)return false;
        var charges=PlayerAnchorUse.charges(click.state());
        if(charges.isEmpty())return false;
        var state=entry.motion().snapshot();
        if(state.awaitingTeleport()||!state.profile().body().alive())return true;
        var at=click.hit().pos();
        if(click.held()!=null&&calcite.world.StockItemData.name(click.held().item()).equals("minecraft:glowstone")&&charges.getAsInt()<4){
            try{
                if(hooks.world().replace(at,PlayerAnchorUse.withCharges(charges.getAsInt()+1)).isEmpty())return true;
            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            if(state.profile().mode()!=AuthoritativeMovement.Mode.CREATIVE){
                if(!stockInventory.consumeHeld(click.held()))throw new IllegalStateException("anchor charge stock changed");
                play.emitPreparedPeer(List.of(stockInventory.contentPacket()));
            }
            return true;
        }
        if(charges.getAsInt()>0){
            float yaw=state.facing().yaw()%360;if(yaw>180)yaw-=360;if(yaw< -180)yaw+=360;
            var point=new PlayerBedSpawn(dimension,new calcite.world.BlockPos(at.x(),at.y(),at.z()),yaw,0,false);
            if(vitals.setRespawn(point))try{bedMessage("block.minecraft.set_spawn");}
            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        return true;
    }

    private void bedMessage(String key)throws IOException {
        play.emitPreparedPeer(List.of(new calcite.wire.PlayChatPresentation.SystemMessage(
                new calcite.wire.TranslatableText(key).toNbt(),false).encode()));
    }

    private boolean useBed(String dimension,LiveSimulationHooks hooks,calcite.game.BlockPos clicked){
        var found=PlayerBedUse.resolve(hooks.world(),clicked);
        if(found.isEmpty()||!dimension.equals("minecraft:overworld")||entry==null||vitals==null)return false;
        var bed=found.orElseThrow();var motion=entry.motion();var state=motion.snapshot();
        if(sleepingBed!=null||state.awaitingTeleport()||!state.profile().body().alive())return true;
        var p=state.position();var head=bed.head();
        try{
            if(Math.abs(p.x()-head.x())>3||Math.abs(p.y()-head.y())>2||Math.abs(p.z()-head.z())>3){
                bedMessage("block.minecraft.bed.too_far_away");return true;
            }
            if(bed.occupied()){bedMessage("block.minecraft.bed.occupied");return true;}
            float yaw=state.facing().yaw()%360;if(yaw>180)yaw-=360;if(yaw< -180)yaw+=360;
            var point=new PlayerBedSpawn(dimension,new calcite.world.BlockPos(head.x(),head.y(),head.z()),yaw,0,false);
            if(vitals.setRespawn(point))bedMessage("block.minecraft.set_spawn");
            long time=ticketWorld.commandClock(dimension,"minecraft:overworld",false).map(c->c.totalTicks()).orElse(0L);
            int day=(int)Math.floorMod(time,24000L);
            if(day<12542||day>23460){bedMessage("block.minecraft.bed.no_sleep");return true;}
            var items=ticketWorld.liveItems(dimension).orElse(null);
            if(items!=null&&items.bedBlocked(head,state.profile().mode())){
                bedMessage("block.minecraft.bed.not_safe");return true;
            }
            if(hooks.world().replace(bed.head(),PlayerBedUse.occupied(bed.headState(),true)).isEmpty())return true;
            hooks.world().replace(bed.foot(),PlayerBedUse.occupied(bed.footState(),true));
            sleepingBed=new SleepingBed(dimension,bed,hooks.world(),p);sleepTicks=0;
            if(advancementLedger!=null)applyAdvancementRewards(advancementLedger.slept(advancementTime));
            var profile=state.profile();var b=profile.body();
            motion.profile(new AuthoritativeMovement.Profile(profile.mode(),profile.abilities(),
                    new AuthoritativeMovement.Posture(false,false,false,true,false),
                    new AuthoritativeMovement.Body(calcite.game.PlayerPose.SLEEPING,b.scale(),b.stepHeight(),b.noPhysics(),
                            false,false,b.levitation(),0,b.gravity(),true)));
            var correction=motion.teleport(new Vec3(head.x()+.5,head.y()+.5625,head.z()+.5),state.facing());
            play.emitPreparedPeer(List.of(calcite.game.PlayMotionBinding.encodeTeleport(correction)));
            publishBedPose(head);return true;
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    private void publishBedPose(calcite.game.BlockPos head)throws IOException {
        var position=head==null?Optional.<calcite.world.BlockPos>empty():Optional.of(new calcite.world.BlockPos(head.x(),head.y(),head.z()));
        var pose=entry.motion().snapshot().profile().body().pose();
        byte[] packet=calcite.wire.PlayEntityMetadata.write(new calcite.wire.PlayEntityMetadata.Update(entry.join().entityId(),List.of(
                new calcite.wire.PlayEntityMetadata.Field(6,new calcite.wire.PlayEntityMetadata.IntegerField(20,pose.wireId())),
                new calcite.wire.PlayEntityMetadata.Field(14,new calcite.wire.PlayEntityMetadata.OptionalPosition(position)))));
        play.emitPreparedPeer(List.of(packet));publishTracked(packet);
    }

    boolean sleeping(){bindOwner();return sleepingBed!=null;}
    int sleepTicks(){bindOwner();return sleepTicks;}
    void wakeFromSleep()throws IOException {
        if(sleepingBed==null)return;
        var bed=sleepingBed;sleepingBed=null;sleepTicks=0;
        var resolved=PlayerBedUse.resolve(bed.world(),bed.bed().head());
        if(resolved.isPresent()){
            var current=resolved.orElseThrow();
            bed.world().replace(current.head(),PlayerBedUse.occupied(current.headState(),false));
            bed.world().replace(current.foot(),PlayerBedUse.occupied(current.footState(),false));
        }
        var motion=entry.motion();var state=motion.snapshot();var profile=state.profile();var b=profile.body();
        motion.profile(new AuthoritativeMovement.Profile(profile.mode(),profile.abilities(),AuthoritativeMovement.Posture.ON_FOOT,
                new AuthoritativeMovement.Body(calcite.game.PlayerPose.STANDING,b.scale(),b.stepHeight(),b.noPhysics(),
                        false,false,b.levitation(),0,b.gravity(),b.alive())));
        var correction=motion.teleport(bed.previous(),state.facing());
        play.emitPreparedPeer(List.of(calcite.game.PlayMotionBinding.encodeTeleport(correction)));
        publishBedPose(null);
    }

    private Predicate<calcite.game.BlockPos> blockBorder(String dimension) {
        var border=world.liveBorder(dimension);
        return p->border.distance(p.x(),p.z())>=0 &&
                p.x()<border.bounds().east() && p.z()<border.bounds().south();
    }

    private LiveDiggingIngress digInput(String dimension,LiveBlockUseIngress use)throws IOException {
        var hooks=ticketWorld.liveHooks(dimension).orElseThrow(()->new IOException("missing live block owner"));
        var realm=world.realms().stream().filter(r->r.name().equals(dimension)).findFirst().orElseThrow();
        boolean savedDrops=prepared.blockDrops();
        var digging=new LiveDiggingIngress(hooks.world(),stockInventory,use,entry.motion()::snapshot,blockBorder(dimension),
                entry.join().entityId(),realm.bounds().maxY(),
                ticketWorld.miningTools().orElseThrow(()->new IOException("missing stock mining tools")),
                ticketWorld.blockLoot().orElseThrow(()->new IOException("missing stock block loot")),
                ticketWorld.liveItems(dimension).orElse(null),vitals,()->ticketWorld.stockBlockDrops(savedDrops));
        if(blockBreak!=null)digging.withBreak(blockBreak);
        return digging;
    }

    /** Bind on the storage lane before publishing the verified owner. The level is used only on the tick owner. */
    void withTicketedWorld(PreparedCohortService.TicketedWorld world,PinnedVanillaRegistrySnapshot registry)throws IOException {
        if (peerUsed.get() || ticketWorld != null) throw new IllegalStateException("ticket world already bound");
        ticketShapes=MovementShapeCatalog.builtin();
        ticketRegistries=Objects.requireNonNull(registry);
        stockLavaVerified=StockPlayerLavaTravel.verifiedFireTag(registry)
                &&world.advancements().map(StockAdvancementCatalog::quietStockLavaEntry).orElse(true);
        if(stockLavaVerified&&world.advancements().map(StockAdvancementCatalog::quietStockFireHurt).orElse(true))
            stockFireDamageFacts=StockPlayerFireDamage.verify(registry);
        residentMasks=ResidentHostileSight.Masks.read(registry);
        ticketWorld = Objects.requireNonNull(world);
    }

    private final PlayerPortalTravel portalTravel=new PlayerPortalTravel();

    Optional<PreparedCohortService.Transfer> pollPortalTransfer(java.util.concurrent.Executor storage)throws IOException {
        bindOwner();
        if(ticketWorld==null||entry==null||!play.hasActivePreparedPlay())return Optional.empty();
        return portalTravel.poll(peerId(),currentDimension(entry.join().dimension()),entry.motion().snapshot(),
                ticketWorld,world.worldSpawn(),world,storage);
    }

    void portalTransferFinished(PreparedCohortService.Transfer request,boolean moved) {
        portalTravel.finished(request,moved);
    }

    /** Storage-lane preparation. The exact verified profile is retained by the landing. */
    SavedWorldStart.Landing prepareTicketedLanding(PreparedCohortService.Transfer request)throws IOException {
        if(ticketWorld==null)throw new IOException("transfer requires a ticketed world");
        var precise=portalTravel.arrival(request);
        return precise.isPresent()?world.prepareLanding(admitted,request.dimension(),precise.orElseThrow()):
                world.prepareLanding(admitted,request.dimension(),request.feet());
    }

    /** Apply a prepared landing only on the tick owner. */
    boolean transferTicketed(PreparedCohortService.Transfer request,SavedWorldStart.Landing landing,List<Integer> tracked)
            throws IOException {
        bindOwner();
        if(ticketWorld==null||ticketBootstrap==null||entry==null||!peerId().equals(request.player()))return false;
        var source=play.currentSavedRealm().orElse(null);
        if(source==null||source.dimension().equals(request.dimension())||!landing.dimension().equals(request.dimension()))return false;
        var target=ticketWorld.level(request.dimension());
        var targetBlocks=blockInput(request.dimension());
        var targetDig=targetBlocks==null?null:digInput(request.dimension(),targetBlocks);
        if(targetBlocks==null&&ticketWorld.liveHooks(source.dimension()).isPresent())return false;
        var prefix=ticketBootstrap.prefix();var spawn=prefix.login().spawn();
        var actor=new PlayDimensionTransition.Player(source.entity(),spawn.mode(),spawn.previousMode(),spawn.lastDeath(),
                spawn.portalCooldown(),Byte.toUnsignedInt(ticketBootstrap.permissions().event())-24,prefix.abilities(),
                stockInventory == null ? prefix.heldSlot() : stockInventory.selected());
        var time=ticketWorld.time(ticketRegistries,request.dimension(),world.time(ticketRegistries));
        var ticking=entry.tail().ticking();
        var rain=request.rain().or(()->ticketWorld.weatherLevels(request.dimension())
                .filter(calcite.world.PreparedOverworldEnvironment.Levels::raining)
                .map(levels->new PlayDimensionTransition.Rain(levels.rainLevel(),levels.thunderLevel())));
        var level=new PlayDimensionTransition.Level(world.border(request.dimension()),time,world.worldSpawn(),rain,ticking,entry.tail().steps());
        var active=vitals==null?List.<PlayDimensionTransition.ActiveEffect>of():vitals.effects().transferEffects();
        var view=new PlayDimensionTransition.View(ticketBootstrap.commands(),tracked,level,entry.tail().inventory(),active,List.of());
        var transfer=new PlaySavedRealmTransfer(ticketRegistries,landing,actor,view,request.facing(),VIEW_RADIUS,source,
                null,ticketWorld.difficulty(request.dimension()).orElse(null));
        boolean moved=play.transferTicketedRealm(transfer,target,ticketCollision(request.dimension(),target));
        if(moved){ticketLevel=target;if(itemTracker!=null)itemTracker.reset();if(fixedFrameTracker!=null)fixedFrameTracker.reset();if(orbTracker!=null)orbTracker.reset();if(fireworkTracker!=null)fireworkTracker.reset();if(snowballTracker!=null)snowballTracker.reset();if(arrowTracker!=null)arrowTracker.reset();if(blazeFireballTracker!=null)blazeFireballTracker.reset();if(residentMobTracker!=null)residentMobTracker.reset();
            if(advancementLedger!=null)applyAdvancementRewards(advancementLedger.dimension(source.dimension(),request.dimension(),advancementTime));
            if(targetBlocks!=null)play.replaceTicketedBlocks(targetBlocks,targetDig);}
        return moved;
    }

    private AuthoritativeMovement.World ticketCollision(String dimension,TicketedStockLevel level) {
        var border=world.liveBorder(dimension);
        boolean overworld=dimension.equals("minecraft:overworld");
        return new MovementCollisionWorld(new LiveMovementGeometry(level::block,ticketShapes,border::bounds,
                overworld?-64:0,overworld?320:256)){
            @Override public void teleported(AuthoritativeMovement.Snapshot player,Vec3 previous,AuthoritativeMovement.Teleport correction){
                if(vitals!=null&&play.hasActivePreparedPlay()&&(!player.position().equals(previous)||player.profile().posture().changingDimension()))
                    vitals.environmentTeleport();
                if(!player.loaded()||player.profile().posture().changingDimension()||entry==null||stockInventory==null
                        ||!play.hasActivePreparedPlay()||!dimension.equals(currentDimension(entry.join().dimension())))return;
                try{ticketWorld.liveItems(dimension).ifPresent(items->followResidents(items,player));}
                catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            }
            @Override public void playerMoved(AuthoritativeMovement.Snapshot player,Vec3 previous,boolean ground,boolean accepted,boolean movedUp){
                if(!accepted||vitals==null||entry==null||stockInventory==null||!play.hasActivePreparedPlay()
                        ||!dimension.equals(currentDimension(entry.join().dimension())))return;
                try{
                    var cells=ticketWorld.liveHooks(dimension).map(LiveSimulationHooks::currents).orElse(null);
                    var packets=vitals.environmentMove(entry.join().entityId(),player,previous,level,cells,stockInventory);
                    if(!packets.isEmpty())play.emitPreparedPeer(packets);
                }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            }
        };
    }

    static MovementCollisionWorld residentMovement(MovementCollisionWorld.Geometry geometry,
            java.util.function.Consumer<AuthoritativeMovement.Snapshot> publish){
        return new MovementCollisionWorld(geometry){
            @Override public void teleported(AuthoritativeMovement.Snapshot player,Vec3 previous,AuthoritativeMovement.Teleport correction){
                if(player.loaded()&&!player.profile().posture().changingDimension())publish.accept(player);
            }
        };
    }

    private void followResidents(LiveItemEntities items,AuthoritativeMovement.Snapshot motion){
        var equipment=stockInventory.equipment();
        var offhand=equipment.get(calcite.game.PlayerInventory.Equipment.OFFHAND);
        var mainhand=equipment.get(calcite.game.PlayerInventory.Equipment.MAINHAND);
        var sight=ResidentHostileSight.worn(play.residentShift(),
                vitals!=null&&vitals.effects().chain().has(calcite.game.MobEffects.Kind.INVISIBILITY),equipment,residentMasks);
        items.followSnowballs(peerId(),entry.join().entityId(),motion,
                mainhand==null?-1:mainhand.item(),offhand==null?-1:offhand.item(),sight,stockInventory::held,admitted.profile().name(),
                play.preparedEntityInLevel());
    }

    int peerEntityId(){return entry==null?-1:entry.join().entityId();}
    UUID peerId(){return admitted.profile().id();}
    calcite.wire.WireServer.PlayerSample statusSample(){
        return clientAppearance.allowsListing()?new calcite.wire.WireServer.PlayerSample(peerId(),admitted.profile().name())
                :calcite.wire.StockStatusRoster.ANONYMOUS;
    }

    /** Final Play options are recorded as data only, after the live verified handoff. */
    Optional<Result> replayAdmission(){
        return Optional.ofNullable(finalized.get()).map(VerifiedJoin::result);
    }
    Result replayInitialAdmission(){return admitted;}

    /** Replay data never creates a VerifiedPreparation or enters the network login path. */
    void startRecordedReplay(ReplayInputTape tape,long connection){
        if(tape.mode()!=ReplayInputTape.Mode.REPLAY||peerUsed.get()||replayTape!=null)
            throw new IllegalStateException("invalid recorded replay binding");
        replayTape=tape;replayConnection=connection;
        withCohortReplay(tape,connection);
        if(!peerUsed.compareAndSet(false,true))throw new IllegalStateException("recorded peer already used");
    }
    private boolean recordedFinalSeen;
    void recordedFinalOptions(Result result)throws IOException{
        bindOwner();
        if(replayTape==null||recordedFinalSeen||!admitted.profile().equals(result.profile())||
                replayFinal!=null&&!java.util.Arrays.equals(ReplayAdmission.encode(replayFinal),ReplayAdmission.encode(result)))
            throw new IOException("recorded final options do not match the initial profile");
        recordedFinalSeen=true;replayFinal=result;
    }
    /** Advance the recorded spawn and Play on the same owner thread as the private world. */
    void recordedTick(long now)throws IOException{
        bindOwner();
        if(replayTape==null)throw new IllegalStateException("recorded replay not bound");
        if(!replayStarted&&replayTape.stockAuditReplay()){
            if(replayPlacement==null){
                if(peekStockPlay(StockPlayReceipt.Kind.BEGIN).isEmpty())return;
                stockPlay(StockPlayReceipt.Kind.BEGIN,new byte[0]);
                replayPlacement=prepared.begin(admitted,replayTape::randomLong);
            }
            if(peekStockPlay(StockPlayReceipt.Kind.POLL).isEmpty())return;
            stockPlay(StockPlayReceipt.Kind.POLL,new byte[0]);
            var state=replayPlacement.tick();
            stockPlay(StockPlayReceipt.Kind.POLLED,new byte[]{(byte)state.ordinal()});
            var commit=peekStockPlay(StockPlayReceipt.Kind.COMMIT);
            if(commit.isEmpty())return;
            if(state!=PlayerPlacement.State.READY)throw new IOException("recorded spawn commit not ready");
            var actual=commit.orElseThrow().admission();
            if(!admitted.profile().equals(actual.profile())||replayFinal!=null&&
                    !java.util.Arrays.equals(ReplayAdmission.encode(replayFinal),ReplayAdmission.encode(actual)))
                throw new IOException("recorded placement admission changed");
            replayFinal=actual;
            var joined=replayPlacement.commit(replayEntityIds,OptionalInt.empty(),now);
            stockPlay(StockPlayReceipt.Kind.COMMIT,StockPlayReceipt.commit(actual,joined));
            bindPlacement(actual,joined,replayPackets);startRecordedPlay();
        }
        if(!replayStarted){
            if(replayPlacement==null)replayPlacement=prepared.begin(admitted,replayTape::randomLong);
            var state=replayPlacement.tick();
            if(replayFinal==null)return;
            if(state!=PlayerPlacement.State.READY)throw new IOException("recorded spawn is not ready");
            var joined=replayPlacement.commit(replayEntityIds,OptionalInt.empty(),now);
            bindPlacement(replayFinal,joined,replayPackets);
            startRecordedPlay();
        }
        tick(now);
    }
    private void startRecordedPlay(){
        play.startReplay(replayFinal,()->{
            try{return replayTape.peekPlayPacket(replayConnection);}
            catch(ProtocolException failure){throw new IllegalStateException("invalid recorded Play packet",failure);}
        });
        replayStarted=true;
    }

    boolean insertCommandLoot(Stack stack)throws IOException {
        bindOwner();
        if(stockInventory==null)return false;
        var packets=new ArrayList<byte[]>();
        boolean accepted=stockInventory.insertLootStack(stack,packets::add);
        if(!packets.isEmpty())sendPeer(packets);
        return accepted;
    }

    int replaceCommandLoot(int start,int count,List<Stack> drops)throws IOException {
        return replaceCommandLootReceipt(start,count,drops).hits();
    }
    PreparedCohortService.LootPlacement replaceCommandLootReceipt(int start,int count,List<Stack> drops)throws IOException {
        bindOwner();
        if(stockInventory==null)return new PreparedCohortService.LootPlacement(0,-1);
        var packets=new ArrayList<byte[]>();
        var receipt=stockInventory.replaceLootSlots(start,count,drops,packets::add);
        if(!packets.isEmpty())sendPeer(packets);
        return receipt;
    }

    Optional<List<Stack>> commandItems(int[] slots) {
        bindOwner();
        return stockInventory==null?Optional.empty():stockInventory.queryCommandSlots(slots);
    }

    int clearCommandItems(java.util.function.Predicate<Stack> predicate,int most)throws IOException {
        bindOwner();
        if(stockInventory==null)return -1;
        var packets=new ArrayList<byte[]>();
        int count=stockInventory.clearCommandItems(predicate,most,packets::add);
        if(!packets.isEmpty())sendPeer(packets);
        return count;
    }

    Optional<calcite.game.PlayerInventory.PickedStack<Stack>> readCommandCopy(int slot){
        bindOwner();
        return stockInventory==null?Optional.empty():stockInventory.readCommandCopy(slot);
    }
    boolean replaceCommandCopy(int slot,calcite.game.PlayerInventory.PickedStack<Stack> copy)throws IOException {
        bindOwner();
        if(stockInventory==null)return false;
        var packets=new ArrayList<byte[]>();
        if(!stockInventory.replaceCommandCopy(slot,copy,packets::add))return false;
        if(!packets.isEmpty())sendPeer(packets);
        return true;
    }

    boolean modifyCommandItem(int slot,java.util.function.UnaryOperator<Stack> modifier)throws IOException {
        bindOwner();
        if(stockInventory==null)return false;
        var packets=new ArrayList<byte[]>();
        if(!stockInventory.modifyCommandSlot(slot,modifier,packets::add))return false;
        if(!packets.isEmpty())sendPeer(packets);
        return true;
    }

    int replaceCommandCopies(int[] slots,List<calcite.game.PlayerInventory.PickedStack<Stack>> copies)throws IOException {
        bindOwner();
        if(stockInventory==null)return 0;
        var packets=new ArrayList<byte[]>();
        int count=stockInventory.replaceCommandCopies(slots,copies,packets::add);
        if(!packets.isEmpty())sendPeer(packets);
        return count;
    }
    int modifyCommandItems(int[] slots,java.util.function.UnaryOperator<Stack> modifier)throws IOException {
        bindOwner();
        if(stockInventory==null)return 0;
        var packets=new ArrayList<byte[]>();
        int count=stockInventory.modifyCommandSlots(slots,modifier,packets::add);
        if(!packets.isEmpty())sendPeer(packets);
        return count;
    }

    Optional<Stack> commandHand(boolean offhand) {
        bindOwner();
        if(stockInventory==null)return Optional.empty();
        return Optional.ofNullable(offhand?stockInventory.equipment().get(calcite.game.PlayerInventory.Equipment.OFFHAND):stockInventory.held());
    }

    int editCommandRecipes(boolean give,String key)throws IOException {
        bindOwner();
        var result=savedRecipeBook!=null?savedRecipeBook.edit(give,key,this::recipeUnlocked):
                entry.freshBook()!=null?entry.freshBook().edit(give,key,this::recipeUnlocked):null;
        if(result==null)return -1;
        if(!result.packets().isEmpty())sendPeer(result.packets());
        return result.changed();
    }

    @FunctionalInterface interface GiveWork { void commit()throws IOException; }
    Optional<GiveWork> prepareCommandGive(Stack item,int count)throws IOException {
        bindOwner();
        if(entry==null||stockInventory==null||ticketWorld==null||!play.hasActivePreparedPlay())return Optional.empty();
        var motion=entry.motion().snapshot();
        if(!motion.loaded()||motion.awaitingTeleport()||!motion.profile().body().alive())return Optional.empty();
        var inventory=stockInventory.prepareGive(item,count);
        LiveItemEntities.BlockDrops drops=null;
        if(!inventory.overflow().isEmpty()) {
            var items=ticketWorld.liveItems(currentDimension(entry.join().dimension())).orElse(null);
            if(items==null)return Optional.empty();
            var p=motion.position();
            drops=items.prepareGiveDrops(peerId(),new Vec3(p.x(),p.y()+1.3,p.z()),inventory.overflow(),
                    unprovedPlayerRandom()).orElse(null);
            if(drops==null)return Optional.empty();
        }
        var reserved=drops;
        return Optional.of(()->{
            bindOwner();inventory.commit();
            if(reserved!=null)reserved.commit();
            var packets=new ArrayList<byte[]>();
            stockInventory.broadcastCommandInventory(packets::add);
            if(!packets.isEmpty())sendPeer(packets);
        });
    }

    /** Apply a paired, authorized ordinary attack on the shared world owner. */
    private byte[] peerHurtAnimation;
    Optional<UUID> residentTarget(int entity)throws IOException {return residentTarget(entity,false);}
    private boolean plainStockFarmKiller(){
        if(stockInventory==null||replayRandom!=null||stockViewAudit!=null)return false;
        for(var piece:stockInventory.equipment().values())if(piece!=null)for(var change:piece.patch())
            if(change.component()!=ScalarItemStacks.Component.DAMAGE)return false;
        return StockPlayerMeleeReceipt.supports(stockInventory.held())&&!StockEquipmentSlots.enchanted(stockInventory.held());
    }
    Optional<UUID> residentTarget(int entity,boolean attack)throws IOException {
        bindOwner();
        if(ticketWorld==null||entry==null||residentMobTracker==null||!residentMobTracker.knows(entity))return Optional.empty();
        var items=ticketWorld.liveItems(currentDimension(entry.join().dimension())).orElse(null);
        if(items==null)return Optional.empty();
        items.finishRankedFullRetirement();
        var target=items.mobTarget(entity).orElse(null);
        if(target==null)return Optional.empty();
        var p=entry.motion().snapshot();var body=p.profile().body();var feet=p.position();
        var eyes=new Vec3(feet.x(),feet.y()+body.pose().eyeHeight(body.scale()),feet.z());
        var range=stockInventory==null?new calcite.game.PlayerAttack.Range(0,3,0):
                StockEquipmentSlots.attackRange(stockInventory.equipment(),stockInventory.held(),
                        p.profile().mode()==AuthoritativeMovement.Mode.CREATIVE);
        if(!calcite.game.PlayerAttack.inRange(eyes,target.box(),range))return Optional.empty();
        // The existing, authorized paired interaction/attack may use the
        // entity's body RNG. Retire only its narrow saved-idle receipt;
        // do not relax reach, tracking, target or interaction authority.
        // Keep the already verified private source through this read-only
        // attack lookup only for the bounded ordinary farm terminal owner.
        if(!attack||!plainStockFarmKiller()||!items.stockFarmDeathPotential(target))items.retireSavedResidentAmbient(target);
        return Optional.of(target.uuid());
    }
    void attackResident(int entity)throws IOException {
        bindOwner();
        if(combat==null||stockInventory==null)return;
        var held=stockInventory.held();
        if(!StockEquipmentSlots.simpleAttack(held)||residentTarget(entity,true).isEmpty())return;
        var items=ticketWorld.liveItems(currentDimension(entry.join().dimension())).orElseThrow();
        var target=items.mobTarget(entity).orElseThrow();
        var swing=combat.swingResident(target.box(),LiveCombatEnchantments.meleeBonus(held,target.type())).orElse(null);
        if(swing==null)return;
        var source=entry.motion().snapshot();
        var fighter=new Fighter();
        var receipt=peerResidentStrike==null||replayRandom!=null||swing.sprintKnockback()||
                source.profile().posture().sleeping()||source.profile().posture().riding()||
                StockEquipmentSlots.attribute(stockInventory.equipment(),"minecraft:attack_knockback",0)!=0
                ?null:fighter.nativeMeleeReceipt();
        if(receipt!=null){
            var nativeHit=items.stockPrimaryStrike(target,swing.damage(),source.position(),peerId(),held,plainStockFarmKiller());
            if(nativeHit!=null){
                if(!nativeHit.accepted()){items.retireSavedResidentAmbient(target);receipt.missed();return;}
                var peer=peerState().orElseThrow();
                peerResidentStrike.accept(peer,nativeHit);
                if(nativeHit.afterHealth()<=0){
                    stockInventory.countKilledResident(target.type());
                    if(advancementLedger!=null)applyAdvancementRewards(advancementLedger.killed(target.type(),advancementTime));
                }
                var box=target.box();var middle=new calcite.game.Vec3(target.position().x(),
                        target.position().y()+(box.maxY()-box.minY())*.5,target.position().z());
                receipt.complete(held,swing,target.entity(),middle,target.health()-nativeHit.afterHealth(),
                        ()->sweepAround(box,target.entity(),swing,true));
                return;
            }
        }
        items.retireSavedResidentAmbient(target);
        var hit=items.prepareMobStrike(target,swing.damage(),source.position(),peerId(),held);
        if(hit==null)return;
        hit.run();
        if(advancementLedger!=null&&items.mobTarget(entity).isEmpty())
            applyAdvancementRewards(advancementLedger.killed(target.type(),advancementTime));
        if(isSmash(held))vitals.resetFall();
        int fireAspect=LiveCombatEnchantments.level(held,"fire_aspect");
        if(fireAspect>0)items.igniteMob(target.uuid(),80*fireAspect);
        if(swing.sweep())sweepAround(target.box(),target.entity(),swing);
        finishWeaponHit(held);
    }

    private void sweepAround(calcite.game.Aabb primary,int excluded,calcite.game.PlayerAttack.Swing swing)throws IOException {
        sweepAround(primary,excluded,swing,false);
    }
    private void sweepAround(calcite.game.Aabb primary,int excluded,calcite.game.PlayerAttack.Swing swing,boolean nativeBase)throws IOException {
        var source=entry.motion().snapshot().position();
        var held=stockInventory.held();
        int edge=LiveCombatEnchantments.level(held,"sweeping_edge");
        double ratio=StockEquipmentSlots.attribute(stockInventory.equipment(),"minecraft:sweeping_damage_ratio",0)
                +(edge>0?(double)edge/(edge+1):0);
        float base=nativeBase?1F+(float)ratio*swing.baseDamage():(float)(1+ratio*new Fighter().attackAttributes().damage());
        var items=ticketWorld.liveItems(currentDimension(entry.join().dimension())).orElse(null);
        if(items!=null)for(var other:items.mobTargetsIn(primary.inflate(1,.25,1))) {
            var pos=other.position();
            double dx=source.x()-pos.x(),dy=source.y()-pos.y(),dz=source.z()-pos.z();
            if(other.entity()==excluded||dx*dx+dy*dy+dz*dz>=9)continue;
            float damage=(base+LiveCombatEnchantments.meleeBonus(held,other.type()))*swing.strength();
            var hit=items.prepareMobStrike(other,damage,source,peerId(),held);
            if(hit!=null) {
                hit.run();
                if(nativeBase&&StockPlayerMeleeReceipt.supports(held))
                    items.stockResidentSweepPush(other,entry.motion().snapshot().facing().yaw());
                if(advancementLedger!=null&&items.mobTarget(other.entity()).isEmpty())
                    applyAdvancementRewards(advancementLedger.killed(other.type(),advancementTime));
                int fire=LiveCombatEnchantments.level(held,"fire_aspect");
                if(fire>0)items.igniteMob(other.uuid(),80*fire);
            }
        }
        if(peerSweep!=null) {
            float damage=(base+LiveCombatEnchantments.meleeBonus(held,"minecraft:player"))*swing.strength();
            var state=peerState().orElse(null);
            if(state!=null)peerSweep.sweep(state,primary,excluded,damage);
        }
    }

    private void finishWeaponHit(Stack held)throws ProtocolException {
        if(held==null||!(ScalarItemStacks.builtin().effective(held,ScalarItemStacks.Component.WEAPON)
                instanceof StockItemUseData.Weapon weapon))return;
        stockInventory.countUsed(held.item());
        if(entry.motion().snapshot().profile().mode()==AuthoritativeMovement.Mode.CREATIVE
                ||!stockInventory.wearInHand(0,held,weapon.damage()))return;
        var changes=new ArrayList<byte[]>();
        stockInventory.broadcastCommandInventory(changes::add);
        if(!changes.isEmpty())play.emitPreparedPeer(changes);
    }

    private boolean isSmash(Stack held) {
        return held!=null&&calcite.world.StockItemData.name(held.item()).equals("minecraft:mace")
                &&vitals.fallDistance()>1.5&&!entry.motion().snapshot().profile().body().gliding();
    }

    ResidentInteractionFeedback interactResident(int entity,int hand)throws IOException {
        bindOwner();
        if(stockInventory==null||residentTarget(entity).isEmpty())return null;
        var motion=entry.motion().snapshot();
        if(motion.profile().mode()==AuthoritativeMovement.Mode.SPECTATOR)return null;
        var inv=stockInventory.inventory();
        var off=calcite.game.PlayerInventory.Equipment.OFFHAND;
        var stack=hand==1?inv.worn(off):stockInventory.held();
        if(stack==null)return null;
        var items=ticketWorld.liveItems(currentDimension(entry.join().dimension())).orElseThrow();
        var target=items.mobTarget(entity).orElseThrow();
        boolean creative=motion.profile().mode()==AuthoritativeMovement.Mode.CREATIVE;
        String item=calcite.world.StockItemData.name(stack.item());
        if(item.equals("minecraft:name_tag")){
            if(applyResidentNameTag(items,target,stockInventory,hand,stack,creative)&&!creative){
                var packets=new ArrayList<byte[]>();
                stockInventory.broadcastCommandInventory(packets::add);
                if(!packets.isEmpty())play.emitPreparedPeer(packets);
            }
            return null;
        }
        if(item.equals("minecraft:bucket")&&(target.type().equals("minecraft:cow")
                ||target.type().equals("minecraft:mooshroom"))&&!target.baby()&&target.health()>0)
            return milkResident(items,motion,hand,stack,creative,null);
        if(item.equals("minecraft:bowl")&&target.type().equals("minecraft:mooshroom")&&!target.baby()&&target.health()>0)
            return milkResident(items,motion,hand,stack,creative,target);
        if(target.type().equals("minecraft:mooshroom")){
            var flower=feedResidentMooshroom(items,target,stockInventory,hand,stack,creative,
                    packet->play.emitPreparedPeer(List.of(packet)));
            if(flower!=null)return flower;
        }
        if(target.type().equals("minecraft:mooshroom")&&item.equals("minecraft:shears")){
            var feedback=items.shearMooshroom(target,ticketWorld.blockLoot().orElse(null));
            if(feedback==null)return null;
            if(!creative&&stockInventory.wearInHand(hand,stack,1))feedback=feedback.afterShearWear(stockInventory.contentPacket());
            return feedback;
        }
        if(target.type().equals("minecraft:sheep")&&item.equals("minecraft:shears")){
            var shorn=items.shearSheep(target,ticketWorld.blockLoot().orElse(null));
            if(shorn==null)return null;
            boolean changed=!creative&&stockInventory.wearInHand(hand,stack,1);
            play.emitPreparedPeer(changed?List.of(shorn.packet(),stockInventory.contentPacket()):List.of(shorn.packet()));
            return ResidentInteractionFeedback.legacy(shorn);
        }
        if(item.equals("minecraft:golden_dandelion")){
            var packets=new ArrayList<byte[]>();
            var sound=applyResidentAgeLock(items,target,stockInventory,hand,stack,creative,packets::add);
            if(!packets.isEmpty())play.emitPreparedPeer(packets);
            return ResidentInteractionFeedback.legacy(sound);
        }
        var sound=items.dyeSheep(target,stack);
        if(sound==null){
            var packets=new ArrayList<byte[]>();
            feedResident(items,target,stockInventory,punch,hand,stack,entry.join().player(),creative,
                    motion.profile().body().alive(),packets::add);
            if(!packets.isEmpty())play.emitPreparedPeer(packets);
            return null;
        }
        if(!creative){
            if(hand==1)inv.setWorn(off,stack.count()==1?null:new Stack(stack.item(),stack.count()-1,stack.patch()));
            else if(!stockInventory.consumeHeld(stack))throw new IllegalStateException("held stack changed");
            play.emitPreparedPeer(List.of(stockInventory.contentPacket()));
        }
        return ResidentInteractionFeedback.legacy(sound);
    }

    static ResidentInteractionFeedback feedResidentMooshroom(LiveItemEntities items,LiveResidentMobs.Target target,
            StockPlayInventoryOwner owner,int hand,Stack observed,boolean creative,Consumer<byte[]> output)throws IOException{
        if((hand!=0&&hand!=1)||observed==null)return null;
        var inv=owner.inventory();int slot=hand==1?45:36+owner.selected();
        if(!Objects.equals(inv.menuSlot(slot),observed))return null;
        var flower=items.feedMooshroomFlower(target,observed);
        if(flower.result()==LiveResidentMobs.FlowerFeed.PASS)return null;
        if(flower.result()==LiveResidentMobs.FlowerFeed.FED&&!creative){
            inv.setMenuSlot(slot,observed.count()==1?null:new Stack(observed.item(),observed.count()-1,observed.patch()));
            output.accept(owner.contentPacket());
        }
        return items.finishMooshroomFlower(flower);
    }

    static LiveItemEntities.ResidentSound applyResidentAgeLock(LiveItemEntities items,LiveResidentMobs.Target target,
            StockPlayInventoryOwner owner,int hand,Stack observed,boolean creative,Consumer<byte[]> output)throws IOException {
        if((hand!=0&&hand!=1)||observed==null||observed.item()!=calcite.world.StockItemData.id("minecraft:golden_dandelion"))
            return null;
        var inventory=owner.inventory();
        int slot=hand==1?45:36+owner.selected();
        if(!Objects.equals(inventory.menuSlot(slot),observed))return null;
        var sound=items.useGoldenDandelion(target);
        if(sound==null)return null;
        if(!creative)inventory.setMenuSlot(slot,observed.count()==1?null:
                new Stack(observed.item(),observed.count()-1,observed.patch()));
        output.accept(sound.packet());
        if(!creative)owner.broadcastCommandInventory(output);
        return sound;
    }

    static AnimalGrowth.Feeding feedResident(LiveItemEntities items,LiveResidentMobs.Target target,
            StockPlayInventoryOwner owner,LivePlayerPunch punch,int hand,Stack observed,UUID player,
            boolean creative,boolean alive,Consumer<byte[]> output)throws ProtocolException {
        if((hand!=0&&hand!=1)||observed==null)return AnimalGrowth.Feeding.PASS;
        var inventory=owner.inventory();
        int slot=hand==1?45:36+owner.selected();
        if(!Objects.equals(inventory.menuSlot(slot),observed))return AnimalGrowth.Feeding.PASS;
        var fed=items.feedMob(target,observed,player);
        if(fed==AnimalGrowth.Feeding.PASS)return fed;
        if(!creative){
            inventory.setMenuSlot(slot,observed.count()==1?null:new Stack(observed.item(),observed.count()-1,observed.patch()));
            owner.broadcastCommandInventory(output);
        }
        if(punch!=null)punch.feed(hand==1?Hand.OFF:Hand.MAIN,fed==AnimalGrowth.Feeding.STARTED_LOVE,alive,output);
        return fed;
    }

    static boolean applyResidentNameTag(LiveItemEntities items,LiveResidentMobs.Target target,
            StockPlayInventoryOwner owner,int hand,Stack observed,boolean creative){
        if((hand!=0&&hand!=1)||observed==null||observed.item()!=calcite.world.StockItemData.id("minecraft:name_tag"))
            return false;
        var component=ScalarItemStacks.builtin().effective(observed,ScalarItemStacks.Component.CUSTOM_NAME);
        calcite.wire.NbtCodec.Tag name;
        if(component instanceof ScalarItemStacks.ItemLiteral literal){
            if(!ScalarItemStacks.itemLiteralAllowed(literal.text())
                    ||literal.siblings().size()>ScalarItemStacks.ITEM_LITERAL_SIBLINGS
                    ||!literal.siblings().stream().allMatch(ScalarItemStacks::itemLiteralAllowed))return false;
            name=literal.saved();
        }else if(component instanceof calcite.wire.StockItemLabel passive)name=passive.saved();
        else return false;
        var inventory=owner.inventory();
        int slot=hand==1?45:36+owner.selected();
        if(!Objects.equals(inventory.menuSlot(slot),observed)||
                !items.nameResident(target,name))return false;
        if(!creative)inventory.setMenuSlot(slot,observed.count()==1?null:
                new Stack(observed.item(),observed.count()-1,observed.patch()));
        return true;
    }

    private ResidentInteractionFeedback milkResident(LiveItemEntities items,AuthoritativeMovement.Snapshot motion,
            int hand,Stack observed,boolean creative,LiveResidentMobs.Target mushroom)throws IOException{
        var stew=mushroom==null?null:items.mushroomStew(mushroom);
        if(mushroom!=null&&stew==null)return null;
        var plan=mushroom==null?stockInventory.prepareMilkBucket(hand,observed,creative):
                stockInventory.prepareFilledContainer(hand,observed,creative,"minecraft:bowl",stew.stack());
        if(plan==null)return null;
        var p=motion.position();
        LiveItemEntities.BlockDrops overflow=null;
        if(plan.overflow()){
            var body=motion.profile().body();var eye=new Vec3(p.x(),p.y()+body.pose().eyeHeight(body.scale()),p.z());
            var facing=motion.facing();
            var toss=LiveItemTransfers.forward(eye,facing.yaw(),facing.pitch(),unprovedPlayerRandom());
            overflow=items.prepareUseOverflow(plan.result(),toss).orElse(null);
            if(overflow==null)return null;
        }
        var sound=mushroom==null?items.milkSound(p):null;
        if(mushroom==null&&sound==null)return null;
        plan.commit().run();
        var feedback=stew==null?ResidentInteractionFeedback.legacy(sound):items.finishMushroomStew(mushroom,stew);
        if(overflow!=null)overflow.commit();
        if(plan.change())play.emitPreparedPeer(List.of(stockInventory.contentPacket()));
        return feedback;
    }
    Optional<byte[]> attackPlayer(PreparedWorldPlay target,calcite.wire.PlayPeerInteraction.Request request)throws IOException {
        bindOwner();
        if(combat==null||target.combat==null||stockInventory==null||target.stockInventory==null
                ||!StockEquipmentSlots.simpleAttack(stockInventory.held())||combatTarget!=null)return Optional.empty();
        target.peerHurtAnimation=null;
        boolean wasAlive=target.vitals!=null&&target.vitals.health()>0;
        combatTarget=target;
        try{
            boolean accepted=combat.interact(request);
            if(accepted&&wasAlive&&target.vitals.health()<=0)
                target.noteStockDirectLethalHit(this);
            if(wasAlive&&target.vitals.health()<=0&&advancementLedger!=null)
                applyAdvancementRewards(advancementLedger.killed("minecraft:player",advancementTime));
            return Optional.ofNullable(target.peerHurtAnimation);
        }finally{combatTarget=null;target.peerHurtAnimation=null;}
    }

    Optional<byte[]> sweepFrom(PreparedWorldPlay attacker,calcite.game.Aabb primary,int excluded,float damage)throws IOException {
        bindOwner();
        if(vitals==null||stockInventory==null||attacker.stockInventory==null||entry==null||attacker.entry==null)
            return Optional.empty();
        var victim=new Fighter();var source=attacker.new Fighter();
        var at=victim.motion();var from=source.motion();
        var a=at.position();var b=from.position();
        double dx=a.x()-b.x(),dy=a.y()-b.y(),dz=a.z()-b.z();
        if(victim.entity()==excluded||victim.entity()==source.entity()||!victim.alive()||!source.mayHarm(victim)
                ||dx*dx+dy*dy+dz*dz>=9||!at.box().intersects(primary.inflate(1,.25,1)))return Optional.empty();
        peerHurtAnimation=null;
        boolean wasAlive=vitals.health()>0;
        try {
            var result=victim.hurt(source,damage);
            if(!result.accepted())return Optional.empty();
            victim.damaged(source,new calcite.game.PlayerAttack.Swing(damage,1,false,false,false),result,true);
            if(wasAlive&&vitals.health()<=0&&attacker.advancementLedger!=null)
                attacker.applyAdvancementRewards(attacker.advancementLedger.killed("minecraft:player",attacker.advancementTime));
            return Optional.ofNullable(peerHurtAnimation);
        }finally{peerHurtAnimation=null;}
    }

    private final StockDirectPlayerHurt.CombatInterval stockDirectCombatInterval=new StockDirectPlayerHurt.CombatInterval();
    private final class Fighter implements LivePlayerCombat.Fighter {
        private final boolean primaryTarget;
        private StockDirectPlayerHurt pendingDirectHurt;
        Fighter(){this(false);}
        Fighter(boolean primaryTarget){this.primaryTarget=primaryTarget;}
        private StockDirectPlayerHurt directVictim(LivePlayerCombat.Fighter source)throws ProtocolException{
            if(!primaryTarget||!(source instanceof PreparedWorldPlay.Fighter attacker)||ticketWorld==null||
                    ticketRegistries==null||!ticketRegistries.pristineVerifiedExport()||replayRandom!=null||stockViewAudit!=null||
                    peerSound==null||trackedOutput==null||sleepingBed!=null||motion().profile().posture().riding()||
                    !world.dataPacks().enabled().equals(List.of("vanilla"))||world.dataPacks().hasWorldChanges())return null;
            var attacking=attacker.ownerWorld().stockInventory;
            if(!StockPlayerMeleeReceipt.supports(attacking.held())||
                    StockEquipmentSlots.attribute(attacking.equipment(),"minecraft:attack_knockback",0)!=0)return null;
            var at=motion();var from=source.motion();
            var equipment=stockInventory.equipment();
            double resistance=Math.clamp(StockEquipmentSlots.attribute(equipment,"minecraft:knockback_resistance",0),0,1);
            if(!StockDirectPlayerHurt.supports(from,at,resistance,equipment))return null;
            var state=peerState().orElse(null);if(state==null)return null;
            LiveSimulationHooks hooks;
            try{hooks=ticketWorld.liveHooks(state.dimension()).orElse(null);}
            catch(IOException failure){throw new ProtocolException("stock direct victim level unavailable",failure);}
            if(hooks==null||hooks.stockLevelSoundSeeds()==null)return null;
            int kind=ticketRegistries.networkId("minecraft:damage_type","minecraft:player_attack").orElseThrow();
            return new StockDirectPlayerHurt(stockInventory,vitals,hooks.stockLevelSoundSeeds(),new StockDirectPlayerHurt.Output(){
                public void self(byte[] packet){sendPeer(List.of(packet));}
                public void visible(byte[] packet){publishTracked(packet);sendPeer(List.of(packet));}
                public void soundOther(byte[] packet){peerSound.accept(state,packet);}
                public void worn(){
                    var packets=new ArrayList<byte[]>();
                    try{stockInventory.broadcastCommandInventory(packets::add);}
                    catch(ProtocolException failure){throw new java.io.UncheckedIOException(failure);}
                    if(!packets.isEmpty())play.emitPreparedPeer(packets);
                }
                public void damagePost(){hooks.postStockPlayerDamage(peerId(),at.position());}
                public void velocity(calcite.game.Vec3 v){
                    var owner=entry.motion();var old=at.physics();
                    owner.updatePhysics(new AuthoritativeMovement.Physics(old.position(),v,old.onGround(),old.horizontalCollision(),
                            old.verticalCollision(),old.verticalBelow(),old.supportingBlock(),old.blockless()));
                    try{
                        sendPeer(List.of(calcite.wire.PlayEntityPackets.write(new calcite.wire.PlayEntityPackets.Velocity(entity(),false,
                                new calcite.wire.PackedVelocity.Vec(v.x(),v.y(),v.z())))));
                    }catch(ProtocolException failure){throw new java.io.UncheckedIOException(failure);}
                    finally{owner.updatePhysics(old);}
                }
            },stockDirectCombatInterval,playerTicks,source.entity(),entity(),kind,from,at,resistance);
        }

        public int entity(){return entry.join().entityId();}
        public AuthoritativeMovement.Snapshot motion(){return entry.motion().snapshot();}
        public boolean alive(){return vitals!=null&&vitals.health()>0&&play.hasActivePreparedPlay();}
        @Override public float health(){return vitals==null?Float.NaN:vitals.health();}
        private StockPlayerMeleeReceipt nativeMelee(LivePlayerCombat.Fighter target)throws IOException{
            if(!(target instanceof PreparedWorldPlay.Fighter other))return null;
            // No arbitrary worn combat effects are newly claimed here.
            for(var piece:other.ownerWorld().stockInventory.equipment().values())if(StockEquipmentSlots.enchanted(piece))return null;
            return nativeMeleeReceipt();
        }
        private StockPlayerMeleeReceipt nativeMeleeReceipt()throws IOException{
            if(ticketWorld==null||ticketRegistries==null||!ticketRegistries.pristineVerifiedExport()||
                    stockViewAudit!=null||peerSound==null||trackedOutput==null||peerMeleeParticles==null||
                    !world.dataPacks().enabled().equals(List.of("vanilla"))||world.dataPacks().hasWorldChanges()||
                    !StockPlayerMeleeReceipt.supports(stockInventory.held()))return null;
            var state=peerState().orElse(null);if(state==null)return null;
            var hooks=ticketWorld.liveHooks(state.dimension()).orElse(null);
            if(hooks==null||hooks.stockLevelSoundSeeds()==null)return null;
            return new StockPlayerMeleeReceipt(stockInventory,vitals,hooks.stockLevelSoundSeeds(),entity(),motion(),
                    new StockPlayerMeleeReceipt.Output(){
                        public void sound(byte[] body){sendPeer(List.of(body));peerSound.accept(state,body);}
                        public void visible(byte[] body){publishTracked(body);sendPeer(List.of(body));}
                        public void particle(calcite.wire.PlayParticlePackets.Update body){peerMeleeParticles.accept(state,body);}
                        public void worn(){
                            var changes=new ArrayList<byte[]>();
                            try{stockInventory.broadcastCommandInventory(changes::add);}
                            catch(ProtocolException failure){throw new java.io.UncheckedIOException(failure);}
                            if(!changes.isEmpty())play.emitPreparedPeer(changes);
                        }
                    });
        }
        @Override public void missed(LivePlayerCombat.Fighter target,calcite.game.PlayerAttack.Swing swing)throws IOException{
            var receipt=nativeMelee(target);
            if(receipt!=null)receipt.missed();
        }
        @Override public void swung(LivePlayerCombat.Fighter target,calcite.game.PlayerAttack.Swing swing,float dealt)throws IOException{
            var receipt=nativeMelee(target);
            if(receipt==null||!Float.isFinite(dealt)){swung(target,swing);return;}
            var m=target.motion();var p=m.position();
            var middle=new calcite.game.Vec3(p.x(),p.y()+(double)m.profile().body().pose().height(m.profile().body().scale())*.5,p.z());
            receipt.complete(stockInventory.held(),swing,target.entity(),middle,dealt,()->sweepAround(m.box(),target.entity(),swing,true));
        }

        public boolean mayHarm(LivePlayerCombat.Fighter target)throws IOException {
            var dimension=currentDimension(entry.join().dimension());
            if(!(target instanceof PreparedWorldPlay.Fighter other)||other.ownerWorld()==PreparedWorldPlay.this||
                    !dimension.equals(other.ownerWorld().currentDimension(other.ownerWorld().entry.join().dimension())))return false;
            var border=world.liveBorder(dimension);
            if(ticketWorld!=null)try{return border.pvp(ticketWorld.stockGameRules().flag("pvp"));}
            catch(UnsupportedOperationException noLiveRules){ /* use the saved rule for a fixed-world owner */ }
            return border.pvp(world.stockGameRules().flag("pvp"));
        }
        private PreparedWorldPlay ownerWorld(){return PreparedWorldPlay.this;}
        public LivePlayerCombat.Attributes attackAttributes(){
            if(entry.motion().stockSprintSeen())entry.motion().retireDryServerEmission();
            var m=motion();var v=m.physics().velocity();
            var equipment=stockInventory.equipment();
            var conditions=new calcite.game.PlayerAttack.Conditions(true,m.physics().onGround(),vitals.fallDistance(),
                    vitals.climbing(),vitals.inWater(),vitals.effects().chain().has(calcite.game.MobEffects.Kind.BLINDNESS),
                    m.profile().posture().riding(),false,StockEquipmentSlots.sword(stockInventory.held()),v.x()*v.x()+v.z()*v.z(),
                    Math.clamp(vitals.movementSpeed(equipment),0,1024));
            double speed=Math.clamp(vitals.effects().attackSpeed(
                    StockEquipmentSlots.attribute(equipment,"minecraft:attack_speed",4)),0.01,1024);
            float damage=(float)Math.clamp(StockEquipmentSlots.attribute(equipment,"minecraft:attack_damage",1)
                    +vitals.effects().attribute(3),0,2048);
            var held=stockInventory.held();
            float smash=isSmash(held)?calcite.game.PlayerAttack.smashBonus(vitals.fallDistance(),
                    .5F*LiveCombatEnchantments.level(held,"density")):0;
            return new LivePlayerCombat.Attributes(speed,damage,LiveCombatEnchantments.meleeBonus(held,"minecraft:player"),smash,
                    StockEquipmentSlots.attackRange(equipment,stockInventory.held(),m.profile().mode()==AuthoritativeMovement.Mode.CREATIVE),conditions,
                    m.profile().body().pose().eyeHeight(m.profile().body().scale()));
        }
        public calcite.game.PlayerHurt.Result hurt(LivePlayerCombat.Fighter source,float damage)throws ProtocolException {
            if(source instanceof PreparedWorldPlay.Fighter direct&&stockShieldDefense!=null&&canHandleDeath()){
                var owner=direct.ownerWorld();
                var main=owner.stockInventory.held();
                // The native mace-smash source has separate damage type and
                // armor-effectiveness settlement; keep it out of this cut.
                if(main!=null&&calcite.world.StockItemData.name(main.item()).equals("minecraft:mace"))return hurt(damage);
                var held=owner.itemUseWorld!=null&&owner.itemUseWorld.activeUseHand()==Hand.OFF?null:main;
                int kind=ticketRegistries.networkId("minecraft:damage_type","minecraft:player_attack").orElseThrow();
                var ward=stockShieldDefense.block(motion(),source.motion().position(),damage,StockShieldDefense.axeDisable(held),source.entity(),kind);
                if(ward.blocked()){
                    // Native a completely blocked attack returns false even
                    // where its zero-damage cooldown settled. The shield
                    // owner already published its sound or broken damage event.
                    return new calcite.game.PlayerHurt.Result(calcite.game.CombatRules.Hit.IGNORE,0,0,false);
                }
            }
            var exact=directVictim(source);
            if(exact!=null){
                var result=exact.hit(damage,canHandleDeath());
                if(result.accepted())pendingDirectHurt=exact;
                return result;
            }
            return hurt(damage);
        }
        public calcite.game.PlayerHurt.Result hurt(float damage)throws ProtocolException {
            var result=vitals.hit(damage,stockInventory,canHandleDeath());
            if(result.accepted()){
                var packets=new ArrayList<byte[]>();
                stockInventory.broadcastCommandInventory(packets::add);
                packets.add(vitals.healthPacket());
                play.emitPreparedPeer(packets);
            }
            return result;
        }
        public void damaged(LivePlayerCombat.Fighter source,calcite.game.PlayerAttack.Swing swing,
                            calcite.game.PlayerHurt.Result result)throws ProtocolException {
            damaged(source,swing,result,false);
        }
        private void damaged(LivePlayerCombat.Fighter source,calcite.game.PlayerAttack.Swing swing,
                             calcite.game.PlayerHurt.Result result,boolean sweep)throws ProtocolException {
            if(!sweep&&pendingDirectHurt!=null){
                var known=pendingDirectHurt;pendingDirectHurt=null;
                known.complete(result);
                return;
            }
            var from=source.motion();var at=motion();
            var packets=new ArrayList<byte[]>();
            if(result.full()){
                peerHurtAnimation=new calcite.wire.PlayCombatPackets.HurtAnimation(entity(),
                        LivePlayerCombat.hurtYaw(from,at)).encode();
                packets.add(peerHurtAnimation);
            }
            double dx=from.position().x()-at.position().x(),dz=from.position().z()-at.position().z();
            if(dx*dx+dz*dz<1.0e-5){
                var random=unprovedPlayerRandom();
                do{dx=(random.nextDouble()-random.nextDouble())*.01;dz=(random.nextDouble()-random.nextDouble())*.01;}
                while(dx*dx+dz*dz<1.0e-5);
            }
            var equipment=stockInventory.equipment();
            double resistance=Math.clamp(StockEquipmentSlots.attribute(equipment,"minecraft:knockback_resistance",0),0,1);
            var old=at.physics();var velocity=old.velocity();
            if(sweep){
                double yaw=Math.toRadians(from.facing().yaw());
                dx=Math.sin(yaw);dz=-Math.cos(yaw);
            }
            if(result.full()||sweep)velocity=calcite.game.CombatRules.knockMotion(new calcite.game.CombatRules.Knock(
                    sweep?calcite.game.CombatRules.Kind.SWEEP:calcite.game.CombatRules.Kind.HURT,.4,resistance,
                    new Vec3(dx,0,dz)),velocity,old.onGround()).orElse(velocity);
            double extra=0;
            if(source instanceof PreparedWorldPlay.Fighter attacker) {
                var inventory=attacker.ownerWorld().stockInventory;
                if(!sweep)extra=(Math.clamp(StockEquipmentSlots.attribute(inventory.equipment(),
                        "minecraft:attack_knockback",0),0,5)+LiveCombatEnchantments.level(inventory.held(),"knockback")
                        +(swing.sprintKnockback()?1:0))/2;
                int fireAspect=LiveCombatEnchantments.level(inventory.held(),"fire_aspect");
                if(fireAspect>0)vitals.ignite(80*fireAspect);
            }
            if(extra>0&&source instanceof PreparedWorldPlay.Fighter){
                double yaw=Math.toRadians(from.facing().yaw());
                velocity=calcite.game.CombatRules.knockMotion(new calcite.game.CombatRules.Knock(
                        calcite.game.CombatRules.Kind.ATTACK,extra,resistance,new Vec3(Math.sin(yaw),0,-Math.cos(yaw))),
                        velocity,old.onGround()).orElse(velocity);
            }
            if(!velocity.equals(old.velocity())){
                // Players receive their impulse directly. Restore the server velocity after sending,
                // as the client reports the resulting movement through the ordinary movement route.
                var motionOwner=entry.motion();
                motionOwner.updatePhysics(new AuthoritativeMovement.Physics(old.position(),velocity,old.onGround(),
                        old.horizontalCollision(),old.verticalCollision(),old.verticalBelow(),old.supportingBlock(),old.blockless()));
                try{
                    packets.add(calcite.wire.PlayEntityPackets.write(new calcite.wire.PlayEntityPackets.Velocity(entity(),false,
                            new calcite.wire.PackedVelocity.Vec(velocity.x(),velocity.y(),velocity.z()))));
                    play.emitPreparedPeer(packets);
                }finally{motionOwner.updatePhysics(old);}
            }else if(!packets.isEmpty())play.emitPreparedPeer(packets);
        }
        public void swung(LivePlayerCombat.Fighter target,calcite.game.PlayerAttack.Swing swing)throws IOException {
            if(isSmash(stockInventory.held()))vitals.resetFall();
            if(swing.sweep())sweepAround(target.motion().box(),target.entity(),swing);
            String sound=swing.sweep()?"sweep":swing.critical()?"crit":swing.strength()>0.9F?"strong":"weak";
            var at=motion().position();
            int id=calcite.wire.ScalarItemStacks.builtin().stockSoundId("minecraft:entity.player.attack."+sound);
            var event=new calcite.wire.PlaySoundPackets.At(new calcite.wire.PlaySoundPackets.Registered(id),
                    calcite.wire.PlaySoundPackets.Source.PLAYERS,
                    calcite.wire.PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),1,1,
                    gameplaySoundSeed());
            byte[] body=event.encode();
            sendTransientPeer(body);
            if(peerSound!=null)peerState().ifPresent(state->peerSound.accept(state,body));
            finishWeaponHit(stockInventory.held());
        }
    }

    private String currentDimension(String fallback){
        return play.currentSavedRealm().map(PlaySavedRealmTransfer.Anchor::dimension).orElse(fallback);
    }

    private StockLocator.Settings locatorSettings;
    private java.util.function.ToIntFunction<String> locatorTeamColors=profile->-1;
    private calcite.wire.PlayWaypointPackets.Icon locatorResolvedIcon;
    private int locatorTeamColor=Integer.MIN_VALUE;
    private long locatorIconRevision;

    boolean modifyWaypointIcon(String style,boolean recolor,Integer color)throws IOException {
        bindOwner();
        if(entry==null||ticketWorld==null||stockInventory==null||vitals==null||!play.preparedEntityInLevel())return false;
        if(locatorSettings==null)locatorSettings=StockLocator.Settings.read(entry.join().savedData());
        var saved=lease.modifyWaypointIcon(style,recolor,color);
        locatorSettings=new StockLocator.Settings(locatorSettings.transmit(),locatorSettings.receive(),
                StockLocator.Settings.readIcon(saved.orElse(null)));
        locatorResolvedIcon=null;
        locatorIconRevision++;
        return true;
    }

    void withLocatorTeamColors(java.util.function.ToIntFunction<String> colors){
        if(peerUsed.get()||locatorSettings!=null)throw new IllegalStateException("locator owner already started");
        locatorTeamColors=Objects.requireNonNull(colors);
    }

    private calcite.wire.PlayWaypointPackets.Icon locatorIcon(){
        var own=locatorSettings.icon();
        // An explicit saved RGB, including black, always takes precedence over team color.
        if(own.rgb().isPresent())return own;
        int color=locatorTeamColors.applyAsInt(entry.tail().self().name());
        if(color<0||color>0xffffff)return own;
        if(locatorResolvedIcon==null||locatorTeamColor!=color){
            locatorTeamColor=color;
            locatorResolvedIcon=new calcite.wire.PlayWaypointPackets.Icon(own.style(),java.util.OptionalInt.of(color));
        }
        return locatorResolvedIcon;
    }

    private java.util.Map<calcite.game.PlayerInventory.Equipment,Stack> locatorEquipment;
    private double locatorTransmit,locatorReceive;
    StockLocator.Beacon locatorBeacon(){
        bindOwner();
        if(entry==null||ticketWorld==null||stockInventory==null||vitals==null||!play.preparedEntityInLevel())return null;
        var motion=entry.motion().snapshot();var layout=play.locatorView();
        if(layout==null)return null;
        if(locatorSettings==null)locatorSettings=StockLocator.Settings.read(entry.join().savedData());
        var worn=stockInventory.equipment();
        if(!worn.equals(locatorEquipment)){
            locatorEquipment=worn;
            locatorTransmit=locatorSettings.transmit().value(worn,"minecraft:waypoint_transmit_range",false);
            locatorReceive=locatorSettings.receive().value(worn,"minecraft:waypoint_receive_range",false);
        }
        boolean hide=play.residentShift()||vitals.effects().chain().has(calcite.game.MobEffects.Kind.INVISIBILITY);
        boolean spectator=motion.profile().mode()==AuthoritativeMovement.Mode.SPECTATOR;
        return new StockLocator.Beacon(entry.join().entityId(),entry.join().player(),currentDimension(entry.join().dimension()),
                motion.position(),layout.center(),layout.radius(),spectator,motion.tick()>0,
                hide?0:locatorTransmit,locatorReceive,locatorIcon(),locatorIconRevision);
    }

    private void noteStockDirectLethalHit(PreparedWorldPlay attacker){
        bindOwner();
        if(deathSettled||savedDeadPending||stockDirectLethalHit!=null||deathScoreBoard==null
                ||deathScoreBoard!=attacker.deathScoreBoard||vitals==null||vitals.health()>0)return;
        stockDirectLethalHit=new StockDirectLethalHit(attacker,vitals.status());
    }
    private void recordStockDirectPlayerKill(StockScoreboardCommands sameBoard,UUID victimId,String victim)throws IOException{
        bindOwner();
        if(stopped||entry==null||deathScoreBoard!=sameBoard||!play.hasActivePreparedPlay()
                ||!deathScoreActive.getAsBoolean())return;
        var profile=admitted.profile();
        var scores=sameBoard.recordStockDirectPlayerKill(profile.id(),profile.name(),victimId,victim);
        if(!scores.isEmpty())deathScorePublication.accept(scores);
    }

    boolean stockDeathScoresBound(){bindOwner();return deathScoreBoard!=null;}
    void bindStockDeathScores(StockScoreboardCommands board,java.util.function.Consumer<List<byte[]>> publication,
            java.util.function.BooleanSupplier active){
        bindOwner();
        if(deathScoreBoard!=null)throw new IllegalStateException("stock death score owner already bound");
        deathScoreBoard=Objects.requireNonNull(board);
        deathScorePublication=Objects.requireNonNull(publication);
        deathScoreActive=Objects.requireNonNull(active);
    }

    /** The real already admitted player's own vitals after its owner
     * turn; no fabricated state or lookup of a different player. */
    List<byte[]> recordPassiveScoreCriteria(StockScoreboardCommands board)throws IOException{
        bindOwner();
        if(stopped||entry==null||vitals==null||!play.hasActivePreparedPlay())return List.of();
        if(passiveScoreCriteria==null)passiveScoreCriteria=new StockPassiveScoreCriteria();
        var profile=admitted.profile();
        var status=vitals.status();
        int armor=vitals.passiveArmorBase()&&stockInventory!=null&&passiveScoreCriteria.inspectArmor(status)
                ?stockInventory.passiveArmorValue():StockPassiveArmor.UNKNOWN;
        return passiveScoreCriteria.observe(board,profile.id(),profile.name(),status,armor);
    }

    /** Existing physical body generation changes on a committed ordinary
     * respawn; dimension travel and registry listener refresh retain it. */
    boolean ownsStockEquipmentSession(long handle){
        bindOwner();
        return !stopped&&entry!=null&&finalized.get()!=null&&stockInventory!=null&&cohortConnection!=null
                &&cohortConnection.liveConnection()==handle&&world.dataPacks().enabled().equals(List.of("vanilla"))
                &&!world.dataPacks().hasWorldChanges();
    }
    java.util.OptionalLong stockEquipmentBody(){
        bindOwner();
        if(stopped||entry==null||finalized.get()==null||stockInventory==null||vitals==null||
                deathSettled||savedDeadPending||vitals.health()<=0||!play.hasActivePreparedPlay()||
                !entry.motion().snapshot().profile().body().alive()||
                !world.dataPacks().enabled().equals(List.of("vanilla"))||world.dataPacks().hasWorldChanges())
            return java.util.OptionalLong.empty();
        return java.util.OptionalLong.of(orbBody);
    }

    Optional<PeerState> peerState(){
        bindOwner();
        return entry==null||!play.hasActivePreparedPlay()?Optional.empty():Optional.of(livePeerState());
    }
    Optional<PeerState> registryListedPeer(){
        bindOwner();
        return entry==null||listedLatency().isEmpty()?Optional.empty():Optional.of(livePeerState());
    }
    private PeerState livePeerState(){
        var presentation=vitals==null?LiveConsumableEffects.Presentation.EMPTY:vitals.presentation(entry.motion().snapshot());
        if(itemUseWorld!=null)presentation=itemUseWorld.presentation(presentation);
        return new PeerState(entry.join().entityId(),currentDimension(entry.join().dimension()),tabEntry(play.listedLatency().orElse(entry.tail().self().latency())),
                entry.motion().snapshot(),stockInventory==null?java.util.Map.of():stockInventory.equipment(),
                presentation,
                vitals==null?0:vitals.status().experience().level(),vitals==null?-1:vitals.status().food(),
                vitals==null?0:vitals.status().saturation(),stockInventory==null?-1:stockInventory.selected(),
                vitals==null?Float.NaN:vitals.status().health(),cohortConnection,pairedAppearance);
    }

    boolean seesPeer(PeerState peer){
        bindOwner();
        if(entry==null||!currentDimension(entry.join().dimension()).equals(peer.dimension()))return false;
        var viewer=entry.motion().snapshot().profile().mode();
        if(viewer!=AuthoritativeMovement.Mode.SPECTATOR&&peer.motion().profile().mode()==AuthoritativeMovement.Mode.SPECTATOR)
            return false;
        var pos=peer.motion().position();
        return play.preparedPeerInRange(pos.x(),pos.z());
    }

    boolean seesChunk(String dimension,calcite.world.ChunkPos pos,boolean light) {
        bindOwner();
        return entry!=null&&currentDimension(entry.join().dimension()).equals(dimension)
                &&play.wantsPreparedWorldPackets()
                &&(light?play.preparedLightBorder(pos):play.preparedViewContains(pos));
    }
    boolean receivesPluginSound(PreparedCohortService.PluginSound fx){
        bindOwner();
        return entry!=null&&play.preparedEntityInLevel()
                &&fx.receives(peerId(),currentDimension(entry.join().dimension()),entry.motion().snapshot().position());
    }
    boolean receivesPluginParticles(String dimension,double x,double y,double z) {
        bindOwner();
        if(entry==null||!play.preparedEntityInLevel()||!currentDimension(entry.join().dimension()).equals(dimension))return false;
        var p=entry.motion().snapshot().position();
        return StockParticleCommand.inRange(x,y,z,p.x(),p.y(),p.z(),32*32);
    }
    boolean seesEffect(String dimension,calcite.game.Vec3 pos,double radius) {
        bindOwner();
        if(entry==null||!currentDimension(entry.join().dimension()).equals(dimension))return false;
        var at=entry.motion().snapshot().position();
        double dx=at.x()-pos.x(),dy=at.y()-pos.y(),dz=at.z()-pos.z();
        return dx*dx+dy*dy+dz*dz<radius*radius;
    }

    /** Ordinary breeding's recipient has to be this verified, placed
     * player, currently in active Play and not removed. Health/game mode
     * and current dimension are not additional native restrictions. */
    boolean awardStockBreedingStatistic(UUID expected){
        bindOwner();
        if(entry==null||!peerId().equals(entry.join().player()))return false;
        return StockBreedingStatistics.awardIfPresent(expected,peerId(),play.hasActivePreparedPlay(),
                play.preparedEntityInLevel(),stockInventory);
    }
    boolean entityInLevel(){
        bindOwner();
        // A PreparedWorldPlay may be published by configuration before
        // the first owner tick initializes its Play transcript. Such a
        // pre-entry peer has no entity; do not probe the owner-only
        // transcript until the actual committed entry exists.
        return entry!=null&&play.preparedEntityInLevel();
    }
    boolean requestsTickTime(){bindOwner();return entry!=null&&play.requestsTickTime();}
    boolean localStockRelativeMove(PreparedCohortService.Player receipt,Vec3 by){
        bindOwner();
        if(entry==null||ticketWorld==null||stockInventory==null||!peerId().equals(receipt.id())
                ||peerEntityId()!=receipt.entity()||!currentDimension(entry.join().dimension()).equals(receipt.dimension())
                ||!(receipt.dimension().equals("minecraft:overworld")||receipt.dimension().equals("minecraft:the_nether")
                        ||receipt.dimension().equals("minecraft:the_end"))
                ||receipt.selectorEntered()<=0||receipt.selectorEntered()!=selectorEntryOrder())return false;
        return play.localStockRelativeMove(by,world.liveBorder(receipt.dimension()).bounds(),clearOfPlayers);
    }
    boolean openLocalStockMenu(PreparedCohortService.Player receipt,LocalStockMenu view,
            java.util.function.BooleanSupplier allowed)throws ProtocolException {
        bindOwner();
        if(entry==null||ticketWorld==null||stockInventory==null||!peerId().equals(receipt.id())
                ||peerEntityId()!=receipt.entity()||receipt.selectorEntered()<=0
                ||receipt.selectorEntered()!=selectorEntryOrder()||!currentDimension(entry.join().dimension()).equals(receipt.dimension()))return false;
        var valid=(java.util.function.BooleanSupplier)()->allowed.getAsBoolean()&&entry!=null&&play.hasActivePreparedPlay()
                &&selectorEntryOrder()==receipt.selectorEntered()&&currentDimension(entry.join().dimension()).equals(receipt.dimension())
                &&entry.motion().snapshot().loaded()&&!entry.motion().snapshot().awaitingTeleport();
        var packets=new ArrayList<byte[]>();
        if(!stockInventory.openLocalMenu(view,receipt.id(),receipt.selectorEntered(),valid,packets::add,
                retirementPackets->play.emitPreparedPeer(retirementPackets)))return false;
        play.emitPreparedPeer(packets);return true;
    }
    boolean queueStockChunkResends(PreparedCohortService.Player receipt,List<calcite.world.ChunkPos> keys){
        bindOwner();
        if(entry==null||ticketWorld==null||stockInventory==null||!peerId().equals(receipt.id())
                ||peerEntityId()!=receipt.entity()||!currentDimension(entry.join().dimension()).equals(receipt.dimension())
                ||!(receipt.dimension().equals("minecraft:overworld")||receipt.dimension().equals("minecraft:the_nether")
                        ||receipt.dimension().equals("minecraft:the_end"))
                ||receipt.selectorEntered()<=0||receipt.selectorEntered()!=selectorEntryOrder())return false;
        return play.queueStockChunkResends(keys);
    }
    void sendChunksAtBarrier(){bindOwner();if(entry!=null)play.sendPreparedChunksAtBarrier();}
    void sendPluginPayload(calcite.wire.ConfigurationPackets.CustomPayload payload){
        bindOwner();if(entry!=null)play.emitPluginPayload(payload);
    }
    Optional<PreparedCohortService.Player> shutdownPlayer(){
        bindOwner();
        if(entry==null||!play.canReceiveShutdown())return Optional.empty();
        var tab=entry.tail().self();
        return Optional.of(new PreparedCohortService.Player(tab.id(),tab.name(),entry.join().entityId(),
                currentDimension(entry.join().dimension()),entry.motion().snapshot()));
    }

    boolean sendPeer(List<byte[]> packets){bindOwner();return play.emitPreparedPeer(packets);}
    boolean sendSystemChat(List<byte[]> group){bindOwner();return play.emitPreparedSystemChat(group);}

    Optional<RuntimeException> localPresenceFault() {
        return localPresence == null ? Optional.empty() : localPresence.fault();
    }

    /** Stop and capture the owner snapshot without waiting for or writing on the storage lane. */
    @Override public void close(){close(false);}

    void closeForServerStop(){closeForServerStop(List.of());}

    void closeForServerStop(List<byte[]> departures){close(true,departures);}

    private void close(boolean serverStop){close(serverStop,List.of());}

    private void close(boolean serverStop,List<byte[]> departures) {
        bindOwner();
        if (localPresence != null) localPresence.rejectReentry();
        if (stopped) return;
        stopped = true;
        if(mapCarrier!=null){mapCarrier.close();mapCarrier=null;}
        if(mapFrameDrawGuard!=null){mapFrameDrawGuard.close();mapFrameDrawGuard=null;}
        try { spawn.shutdownOnCoordinator(); }
        finally {
            try { play.shutdownOnCoordinator(serverStop,departures); }
            finally {
                lease.closeAfterPlayShutdown();
                lease.close();
            }
        }
    }

    /** Commit only after the peer's writer has drained, on the storage lane under the original world lease. */
    public void flush() throws IOException {
        if (finalized.get() != null) {
            if (!verifiedPlayDrained)
                throw new IOException("verified Play did not finish draining its transport");
        } else if (!localPlayDrained) {
            throw new IOException("local Play did not finish draining its writer");
        }
        lease.flush();
    }

    /** A closed configuration or an EOF before owner installation has no pose to persist. */
    boolean flushVerifiedPose() throws IOException {
        return flushVerifiedPose(true);
    }

    boolean hasVerifiedOwnerShutdownSnapshot(){return verifiedOwnerShutdownSnapshot;}

    private boolean shouldSaveVerifiedDeparture(boolean allowed){
        return (journaledGuestDeparture||allowed&&(verifiedTransportFailureSnapshot||verifiedPlayDrained
                ||verifiedPeerEofSnapshot||hasVerifiedOwnerShutdownSnapshot()))&&lease.hasDetachedWrite();
    }

    java.util.concurrent.Future<Boolean> submitVerifiedPose(java.util.concurrent.ExecutorService storage,boolean allowed){
        if(shouldSaveVerifiedDeparture(allowed)){
            try{
                var pending=lease.queueOrdinaryDeparture(storage);
                if(pending.isPresent())return pending.orElseThrow();
            }catch(IOException invalid){return java.util.concurrent.CompletableFuture.failedFuture(invalid);}
        }
        // Unsuccessful, empty, editable or coupled-entity departures retain their older gates.
        return storage.submit(()->flushVerifiedPose(allowed));
    }

    boolean flushVerifiedPose(boolean allowed) throws IOException {
        boolean save=shouldSaveVerifiedDeparture(allowed);
        if(save)lease.flush();
        else if(lease.hasDrained())lease.discardDrained();
        else lease.close();
        return save;
    }

    private void bindOwner() {
        var here = Thread.currentThread();
        if (!owner.compareAndSet(null, here) && owner.get() != here)
            throw new IllegalStateException("headless owner thread changed");
    }
}
