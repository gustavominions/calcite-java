package calcite.game;

import calcite.game.MobEffects.Active;
import calcite.game.MobEffects.Details;
import calcite.game.MobEffects.Kind;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static calcite.game.MobEffects.Kind.*;
import static calcite.game.PlayerEffects.Hurt.NONE;
import static calcite.game.PlayerEffects.Hurt.MAGIC;

public final class PlayerEffectsTest {
    private record Modifier(String name, double amount, int operation) {}

    private static final class Status implements PlayerEffects.State {
        final Map<Integer,Modifier> modifiers = new HashMap<>();
        final HashSet<Integer> updates = new HashSet<>();
        float health = 10, absorption, exhaustion, saturation = 5;
        int food = 20;
        Kind immune;

        public boolean canBeAffected(Kind kind) { return kind != immune; }
        public double attribute(int id) {
            double base = switch (id) {
                case 23 -> 20;
                case 26 -> .1;
                case 38 -> 24;
                default -> 0;
            };
            var m = modifiers.get(id);
            if (m == null) return base;
            return m.operation() == 2 ? base * (1 + m.amount()) : base + m.amount();
        }
        public boolean hasAttributeUpdate(int id) { return updates.contains(id); }
        public boolean takeAttributeUpdate(int id) { return updates.remove(id); }
        public void removeModifier(int id, String name) {
            var m = modifiers.get(id);
            if (m != null && m.name().equals(name)) {
                modifiers.remove(id);
                updates.add(id);
            }
        }
        public void addPermanentModifier(int id, String name, double amount, int operation) {
            modifiers.put(id, new Modifier(name, amount, operation));
            updates.add(id);
        }
        public float health() { return health; }
        public void setHealth(float value) { health = value; }
        public float absorption() { return absorption; }
        public void setAbsorption(float value) { absorption = value; }
        public void exhaust(float amount) { exhaustion = Math.min(exhaustion + amount, 40F); }
        public void eat(int add, float multiplier) {
            food = Math.min(food + add, 20);
            saturation = Math.min(saturation + add * multiplier * 2, food);
        }
    }

    public static void main(String[] args) {
        ticking();
        presentationAndSave();
        sourceAndAttributeEvents();
    }

