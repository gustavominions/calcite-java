package calcite.game;

import calcite.game.AuthoritativeMovement.Mode;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Owner-thread UseItemOn dispatch from pinned Calcite server/network.calx.
 * World, inventory, plugin, and transport mutations are made by the connection's owning level.
 * S carries an immutable stack snapshot, P the world's placement evaluation.
 */
public final class PlayerBlockUse<S, P> {
    public enum Hand {
        MAIN, OFF;
        static Hand fromWire(int id) { return id == 1 ? OFF : MAIN; }
    }

    public enum Face {
        DOWN(0, -1, 0), UP(0, 1, 0), NORTH(0, 0, -1), SOUTH(0, 0, 1), WEST(-1, 0, 0), EAST(1, 0, 0);
        private final int dx, dy, dz;

        Face(int dx, int dy, int dz) { this.dx = dx; this.dy = dy; this.dz = dz; }
        static Face fromWire(int id) { return values()[Math.floorMod(id, 6)]; }
        public BlockPos neighbor(BlockPos pos) { return pos.offset(dx, dy, dz); }
    }

    public enum Result {
        NOT_LOADED, NEGATIVE_SEQUENCE, DISABLED_ITEM, OUT_OF_REACH, BAD_HIT, HIDDEN, ABOVE_LIMIT,
        BELOW_LIMIT, PROTECTED, AWAITING_OR_OUTSIDE_BORDER, PLUGIN_CORRECTION, PASS, CONSUMED
    }

    public enum BlockResult { REFUSED, DONE, EMPTY, PASS }
    public enum Trigger { ITEM_USED_ON_BLOCK, DEFAULT_BLOCK_USE, ANY_BLOCK_USE }

    /** Raw cursor offsets from the clicked block's minimum corner. The border hit bit is unused. */
    public record Request(int hand, BlockPos pos, int direction, float x, float y, float z,
                          boolean inside, boolean border, int sequence) {
        public Request { Objects.requireNonNull(pos); }
    }

    public record View(int dimension, boolean loaded, Vec3 feet, PlayerPose pose, float scale,
                       double blockRange, Mode mode, boolean awaiting, boolean shift, boolean virtualMenu) {
        public View { Objects.requireNonNull(feet); Objects.requireNonNull(pose); Objects.requireNonNull(mode); }
    }

    public record Hit(int dimension, BlockPos pos, Hand hand, Face face, Vec3 location, boolean inside) {}
    public record Swing(int kind, int duration) {}
    public record Interaction<S>(Hit hit, View player, int state, S held, S offhand, boolean suppressed) {}

    /** Mutable only for one click; original-stack replacement is distinct from a null snapshot. */
    public static final class Effects<S> {
        private boolean serverSwing, quiet, replaced;
        private S original;
        public void serverSwing() { serverSwing = true; }
        public void quiet() { quiet = true; }
        public boolean replaced() { return replaced; }
        public void replace(S previous) { replaced = true; original = previous; }
    }

    public interface World<S, P> {
        View player();
        S held(Hand hand);
        OptionalInt blockAt(int dimension, BlockPos pos);
        int minimumY(int dimension);
        int maximumY(int dimension);
        /** Registry key for a nonempty stack; use an empty string for an unregistered item. */
        String itemId(S stack);
        P preparePlacement(Interaction<S> click);
        BlockResult useWithItem(Interaction<S> click, P placement, Effects<S> effects);
        BlockResult useWithoutItem(Interaction<S> click, P placement, Effects<S> effects);
        boolean useItem(Interaction<S> click, P placement, Effects<S> effects);
        /** Emit the client-visible state; use the connection's shared masking and restatement cap. */
        void sendBlockIn(int dimension, BlockPos pos);

        default boolean factsReady(int dimension) { return true; }
        default boolean placementReady() { return true; }
        default boolean enabled(S stack, int dimension) { return true; }
        default boolean hidden(int dimension, BlockPos pos) { return false; }
        default boolean spawnProtected(int dimension, BlockPos pos) { return false; }
        default boolean withinBorder(int dimension, BlockPos pos) { return true; }
        default boolean listensForInteraction() { return false; }
        default boolean interactionCancelled(Hit hit) { return false; }
        /** A verified owner may expose an otherwise unavailable hand only
         * for this already range/border/protection checked interaction. */
        default void prepareHeldInteraction(Hit hit) {}
        default boolean demoOver() { return false; }
        default boolean cooling(S stack) { return false; }
        default boolean blockItem(S stack) { return false; }
        /** Shared max-sequence accumulator; tick owner sends/clears it with other block predictions. */
        void acknowledge(int sequence);
        default void markCarried() {}
        default void suppressNegativeSequence(int sequence) {}
        default void warnBadHit(Hit hit) {}
        default void acted() {}
        default void refreshEntityPlacement(int dimension) {}
        default void buildLimit(boolean high, int limit) {}
        default void spawnProtectionMessage(BlockPos at) {}
        default void sendInventory() {}
        default Swing interactAnimation(Hand hand) { return new Swing(1, 6); }
        /** A true means a provider was found, even if its actual opening is refused. */
        default boolean openSpectatorMenu(Hit hit, int state) { return false; }
        default boolean useSpectatorPortal(Hit hit, int state) { return false; }
        /** True when a custom block handled this before its native template. */
        default boolean customBlockUse(Interaction<S> click, P placement, Effects<S> effects) { return false; }
        /** Includes any cancellable owner action; a refusal is not a pass to the held item. */
        default boolean applyHandEffects(Interaction<S> click, P placement, Effects<S> effects) { return true; }
        default void makeDrops() {}
        default void flushLevelEvents(int dimension) {}
        default void afterItemUse(Hand hand, S original) {}
        default void trigger(Trigger kind, BlockPos block, S stack) {}
        /** Mirrors swingAndResetAttackStrength: ignore the swing if its owner cannot start it. */
        default void swingAndReset(Hand hand, Swing swing, boolean toSelf) {}
    }

