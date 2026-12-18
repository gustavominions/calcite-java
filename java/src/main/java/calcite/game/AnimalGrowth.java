package calcite.game;

// Port of pinned Calcite world.mob, distributed under MIT.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.random.RandomGenerator;

/** Growth, age locking and breeding clocks of ordinary ageable animals and sniffers. */
public final class AnimalGrowth {
    public enum Kind { ORDINARY, SNIFFER }
    public enum Feeding { PASS, STARTED_LOVE, FED_BABY }
    public enum Lock {
        PASS(null), LOCKED("item.golden_dandelion.use"), UNLOCKED("item.golden_dandelion.unuse");
        private final String sound;
        Lock(String sound) { this.sound = sound; }
        public String sound() { return sound; }
    }
    public enum Effect { HAPPY_VILLAGER, PAUSE_MOB_GROWTH, RESET_MOB_GROWTH }
    public record Particle(Effect effect, Vec3 at) {}
    public record Tick(boolean becameAdult, List<Particle> particles) {
        public Tick { particles = List.copyOf(particles); }
    }

    public record Saved(int age, int forcedAge, boolean locked, int inLove, UUID loveCause, boolean persistent) {}

    private final Kind kind;
    private int age, forcedAge, inLove, forcedAgeTimer, lockParticles;
    private UUID loveCause;
    private boolean locked, persistent;

    public AnimalGrowth(Kind kind, Saved state) {
        this.kind = kind;
        age = state.age();
        forcedAge = state.forcedAge();
        locked = state.locked();
        inLove = state.inLove();
        loveCause = state.loveCause();
        persistent = state.persistent();
    }

    public Saved saved() { return new Saved(age, forcedAge, locked, inLove, loveCause, persistent); }
    public boolean baby() { return age < 0; }
    public int forcedAgeTimer() { return forcedAgeTimer; }
    public int lockParticleTicks() { return lockParticles; }

    /** The caller checks the species food tag and any species-specific love restrictions. */
    public Feeding feed(boolean alive, boolean acceptsFood, boolean mayStartLove, UUID source) {
        if (!alive || !acceptsFood) return Feeding.PASS;
        if (mayStartLove && age == 0 && inLove <= 0) {
            inLove = 600;
            loveCause = source;
            return Feeding.STARTED_LOVE;
        }
        if (!canGrow()) return Feeding.PASS;
        int seconds = (int) ((float) (-age / 20) * .1F);
        int before = age;
        age = Math.min(0, age + seconds * 20);
        forcedAge += age - before;
        if (forcedAgeTimer == 0) forcedAgeTimer = 40;
        if (age == 0) age = forcedAge;
        return Feeding.FED_BABY;
    }

    /** The caller has recognized a golden dandelion interaction. */
    public Lock useGoldenDandelion(boolean alive, boolean cannotBeAgeLocked) {
        if (!alive || !baby() || lockParticles != 0 || cannotBeAgeLocked) return Lock.PASS;
        locked = !locked;
        age = kind == Kind.SNIFFER ? -48000 : -24000;
        lockParticles = 40;
        if (locked) persistent = true;
        return locked ? Lock.LOCKED : Lock.UNLOCKED;
    }

    /** Both cooldown and love are reset by this phase after the caller completes breeding. */
    public void finishBreeding() {
        age = 6000;
        inLove = 0;
    }

    /** Runs the animal's late entity tick after movement, only when its level entered that phase. */
    public Tick tick(boolean alive, Vec3 feet, float width, float height, RandomGenerator random) {
        var particles = new ArrayList<Particle>(2);
        if (forcedAgeTimer > 0) {
            if (forcedAgeTimer % 4 == 0) {
                particles.add(new Particle(Effect.HAPPY_VILLAGER, new Vec3(
                        feet.x() + width * (2.0 * random.nextDouble() - 1.0),
                        feet.y() + height * random.nextDouble() + .5,
                        feet.z() + width * (2.0 * random.nextDouble() - 1.0))));
            }
            forcedAgeTimer--;
        }

        boolean grew = false;
        if (alive) {
            if (canGrow()) grew = ++age == 0;
            else if (age > 0) --age;
        }

        if (lockParticles > 0) {
            if (lockParticles % 2 == 0) {
                particles.add(new Particle(locked ? Effect.PAUSE_MOB_GROWTH : Effect.RESET_MOB_GROWTH, new Vec3(
                        feet.x() + width * (2.0 * random.nextDouble() - 1.0),
                        feet.y() + height * ((2.0 * random.nextDouble() - 1.0) * .2) + height + (locked ? (double) .2F : 0),
                        feet.z() + width * (2.0 * random.nextDouble() - 1.0))));
            }
            lockParticles--;
        }

        if (age != 0) inLove = 0;
        if (inLove > 0 && --inLove % 10 == 0) {
            // Hearts are client-side, but the original server still consumes the random draws.
            for (int i = 0; i < 3; i++) random.nextGaussian();
            for (int i = 0; i < 3; i++) random.nextDouble();
        }
        return new Tick(grew, particles);
    }

    boolean advanceFromGrass() {
        if (!canGrow()) return false;
        age = Math.min(0, age + 1200);
        if (age != 0) return false;
        age = forcedAge;
        return true;
    }

    private boolean canGrow() { return baby() && !locked; }
}
