package calcite.game;

import calcite.game.MobEffects.Active;
import calcite.game.MobEffects.Details;
import calcite.game.MobEffects.Kind;
import calcite.game.MobEffects.Particle;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static calcite.game.MobEffects.Kind.*;

/** Player effect state from world/player_effects.calx; combat and delivery belong to the owner. */
public final class PlayerEffects<S> {
    private static final int MAX_HEALTH = 23, MAX_ABSORPTION = 22, WAYPOINT_TRANSMIT = 38;

    public interface State {
        boolean canBeAffected(Kind kind);
        double attribute(int id);
        boolean hasAttributeUpdate(int id);
        boolean takeAttributeUpdate(int id);
        void removeModifier(int id, String name);
        void addPermanentModifier(int id, String name, double amount, int operation);
        float health();
        void setHealth(float health);
        /** Game-caused effect healing; keep attribute clamping separate from healing. */
        default void heal(float amount,float most,String reason){
            float current=health();
            if(current>0F)setHealth(Math.min(Math.max(current+amount,0F),most));
        }
        float absorption();
        void setAbsorption(float absorption);
        void exhaust(float amount);
        void eat(int food, float saturation);
    }

    public enum Hurt { NONE, MAGIC, WITHER }
    public record Act(boolean kept, Hurt hurt, float amount) {}
    public record Snapshot(Kind kind, Details now, List<Details> hidden) {
        public Snapshot { hidden = List.copyOf(hidden); }
        private static Snapshot of(Active e) { return new Snapshot(e.kind(), e.now(), e.hidden()); }
    }

    public sealed interface Event<T> permits Added, Updated, Removed, Changed, Sound, RaidOmen, RefreshAttributes, Freeze {}
    public record Added<T>(Snapshot effect) implements Event<T> {}
    public record Updated<T>(Snapshot effect) implements Event<T> {}
    public record Removed<T>(Kind kind,boolean notifyOwner) implements Event<T> {
        public Removed(Kind kind){this(kind,true);}
    }
    public record Changed<T>(List<Snapshot> effects, T source) implements Event<T> {
        public Changed { effects = List.copyOf(effects); }
    }
    public record Sound<T>(String name) implements Event<T> {}
    public record RaidOmen<T>() implements Event<T> {}
    public record RefreshAttributes<T>() implements Event<T> {}
    public record Freeze<T>(int ticks) implements Event<T> {}

    /** A null ambience means the source does not update that field. */
    public record Invisibility(boolean invisible, List<Particle> particles, Boolean ambient) {
        public Invisibility { particles = List.copyOf(particles); }
    }
    public record View(Invisibility invisibility, boolean glowing) {}

    private static final Act KEEP = new Act(true, Hurt.NONE, 0F), END = new Act(false, Hurt.NONE, 0F);
    private final ArrayList<Active> list = new ArrayList<>();
    private final ArrayList<Event<S>> told = new ArrayList<>();
    private boolean dirty = true;
    private long modCount;

    public static <T> PlayerEffects<T> read(CompoundTag tag) {
        var out = new PlayerEffects<T>();
        if (tag != null && tag.children().containsKey("active_effects")) {
            out.list.addAll(MobEffects.readAll(tag.children().get("active_effects")));
            out.dirty = !out.list.isEmpty();
        }
        return out;
    }

    public CompoundTag write(CompoundTag tag) {
        var fields = new LinkedHashMap<>(tag.children());
        if (list.isEmpty()) fields.remove("active_effects");
        else fields.put("active_effects", new ListTag(10, list.stream().map(e -> (Tag) e.saved()).toList()));
        return new CompoundTag(fields);
    }

    public List<Snapshot> effects() { return list.stream().map(Snapshot::of).toList(); }
    public long modCount() { return modCount; }
    public boolean dirty() { return dirty; }
    public boolean hasPendingEvents() { return !told.isEmpty(); }

    public List<Event<S>> drainEvents() {
        var out = List.copyOf(told);
        told.clear();
        return out;
    }

    public boolean has(Kind kind) { return indexOf(kind) >= 0; }

