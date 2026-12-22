package calcite.game;

import java.util.Optional;

/** Arithmetic for in-game damage, invulnerability frames and knockback from world/living.calx. */
public final class CombatRules {
    private static final double NORMALIZE_EPSILON = 1.0E-5F;
    private CombatRules() {}

    public enum Hit { IGNORE, EXCESS, FULL }
    public enum Kind { HURT, ATTACK, SWEEP, SHIELD, PROJECTILE, EXPLOSION }

    public record HitResult(Hit hit, int cooldown) {}
    public record Knock(Kind kind, double strength, double resistance, Vec3 direction) {}
    public record Reduction(float amount, float armor, float toughness, Float weaponShare, int resistance,
                            float protection, boolean bypassArmor, boolean bypassEffects, boolean bypassResistance,
                            boolean bypassEnchantments, boolean witch, boolean itself, boolean witchResistant) {}
    public record Damage(float remaining, float resisted) {}

    /** Living.hurt_server's adjustments before the damage cooldown is checked. */
    public static float incomingAmount(float amount, boolean freezing, boolean hurtsExtraFromFreezing,
                                       boolean damagesHelmet, boolean wearingHeadItem) {
        float damage = amount < 0 ? 0 : amount;
        if (freezing && hurtsExtraFromFreezing) damage *= 5;
        if (damagesHelmet && wearingHeadItem) damage *= .75F;
        if (!Float.isFinite(damage)) damage = Float.MAX_VALUE;
        return damage;
    }

    public static float armorShare(float damage, float armor, float toughness) {
        float t = 2 + toughness / 4;
        float v = armor - damage / t;
        float least = armor * .2F;
        float real = v < least ? least : Math.min(v, 20F);
        return real / 25;
    }

    public static float afterArmor(float damage, float armor, float toughness) {
        return damage * (1 - armorShare(damage, armor, toughness));
    }

    public static float afterProtection(float damage, float protection) {
        float real = protection < 0 ? 0 : Math.min(protection, 20);
        return damage * (1 - real / 25);
    }

    public static float armorStep(Reduction r) {
        if (r.bypassArmor()) return r.amount();
        if (r.weaponShare() != null) return r.amount() * (1 - r.weaponShare());
        return afterArmor(r.amount(), r.armor(), r.toughness());
    }

    public static Damage resistanceStep(Reduction r, float damage) {
        if (r.bypassEffects() || r.resistance() < 0 || r.bypassResistance()) return new Damage(damage, 0);
        float left = afterResistance(damage, r.resistance());
        return new Damage(left, damage - left);
    }

    public static float afterResistance(float damage, int amplifier) {
        if (amplifier < 0) return damage;
        return Math.max(damage * (25 - (amplifier + 1) * 5) / 25F, 0);
    }

    public static boolean drawsProtection(Reduction r, float damage) {
        return !r.bypassEffects() && !(damage <= 0) && !r.bypassEnchantments();
    }

    public static float protectionStep(Reduction r, float damage) {
        if (r.bypassEffects()) return damage;
        if (damage <= 0) return 0;
        if (r.bypassEnchantments() || !(r.protection() > 0)) return damage;
        return afterProtection(damage, r.protection());
    }

    public static float witchStep(Reduction r, float damage) {
        if (!r.witch()) return damage;
        float remaining = r.itself() ? 0 : damage;
        return r.witchResistant() ? remaining * .15F : remaining;
    }

    public static Damage reduce(Reduction r) {
        Damage resisted = resistanceStep(r, armorStep(r));
        float remaining = witchStep(r, protectionStep(r, resisted.remaining()));
        return new Damage(remaining, resisted.resisted());
    }

    public static HitResult cooldown(float damage, float lastHurt, int ticksLeft, boolean bypasses) {
        if (ticksLeft > 10 && !bypasses) return new HitResult(damage <= lastHurt ? Hit.IGNORE : Hit.EXCESS, 0);
        return new HitResult(Hit.FULL, 20);
    }

    public static Optional<Vec3> knockMotion(Knock k, Vec3 v, boolean onGround) {
        Vec3 d = k.direction();
        if (k.kind() == Kind.PROJECTILE) {
            double scale = k.strength() * Math.max(1 - k.resistance(), 0);
            double dist = Math.sqrt(d.x() * d.x() + d.z() * d.z());
            double ux = dist < NORMALIZE_EPSILON ? 0 : d.x() / dist;
            double uz = dist < NORMALIZE_EPSILON ? 0 : d.z() / dist;
            double x = ux * scale, z = uz * scale;
            if (!(x * x + z * z > 0) || !Double.isFinite(x) || !Double.isFinite(z)) return Optional.empty();
            return Optional.of(new Vec3(v.x() + x, v.y() + .1, v.z() + z));
        }
        double p = k.strength() * (1 - k.resistance());
        if (k.kind() == Kind.EXPLOSION) {
            double x = d.x() * p, y = d.y() * p, z = d.z() * p;
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return Optional.empty();
            return Optional.of(new Vec3(v.x() + x, v.y() + y, v.z() + z));
        }
        if (!(p > 0)) return Optional.empty();
        double distance = Math.sqrt(d.x() * d.x() + d.z() * d.z());
        double x = distance < NORMALIZE_EPSILON ? 0 : d.x() / distance * p;
        double z = distance < NORMALIZE_EPSILON ? 0 : d.z() / distance * p;
        double y = onGround ? Math.min(v.y() / 2 + p, .4) : v.y();
        return Optional.of(new Vec3(v.x() / 2 - x, y, v.z() / 2 - z));
    }
}