    private static void ticking() {
        var p = new PlayerEffects<String>();
        var s = new Status();
        s.immune = SPEED;
        equal(false, p.add(new Active(SPEED, 10, 3), null, s), "immune player");
        equal(0L, p.modCount(), "immunity did not insert");
        s.immune = null;
        equal(true, p.add(new Active(SPEED, 1200, 1), null, s), "added speed");
        equal(.1 * (1 + (double) .2F * 2), s.attribute(26), "speed ii modifier");
        equal("added 0:1/1200, changed [0]", told(p), "speed insert events");
        equal(false, p.add(new Active(SPEED, 100, 0), null, s), "weaker shorter speed");
        equal(true, p.add(new Active(SPEED, 1300, 2), null, s), "stronger speed");
        equal("updated 0:2/1300, changed [0]", told(p), "speed replacement events");

        p.add(new Active(ABSORPTION, 40, 1), null, s);
        equal(8F, s.absorption, "absorption ii starts immediately");
        equal(8D, s.attribute(22), "absorption modifier");
        equal("added 21:1/40, changed [0 21]", told(p), "absorption events");
        p.add(new Active(REGENERATION, 101, 0), null, s);
        p.add(new Active(POISON, 25, 1), null, s);
        p.drainEvents();
        var hurts = new ArrayList<PlayerEffects.Act>();
        for (int i = 0; i < 101; i++) hurts.addAll(tick(p, s, i, false, false, false));
        equal(12F, s.health, "regen at 100 and 50");
        equal(List.of(new PlayerEffects.Act(true, MAGIC, 1F), new PlayerEffects.Act(true, MAGIC, 1F)),
                hurts, "poison at 24 and 12");
        equal(0F, s.absorption, "expired absorption clamped");
        equal(0D, s.attribute(22), "expired absorption modifier removed");
        equal("removed 18, changed [0 21 9], removed 21, changed [0 9], updated 0:2/1200, changed [0 9], removed 9, changed [0]",
                told(p), "expiry and periodic refresh ordering");
        equal(1199, p.effects().getFirst().now().duration(), "speed time left");
        for (int i = 0; i < 599; i++) tick(p, s, i, false, false, false);
        equal("updated 0:2/600, changed [0]", told(p), "notify again at 600");

        p.add(new Active(HUNGER, 10, 2), null, s);
        for (int i = 0; i < 10; i++) tick(p, s, i, false, false, false);
        float wanted = 0F;
        for (int i = 0; i < 10; i++) wanted += .005F * 3;
        equal(wanted, s.exhaustion, "hunger per-tick rounding");
        p.add(new Active(HUNGER, 1, 2), null, s);
        tick(p, s, 1, true, false, false);
        equal(wanted, s.exhaustion, "invulnerable player does not exhaust");
        s.food = 10;
        s.saturation = 0;
        p.add(new Active(SATURATION, 1, 1), null, s);
        tick(p, s, 0, false, false, false);
        equal(12, s.food, "saturation ii food");
        equal(4F, s.saturation, "saturation ii replenishes saturation");

        p.add(new Active(HEALTH_BOOST, 2, 0), null, s);
        s.health = 24;
        tick(p, s, 0, false, false, false);
        tick(p, s, 1, false, false, false);
        equal(20F, s.health, "health clamp on modifier removal");
        s.health = 10;
        p.add(new Active(INSTANT_HEALTH, 1, 0), null, s);
        tick(p, s, 0, false, false, false);
        equal(14F, s.health, "instant health heals 4");
        p.add(new Active(INSTANT_DAMAGE, 1, 0), null, s);
        equal(List.of(new PlayerEffects.Act(true, MAGIC, 6F)), tick(p, s, 0, false, false, false), "instant damage hurts 6");
        p.add(new Active(INSTANT_HEALTH, 1, 0), null, s);
        equal(List.of(new PlayerEffects.Act(true, MAGIC, 6F)), tick(p, s, 0, false, false, true), "inverted instant health hurts");
        p.add(new Active(INSTANT_DAMAGE, 1, 0), null, s);
        tick(p, s, 0, false, false, true);
        equal(18F, s.health, "inverted instant damage heals");
        p.add(new Active(MobEffects.Kind.WITHER, 40, 0), null, s);
        equal(List.of(new PlayerEffects.Act(true, PlayerEffects.Hurt.WITHER, 1F)),
                tick(p, s, 0, false, false, false), "wither hurt is delivered separately");
    }

    private static void presentationAndSave() {
        var p = new PlayerEffects<String>();
        var s = new Status();
        var view = p.updateDirty(true, false);
        equal(true, view.invisibility().invisible(), "spectator is immediately invisible");
        equal(null, view.invisibility().ambient(), "spectator does not set ambience");
        equal(false, view.glowing(), "not glowing");
        equal(null, p.updateDirty(true, false), "not repeated on a clean tick");

        p.add(new Active(INVISIBILITY, new Details(100, 0, true, true, true), List.of()), null, s);
        p.add(new Active(GLOWING, new Details(100, 0, false, false, false), List.of()), null, s);
        view = p.updateDirty(false, false);
        equal(true, view.invisibility().invisible(), "invisibility effect");
        equal(true, view.invisibility().ambient(), "hidden glow does not affect particle ambience");
        equal(List.of(INVISIBILITY.particle(true)), view.invisibility().particles(), "only visible effect particle");
        equal(true, view.glowing(), "glowing effect still shown");
        var saved = p.write(new CompoundTag(Map.of("other", new IntTag(1))));
        var back = PlayerEffects.read(saved);
        equal(p.effects(), back.effects(), "round trip player effects");
        equal(true, back.dirty(), "loaded effect list must be shown");
        p.drainEvents();
        p.clearOnDeath();
        equal(List.of(), p.drainEvents(), "death clear sends no update");
        equal(Map.of("other", new IntTag(1)), p.write(saved).children(), "empty save removes effects");
        equal(false, PlayerEffects.read(new CompoundTag(Map.of("active_effects", new ListTag(0, List.of())))).dirty(),
                "explicit empty saved list differs from new player");
    }

