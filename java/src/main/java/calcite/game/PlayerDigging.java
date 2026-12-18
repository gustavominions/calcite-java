package calcite.game;

import calcite.game.AuthoritativeMovement.Mode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/** Owner-thread block breaking state machine from Calcite's server/network.calx and world/digging.calx. */
public final class PlayerDigging {
    public static final int DESTROY_PROGRESS = 2019, DESTROY_PROGRESS_SOUND = 2020;
    private static final int RESTATE_MOST = 64, GAME_MASTERS = 2;
    private static final BlockPos ORIGIN = new BlockPos(0, 0, 0);

    public enum Action {
        START_DESTROY_BLOCK, CHANGE_DESTROY_DIRECTION, ABORT_DESTROY_BLOCK, STOP_DESTROY_BLOCK,
        DROP_ALL_ITEMS, DROP_ITEM, RELEASE_USE_ITEM, CANCEL_USE_ITEM, SWAP_ITEM_WITH_OFFHAND, STAB;

        public boolean digging() { return ordinal() <= STOP_DESTROY_BLOCK.ordinal(); }
    }

    public enum Result { NOT_LOADED, HANDLED, HANDLED_WITH_NEGATIVE_SEQUENCE, DELEGATED }
    public enum BreakOutcome { BROKEN, NOT_BROKEN, CANCELLED }

    public record Request(Action action, BlockPos block, int face, int sequence) {
        public Request {
            Objects.requireNonNull(action); Objects.requireNonNull(block);
            if (face < 0 || face > 255) throw new IllegalArgumentException("face is not an unsigned byte");
        }
    }

    public record View(int entity, int dimension, boolean clientLoaded, Vec3 feet, PlayerPose pose,
                       float scale, double range, Mode mode, boolean instabuild,
                       boolean mayBuild, int permissionLevel) {
        public View { Objects.requireNonNull(feet); Objects.requireNonNull(pose); Objects.requireNonNull(mode); }
    }

    public record Equipment(boolean itemsReady, Mining.Tool tool, Mining.Attributes attributes, boolean submerged,
                            boolean grounded, int hasteOrConduit, int fatigue, boolean debugStick) {
        public Equipment {
            if (itemsReady) Objects.requireNonNull(attributes);
        }
    }

    /** Appearance is separate from the logical mining template, as with plugin block states. */
    public record Cell(int state, int template, float hardness, boolean air, boolean gameMaster) {}
    public record Target(View player, BlockPos block, Cell state, Equipment equipment, boolean correctTool, boolean delayed) {}
    public record QueuedEntity(int dimension, BlockPos block) {}

    /** All logic retained across load/adoption, including the cancelled-STOP latch and pending ACK. */
    public record Snapshot(int ticks, boolean destroying, boolean stopCancelled, int start, BlockPos block,
                           int face, boolean delayed, BlockPos delayedBlock, int delayedStart, int lastStage,
                           int pendingAck, List<QueuedEntity> pendingEntities) {
        public Snapshot {
            Objects.requireNonNull(block); Objects.requireNonNull(delayedBlock);
            pendingEntities = List.copyOf(pendingEntities);
        }
    }

