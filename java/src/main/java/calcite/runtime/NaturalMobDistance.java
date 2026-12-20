package calcite.runtime;

import java.util.function.IntSupplier;

/** Distance rules used by natural spawning and Mob.checkDespawn. Distances are squared. */
final class NaturalMobDistance {
    private NaturalMobDistance() {}

    private static final double NEAR_SQUARED = 32 * 32;
    private static final double FAR_SQUARED = 128 * 128;

    enum Result { KEEP, RESET_IDLE, DISCARD }

    static boolean canSpawn(double distanceSquared) {
        return distanceSquared > 24 * 24 && distanceSquared <= FAR_SQUARED;
    }

    static double squared(calcite.game.Vec3 a, double x, double y, double z) {
        double dx=a.x()-x,dy=a.y()-y,dz=a.z()-z;
        return dx*dx+dy*dy+dz*dz;
    }

    /** The random draw is made only when the idle timeout has elapsed. */
    static Result check(boolean peaceful, boolean peacefulAllowed, boolean persistent,
                        boolean removableFarAway, int idleTicks, double distanceSquared,
                        IntSupplier idleRoll) {
        if (peaceful && !peacefulAllowed) return Result.DISCARD;
        if (!Double.isFinite(distanceSquared)) return Result.KEEP;
        if (!persistent && distanceSquared > FAR_SQUARED && removableFarAway) return Result.DISCARD;
        if (!persistent && idleTicks > 600 && idleRoll.getAsInt() == 0
                && distanceSquared > NEAR_SQUARED && removableFarAway) return Result.DISCARD;
        return distanceSquared < NEAR_SQUARED ? Result.RESET_IDLE : Result.KEEP;
    }
}