    private static void sourceAndAttributeEvents() {
        var p = new PlayerEffects<String>();
        var s = new Status();
        p.add(new Active(POISON, 100, 0), "minecraft:bee", s);
        p.add(new Active(POISON, 200, 0), "minecraft:bee", s);
        var events = p.drainEvents();
        equal(new PlayerEffects.Changed<>(List.of(new PlayerEffects.Snapshot(POISON, new Details(100, 0), List.of())),
                "minecraft:bee"), events.get(1), "queued criterion retains old duration/source");
        equal(new PlayerEffects.Changed<>(List.of(new PlayerEffects.Snapshot(POISON, new Details(200, 0), List.of())),
                "minecraft:bee"), events.get(3), "criterion records current duration/source");
        equal(1L, p.modCount(), "merging has no structural change");
        p.removeAll(s);
        p.drainEvents();

        p.add(new Active(INVISIBILITY, 100, 0), null, s);
        equal("added 13:0/100, changed [13]", told(p), "add does not refresh waypoint attributes yet");
        equal(true, s.hasAttributeUpdate(38), "waypoint dirty");
        p.add(new Active(INVISIBILITY, 200, 0), null, s);
        equal("refresh, updated 13:0/200, changed [13]", told(p), "attribute refresh before update");
        s.updates.clear();
        p.remove(INVISIBILITY, s);
        equal("refresh, removed 13, changed []", told(p), "attribute refresh before remove");
        p.add(new Active(SPEED, 100, 0), null, s);
        p.add(new Active(INVISIBILITY, 100, 0), null, s);
        p.drainEvents();
        s.updates.clear();
        p.removeAll(s);
        equal("refresh, removed 0, removed 13, changed []", told(p), "remove all criterion after every removal");
        s.updates.clear();

        p.add(new Active(RAID_OMEN, 1, 0), null, s);
        equal("added 34:0/1, changed [34], sound event.mob_effect.raid_omen", told(p), "add sound order");
        tick(p, s, 0, false, true, false);
        equal("removed 34, changed []", told(p), "no raid for spectator");
        p.add(new Active(FREEZING, 1, 0), null, s);
        p.drainEvents();
        tick(p, s, 0, false, false, false);
        equal("freeze 1, removed 40, changed []", told(p), "freeze before removal");
    }

    private static List<PlayerEffects.Act> tick(PlayerEffects<String> p, Status s, int t,
                                                boolean invulnerable, boolean spectator, boolean inverted) {
        var out = new ArrayList<PlayerEffects.Act>();
        for (int i = 0; i < p.effects().size();) {
            var act = p.act(i, s, t, invulnerable, spectator, inverted);
            if (act.hurt() != NONE) out.add(act);
            if (p.end(i, act.kept(), s)) i++;
        }
        return out;
    }

    private static String told(PlayerEffects<String> p) {
        return String.join(", ", p.drainEvents().stream().map(e -> switch (e) {
            case PlayerEffects.Added<String> a -> "added " + display(a.effect());
            case PlayerEffects.Updated<String> a -> "updated " + display(a.effect());
            case PlayerEffects.Removed<String> r -> "removed " + r.kind().id();
            case PlayerEffects.Changed<String> c -> "changed [" + String.join(" ",
                    c.effects().stream().map(a -> Integer.toString(a.kind().id())).toList()) + "]";
            case PlayerEffects.RefreshAttributes<String> ignored -> "refresh";
            case PlayerEffects.Sound<String> s -> "sound " + s.name();
            case PlayerEffects.Freeze<String> f -> "freeze " + f.ticks();
            case PlayerEffects.RaidOmen<String> ignored -> "raid omen";
        }).toList());
    }

    private static String display(PlayerEffects.Snapshot e) {
        return e.kind().id() + ":" + e.now().amplifier() + "/" + e.now().duration();
    }

    private static void equal(Object want, Object got, String note) {
        if (!Objects.equals(want, got)) throw new AssertionError(note + ": expected " + want + ", got " + got);
    }
}