    private static final double HIT_LIMIT = 1.0000001;
    private static final Set<String> ATTEMPTS = Set.of(
            "minecraft:water_bucket", "minecraft:lava_bucket", "minecraft:cod_bucket",
            "minecraft:salmon_bucket", "minecraft:pufferfish_bucket", "minecraft:tropical_fish_bucket",
            "minecraft:axolotl_bucket", "minecraft:tadpole_bucket", "minecraft:flint_and_steel", "minecraft:fire_charge");

    private final World<S, P> world;

    public PlayerBlockUse(World<S, P> world) { this.world = Objects.requireNonNull(world); }

    public Result receive(Request packet) {
        Objects.requireNonNull(packet);
        View player = world.player();
        if (!player.loaded()) return Result.NOT_LOADED;
        world.markCarried();
        if (packet.sequence() < 0) {
            world.suppressNegativeSequence(packet.sequence());
            return Result.NEGATIVE_SEQUENCE;
        }
        world.acknowledge(packet.sequence());
        Hand hand = Hand.fromWire(packet.hand());
        if (!world.enabled(world.held(hand), player.dimension())) return Result.DISABLED_ITEM;
        BlockPos at = packet.pos();
        if (!inReach(player, at)) return Result.OUT_OF_REACH;
        Vec3 hitPoint = new Vec3(at.x() + (double) packet.x(), at.y() + (double) packet.y(), at.z() + (double) packet.z());
        Face face = Face.fromWire(packet.direction());
        Hit hit = new Hit(player.dimension(), at, hand, face, hitPoint, packet.inside());
        if (!validHit(at, hitPoint)) {
            world.warnBadHit(hit);
            return Result.BAD_HIT;
        }
        if (world.hidden(hit.dimension(), at)) {
            resync(hit);
            return Result.HIDDEN;
        }
        world.acted();
        View active = world.player();
        int dimension = active.dimension();
        world.refreshEntityPlacement(dimension);
        if (dimension != hit.dimension()) hit = new Hit(dimension, at, hand, face, hitPoint, packet.inside());
        int minimum = world.minimumY(dimension), maximum = world.maximumY(dimension);
        if (at.y() > maximum) {
            world.buildLimit(true, maximum);
            return Result.ABOVE_LIMIT;
        }
        if (at.y() < minimum) {
            world.buildLimit(false, minimum);
            return Result.BELOW_LIMIT;
        }
        Result result;
        if (world.spawnProtected(dimension, at)) {
            world.spawnProtectionMessage(at);
            result = Result.PROTECTED;
        } else if (!active.awaiting() && world.withinBorder(dimension, at)) {
            if (world.listensForInteraction()) {
                boolean cancelled = world.interactionCancelled(hit);
                View after = world.player();
                if (cancelled || after.awaiting() || after.dimension() != dimension || !inReach(after, at)) {
                    if (!after.virtualMenu()) world.sendInventory();
                    if (after.dimension() == dimension) resync(hit);
                    return Result.PLUGIN_CORRECTION;
                }
            }
            result = runUse(hit, minimum, maximum) ? Result.CONSUMED : Result.PASS;
        } else {
            // Both pending teleport and outside border share the native top-limit notice.
            world.buildLimit(true, maximum);
            result = Result.AWAITING_OR_OUTSIDE_BORDER;
        }
        resync(hit);
        return result;
    }