    public interface World {
        View player();
        Equipment equipment();
        /** Null if the owning level cannot provide this block yet. */
        Cell state(int dimension, BlockPos pos);
        int maximumY(int dimension);
        default boolean factsReady(int dimension) { return true; }
        default boolean demoOver(View player) { return false; }
        /** Optional current client-visible substitution; never expose the private state in a reply. */
        default OptionalInt hiddenState(View player, int dimension, BlockPos block) { return OptionalInt.empty(); }
        default long serverTick() { return 0; }
        default boolean spawnProtected(View player, BlockPos pos) { return false; }
        default boolean withinBorder(View player, BlockPos pos) { return true; }
        default boolean adventureCanBreak(View player, BlockPos pos, Cell cell) { return false; }
        default void acted(View player) {}
        default void markCarried(View player) {}
        default void spawnProtectionMessage(View player, BlockPos pos) {}
        default void hitBlock(View player, BlockPos pos, Cell state) {}
        default void refreshEntityPlacement(int dimension) {}
        default void afterAttackOrBreak(View player) {}
        default void flushLevelEvents(int dimension, View player) {}
        default void chooseDebugProperty(View player, BlockPos pos, Cell state) {}
        default void blockUpdated(int dimension, BlockPos pos) {}
        /** Prepare plugin cancellation before mutation; commit effects/loot and tool wear only when accepted. */
        BreakOutcome breakBlock(Target target);
        /** Apply staged plugin player/inventory writes after the break owner releases its transaction. */
        default void finishBreak(Target target, BreakOutcome outcome) {}
        default void sendUpdate(View player, BlockPos pos, int visibleState) {}
        default void sendAck(View player, int largestSequence) {}
        default void sendBlockEntity(View player, BlockPos pos) {}
        default void broadcastDestruction(View player, BlockPos pos, int stage) {}
        default void levelEvent(View player, int event, BlockPos pos, int data) {}
        default void warnAbortMismatch(View player, BlockPos previous, BlockPos given) {}
        default void suppressNegativeSequence(View player, int sequence) {}
        /** Non-digging player actions continue through their owning inventory/combat service. */
        default void otherPlayerAction(View player, Request request) {}
    }

    private final World world;
    private final Mining.Blocks mining;
    private int ticks, start, face, delayedStart, lastStage = -1, pendingAck = -1;
    private boolean destroying, delayed, stopCancelled;
    private BlockPos block = ORIGIN, delayedBlock = ORIGIN;
    private final List<QueuedEntity> pendingEntities = new ArrayList<>();
    private long restatedTick = Long.MIN_VALUE;
    private int restatedCount;

    public PlayerDigging(World world, Mining.Blocks mining) {
        this.world = Objects.requireNonNull(world);
        this.mining = Objects.requireNonNull(mining);
    }

    public Snapshot snapshot() {
        return new Snapshot(ticks, destroying, stopCancelled, start, block, face, delayed, delayedBlock, delayedStart,
                lastStage, pendingAck, pendingEntities);
    }

    public void restore(Snapshot s) {
        Objects.requireNonNull(s);
        ticks = s.ticks();
        destroying = s.destroying();
        stopCancelled = s.stopCancelled();
        start = s.start();
        block = s.block();
        face = s.face();
        delayed = s.delayed();
        delayedBlock = s.delayedBlock();
        delayedStart = s.delayedStart();
        lastStage = s.lastStage();
        pendingAck = s.pendingAck();
        pendingEntities.clear();
        pendingEntities.addAll(s.pendingEntities());
    }

    /** Network tick begins by acknowledging previous actions, then sending retained block entities. */
    public void beginNetworkTick() {
        View player = world.player();
        if (pendingAck > -1) {
            world.sendAck(player, pendingAck);
            pendingAck = -1;
        }
        var kept = List.copyOf(pendingEntities);
        pendingEntities.clear();
        if (kept.isEmpty() || !world.factsReady(player.dimension())) return;
        for (QueuedEntity entry : kept) {
            if (entry.dimension() == player.dimension()) sendKeptEntity(player, entry.block());
        }
    }

    public Result receive(Request request) {
        Objects.requireNonNull(request);
        View player = world.player();
        if (!player.clientLoaded()) return Result.NOT_LOADED;
        world.acted(player);
        world.markCarried(player);
        if (!request.action().digging()) {
            world.otherPlayerAction(player, request);
            return Result.DELEGATED;
        }
        blockAction(player, request.block(), request.action(), request.face() % 6);
        if (request.sequence() < 0) world.suppressNegativeSequence(player, request.sequence());
        else if (request.sequence() > pendingAck) pendingAck = request.sequence();
        View after = world.player();
        world.afterAttackOrBreak(after);
        world.flushLevelEvents(player.dimension(), after);
        return request.sequence() < 0 ? Result.HANDLED_WITH_NEGATIVE_SEQUENCE : Result.HANDLED;
    }

