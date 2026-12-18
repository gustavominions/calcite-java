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
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayMovementPackets;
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
import java.util.function.LongSupplier;

/** A local, already admitted Survival player with fixed stock and one prepared editable column. */
public final class PreparedWorldEdit implements AutoCloseable {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final int STONE = VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));

    public record Join(AuthoritativeMovement.Teleport teleport, ChunkPacket center) {}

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

    /** Claim and read the editable cohort on the storage lane. Never opens a connection or verifies a profile. */
    public static PreparedWorldEdit prepare(SavedWorldStart world, Result admission, SavedOrdinaryPlacement.Site approvedSite)
            throws IOException {
        Objects.requireNonNull(approvedSite);
        var lease = world.reserveEditablePlayer(admission);
        try { return new PreparedWorldEdit(world, admission, lease, lease.prepare(), approvedSite); }
        catch (IOException | RuntimeException error) { lease.close(); throw error; }
    }

    private PreparedWorldEdit(SavedWorldStart world, Result admission, SavedWorldStart.PlayerSession lease,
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
        if (!joined.dimension().equals(OVERWORLD) || joined.mode() != PlayJoinPackets.GameMode.SURVIVAL ||
                !joined.abilities().equals(PlayJoinPackets.Abilities.of(PlayJoinPackets.GameMode.SURVIVAL)))
            throw new IOException("editable local owner requires ordinary Overworld survival");
        center = joined.chunk();
        var packet = saved.packet(center).orElseThrow();
        bounds = world.realms().stream().filter(r -> r.name().equals(OVERWORLD)).findFirst().orElseThrow().bounds();
        border = saved.border(admission, joined);
        stock = StockPlayerSlots.restore(joined.savedData());
        cohort = saved.editable(admission, joined);
        hand = new StockHeldPlacement(stock, joined.selectedSlot(), cohort.lighting(), (click, destination, box) ->
                click.state() == STONE && owns(destination) && insideBorder(destination) &&
                        approvedSite.allows(click, destination, box));
        var p = joined.position();
        var pos = new Vec3(p.x(), p.y(), p.z());
        var angles = new AuthoritativeMovement.Angles(joined.rotation().yaw(), joined.rotation().pitch());
        var player = new AuthoritativeMovement(saved.collision(admission, joined), pos, angles);
        var warp = player.teleport(pos, angles);
        motion = new PlayMotionBinding(player, () -> AuthoritativeMovement.Rules.DEFAULT, () -> true);
        dig = PlayDigIngress.savedPlacement(cohort, this::blockUse);
        dig.attach();
        anchor = saved.realmAnchor(admission, joined);
        return new Join(warp, packet);
    }

    /** One local owner turn with already supplied typed inputs. Only center-column block updates and ACKs are exposed. */
    public List<byte[]> tick(List<PlayMovementPackets.Inbound> moves, Optional<PlayBlockUsePackets.UseItemOn> use) throws IOException {
        live();
        try {
            var out = new ArrayList<byte[]>();
            motion.beginOwnerTick();
            dig.beginNetworkTick(out::add, center::equals);
            for (var move : List.copyOf(moves)) checkMove(motion.receive(move), out);
            if (use.isPresent()) {
                dig.receive(PlayBlockUsePackets.USE_ITEM_ON_PACKET_ID, PlayBlockUsePackets.write(use.orElseThrow()),
                        out::add, center::equals);
            }
            checkMove(motion.endOwnerTick(true), out);
            return List.copyOf(out);
        } catch (IOException | RuntimeException error) {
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
        var pos = reply.snapshot().position();
        if (!center.equals(ChunkPos.containing(pos.x(), pos.z()))) throw new IOException("editable player left the center column");
        var correction = reply.correctionPacket();
        if (correction != null) out.add(correction);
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
