package calcite.game;

import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.ScalarItemStacks.FoodValue;
import java.util.List;
import java.util.Objects;
import java.util.random.RandomGenerator;

/** Owner-thread consumable use, including held-stack changes, completion and cooldowns. */
public final class PlayerItemUse<S> {
    public record Cooldown(String group, float seconds) {}
    public record Consumable(float seconds, boolean drinks, boolean particles, ConsumeEffects.Sound sound,
                             FoodValue food, List<ConsumeEffects.Effect> effects, Cooldown cooldown) {
        public Consumable {
            if (!(seconds >= 0F) || !Float.isFinite(seconds)) throw new IllegalArgumentException("invalid use duration");
            effects = List.copyOf(effects);
        }
        public int ticks() { return (int)(seconds * 20F); }
        public boolean emits(int remaining) {
            int ticks = ticks();
            return ticks - remaining > (int)((float)ticks * .21875F) && remaining % 4 == 0;
        }
    }

    /** A closed pair of native, non-consuming stock held actions. */
    public enum TimedKind { HORN, SPYGLASS, SHIELD }
    public record Timed(TimedKind kind,int ticks,String group,String sound,float volume) {
        public Timed {
            Objects.requireNonNull(kind);Objects.requireNonNull(group);Objects.requireNonNull(sound);
            if(ticks<1||ticks>72000||!Float.isFinite(volume)||volume<=0)throw new IllegalArgumentException("invalid stock timed use");
        }
    }

    /** A pre-use decision from the bound owner; a charged group belongs only to this new use. */
    public record UseAdmission(boolean proceed, String chargedGroup) {
        public static final UseAdmission ALLOW = new UseAdmission(true, null);
        public static final UseAdmission REFUSE = new UseAdmission(false, null);
    }
    public interface World<S> {
        S held(Hand hand);
        void setHeld(Hand hand, S stack);
        boolean sameItem(S a, S b);
        boolean sameStack(S a, S b);
        int count(S stack);
        S withCount(S stack, int count);
        String itemId(S stack);
        Consumable consumable(S stack);
        default Timed timedUse(S stack) { return null; }
        default void spyglassSound(boolean opening) {}
        default void timedEquipment(Hand hand,S stack) {}
        default void instrumentPlayed(Timed timed) {}
        default void timedFinished(Hand hand,S stack) {}
        PlayerStatus status();
        PlayerEffects<S> effects();
        PlayerEffects.State effectState();
        ItemCooldowns cooldowns();
        RandomGenerator random();
        boolean spectator();
        boolean invulnerable();
        boolean infiniteMaterials();
        default boolean enabled(S stack) { return true; }
        default boolean listensForDirectUse() { return false; }
        /** Only after the stock consumable and its initial held cooldown have been checked. */
        default UseAdmission beforeDirectUse(Hand hand, S stack, boolean sneaking) { return UseAdmission.ALLOW; }
        /** Plugin cancellation and any replacement of the held stack are checked before consumption. */
        default boolean allowConsume(Hand hand, S stack) { return true; }
        default boolean livingFactsAvailable() { return true; }
        default void started(Hand hand, S stack, int ticks) {}
        default void stopped(Hand hand, S stack) {}
        default void usingTick(Hand hand, S stack) {}
        default void emit(Consumable consumable, int particles) {}
        default void finishedAnimation() {}
        default void used(S stack) {}
        /** Potion, stew and other listeners, in their component iteration order. */
        default void otherConsumeListeners(S stack) {}
        default void consumeListeners(S stack, Consumable consumable) {
            FoodValue food = consumable.food();
            if (food != null) status().addFood(food.nutrition(), food.saturation());
            otherConsumeListeners(stack);
        }
        default void instantEffect(MobEffects.Active effect, S source) {}
        default void removeEffectTag(String tag) {}
        default void teleport(float diameter, boolean directionalParticles) {}
        default void playSound(ConsumeEffects.Sound sound) {}
        default void gameEvent(boolean drink) {}
        default S remainder(S original) { return null; }
        /** Insert the remainder into inventory, dropping any excess using the owner’s normal path. */
        default void giveOrDrop(S remainder) {}
        default void resyncInventory() {}
        default void cooldownStarted(String group, int ticks) {}
        default void cooldownEnded(String group) {}
    }

