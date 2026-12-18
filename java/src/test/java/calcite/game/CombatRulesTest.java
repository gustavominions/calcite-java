package calcite.game;

import calcite.game.CombatRules.Hit;
import calcite.game.CombatRules.HitResult;
import calcite.game.CombatRules.Kind;
import calcite.game.CombatRules.Knock;
import calcite.game.CombatRules.Reduction;
import java.util.List;
import java.util.Objects;

public final class CombatRulesTest {
    private static final int NO_ARMOR = 1, NO_EFFECTS = 2, NO_RESISTANCE = 4, NO_ENCHANT = 8;
    private static final int WITCH = 16, ITSELF = 32, WITCH_RESISTANT = 64;

    public static void main(String[] args) {
        reductions();
        cooldowns();
        push();
    }

    // Adapted from src/test/plugin_combat.calx's independently written vanilla answers.
    private static void reductions() {
        record Case(Reduction input, float expected) {}
        List<Case> cases = List.of(
                new Case(r(10, 0, 0, null, -1, 0, 0), 10),
                new Case(r(10, 8, 2, null, -1, 0, 0), 8.4F),
                new Case(r(7, 20, 8, null, -1, 12, 0), .9828F),
                new Case(r(7, 30, 0, null, -1, 25, 0), .28F),
                new Case(r(10, 0, 0, null, 1, 0, 0), 6F),
                new Case(r(10, 0, 0, null, 4, 8, 0), 0F),
                new Case(r(5, 10, 0, .5F, -1, 0, 0), 2.5F),
                new Case(r(6, 0, 0, null, -1, 0, WITCH | WITCH_RESISTANT), .9F),
                new Case(r(6, 0, 0, null, -1, 0, WITCH | ITSELF | WITCH_RESISTANT), 0F),
                new Case(r(9, 15, 0, null, 2, 6, NO_ARMOR | NO_RESISTANCE), 6.84F),
                new Case(r(9, 15, 0, null, 2, 6, NO_EFFECTS | NO_ENCHANT), 5.22F));
        for (Case c : cases) {
            float got = CombatRules.reduce(c.input()).remaining();
            if (Math.abs(got - c.expected()) >= .0001F) throw new AssertionError(c + " got " + got);
        }
        equal(4F, CombatRules.reduce(r(10, 0, 0, null, 1, 0, 0)).resisted(), "resisted share");
        equal(false, CombatRules.drawsProtection(r(1, 0, 0, null, -1, 8, 0), 0), "no enchantment draw at zero");
    }

    private static Reduction r(float damage, float armor, float tough, Float share, int resist, float protection, int flags) {
        return new Reduction(damage, armor, tough, share, resist, protection, (flags & NO_ARMOR) != 0, (flags & NO_EFFECTS) != 0,
                (flags & NO_RESISTANCE) != 0, (flags & NO_ENCHANT) != 0, (flags & WITCH) != 0,
                (flags & ITSELF) != 0, (flags & WITCH_RESISTANT) != 0);
    }

    private static void cooldowns() {
        var ignore = new HitResult(Hit.IGNORE, 0);
        var excess = new HitResult(Hit.EXCESS, 0);
        var full = new HitResult(Hit.FULL, 20);
        equal(ignore, CombatRules.cooldown(3, 5, 15, false), "below previous hit");
        equal(ignore, CombatRules.cooldown(5, 5, 15, false), "same damage");
        equal(excess, CombatRules.cooldown(6, 5, 15, false), "excess damage");
        equal(ignore, CombatRules.cooldown(3, 5, 11, false), "last invulnerable tick");
        equal(excess, CombatRules.cooldown(6, 5, 11, false), "excess during last invulnerable tick");
        equal(full, CombatRules.cooldown(3, 5, 10, false), "full hit at boundary");
        equal(full, CombatRules.cooldown(6, 5, 10, false), "full large hit at boundary");
        equal(full, CombatRules.cooldown(3, 5, 15, true), "cooldown bypass");
        equal(full, CombatRules.cooldown(0, 0, 0, false), "zero outside cooldown");
    }

    private static void push() {
        Vec3 moving = new Vec3(.5, -.25, .25);
        Vec3 still = new Vec3(0, 0, 0);
        apply(Kind.HURT, .5, .5, new Vec3(2, 0, 0), moving, true, new Vec3(0, .125, .125));
        apply(Kind.HURT, .5, .5, new Vec3(2, 0, 0), moving, false, new Vec3(0, -.25, .125));
        apply(Kind.ATTACK, 1, 0, new Vec3(0, 0, -4), still, true, new Vec3(0, .4, 1));
        apply(Kind.SWEEP, .4, 1, new Vec3(1, 0, 0), moving, true, moving);
        apply(Kind.SHIELD, .5, 0, new Vec3(3, 0, 4), still, true, new Vec3(-.3, .4, -.4));
        apply(Kind.PROJECTILE, 1.2, .5, new Vec3(0, 0, 2), moving, true, new Vec3(.5, -.25 + .1, .25 + .6));
        apply(Kind.PROJECTILE, 1.2, 1.5, new Vec3(0, 0, 2), moving, true, moving);
        apply(Kind.PROJECTILE, 1.2, 0, still, moving, true, moving);
        apply(Kind.EXPLOSION, .5, .5, new Vec3(1, 2, -4), moving, false, new Vec3(.75, .25, -.75));
        apply(Kind.EXPLOSION, .5, 1, new Vec3(1, 2, -4), moving, true, moving);
    }

    private static void apply(Kind kind, double strength, double resistance, Vec3 direction,
                              Vec3 motion, boolean ground, Vec3 expected) {
        equal(expected, CombatRules.knockMotion(new Knock(kind, strength, resistance, direction), motion, ground).orElse(motion),
                "knockback of " + kind + " with resistance " + resistance);
    }

    private static void equal(Object expected, Object actual, String context) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(context + ": expected " + expected + ", got " + actual);
    }
}
