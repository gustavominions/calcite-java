package calcite.game;

// Port of pinned Calcite world.mob, distributed under MIT.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.List;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;

/** BreedGoal and its offspring rolls for cows, pigs, chickens and mooshrooms. */
public final class FarmBreeding {
    public enum Kind { COW, PIG, CHICKEN, MOOSHROOM }
    public record Animal(int id, Kind kind, Vec3 feet, float eyes, Aabb bounds, double visibility,
                         boolean alive, boolean inLove, boolean panicking, int variant) {}
    public record Pursuit(int partner, Vec3 lookAt, Vec3 moveTo, float yawLimit, float pitchLimit, double speed) {}
    public record Birth(int partner, Kind kind, Vec3 at, int variant, int xp, int parentsCooldown) {}

    private final double speed;
    private Integer partner;
    private int loveTime;

    public FarmBreeding(double speed) { this.speed = speed; }

    /** Candidates arrive in the entity query's stable order; first wins a distance tie. */
    public boolean canStart(Animal parent, List<Animal> nearby) {
        if (!parent.inLove()) return false;
        var search = parent.bounds().inflate(8, 8, 8);
        double best = Double.MAX_VALUE;
        partner = null;
        for (var other : nearby) {
            if (other.id() == parent.id() || other.kind() != parent.kind()
                    || !other.alive() || !other.inLove() || other.panicking() || !search.intersects(other.bounds())) continue;
            double d = distance(parent.feet(), other.feet());
            double within = Math.max(8.0 * other.visibility(), 2.0);
            if (d > within * within) continue;
            if (d < best) {
                best = d;
                partner = other.id();
            }
        }
        return partner != null;
    }

    public Integer partner() { return partner; }
    public int loveTime() { return loveTime; }

    public boolean continuing(List<Animal> nearby) {
        var other = current(nearby);
        return other != null && other.alive() && other.inLove() && loveTime < 60 && !other.panicking();
    }

    public void stop() {
        partner = null;
        loveTime = 0;
    }

    /**
     * The host handles pursuit before offspring draws: navigation can use the same random source.
     * On birth it resets both parents' clocks and handles the reported baby and optional XP.
     */
    public Birth tick(Animal parent, List<Animal> nearby, float headPitchLimit, Consumer<Pursuit> pursue,
                      boolean mobDrops, RandomGenerator random) {
        var other = current(nearby);
        if (other == null) return null;
        Vec3 at = other.feet();
        pursue.accept(new Pursuit(other.id(), new Vec3(at.x(), at.y() + other.eyes(), at.z()), at, 10, headPitchLimit, speed));
        if (++loveTime < 30 || !(distance(parent.feet(), at) < 9.0)) return null;
        int value = parent.variant();
        boolean mutated = parent.kind() == Kind.MOOSHROOM && value == other.variant() && random.nextInt(1024) == 0;
        if (mutated) value = 1 - value;
        else if (!random.nextBoolean()) value = other.variant();
        int xp = mobDrops ? random.nextInt(7) + 1 : 0;
        return new Birth(other.id(), parent.kind(), parent.feet(), value, xp, 6000);
    }

    private Animal current(List<Animal> nearby) {
        if (partner != null)
            for (var other : nearby) if (other.id() == partner) return other;
        return null;
    }

    private static double distance(Vec3 from, Vec3 to) {
        double dx = from.x() - to.x(), dy = from.y() - to.y(), dz = from.z() - to.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