    public enum Result { REJECTED, STARTED, TICKING, STOPPED, CANCELLED, CONSUMED }
    private final World<S> world;
    private Hand hand;
    private S used;
    private int remaining, duration;
    private String chargedUseGroup;
    private Timed timed;

    public PlayerItemUse(World<S> world) { this.world = Objects.requireNonNull(world); }
    public boolean active() { return hand != null; }
    public boolean timedActive(){return timed!=null;}
    public TimedKind timedKind(){return timed==null?null:timed.kind();}
    /** Native wear_worn updates the used hand itself to air; the use flag
     * remains until release, not a fake new stack or a completion event. */
    public void usedUpShield(){
        if(timedKind()!=TimedKind.SHIELD||hand==null)throw new IllegalStateException("no raised shield");
        used=null;
    }
    public int remaining() { return remaining; }
    public int duration() { return duration; }
    public Hand hand() { return hand; }

    private String group(S stack, Consumable c) {
        return c.cooldown() != null && c.cooldown().group() != null ? c.cooldown().group() : world.itemId(stack);
    }

    public Result start(Hand hand) { return start(hand, false); }

    public Result start(Hand hand, boolean sneaking) {
        Objects.requireNonNull(hand);
        boolean listens = world.listensForDirectUse();
        S stack = world.held(hand);
        if(world.spectator()||stack==null||!world.enabled(stack))return Result.REJECTED;
        var action=world.timedUse(stack);
        if(action!=null)return startTimed(hand,stack,action,sneaking,listens);
        if(!listens&&active())return Result.REJECTED;
        Consumable c = world.consumable(stack);
        if (c == null || world.cooldowns().isOnCooldown(group(stack, c))) return Result.REJECTED;
        UseAdmission admission = listens ? world.beforeDirectUse(hand, stack, sneaking) : UseAdmission.ALLOW;
        // A second request while already using must not replace the active use's charged group.
        if (listens && (!admission.proceed() || active() || world.spectator() || !world.sameStack(world.held(hand), stack)
                || world.cooldowns().isOnCooldown(group(stack, c)) && !group(stack, c).equals(admission.chargedGroup())))
            return Result.REJECTED;
        if (c.food() != null && !world.invulnerable() && !c.food().canAlwaysEat() && world.status().food() >= 20)
            return Result.REJECTED;
        this.hand = hand;
        chargedUseGroup = admission.chargedGroup();
        used = stack;
        remaining = duration = c.ticks();
        if (duration == 0) return finish();
        world.started(hand, stack, duration);
        return Result.STARTED;
    }

    private Result startTimed(Hand requested,S stack,Timed action,boolean sneaking,boolean listens){
        if(world.cooldowns().isOnCooldown(action.group()))return Result.REJECTED;
        var admission=listens?world.beforeDirectUse(requested,stack,sneaking):UseAdmission.ALLOW;
        if(!admission.proceed()||world.spectator()||!world.sameStack(world.held(requested),stack)||
                world.cooldowns().isOnCooldown(action.group())&&!action.group().equals(admission.chargedGroup()))
            return Result.REJECTED;
        // Native spyglass does sound/stat first; a horn does startUsing first.
        if(action.kind()==TimedKind.SPYGLASS){world.spyglassSound(true);world.used(stack);}
        boolean already=active();
        if(!already){
            hand=requested;used=stack;chargedUseGroup=admission.chargedGroup();timed=action;
            remaining=duration=action.ticks();
            world.timedEquipment(hand,stack);
            world.started(hand,stack,duration);
        }
        // startUsing ignores an already-active hand, but the item's ordinary
        // use still plays the instrument and counts/charges it.
        if(action.kind()==TimedKind.HORN){
            world.instrumentPlayed(action);
            if(admission.chargedGroup()==null){
                world.cooldowns().add(action.group(),action.ticks());
                world.cooldownStarted(action.group(),action.ticks());
            }
            world.used(stack);
        }
        return already?Result.TICKING:Result.STARTED;
    }

