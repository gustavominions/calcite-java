package calcite.runtime;

import calcite.game.Vec3;
import java.util.random.RandomGenerator;

/**
 * The server-side state of a blaze's attack goal and vertical movement.
 * Goal selection and projectile creation are supplied by the level.
 */
final class LiveBlazeBehavior {
    enum Action { NONE, MELEE, SHOOT }

    /** Movement toward the target is requested while close or recently in sight. */
    record Tick(Action action, boolean moveToTarget, boolean lookAtTarget, boolean charged) {}

    private int step;
    private int time;
    private int unseen;
    private boolean charged;
    private int hoverTime;
    private float hoverOffset;

    record View(boolean running,int step,int time,int unseen,boolean charged,int hoverTime,float hoverOffset) {}
    View view(boolean running){return new View(running,step,time,unseen,charged,hoverTime,hoverOffset);}
    LiveBlazeBehavior copy(){var out=new LiveBlazeBehavior();out.restore(this);return out;}
    void restore(LiveBlazeBehavior before){
        step=before.step;time=before.time;unseen=before.unseen;charged=before.charged;
        hoverTime=before.hoverTime;hoverOffset=before.hoverOffset;
    }
    void start() {
        step = 0;
    }

    void stop() {
        charged = false;
        unseen = 0;
    }

    boolean charged() {
        return charged;
    }

    /**
     * Advance one goal tick. The distance is squared and the follow range is in blocks.
     * The caller only ticks the goal while it has a living target.
     */
    Tick tick(double distanceSquared, double followRange, boolean visible) {
        time--;
        if (visible) unseen = 0;
        else unseen++;
        if (distanceSquared < 4) {
            if (!visible) return new Tick(Action.NONE, false, false, charged);
            Action action = Action.NONE;
            if (time <= 0) {
                time = 20;
                action = Action.MELEE;
            }
            return new Tick(action, true, false, charged);
        }
        if (distanceSquared < followRange * followRange && visible) {
            Action action = Action.NONE;
            if (time <= 0) {
                step++;
                if (step == 1) {
                    time = 60;
                    charged = true;
                } else if (step <= 4) {
                    time = 6;
                    action = Action.SHOOT;
                } else {
                    time = 100;
                    step = 0;
                    charged = false;
                }
            }
            return new Tick(action, false, true, charged);
        }
        return new Tick(Action.NONE, unseen < 5, false, charged);
    }

    /** Apply the periodic altitude adjustment to the current vertical velocity. */
    double hover(double velocityY, double ownEyeY, Double targetEyeY, RandomGenerator random) {
        if (--hoverTime <= 0) {
            hoverTime = 100;
            hoverOffset = (float)(0.5 + 6.891 * (random.nextDouble() - random.nextDouble()));
        }
        if (targetEyeY != null && targetEyeY > ownEyeY + hoverOffset) {
            return velocityY + (0.3f - velocityY) * 0.3f;
        }
        return velocityY;
    }

    /** Direction supplied to a small fireball, with the goal's horizontal spread. */
    static Vec3 shotDirection(Vec3 centerDelta, double distanceSquared, RandomGenerator random) {
        double x = centerDelta.x();
        double y = centerDelta.y();
        double z = centerDelta.z();
        double spread = 2.297 * Math.sqrt(Math.sqrt(distanceSquared)) * 0.5;
        x += spread * (random.nextDouble() - random.nextDouble());
        z += spread * (random.nextDouble() - random.nextDouble());
        return new Vec3(x, y, z);
    }
}
