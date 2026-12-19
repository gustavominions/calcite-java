package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayMotionBinding;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayerBlockUse.BlockResult;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerBlockUse.Interaction;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ProtocolException;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayMovementPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.BlockPos;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.SavedChunkFeed;
import calcite.world.SavedWorldStart;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** A local, already admitted Survival player with fixed stock and one prepared editable column. */
public final class PreparedWorldEdit implements AutoCloseable {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final int STONE = VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));

    public record Join(AuthoritativeMovement.Teleport teleport, ChunkPacket center) {}
    private record StagedUse(PlayBlockUsePackets.UseItemOn action, boolean cancelledInteraction) {}

    private final Result admission;
    private final SavedWorldStart world;
    private final SavedWorldStart.PlayerSession lease;
    private final SavedWorldStart.Prepared saved;
    private final SavedOrdinaryPlacement.Site approvedSite;
    private final AtomicReference<Thread> owner = new AtomicReference<>();
    private SavedWorldStart.EditableCohort cohort;
    private PlayerInventory<Stack> stock;
    private StockHeldPlacement hand;
    private PlayMotionBinding motion;
    private PlayDigIngress dig;
    private PlaySavedRealmTransfer.Anchor anchor;
    private SavedChunkFeed.Dimension bounds;
    private PlayLevelInfoPackets.Border border;
    private ChunkPos center;
    private IOException failure;
    private boolean closed;
    private StagedUse queuedUse, activeUse;
    private boolean peerUseReceived;
    private Stack lastSent;
    private int contentState;
    private PreparedWorldPlay.LocalSlotVeto localSlotVeto;

    /** Claim and read the editable cohort on the storage lane. Never opens a connection or verifies a profile. */
    public static PreparedWorldEdit prepare(SavedWorldStart world, Result admission, SavedOrdinaryPlacement.Site approvedSite)
            throws IOException {
        Objects.requireNonNull(approvedSite);
        var lease = world.reserveEditablePlayer(admission);
        try { return new PreparedWorldEdit(world, admission, lease, lease.prepare(), approvedSite); }
        catch (IOException | RuntimeException error) { lease.close(); throw error; }
    }

    PreparedWorldEdit(SavedWorldStart world, Result admission, SavedWorldStart.PlayerSession lease,
                      SavedWorldStart.Prepared saved, SavedOrdinaryPlacement.Site approvedSite) {
        this.world = world;
        this.admission = admission;
        this.lease = lease;
        this.saved = saved;
        this.approvedSite = approvedSite;
    }

    public Join join(int entity, LongSupplier random) throws IOException {
        bindOwner();
        if (closed || center != null || entity <= 0) throw new IllegalStateException("editable local join not available");
        var placement = saved.begin(admission, random);
        if (placement.tick() != PlayerPlacement.State.READY) throw new IOException("editable local spawn is not prepared");
        var joined = placement.commit(() -> entity);
        var p = joined.position();
        var pos = new Vec3(p.x(), p.y(), p.z());
        var angles = new AuthoritativeMovement.Angles(joined.rotation().yaw(), joined.rotation().pitch());
        var player = new AuthoritativeMovement(saved.collision(admission, joined), pos, angles);
        var warp = player.teleport(pos, angles);
        prepareCommitted(joined, player);
        activate(joined);
        return new Join(warp, saved.packet(center).orElseThrow());
    }

    void prepareCommitted(PlayerPlacement.Join joined, AuthoritativeMovement player) throws IOException {
        bindOwner();
        if (!joined.dimension().equals(OVERWORLD) || joined.mode() != PlayJoinPackets.GameMode.SURVIVAL ||
                !joined.abilities().equals(PlayJoinPackets.Abilities.of(PlayJoinPackets.GameMode.SURVIVAL)) ||
                closed || center != null)
            throw new IOException("editable local owner requires ordinary Overworld survival");
        center = joined.chunk();
        bounds = world.realms().stream().filter(r -> r.name().equals(OVERWORLD)).findFirst().orElseThrow().bounds();
        border = saved.border(admission, joined);
        stock = StockPlayerSlots.restore(joined.savedData());
        cohort = saved.editable(admission, joined);
        hand = new StockHeldPlacement(stock, joined.selectedSlot(), cohort.lighting(), (click, destination, box) ->
                click.state() == STONE && owns(destination) && insideBorder(destination) &&
                        approvedSite.allows(click, destination, box));
        motion = new PlayMotionBinding(player, () -> AuthoritativeMovement.Rules.DEFAULT, () -> true);
        dig = PlayDigIngress.savedPlacement(cohort, this::blockUse);
    }

    PlaySavedRealmTransfer.Anchor activate(PlayerPlacement.Join joined) throws IOException {
        bindOwner();
        dig.attach();
        return anchor = saved.realmAnchor(admission, joined);
    }

    PlayMotionBinding movement() { live(); return motion; }

    void installProjection(PlaySavedRealmTransfer.Anchor same, PlayMotionBinding movement, SavedChunkViewSource chunks) {
        live();
        if (same != anchor || motion != movement || !dig.boundSavedEdit(same))
            throw new IllegalArgumentException("editable local playback differs from the committed owner");
        dig.bindSavedProjection(chunks);
    }

    PlayContainerPackets.ContentUpdate<Stack> initialStock() {
        bindOwner();
        if (contentState != 0) throw new IllegalStateException("editable stock content already initialized");
        var initial = stockContent(1);
        stockSent(initial);
        return initial;
    }

    private PlayContainerPackets.ContentUpdate<Stack> stockContent(int state) {
        var slots = new ArrayList<Stack>(PlayerInventory.MENU_SLOTS);
        for (int i = 0; i < PlayerInventory.MENU_SLOTS; i++) slots.add(stock.menuSlot(i));
        return new PlayContainerPackets.ContentUpdate<>(0, state, slots, null);
    }

    private void stockSent(PlayContainerPackets.ContentUpdate<Stack> sent) {
        contentState = sent.state();
        lastSent = sent.slots().get(36 + hand.selected());
    }

    void stage(PlayBlockUsePackets.UseItemOn use) { stage(use, false); }

    /** Stages this local use with an already-settled event-12 veto. No plugin is called. */
    public void stageCancelledInteraction(PlayBlockUsePackets.UseItemOn use) { stage(use, true); }

    private void stage(PlayBlockUsePackets.UseItemOn use, boolean cancelledInteraction) {
        live();
        if (queuedUse != null || activeUse != null) throw new IllegalStateException("one editable local use per Play tick");
        if (cancelledInteraction) {
            var current = motion.snapshot();
            if (!current.loaded() || current.awaitingTeleport())
                throw new IllegalStateException("settled cancellation requires ready local Play");
        }
        queuedUse = new StagedUse(Objects.requireNonNull(use), cancelledInteraction);
    }

    void beginPlayback(Consumer<byte[]> out, Predicate<ChunkPos> sent) {
        dig.beginNetworkTick(out, sent);
        peerUseReceived = false;
    }

    void optIntoLocalSlot(PreparedWorldPlay.LocalSlotVeto veto) {
        if (owner.get() != null || localSlotVeto != null) throw new IllegalStateException("local slot route already bound");
        localSlotVeto = Objects.requireNonNull(veto);
    }

    boolean localSlotEnabled() { return localSlotVeto != null; }

    void receiveLocalSlot(Result source, byte[] body, Consumer<byte[]> out, Predicate<ChunkPos> sent) throws IOException {
        live();
        if (localSlotVeto == null || source != admission)
            throw new ProtocolException("local selected slot is not authorized by this owner");
        if (!(PlayHeldInputPackets.read(body) instanceof PlayHeldInputPackets.Carried carried))
            throw new ProtocolException("prepared selected slot requires a carried-item packet");
        var current = motion.snapshot();
        if (!current.loaded() || current.awaitingTeleport() || !sent.test(center)) return;
        checkCenter(current);
        int previous = hand.selected(), requested = carried.slot();
        if (requested < 0 || requested >= PlayerInventory.HOTBAR_SLOTS || previous == requested) return;
        if (localSlotVeto.keep(admission.profile().id(), anchor.entity(), current, previous, requested)) {
            out.accept(PlayJoinPackets.writeHeldSlot(previous));
            return;
        }
        if (!hand.select(requested)) throw new IllegalStateException("validated local slot was refused");
        // Only selection changed; the complete stock was already sent and no block use is admitted here.
        lastSent = stock.selected(requested);
    }

    void receivePeerPlacement(byte[] body, Consumer<byte[]> out, Predicate<ChunkPos> sent) throws IOException {
        live();
        var current = motion.snapshot();
        if (!current.loaded() || current.awaitingTeleport() || !sent.test(center)) {
            PlayBlockUsePackets.read(body);
            return;
        }
        if (peerUseReceived) throw new ProtocolException("multiple uses in one prepared owner turn");
        peerUseReceived = true;
        dig.receive(PlayBlockUsePackets.USE_ITEM_ON_PACKET_ID, body, out, sent);
    }

    void applyStaged(Consumer<byte[]> out, Predicate<ChunkPos> sent) throws IOException {
        if (queuedUse == null) return;
        var use = queuedUse;
        queuedUse = null;
        if (!sent.test(center)) throw new IOException("editable local use requires its sent center column");
        if (activeUse != null) throw new IllegalStateException("local use already in progress");
        activeUse = use;
        try {
            dig.receive(PlayBlockUsePackets.USE_ITEM_ON_PACKET_ID, PlayBlockUsePackets.write(use.action()), out, sent);
        } finally {
            activeUse = null;
        }
    }

    void broadcastStock(Consumer<byte[]> out) throws IOException {
        // No other slot or menu can mutate in this fixed-hand route.
        var current = stock.selected(hand.selected());
        if (!Objects.equals(lastSent, current)) {
            contentState = (contentState + 1) & 32767;
            out.accept(PlayContainerPackets.writeSlot(new PlayContainerPackets.SlotUpdate<>(
                    0, contentState, (short) (36 + hand.selected()), current), ScalarItemStacks.builtin().stockLiteralCodec()));
            lastSent = current;
        }
    }

    void drainPlayback(Result source, BoundedPlayTranscript.CloseInfo close) throws IOException {
        live();
        closed = true;
        queuedUse = null;
        lease.drainedEditedStock(source, close, stock, null, hand.selected());
    }

    /** One local owner turn with already supplied typed inputs and bounded center-column corrections. */
    public List<byte[]> tick(List<PlayMovementPackets.Inbound> moves, Optional<PlayBlockUsePackets.UseItemOn> use) throws IOException {
        live();
        try {
            if (use.isPresent()) stage(use.orElseThrow());
            var out = new ArrayList<byte[]>();
            motion.beginOwnerTick();
            dig.beginNetworkTick(out::add, center::equals);
            for (var move : List.copyOf(moves)) checkMove(motion.receive(move), out);
            applyStaged(out::add, center::equals);
            checkMove(motion.endOwnerTick(true), out);
            return List.copyOf(out);
        } catch (IOException | RuntimeException error) {
            queuedUse = null;
            failure = error instanceof IOException io ? io : new IOException("editable local tick failed", error);
            throw failure;
        }
    }

    public Optional<Stack> held() {
        live();
        return Optional.ofNullable(hand.held(Hand.MAIN)).map(StockHeldPlacement.Held::stack);
    }

    private void checkMove(PlayMotionBinding.Reply reply, List<byte[]> out) throws IOException {
        if (reply.disconnectKey() != null) throw new IOException(reply.disconnectKey());
        checkCenter(reply.snapshot());
        var correction = reply.correctionPacket();
        if (correction != null) out.add(correction);
    }

    void checkCenter(AuthoritativeMovement.Snapshot player) throws IOException {
        var pos = player.position();
        if (!center.equals(ChunkPos.containing(pos.x(), pos.z()))) throw new IOException("editable player left the center column");
    }

    private PlayerBlockUse<StockHeldPlacement.Held, Void> blockUse(PlayDigIngress.Effects effects) {
        return new PlayerBlockUse<>(new PlayerBlockUse.World<>() {
            public PlayerBlockUse.View player() {
                var current = motion.snapshot();
                var body = current.profile().body();
                return new PlayerBlockUse.View(0, current.loaded(), current.position(), body.pose(), body.scale(),
                        4.5, current.profile().mode(), current.awaitingTeleport(), false, false);
            }
            public StockHeldPlacement.Held held(Hand which) { return hand.held(which); }
            public OptionalInt blockAt(int dimension, calcite.game.BlockPos pos) {
                var at = block(pos);
                return owns(at) ? OptionalInt.of(cohort.lighting().blockState(at)) : OptionalInt.empty();
            }
            public int minimumY(int dimension) { return bounds.minY(); }
            public int maximumY(int dimension) { return bounds.maxY() - 1; }
            public String itemId(StockHeldPlacement.Held held) { return StockItemData.name(held.stack().item()); }
            public Void preparePlacement(Interaction<StockHeldPlacement.Held> click) { return null; }
            public BlockResult useWithItem(Interaction<StockHeldPlacement.Held> click, Void ignored,
                                           PlayerBlockUse.Effects<StockHeldPlacement.Held> use) { return BlockResult.PASS; }
            public BlockResult useWithoutItem(Interaction<StockHeldPlacement.Held> click, Void ignored,
                                              PlayerBlockUse.Effects<StockHeldPlacement.Held> use) { return BlockResult.PASS; }
            public boolean useItem(Interaction<StockHeldPlacement.Held> click, Void ignored,
                                   PlayerBlockUse.Effects<StockHeldPlacement.Held> use) {
                var edit = hand.place(click, player());
                edit.ifPresent(effects::edited);
                return edit.isPresent();
            }
            public boolean withinBorder(int dimension, calcite.game.BlockPos at) { return insideBorder(block(at)); }
            public boolean blockItem(StockHeldPlacement.Held held) { return hand.supports(held); }
            public boolean listensForInteraction() { return activeUse != null && activeUse.cancelledInteraction(); }
            public boolean interactionCancelled(PlayerBlockUse.Hit hit) { return listensForInteraction(); }
            public void sendInventory() {
                var repair = stockContent((contentState + 1) & 32767);
                effects.correctStock(repair);
                stockSent(repair);
            }
            public void sendBlockIn(int dimension, calcite.game.BlockPos pos) {
                blockAt(dimension, pos).ifPresent(state -> effects.correct(block(pos), state));
            }
            public void acknowledge(int sequence) { effects.acknowledge(sequence); }
        });
    }

    private boolean owns(BlockPos pos) {
        return center.equals(pos.chunk()) && pos.y() >= bounds.minY() && pos.y() < bounds.maxY();
    }

    private boolean insideBorder(BlockPos at) {
        double half = border.oldSize() / 2.0, reach = border.absoluteMaxSize();
        return at.x() >= Math.max(-reach, border.x() - half) && at.x() < Math.min(reach, border.x() + half) &&
                at.z() >= Math.max(-reach, border.z() - half) && at.z() < Math.min(reach, border.z() + half);
    }

    private static BlockPos block(calcite.game.BlockPos pos) { return new BlockPos(pos.x(), pos.y(), pos.z()); }

    /** A failed owner never writes. A dirty failed edit keeps the existing saved-world fence. */
    public void abort() throws IOException { finish(BoundedPlayTranscript.CloseReason.OWNER_FAILURE); }

    @Override public void close() throws IOException {
        finish(failure == null ? BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN : BoundedPlayTranscript.CloseReason.OWNER_FAILURE);
    }

    private void finish(BoundedPlayTranscript.CloseReason reason) throws IOException {
        bindOwner();
        if (closed) return;
        closed = true;
        queuedUse = null;
        try {
            if (anchor != null) {
                var close = new BoundedPlayTranscript.CloseInfo(reason, motion.snapshot(),
                        Optional.ofNullable(failure), Optional.of(anchor));
                lease.drainedEditedStock(admission, close, stock, null, hand.selected());
            }
        } finally { lease.close(); }
    }

    /** Commit detached block/light and stock/pose changes on the caller's storage lane. */
    public void flush() throws IOException { lease.flush(); }

    private void live() {
        if (owner.get() != Thread.currentThread() || anchor == null || closed || failure != null)
            throw new IllegalStateException("editable local owner is not active here");
    }

    private void bindOwner() {
        var here = Thread.currentThread();
        if (!owner.compareAndSet(null, here) && owner.get() != here)
            throw new IllegalStateException("editable local owner thread changed");
    }
}