    private boolean runUse(Hit hit, int minimum, int maximum) {
        Hand hand = hit.hand();
        int y = hit.pos().y();
        world.prepareHeldInteraction(hit);
        Swing animation = world.interactAnimation(hand);
        S before = world.held(hand);
        var effects = new Effects<S>();
        boolean consumed = !world.demoOver() && useOnBlock(hit, effects);
        flushDropsAndEvents(hit.dimension());
        if (consumed) {
            S used = before == null ? null : effects.replaced ? effects.original : world.held(hand);
            world.trigger(Trigger.ANY_BLOCK_USE, hit.pos(), used);
        }
        boolean swing = effects.serverSwing;
        boolean predicted = consumed && !swing && !effects.quiet;
        boolean attempt = placementAttempt(hand);
        if (hit.face() == Face.UP && !consumed && y >= maximum && attempt) {
            world.buildLimit(true, maximum);
        } else if (swing || predicted) {
            world.swingAndReset(hand, animation, swing);
        }
        if (!consumed && attempt) {
            if (hit.face() == Face.UP && y >= maximum) world.buildLimit(true, maximum);
            else if (hit.face() == Face.DOWN && y <= minimum) world.buildLimit(false, minimum);
        } else if (swing || predicted) {
            world.swingAndReset(hand, animation, swing);
        }
        return consumed;
    }

    private boolean useOnBlock(Hit hit, Effects<S> effects) {
        if (!world.placementReady()) return false;
        View player = world.player();
        int dimension = player.dimension();
        if (dimension != hit.dimension()) hit = new Hit(dimension, hit.pos(), hit.hand(), hit.face(), hit.location(), hit.inside());
        if (!world.factsReady(dimension)) return false;
        OptionalInt observed = world.blockAt(dimension, hit.pos());
        if (observed.isEmpty()) return false;
        int state = observed.getAsInt();
        if (player.mode() == Mode.SPECTATOR) {
            if (world.openSpectatorMenu(hit, state) || world.useSpectatorPortal(hit, state)) {
                effects.quiet();
                return true;
            }
            return false;
        }

        S main = world.held(Hand.MAIN), off = world.held(Hand.OFF);
        S held = hit.hand() == Hand.MAIN ? main : off;
        boolean suppressed = player.shift() && (main != null || off != null);
        Interaction<S> click = new Interaction<>(hit, player, state, held, off, suppressed);
        P placement = world.preparePlacement(click);
        Trigger blockTrigger = null;
        if (!suppressed) {
            if (world.customBlockUse(click, placement, effects)) {
                blockTrigger = Trigger.DEFAULT_BLOCK_USE;
            } else {
                BlockResult with = world.useWithItem(click, placement, effects);
                if (with == BlockResult.REFUSED) return false;
                if (with == BlockResult.DONE) blockTrigger = Trigger.ITEM_USED_ON_BLOCK;
                else if (with == BlockResult.EMPTY && hit.hand() == Hand.MAIN) {
                    // A block-with-item hook can change the state before passing to empty-hand use.
                    int now = world.blockAt(dimension, hit.pos()).orElse(state);
                    var refreshed = new Interaction<>(hit, player, now, held, off, suppressed);
                    BlockResult without = world.useWithoutItem(refreshed, placement, effects);
                    if (without == BlockResult.REFUSED) return false;
                    if (without == BlockResult.DONE) blockTrigger = Trigger.DEFAULT_BLOCK_USE;
                }
            }
        }
        if (!world.applyHandEffects(click, placement, effects)) return false;
        if (blockTrigger != null) {
            flushDropsAndEvents(dimension);
            world.trigger(blockTrigger, hit.pos(), blockTrigger == Trigger.ITEM_USED_ON_BLOCK ? held : null);
            return true;
        }
        if (held == null || world.cooling(held) || !world.useItem(click, placement, effects)) return false;
        flushDropsAndEvents(dimension);
        S preAfter = world.held(hit.hand());
        world.afterItemUse(hit.hand(), held);
        if (!effects.replaced && !Objects.equals(world.held(hit.hand()), preAfter)) effects.replace(preAfter);
        world.trigger(Trigger.ITEM_USED_ON_BLOCK, hit.pos(), held);
        return true;
    }

    private boolean placementAttempt(Hand hand) {
        S held = world.held(hand);
        if (held == null || world.cooling(held)) return false;
        return ATTEMPTS.contains(world.itemId(held)) || (world.placementReady() && world.blockItem(held));
    }

    private void flushDropsAndEvents(int dimension) {
        world.makeDrops();
        world.flushLevelEvents(dimension);
    }

    private void resync(Hit hit) {
        if (world.factsReady(hit.dimension())) {
            // Owner must use the same masked-state and cap logic as digging, never raw blockAt.
            world.sendBlockIn(hit.dimension(), hit.pos());
            world.sendBlockIn(hit.dimension(), hit.face().neighbor(hit.pos()));
        }
        world.flushLevelEvents(hit.dimension());
    }

    private static boolean inReach(View view, BlockPos at) {
        return Mining.blockInReach(at, view.feet(), view.pose(), view.scale(), view.blockRange(), 1.0);
    }

    private static boolean validHit(BlockPos at, Vec3 point) {
        return Math.abs(point.x() - (at.x() + 0.5)) < HIT_LIMIT
                && Math.abs(point.y() - (at.y() + 0.5)) < HIT_LIMIT
                && Math.abs(point.z() - (at.z() + 0.5)) < HIT_LIMIT;
    }
}