    private void blockAction(View player, BlockPos at, Action action, int direction) {
        if (world.demoOver(player) || !world.factsReady(player.dimension())) return;
        if (!Mining.blockInReach(at, player.feet(), player.pose(), player.scale(), player.range(), 1)) {
            if (destroying && action == Action.ABORT_DESTROY_BLOCK) abort(player, at);
            return;
        }
        if (at.y() > world.maximumY(player.dimension())) {
            sendBlock(player, at);
            return;
        }
        if (action == Action.START_DESTROY_BLOCK && world.hiddenState(player, player.dimension(), at).isPresent()) {
            sendBlock(player, at);
            return;
        }
        switch (action) {
            case START_DESTROY_BLOCK -> start(player, at, direction);
            case CHANGE_DESTROY_DIRECTION -> face = direction;
            case ABORT_DESTROY_BLOCK -> abort(player, at);
            case STOP_DESTROY_BLOCK -> stop(player, at);
            default -> throw new IllegalStateException("non-dig action entered block handler");
        }
    }

    private void start(View player, BlockPos at, int direction) {
        int dim = player.dimension();
        if (world.spawnProtected(player, at)) {
            world.spawnProtectionMessage(player, at);
            return;
        }
        if (!world.withinBorder(player, at)) {
            sendBlock(player, at);
            return;
        }
        if (player.instabuild()) {
            destroyAndAck(at);
            return;
        }
        Cell state = world.state(dim, at);
        if (state == null) return;
        if (restricted(player, at, state)) {
            sendBlock(player, at);
            return;
        }
        start = ticks;
        float progress = 1;
        if (!state.air()) {
            world.refreshEntityPlacement(dim);
            world.hitBlock(player, at, state);
            world.afterAttackOrBreak(world.player());
            world.flushLevelEvents(dim, world.player());
            progress = progress(state);
        }
        if (!state.air() && progress >= 1) {
            destroyAndAck(at);
            return;
        }
        if (destroying) sendBlock(world.player(), block);
        destroying = true;
        stopCancelled = false;
        block = at;
        face = direction;
        lastStage = (int) (progress * 10F);
        world.broadcastDestruction(world.player(), at, lastStage);
    }

    private void stop(View player, BlockPos at) {
        if (stopCancelled || !at.equals(block)) return;
        int spent = ticks - start;
        Cell state = world.state(player.dimension(), at);
        if (state == null || state.air()) return;
        if (progress(state) * (float) (spent + 1) >= .7F) {
            destroying = false;
            world.broadcastDestruction(player, at, -1);
            destroyAndAck(at);
            return;
        }
        if (!delayed) {
            destroying = false;
            delayed = true;
            delayedBlock = at;
            delayedStart = start;
        }
    }

    private void abort(View player, BlockPos at) {
        destroying = false;
        if (!block.equals(at)) {
            world.warnAbortMismatch(player, block, at);
            world.broadcastDestruction(player, block, -1);
        }
        world.broadcastDestruction(player, at, -1);
    }

    /** Called by the owner after the packet acknowledgements at the start of its tick. */
    public void tickGameMode() {
        ++ticks;
        View player = world.player();
        int dim = player.dimension();
        if (!world.factsReady(dim)) return;
        if (delayed) {
            Cell live = world.state(dim, delayedBlock);
            if (live == null) return;
            if (live.air()) {
                delayed = false;
                return;
            }
            if (increment(player, delayedBlock, live, ticks - delayedStart) >= 1) {
                delayed = false;
                destroy(delayedBlock, true);
                world.afterAttackOrBreak(world.player());
            }
        } else if (destroying) {
            Cell live = world.state(dim, block);
            if (live == null) return;
            if (live.air()) {
                world.broadcastDestruction(player, block, -1);
                lastStage = -1;
                destroying = false;
                return;
            }
            int spent = ticks - start;
            float progress = increment(player, block, live, spent);
            if (progress >= 0 && progress <= 1) {
                world.levelEvent(player, spent % 4 == 0 ? DESTROY_PROGRESS_SOUND : DESTROY_PROGRESS, block, face);
            }
        }
    }

    private float increment(View player, BlockPos at, Cell live, int spent) {
        float progress = progress(live) * (float) (spent + 1);
        int stage = (int) (progress * 10F);
        if (stage != lastStage) {
            world.broadcastDestruction(player, at, stage);
            lastStage = stage;
        }
        return progress;
    }