    public Result tick() {
        if (!active()) return Result.STOPPED;
        S held = world.held(hand);
        if(timedKind()==TimedKind.SHIELD&&used==null&&held==null){remaining--;return Result.TICKING;}
        if (held == null || !world.sameItem(held, used)) { stop(); return Result.STOPPED; }
        used = held;
        world.usingTick(hand, held);
        if(timed!=null){
            if(world.timedUse(held)==null){stop();return Result.STOPPED;}
            if(--remaining==0){
                world.finishedAnimation();
                if(timed.kind()==TimedKind.SPYGLASS)world.spyglassSound(false);
                stop();return Result.STOPPED;
            }
            return Result.TICKING;
        }
        Consumable c = world.consumable(held);
        if (c != null && c.emits(remaining)) world.emit(c, 5);
        if (--remaining == 0) return finish();
        return Result.TICKING;
    }

    /** Native let_go: spyglass release sound only if the used item is still held;
     * forced slot/death/close stops are not releases. */
    public void release(){
        if(timed!=null&&timed.kind()==TimedKind.SPYGLASS&&world.sameItem(world.held(hand),used))world.spyglassSound(false);
        stop();
    }

    public void stop() {
        if (!active()) return;
        Hand previous = hand;
        S stack = used;
        boolean started = duration > 0;
        boolean nonconsuming=timed!=null;
        hand = null; used = null; remaining = duration = 0; chargedUseGroup = null;timed=null;
        if (started) world.stopped(previous, stack);
        if(nonconsuming)world.timedFinished(previous,stack);
    }

    private Result finish() {
        Hand usedHand = hand;
        S stack = used;
        boolean instant = duration == 0;
        Consumable c = world.consumable(stack);
        if (!world.sameStack(world.held(usedHand), stack)) { stop(); return Result.STOPPED; }
        if (c == null || !world.livingFactsAvailable()) { stop(); return Result.STOPPED; }
        if (!world.allowConsume(usedHand, stack) || !world.sameStack(world.held(usedHand), stack)) {
            stop(); world.resyncInventory(); return Result.CANCELLED;
        }
        if (duration > 0) world.finishedAnimation();
        world.emit(c, 16);
        world.used(stack);
        world.consumeListeners(stack, c);
        for (ConsumeEffects.Effect effect : c.effects()) apply(effect, stack);
        world.gameEvent(c.drinks());
        S left = stack;
        if (!world.infiniteMaterials()) {
            left = world.count(stack) <= 1 ? null : world.withCount(stack, world.count(stack) - 1);
            S remainder = world.remainder(stack);
            if (remainder != null) {
                if (left == null) left = remainder;
                else world.giveOrDrop(remainder);
            }
        }
        if (c.cooldown() != null && !group(stack, c).equals(chargedUseGroup)) {
            String group = group(stack, c);
            int ticks = ItemCooldowns.fromSeconds(c.cooldown().seconds());
            world.cooldowns().add(group, ticks);
            world.cooldownStarted(group, ticks);
        }
        world.setHeld(usedHand, left);
        stop();
        if (instant) world.resyncInventory();
        return Result.CONSUMED;
    }

    private void apply(ConsumeEffects.Effect effect, S source) {
        if (effect instanceof ConsumeEffects.Apply a) {
            if (world.random().nextFloat() < a.probability()) for (var e : a.effects()) {
                if (e.kind().instantaneous()) world.instantEffect(e.copy(), source);
                else world.effects().add(e, source, world.effectState());
            }
        } else if (effect instanceof ConsumeEffects.Remove r) {
            for (var kind : r.kinds()) world.effects().remove(kind, world.effectState());
        } else if (effect instanceof ConsumeEffects.RemoveTag r) world.removeEffectTag(r.name());
        else if (effect == ConsumeEffects.ClearAll.INSTANCE) world.effects().removeAll(world.effectState());
        else if (effect instanceof ConsumeEffects.Teleport t) world.teleport(t.diameter(), t.directionalParticles());
        else if (effect instanceof ConsumeEffects.Sound s) world.playSound(s);
    }
}
