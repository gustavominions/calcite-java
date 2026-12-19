package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockRaycast;
import calcite.game.MovementCollisionWorld;
import calcite.game.MovementShapeCatalog;
import calcite.game.PlayMotionBinding;
import calcite.game.PlayerEffects;
import calcite.game.Vec3;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginConfigurationSession.VerifiedFinish;
import calcite.wire.LoginConfigurationSession.VerifiedPlay;
import calcite.wire.LoginConfigurationSession.VerifiedPreparation;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PinnedStockRecipeBook;
import calcite.wire.PinnedStockRecipeUpdate;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayPreChunkJoin;
import calcite.wire.PlayWorldPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
    public static final int VIEW_RADIUS = 2;
    private static final Duration WAIT = Duration.ofSeconds(5);

    @FunctionalInterface public interface JoinPackets {
        /** The caller supplies presentation data using the session's final options. */
        Presentation snapshot(Result connection, SavedWorldStart.Prepared saved, PlayerPlacement.Join joined,
                              PlayJoinBootstrap.PlayerPosition position) throws IOException;
    }

    public record Presentation(PlayJoinBootstrap.Bootstrap bootstrap, PlayPreChunkJoin tail) {
        public Presentation { Objects.requireNonNull(bootstrap); Objects.requireNonNull(tail); }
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
    private PeerInput peerInput;
    private PeerCommand peerCommand;
    private BiFunction<PreparedCohortService.Player,calcite.wire.CommandTreePacket.Tree,calcite.wire.CommandTreePacket.Tree> commandTree;
    private PreparedCohortService.TicketedWorld ticketWorld;
    private TicketedStockLevel ticketLevel;
    private StockPlayInventoryOwner stockInventory;
    private StockPlayVitals vitals;
    private int playDifficulty;
    private boolean naturalRegeneration;
    private LivePlayerCombat combat;
    private PreparedWorldPlay combatTarget;
    private Predicate<calcite.game.Aabb> clearOfPlayers = box -> false;
    private MovementShapeCatalog ticketShapes;
    private PinnedVanillaRegistrySnapshot ticketRegistries;
    private PlayJoinBootstrap.Bootstrap ticketBootstrap;
    private volatile boolean localPlayDrained;
    private final ConfigSpawnBridge spawn;
    private final BoundedPlayTranscript play;
    private final AtomicBoolean peerUsed = new AtomicBoolean();
    private final AtomicReference<VerifiedJoin> finalized = new AtomicReference<>();
    private volatile boolean verifiedPlayDrained;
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
        this.lease = lease;
        this.prepared = prepared;
        this.dryWalking = dryWalking;
        this.peerPlacement = peerPlacement;
        this.freshRecipes = freshRecipes;
        editable = approvedSite == null ? null : new PreparedWorldEdit(world, admitted, lease, prepared, approvedSite);
        spawn = new ConfigSpawnBridge(new ConfigSpawnBridge.Host() {
            @Override public PlayerPlacement begin(Result source) throws IOException { return prepared.begin(source, random); }
            @Override public void recheckAdmission(Result source) throws IOException {
                var acknowledged = finalized.get();
                if (source != (acknowledged == null ? admitted : acknowledged.result()))
                    throw new IOException("placement changed admission");
            }
            @Override public int nextEntityId() { return entityIds.getAsInt(); }
            @Override public PlayJoinBootstrap.Bootstrap bootstrap(Result source, PlayerPlacement.Join joined) throws IOException {
                return bindPlacement(source, joined, packets);
            }
        }, 1, WAIT);
        play = new BoundedPlayTranscript(new BoundedPlayTranscript.Host() {
            @Override public BoundedPlayTranscript.Session open(Result source) throws IOException { return openPlay(source); }
            @Override public void closed(Result source, BoundedPlayTranscript.CloseInfo close) throws IOException {
                try {
                    if (stockInventory != null) stockInventory.drained(lease, source, close, vitals);
                    else if (savedRecipeBook != null) lease.drainedSavedRecipeBook(source, close, savedRecipeBook);
                    else if (entry.freshBook() != null) lease.drainedFreshRecipeBook(source, close, entry.freshBook());
                    else if (editable == null) lease.drained(source, close);
                    else editable.drainPlayback(source, close);
                } finally {
                    if (localPresence != null) localPresence.closed(source, close);
                }
            }
        }, 8, 8, WAIT);
    }

    private PlayJoinBootstrap.Bootstrap bindPlacement(Result source, PlayerPlacement.Join joined, JoinPackets packets) throws IOException {
        var walking = PlayJoinPackets.Abilities.of(PlayJoinPackets.GameMode.SURVIVAL);
        if (entry != null || (ticketWorld==null && !joined.dimension().equals("minecraft:overworld")) ||
                joined.mode() != PlayJoinPackets.GameMode.SURVIVAL || !joined.abilities().equals(walking))
            throw new IOException("headless placement requires ordinary survival in an available dimension");
        if(ticketWorld!=null)ticketLevel=Objects.requireNonNull(ticketWorld.level(joined.dimension()));
        var p = joined.position();
        var pos = new Vec3(p.x(), p.y(), p.z());
        var rotation = new AuthoritativeMovement.Angles(joined.rotation().yaw(), joined.rotation().pitch());
        var collision = ticketLevel==null ? prepared.collision(source, joined) : ticketCollision(joined.dimension(),ticketLevel);
        var motion = new AuthoritativeMovement(collision, pos, rotation);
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
        if(commandTree!=null){
            var player=new PreparedCohortService.Player(source.profile().id(),source.profile().name(),joined.entityId(),
                    joined.dimension(),motion.snapshot());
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
            tail=new PlayPreChunkJoin(tail.others(),tail.self(),tail.border(),liveTime,tail.spawn(),tail.weather(),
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
                    ticketWorld.crafting().orElse(null));
            vitals = new StockPlayVitals(joined.savedData());
            playDifficulty = prepared.playDifficulty().ordinal();
            naturalRegeneration = prepared.naturalHealthRegeneration();
            combat = new LivePlayerCombat(new Fighter(), id->combatTarget==null||combatTarget.entry.join().entityId()!=id
                    ?Optional.empty():Optional.of(combatTarget.new Fighter()));
            stock = stockInventory.initialContent();
            var envelope = tail.inventory();
            if (envelope.container() != 0 || envelope.carried().count() != 0
                    || envelope.slots().stream().anyMatch(s -> s.count() != 0))
                throw new ProtocolException("ticketed join requires an empty inventory envelope");
            var initial = new PlayLevelInfoPackets.Content(0, stock.state(), envelope.slots(), envelope.carried());
            tail = new PlayPreChunkJoin(tail.others(),tail.self(),tail.border(),tail.time(),tail.spawn(),tail.weather(),
                    tail.ticking(),tail.steps(),tail.view(),tail.activeEffects(),tail.postEffects(),initial);
        } else if (editable != null) {
            editable.prepareCommitted(joined, motion);
            stock = editable.initialStock();
        }
        List<byte[]> beforeChunks = List.of();
        if (acknowledged == null) {
            var encoded = new ArrayList<>(bootstrap.encode());
            encoded.addAll(tail.encode(source.profile(), joined.entityId(), stock));
            beforeChunks = List.copyOf(encoded);
        }
        PreparedOrdinaryHelp help = null;
        if (acknowledged != null && acknowledged.input() == VerifiedInput.ORDINARY_HELP) {
            if (editable != null) throw new ProtocolException("ordinary help requires a prepared pose-only owner");
            help = PreparedOrdinaryHelp.bind(source, joined.entityId(), bootstrap.permissions(), bootstrap.commands(),
                    world.commandFeedback());
        }
        entry = new Entry(joined, motion, tail, stock, beforeChunks, freshBook, help);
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
            var view = new PlayerChunkView(chunks, PlayerChunkView.Rate.vanilla(), PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            var anchor = stagedRegeneration != null ? stagedRegeneration.anchor()
                    : editable == null ? prepared.realmAnchor(source, joined) : editable.activate(joined);
            var binding = editable == null ? new PlayMotionBinding(motion, () -> AuthoritativeMovement.Rules.DEFAULT, () -> true, dryWalking)
                    : editable.movement();
            session = new BoundedPlayTranscript.Session(binding, view, chunks, VIEW_RADIUS, 1, motion.snapshot(),
                    (ignored, reply) -> {}, null, null, null, null, anchor);
            if (ticketLevel != null) {
                session.withTicketedPlayer(ticketLevel, joined.entityId());
                if (stockInventory != null) {
                    session.withTicketedStock(stockInventory);
                    session.withItemUse(new LiveStockItemUseWorld(stockInventory,vitals,joined.entityId(),
                            packet -> play.emitPreparedPeer(List.of(packet))));
                    var blocks=blockInput(joined.dimension());
                    if(blocks!=null)session.withTicketedBlocks(blocks,digInput(joined.dimension(),blocks));
                }
            }
            if(peerInput!=null)session.withPreparedPeerInput(request->peerInput.receive(
                    new PeerState(joined.entityId(),currentDimension(joined.dimension()),entry.tail().self(),motion.snapshot()),request));
            if(peerCommand!=null)session.withPreparedPeerCommand(peerCommand);
            if (editable != null) {
                if (editable.localSlotEnabled() && (finalized.get() != null || source != admitted
                        || !source.profile().id().equals(joined.player())))
                    throw new ProtocolException("local selected slot does not belong to the prepared admission");
                session.withPreparedLocalEdit(editable, peerPlacement);
            }
            var acknowledged = finalized.get();
            if (acknowledged != null && acknowledged.input() == VerifiedInput.CLIENT_OPTIONS)
                session.withPreparedClientOptions(acknowledged.finish(), joined);
            if (entry.ordinaryHelp() != null) session.withPreparedOrdinaryHelp(entry.ordinaryHelp());
            if (savedRecipeBook != null) session.withPreparedSavedRecipes(savedRecipeBook);
            if (ticketLevel == null) chunks.seedPrepared(center);
            if (stagedRegeneration != null) {
                session.withPreparedRegeneration(stagedRegeneration.status(),regeneration.tracker());
                prepared.activatePreparedRegeneration(source,joined,stagedRegeneration);
            }
            if (localPresence != null) localPresence.arm(source, joined, anchor);
            return session;
        } catch (IOException | RuntimeException e) {
            if (session == null) chunks.close(); else session.close();
            throw e;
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

    private static LoginConfigurationSession.VerifiedSpawnPreparation verifiedPreparation(
            VerifiedOwner factory, Consumer<PreparedWorldPlay> publishOwner, VerifiedInput input) {
        Objects.requireNonNull(factory); Objects.requireNonNull(publishOwner);
        return new LoginConfigurationSession.VerifiedSpawnPreparation() {
            private final AtomicBoolean used = new AtomicBoolean();
            @Override protected LoginConfigurationSession.VerifiedPreparedSpawn prepareVerified(VerifiedPreparation verified)
                    throws IOException {
                if (!used.compareAndSet(false, true)) throw new IOException("verified preparation already used");
                var play = Objects.requireNonNull(factory.prepare(verified));
                if (play.admitted != verified.result()) throw new IOException("prepared owner did not use the verified admission");
                if (play.editable != null && play.editable.localSlotEnabled()) {
                    play.lease.close();
                    throw new IOException("prepared selected slot requires a local peer");
                }
                if (play.localPresence != null) {
                    play.lease.close();
                    throw new IOException("prepared player presence requires a local peer");
                }
                play.claimPeer();
                try {
                    publishOwner.accept(play);
                    return play.joinHandle(verified, play.spawn.prepare(play.admitted), input);
                } catch (IOException | RuntimeException failure) {
                    play.lease.close();
                    throw failure;
                }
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
                    @Override public void stopReading() throws IOException { peer.stopReading(); }
                };
                if (input == VerifiedInput.CLIENT_OPTIONS && dryWalking && peer.finish().result().forwardedAddress().isEmpty())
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

    /** Drive at the caller's recorded owner time in milliseconds. */
    public void tick(long now) {
        bindOwner();
        if (localPresence != null) localPresence.rejectReentry();
        if (stopped) throw new IllegalStateException("headless owner stopped");
        spawn.tick();
        if(combat!=null&&play.hasActivePreparedPlay()){
            combat.tick();
            vitals.tick(playDifficulty,naturalRegeneration).ifPresent(packet->play.emitPreparedPeer(List.of(packet)));
        }
        play.tick(now);
        if (localPresence != null && play.hasActivePreparedPlay()) localPresence.joined(entry.motion().snapshot());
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

    record PeerState(int entity,String dimension,calcite.wire.PlayPlayerListPacket.Entry tab,
                     AuthoritativeMovement.Snapshot motion,java.util.Map<calcite.game.PlayerInventory.Equipment,Stack> equipment) {
        PeerState { equipment=java.util.Map.copyOf(equipment); }
        PeerState(int entity,String dimension,calcite.wire.PlayPlayerListPacket.Entry tab,AuthoritativeMovement.Snapshot motion){
            this(entity,dimension,tab,motion,java.util.Map.of());
        }
    }

    @FunctionalInterface interface PeerInput {
        void receive(PeerState source,calcite.wire.PlayPeerInteraction.Request request)throws IOException;
    }
    @FunctionalInterface interface PeerCommand {
        Optional<List<byte[]>> execute(String command)throws IOException;
    }

    void withCohortCommand(PeerCommand command){
        if(peerUsed.get()||peerCommand!=null)throw new IllegalStateException("cohort command already bound");
        peerCommand=Objects.requireNonNull(command);
    }

    void withCohortCommandTree(BiFunction<PreparedCohortService.Player,calcite.wire.CommandTreePacket.Tree,
            calcite.wire.CommandTreePacket.Tree> tree){
        if(peerUsed.get()||commandTree!=null)throw new IllegalStateException("cohort command tree already bound");
        commandTree=Objects.requireNonNull(tree);
    }

    void withCohortInput(PeerInput input){
        if(peerUsed.get())throw new IllegalStateException("cohort input must be installed before admission");
        peerInput=Objects.requireNonNull(input);
    }

    void withCohortCollision(Predicate<calcite.game.Aabb> clear) {
        if(peerUsed.get())throw new IllegalStateException("cohort collision must be installed before admission");
        clearOfPlayers=Objects.requireNonNull(clear);
    }

    private LiveBlockUseIngress blockInput(String dimension)throws IOException {
        if(ticketWorld==null||stockInventory==null||entry==null)return null;
        var hooks=ticketWorld.liveHooks(dimension).orElse(null);
        if(hooks==null)return null;
        var realm=world.realms().stream().filter(r->r.name().equals(dimension)).findFirst()
                .orElseThrow(()->new IOException("unknown block dimension"));
        return new LiveBlockUseIngress(hooks.world(),hooks.blocks(),stockInventory,entry.motion()::snapshot,
                ()->entry.motion().snapshot().profile().body().pose()==calcite.game.PlayerPose.CROUCHING,
                realm.bounds().minY(),realm.bounds().maxY(),blockBorder(dimension),p->false,clearOfPlayers,hand->{});
    }

    private Predicate<calcite.game.BlockPos> blockBorder(String dimension) {
        var border=world.border(dimension);
        return p->{
            double half=border.oldSize()/2;
            return p.x()>=Math.max(-border.absoluteMaxSize(),border.x()-half)&&p.x()<Math.min(border.absoluteMaxSize(),border.x()+half)
                    &&p.z()>=Math.max(-border.absoluteMaxSize(),border.z()-half)&&p.z()<Math.min(border.absoluteMaxSize(),border.z()+half);
        };
    }

    private LiveDiggingIngress digInput(String dimension,LiveBlockUseIngress use)throws IOException {
        var hooks=ticketWorld.liveHooks(dimension).orElseThrow(()->new IOException("missing live block owner"));
        var realm=world.realms().stream().filter(r->r.name().equals(dimension)).findFirst().orElseThrow();
        return new LiveDiggingIngress(hooks.world(),stockInventory,use,entry.motion()::snapshot,blockBorder(dimension),
                entry.join().entityId(),realm.bounds().maxY());
    }

    /** Bind on the storage lane before publishing the verified owner. The level is used only on the tick owner. */
    void withTicketedWorld(PreparedCohortService.TicketedWorld world,PinnedVanillaRegistrySnapshot registry)throws IOException {
        if (peerUsed.get() || ticketWorld != null) throw new IllegalStateException("ticket world already bound");
        ticketShapes=MovementShapeCatalog.builtin();
        ticketRegistries=Objects.requireNonNull(registry);
        ticketWorld = Objects.requireNonNull(world);
    }

    /** Storage-lane preparation. The exact verified profile is retained by the landing. */
    SavedWorldStart.Landing prepareTicketedLanding(PreparedCohortService.Transfer request)throws IOException {
        if(ticketWorld==null)throw new IOException("transfer requires a ticketed world");
        return world.prepareLanding(admitted,request.dimension(),request.feet());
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
        var level=new PlayDimensionTransition.Level(world.border(request.dimension()),time,world.worldSpawn(),request.rain(),ticking,entry.tail().steps());
        var view=new PlayDimensionTransition.View(ticketBootstrap.commands(),tracked,level,entry.tail().inventory(),List.of(),List.of());
        var transfer=new PlaySavedRealmTransfer(ticketRegistries,landing,actor,view,request.facing(),VIEW_RADIUS,source);
        boolean moved=play.transferTicketedRealm(transfer,target,ticketCollision(request.dimension(),target));
        if(moved){ticketLevel=target;if(targetBlocks!=null)play.replaceTicketedBlocks(targetBlocks,targetDig);}
        return moved;
    }

    private AuthoritativeMovement.World ticketCollision(String dimension,TicketedStockLevel level) {
        var border=world.border(dimension);double half=border.oldSize()/2;
        var bounds=new BlockRaycast.Border(borderEdge(border.x()-half),borderEdge(border.z()-half),
                borderEdge(border.x()+half),borderEdge(border.z()+half));
        boolean overworld=dimension.equals("minecraft:overworld");
        return new MovementCollisionWorld(new LiveMovementGeometry(level::block,ticketShapes,bounds,
                overworld?-64:0,overworld?320:256));
    }

    private static double borderEdge(double value){return Math.max(-30_000_000,Math.min(30_000_000,value));}

    UUID peerId(){return admitted.profile().id();}

    /** Apply a paired, authorized ordinary attack on the shared world owner. */
    boolean attackPlayer(PreparedWorldPlay target,calcite.wire.PlayPeerInteraction.Request request)throws IOException {
        bindOwner();
        if(combat==null||target.combat==null||stockInventory==null||target.stockInventory==null
                ||!StockEquipmentSlots.simpleAttack(stockInventory.held())||!target.stockInventory.plainArmor()||combatTarget!=null)return false;
        combatTarget=target;
        try{return combat.interact(request);}finally{combatTarget=null;}
    }

    private final class Fighter implements LivePlayerCombat.Fighter {
        public int entity(){return entry.join().entityId();}
        public AuthoritativeMovement.Snapshot motion(){return entry.motion().snapshot();}
        public boolean alive(){return vitals!=null&&vitals.health()>0&&play.hasActivePreparedPlay();}
        public boolean mayHarm(LivePlayerCombat.Fighter target){
            return target instanceof PreparedWorldPlay.Fighter other&&other.ownerWorld()!=PreparedWorldPlay.this&&
                    currentDimension(entry.join().dimension()).equals(other.ownerWorld().currentDimension(other.ownerWorld().entry.join().dimension()));
        }
        private PreparedWorldPlay ownerWorld(){return PreparedWorldPlay.this;}
        public LivePlayerCombat.Attributes attackAttributes(){
            var m=motion();var v=m.physics().velocity();
            var conditions=new calcite.game.PlayerAttack.Conditions(true,m.physics().onGround(),0,false,false,false,
                    m.profile().posture().riding(),false,StockEquipmentSlots.sword(stockInventory.held()),v.x()*v.x()+v.z()*v.z(),0.1);
            var equipment=stockInventory.equipment();
            double speed=Math.clamp(StockEquipmentSlots.attribute(equipment,"minecraft:attack_speed",4),0.01,1024);
            float damage=(float)Math.clamp(StockEquipmentSlots.attribute(equipment,"minecraft:attack_damage",1),0,2048);
            return new LivePlayerCombat.Attributes(speed,damage,0,0,new calcite.game.PlayerAttack.Range(0,3,0),conditions,
                    m.profile().body().pose().eyeHeight(m.profile().body().scale()));
        }
        public calcite.game.PlayerHurt.Result hurt(float damage){
            var result=vitals.hit(damage,stockInventory);
            if(result.accepted())play.emitPreparedPeer(List.of(vitals.healthPacket()));
            return result;
        }
        public void damaged(LivePlayerCombat.Fighter source,calcite.game.PlayerAttack.Swing swing,calcite.game.PlayerHurt.Result result){}
    }

    private String currentDimension(String fallback){
        return play.currentSavedRealm().map(PlaySavedRealmTransfer.Anchor::dimension).orElse(fallback);
    }

    Optional<PeerState> peerState(){
        bindOwner();
        if(entry==null||!play.hasActivePreparedPlay())return Optional.empty();
        return Optional.of(new PeerState(entry.join().entityId(),currentDimension(entry.join().dimension()),entry.tail().self(),
                entry.motion().snapshot(),stockInventory==null?java.util.Map.of():stockInventory.equipment()));
    }

    boolean seesPeer(PeerState peer){
        bindOwner();
        var pos=peer.motion().position();
        return entry!=null&&currentDimension(entry.join().dimension()).equals(peer.dimension())&&
                play.preparedViewContains(calcite.world.ChunkPos.containing(pos.x(),pos.z()));
    }

    boolean seesChunk(String dimension,calcite.world.ChunkPos pos) {
        bindOwner();
        return entry != null && currentDimension(entry.join().dimension()).equals(dimension)
                && play.preparedViewContains(pos);
    }

    boolean sendPeer(List<byte[]> packets){bindOwner();return play.emitPreparedPeer(packets);}

    Optional<RuntimeException> localPresenceFault() {
        return localPresence == null ? Optional.empty() : localPresence.fault();
    }

    /** Stop and capture the owner snapshot without waiting for or writing on the storage lane. */
    @Override public void close() {
        bindOwner();
        if (localPresence != null) localPresence.rejectReentry();
        if (stopped) return;
        stopped = true;
        try { spawn.shutdownOnCoordinator(); }
        finally {
            try { play.shutdownOnCoordinator(); }
            finally { lease.close(); }
        }
    }

    /** Commit only after the peer's writer has drained, on the storage lane under the original world lease. */
    public void flush() throws IOException {
        if (finalized.get() != null) {
            if (!verifiedPlayDrained) throw new IOException("verified Play did not finish draining its transport");
        } else if (!localPlayDrained) {
            throw new IOException("local Play did not finish draining its writer");
        }
        lease.flush();
    }

    /** A closed configuration or an EOF before owner installation has no pose to persist. */
    boolean flushVerifiedPose() throws IOException {
        return flushVerifiedPose(true);
    }

    boolean flushVerifiedPose(boolean allowed) throws IOException {
        boolean save=allowed&&verifiedPlayDrained&&lease.hasDetachedWrite();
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