    private float progress(Cell state) {
        Equipment e = world.equipment();
        if (!e.itemsReady()) return 0;
        return mining.progress(e.tool(), state.template(), e.attributes(), e.submerged(), e.grounded(),
                e.hasteOrConduit(), e.fatigue(), state.hardness());
    }

    private boolean restricted(View player, BlockPos at, Cell state) {
        return player.mode() == Mode.SPECTATOR
                || player.mode() == Mode.ADVENTURE && !player.mayBuild()
                && (!world.equipment().itemsReady() || !world.adventureCanBreak(player, at, state));
    }

    private void destroyAndAck(BlockPos at) {
        BreakOutcome outcome = destroy(at, false);
        if (outcome == BreakOutcome.BROKEN) return;
        View player = world.player();
        if (!world.factsReady(player.dimension())) return;
        sendBlock(player, at);
        if (outcome == BreakOutcome.CANCELLED) pendingEntities.add(new QueuedEntity(player.dimension(), at));
    }

    private BreakOutcome destroy(BlockPos at, boolean wasDelayed) {
        View player = world.player();
        int dim = player.dimension();
        Equipment equipped = world.equipment();
        if (!equipped.itemsReady()) return BreakOutcome.NOT_BROKEN;
        world.refreshEntityPlacement(dim);
        if (!world.factsReady(dim)) return BreakOutcome.NOT_BROKEN;
        Cell state = world.state(dim, at);
        if (state == null) return BreakOutcome.NOT_BROKEN;
        if (equipped.debugStick()) {
            if (player.instabuild() && player.permissionLevel() >= GAME_MASTERS) world.chooseDebugProperty(player, at, state);
            return BreakOutcome.NOT_BROKEN;
        }
        if (!Mining.canDestroy(equipped.tool(), player.instabuild())) return BreakOutcome.NOT_BROKEN;
        boolean correct = mining.correctTool(state.template(), equipped.tool());
        if (state.gameMaster() && !(player.instabuild() && player.permissionLevel() >= GAME_MASTERS)) {
            world.blockUpdated(dim, at);
            return BreakOutcome.NOT_BROKEN;
        }
        if (restricted(player, at, state)) return BreakOutcome.NOT_BROKEN;
        var target = new Target(player, at, state, equipped, correct, wasDelayed);
        BreakOutcome outcome = Objects.requireNonNull(world.breakBlock(target));
        if (outcome == BreakOutcome.CANCELLED) {
            if (block.equals(at)) {
                destroying = false;
                stopCancelled = true;
            }
            if (delayed && delayedBlock.equals(at)) delayed = false;
            if (wasDelayed) {
                world.broadcastDestruction(player, at, -1);
                sendBlock(player, at);
                sendKeptEntity(player, at);
            }
        }
        world.finishBreak(target, outcome);
        return outcome;
    }

    private void sendBlock(View player, BlockPos at) {
        int dim = player.dimension();
        Cell known = world.state(dim, at);
        if (known == null) return;
        OptionalInt masked = world.hiddenState(player, dim, at);
        if (masked.isPresent()) {
            long now = world.serverTick();
            if (restatedTick != now) {
                restatedTick = now;
                restatedCount = 0;
            }
            if (restatedCount >= RESTATE_MOST) return;
            restatedCount++;
        }
        world.sendUpdate(player, at, masked.orElse(known.state()));
    }

    private void sendKeptEntity(View player, BlockPos at) {
        int dim = player.dimension();
        if (world.hiddenState(player, dim, at).isEmpty() && world.state(dim, at) != null) world.sendBlockEntity(player, at);
    }

    /** Destruction stages reach other players of the same level at strictly less than 32 blocks. */
    public static boolean shouldSeeDestruction(View miner, View observer, BlockPos block) {
        if (miner.dimension() != observer.dimension() || miner.entity() == observer.entity()) return false;
        Vec3 p = observer.feet();
        double dx = block.x() - p.x(), dy = block.y() - p.y(), dz = block.z() - p.z();
        return dx * dx + dy * dy + dz * dz < 1024;
    }
}