    private int indexOf(Kind kind) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).kind() == kind) return i;
        return -1;
    }

    public int amplifier(Kind kind) {
        int at = indexOf(kind);
        return at < 0 ? -1 : list.get(at).amplifier();
    }

    public boolean add(Active effect, S source, State state) {
        Kind kind = effect.kind();
        if (!state.canBeAffected(kind)) return false;
        int at = indexOf(kind);
        boolean changed;
        if (at >= 0) {
            changed = list.get(at).update(effect.now());
            if (changed) updated(at, true, source, state);
        } else {
            list.add(effect.copy());
            modCount++;
            dirty = true;
            modifiersOn(kind, effect.amplifier(), state);
            told.add(new Added<>(Snapshot.of(effect)));
            changed(source);
            kind.sound().ifPresent(s -> told.add(new Sound<>(s)));
            changed = true;
        }
        if (kind == ABSORPTION) {
            float least = 4 * (1 + effect.amplifier()), max = (float) state.attribute(MAX_ABSORPTION);
            state.setAbsorption(Math.min(Math.max(0F, Math.max(state.absorption(), least)), max));
        }
        return changed;
    }

    /** Performs the effect's act while leaving damage to the caller, before countdown. */
    public Act act(int at, State state, int ticks, boolean invulnerable, boolean spectator, boolean inverted) {
        var e = list.get(at);
        if (!e.remaining()) return END;
        int amp = e.amplifier(), count = e.now().infinite() ? ticks : e.duration();
        if (!e.kind().shouldTick(count, amp)) return KEEP;
        float most = (float) state.attribute(MAX_HEALTH), health = state.health();
        return switch (e.kind().tick()) {
            case HEALS -> {
                if (health < most) state.heal(1F,most,"regen");
                yield KEEP;
            }
            case POISONS -> health > 1F ? new Act(true, Hurt.MAGIC, 1F) : KEEP;
            case WITHERS -> new Act(true, Hurt.WITHER, 1F);
            case HEALS_NOW, HARMS_NOW -> {
                if ((e.kind() == INSTANT_DAMAGE) != inverted) yield new Act(true, Hurt.MAGIC, 6 << amp);
                state.heal(Math.max(0,4<<amp),most,"magic");
                yield KEEP;
            }
            case ABSORBS -> state.absorption() > 0F ? KEEP : END;
            case PLAYERS -> {
                if (e.kind() == HUNGER && !invulnerable) state.exhaust(.005F * (amp + 1));
                yield KEEP;
            }
            case PLAYERS_NOW -> {
                state.eat(amp + 1, 1F);
                yield KEEP;
            }
            case PLAYERS_AT_END -> {
                if (!spectator) told.add(new RaidOmen<>());
                yield KEEP;
            }
            case FREEZES -> {
                if (!spectator) told.add(new Freeze<>(1));
                yield KEEP;
            }
            case NEVER -> KEEP;
        };
    }

    /** The caller must skip this step if a damage callback structurally changed the list. */
    public boolean end(int at, boolean keep, State state) {
        var e = list.get(at);
        if (keep) {
            if (e.tickDown()) updated(at, true, null, state);
            keep = e.remaining();
        }
        if (!keep) {
            list.remove(at);
            removed(e.kind(), state);
            changed(null);
            return false;
        }
        if (e.duration() % 600 == 0) updated(at, false, null, state);
        return true;
    }

    public void clearOnDeath() {
        if (!list.isEmpty()) {
            list.clear();
            modCount++;
        }
    }

    public List<Kind> removalKinds() {
        return list.stream().map(Active::kind).filter(k -> k == OOZING || k == WEAVING || k == WIND_CHARGED).toList();
    }

    public View updateDirty(boolean spectator, boolean savedGlowing) {
        if (!dirty) return null;
        var result = new View(updateInvisibility(spectator), has(GLOWING) || savedGlowing);
        dirty = false;
        return result;
    }

    public Invisibility updateInvisibility(boolean spectator) {
        if (spectator || list.isEmpty()) return new Invisibility(spectator, List.of(), null);
        boolean ambient = true;
        var particles = new ArrayList<Particle>();
        for (var effect : list) {
            if (!effect.now().visible()) continue;
            particles.add(effect.kind().particle(effect.now().ambient()));
            if (!effect.now().ambient()) ambient = false;
        }
        return new Invisibility(has(INVISIBILITY), particles, ambient);
    }

    private void updated(int at, boolean refresh, S source, State state) {
        dirty = true;
        var e = list.get(at);
        if (refresh) {
            modifiersOff(e.kind(), state);
            modifiersOn(e.kind(), e.amplifier(), state);
            keepHealth(state);
            refreshAttributes(state);
        }
        told.add(new Updated<>(Snapshot.of(e)));
        changed(source);
    }

    public boolean remove(Kind kind, State state) {
        int at = indexOf(kind);
        if (at < 0) return false;
        list.remove(at);
        modCount++;
        removed(kind, state);
        changed(null);
        return true;
    }

    public boolean removeAll(State state) {return removeAll(state,true);}
    /** A silent player reset still preserves the existing outgoing packet
     * receipt but is not a gameplay removal observation. */
    public boolean removeAll(State state,boolean notifyOwner) {
        if (list.isEmpty()) return false;
        var all = List.copyOf(list);
        list.clear();
        modCount++;
        dirty = true;
        for (var e : all) modifiersOff(e.kind(), state);
        keepHealth(state);
        refreshAttributes(state);
        for (var e : all) told.add(new Removed<>(e.kind(),notifyOwner));
        changed(null);
        return true;
    }

    private void removed(Kind kind, State state) {
        dirty = true;
        modifiersOff(kind, state);
        keepHealth(state);
        refreshAttributes(state);
        told.add(new Removed<>(kind));
    }

    private void changed(S source) { told.add(new Changed<>(effects(), source)); }

    private void refreshAttributes(State state) {
        if (state.hasAttributeUpdate(WAYPOINT_TRANSMIT)) told.add(new RefreshAttributes<>());
    }

    private static void modifiersOn(Kind kind, int amp, State state) {
        modifiersOff(kind, state);
        kind.modifier().ifPresent(m -> state.addPermanentModifier(m.attribute(), "minecraft:" + m.path(),
                m.amount() * (amp + 1), m.operation()));
    }

    private static void modifiersOff(Kind kind, State state) {
        kind.modifier().ifPresent(m -> state.removeModifier(m.attribute(), "minecraft:" + m.path()));
    }

    private static void keepHealth(State state) {
        if (state.takeAttributeUpdate(MAX_HEALTH)) {
            float max = (float) state.attribute(MAX_HEALTH);
            if (state.health() > max) state.setHealth(Math.min(Math.max(max, 0F), max));
        }
        if (state.takeAttributeUpdate(MAX_ABSORPTION)) {
            float max = (float) state.attribute(MAX_ABSORPTION);
            if (state.absorption() > max) state.setAbsorption(Math.max(0F, max));
        }
    }
}
