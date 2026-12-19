package calcite.game;

import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.NbtCodec;
import java.util.Objects;

/** Pinned Calcite owner-thread slot selection, input flags, punch, and shared swing state. */
public final class PlayerHeldInput<S> {
    public static final int SHIFT = 32;
    public static final String ATTACK_ANIMATION = "minecraft:attack_animation";
    public static final String INTERACT_ANIMATION = "minecraft:interact_animation";

    public enum Selection { INVALID, SAME, CANCELLED, CHANGED }
    public enum Kind { NONE, WHACK, STAB }

    public record Animation(Kind kind, int duration) {
        public static final Animation DEFAULT = new Animation(Kind.WHACK, 6);
        public Animation { Objects.requireNonNull(kind); }

        public static Animation fromComponent(NbtCodec.Tag tag) {
            if (!(tag instanceof NbtCodec.CompoundTag compound)) return DEFAULT;
            var type = compound.children().get("type");
            Kind kind = type instanceof NbtCodec.StringTag name ? switch (name.value()) {
                case "none" -> Kind.NONE;
                case "stab" -> Kind.STAB;
                default -> Kind.WHACK;
            } : Kind.WHACK;
            int duration = switch (compound.children().get("duration")) {
                case NbtCodec.ByteTag n -> n.value();
                case NbtCodec.ShortTag n -> n.value();
                case NbtCodec.IntTag n -> n.value();
                case NbtCodec.LongTag n -> (int) n.value();
                case NbtCodec.FloatTag n -> (int) n.value();
                case NbtCodec.DoubleTag n -> (int) n.value();
                case null, default -> DEFAULT.duration();
            };
            return new Animation(kind, duration);
        }
    }

    /** Negative amplifier means the effect is absent. */
    public record Amplifiers(int haste, int conduit, int fatigue) {
        public static final Amplifiers NONE = new Amplifiers(-1, -1, -1);
        public int modifySwingDuration(int duration) {
            if (haste >= 0 || conduit >= 0) return duration - (1 + Math.max(0, Math.max(haste, conduit)));
            if (fatigue >= 0) return duration + 2 * (1 + fatigue);
            return duration;
        }
    }
    public record SwingState(boolean swinging, int ticks, int length) {
        public static final SwingState IDLE = new SwingState(false, 0, 0);
        public boolean allowsStart() { return !swinging || ticks <= 0 || ticks > length / 2; }
        public SwingState start(int duration, Amplifiers effects) {
            return new SwingState(true, 0, effects.modifySwingDuration(duration));
        }
        public SwingState tick() { return swinging ? new SwingState(ticks <= length, ticks + 1, length) : this; }
    }

    public interface World<S> {
        int selectedSlot();
        void selectSlot(int selected);
        void advanceHandEpoch();
        /** The living flag's hand even when not actively using: MAIN unless its offhand bit is set. */
        Hand usedItemHand();
        void stopUsing();
        boolean clientLoaded();
        void rememberInput(int rawFlags);
        boolean sneaking();
        /** Set both the authoritative shift state and the shared crouching flag. */
        void setSneaking(boolean crouching);
        void acted();
        void resetAttackStrength();
        int entityId();
        S markedHeld(Hand hand);
        NbtCodec.Tag animationComponent(Hand hand, String key);
        default boolean removed() { return false; }
        default Amplifiers amplifiers() { return Amplifiers.NONE; }
        default boolean listensForSlotChange() { return false; }
        default boolean cancelSlotChange(int oldSlot, int newSlot) { return false; }
        default boolean listensForSwing() { return false; }
        /** Informational plugin event: its result cannot cancel the punch. */
        default void playerSwing(Hand hand, boolean crouching, S heldSnapshot) {}
        default void warnInvalidSlot(int reported) {}
        void sendHeldSlot(int slot);
        /** To tracking players, plus the source player only for a non-predicted swing. */
        void sendSwing(int entityId, Hand hand, Animation animation, boolean selfAlso);
    }

    private final World<S> world;
    private SwingState swing = SwingState.IDLE;

    public PlayerHeldInput(World<S> world) { this.world = Objects.requireNonNull(world); }

    public Selection select(int slot) {
        if (slot < 0 || slot >= PlayerInventory.HOTBAR_SLOTS) {
            world.warnInvalidSlot(slot);
            return Selection.INVALID;
        }
        int previous = world.selectedSlot();
        if (previous != slot) {
            if (world.listensForSlotChange() && world.cancelSlotChange(previous, slot)) {
                world.sendHeldSlot(previous);
                world.acted();
                return Selection.CANCELLED;
            }
            world.advanceHandEpoch();
            if (world.usedItemHand() == Hand.MAIN) world.stopUsing();
        }
        world.selectSlot(slot);
        world.acted();
        return previous == slot ? Selection.SAME : Selection.CHANGED;
    }

    public void input(int flags) {
        if (flags < 0 || flags > 255) throw new IllegalArgumentException("input flags are not an unsigned byte");
        world.rememberInput(flags);
        if (world.clientLoaded()) {
            world.acted();
            world.setSneaking((flags & SHIFT) != 0);
        }
    }

    public Animation attackAnimation(Hand hand) { return animation(hand, ATTACK_ANIMATION); }
    public Animation interactAnimation(Hand hand) { return animation(hand, INTERACT_ANIMATION); }
    private Animation animation(Hand hand, String key) { return Animation.fromComponent(world.animationComponent(hand, key)); }

    /** Explicit Punch packet: no client-loaded gate and always resets attack strength. */
    public boolean punch() {
        world.acted();
        if (world.listensForSwing()) world.playerSwing(Hand.MAIN, world.sneaking(), world.markedHeld(Hand.MAIN));
        boolean started = swingHand(Hand.MAIN, attackAnimation(Hand.MAIN), false);
        world.resetAttackStrength();
        return started;
    }

    /** Server-initiated use: starts/resets only if the native swing gate allows it. */
    public boolean swingAndReset(Hand hand, Animation animation, boolean selfAlso) {
        if (!swingHand(hand, animation, selfAlso)) return false;
        world.resetAttackStrength();
        return true;
    }

    public boolean swingHand(Hand hand, Animation animation, boolean selfAlso) {
        Objects.requireNonNull(hand);
        Objects.requireNonNull(animation);
        if (!swing.allowsStart()) return false;
        swing = swing.start(animation.duration(), world.amplifiers());
        // Local effect-adjusted duration gates reuse; wire contains the original item's duration.
        if (!world.removed()) world.sendSwing(world.entityId(), hand, animation, selfAlso);
        return true;
    }

    public void baseTickSwing() {
        swing = swing.tick();
    }

    public SwingState snapshot() { return swing; }
    public void restore(SwingState saved) { swing = Objects.requireNonNull(saved); }
}
