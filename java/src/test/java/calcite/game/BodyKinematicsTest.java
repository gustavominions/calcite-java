package calcite.game;

import calcite.game.BlockRaycast.Border;
import calcite.game.BodyKinematics.Collisions;
import calcite.game.BodyKinematics.Contact;
import calcite.game.BodyKinematics.Move;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class BodyKinematicsTest {
    public static void main(String[] args) {
        fallAndStep();
        borderFromUpstream();
        bodyEffects();
        pistonCaps();
    }

    private static void fallAndStep() {
        var floor = new Grid(null);
        var landed = move(floor, new Vec3(.5, 1.1, .5), new Vec3(0, -.2, 0), 0, false, .25);
        equal(new Vec3(0, 1 - 1.1, 0), landed.displacement(), "upstream item landing");
        equal(new BlockPos(0, 0, 0), landed.support(), "support on stone");
        equal(true, landed.verticalBelow(), "below collision");
        var falling = move(floor, new Vec3(.5, 1.5, .5), new Vec3(0, -.2, 0), 0, false, .25);
        equal(new Vec3(0, -.2, 0), falling.displacement(), "upstream uncontrolled fall");
        equal(false, falling.onGround(), "free falling");
        floor.slab = true;
        var asked = new Vec3(1.2, -.08, 0);
        var stepper = new Vec3(.5, 1, .5);
        var blocked = move(floor, stepper, asked, 0, true, .6);
        near(.2, blocked.displacement().x(), "no stepping");
        equal(true, blocked.hitX(), "slab side contact");
        var stepped = move(floor, stepper, asked, .6F, true, .6);
        near(1.2, stepped.displacement().x(), "horizontal motion extended by step");
        near(.5, stepped.displacement().y(), "smallest successful height");
        equal(false, stepped.hitX(), "free after step");
    }

    private static void borderFromUpstream() {
        var tight = new Grid(new Border(-4.5, -4.5, 4.5, 4.5));
        walk(tight, 4, 0, .8, 0, 4.5, 0);
        walk(tight, 0, -4, 0, -.8, 0, -4.5);
        walk(tight, 0, 4.5, .5, 0, .5, 4.5);
        walk(tight, 5, 0, .3, 0, 5.3, 0);
        // The entity is outside the west plane but is still stopped at the north plane.
        walk(tight, -5, -4, 0, -.8, -5, -4.5);
        var wide = new Grid(new Border(-100.5, -100.5, 100.5, 100.5));
        walk(wide, 4, 0, .8, 0, 4.8, 0);
    }

    private static void walk(Grid world, double x, double z, double dx, double dz, double outX, double outZ) {
        Move result = move(world, new Vec3(x, 1, z), new Vec3(dx, -.08, dz), .6F, true, 1);
        equal(outX, x + result.displacement().x(), "border walk x (" + x + "," + z + ")");
        equal(outZ, z + result.displacement().z(), "border walk z (" + x + "," + z + ")");
    }

    private static void bodyEffects() {
        equal(0D, BodyKinematics.effectiveGravity(.08, true, false, -1), "no gravity");
        equal(.01, BodyKinematics.effectiveGravity(.08, false, true, -1), "slow fall");
        equal(.08, BodyKinematics.effectiveGravity(.08, false, true, 1), "rising slow fall unchanged");
        equal(1.5, BodyKinematics.fall(1, -.5, false, false, true).landedDistance().orElseThrow(), "fall resets once landed");
        equal(false, BodyKinematics.fall(1, -.5, true, false, true).landedDistance().isPresent(), "water prevents fall damage");
        equal(.75, BodyKinematics.fall(1, -.5, false, true, false).pendingDistance(), "lava reduces fall");
        equal(new BodyKinematics.Bubble(-.3, true), BodyKinematics.bubble(-1, true, false, false, false), "downward bound");
        equal(new BodyKinematics.Bubble(2.1, false), BodyKinematics.bubble(2, false, true, false, true), "projectile not capped");
        var honey = BodyKinematics.honeySlide(new BlockPos(0, 0, 0), new Vec3(1.4, .5, .5), .6F,
                new Vec3(1, -.3, 0), false).orElseThrow();
        equal(-.13 * (double) .98F, honey.y(), "honey descent");
        equal(true, honey.x() < 1, "honey horizontal drag");
    }

    private static void pistonCaps() {
        var restriction = new BodyKinematics.PistonLimiter();
        var x = new Vec3(.4, 0, 0);
        equal(x, restriction.limit(x, 1).orElseThrow(), "first push");
        near(.11, restriction.limit(x, 1).orElseThrow().x(), "limited to .51 during the same tick");
        equal(true, restriction.limit(x, 1).isEmpty(), "third push dropped");
        var y = new Vec3(0, .4, 0);
        equal(y, restriction.limit(y, 1).orElseThrow(), "separate axis budget");
        equal(x, restriction.limit(x, 2).orElseThrow(), "new tick resets budget");
        near(.001, restriction.limit(new Vec3(.001, 0, 0), 2).orElseThrow().x(), "one thousandth push");
        var tiny = new Vec3(1.0E-5, 0, 0);
        equal(tiny, restriction.limit(tiny, 2).orElseThrow(), "tiny motion bypasses limiter");
    }

    private static Move move(Grid world, Vec3 pos, Vec3 delta, float step, boolean onGround, double width) {
        double half = width / 2;
        var bounds = new Aabb(pos.x() - half, pos.y(), pos.z() - half, pos.x() + half, pos.y() + 1, pos.z() + half);
        return BodyKinematics.resolve(world, List.of(), bounds, pos, delta,
                step, onGround, true, false, false, false, false, null);
    }

    private static final class Grid implements Collisions {
        private final Border border;
        private boolean slab;
        private Grid(Border border) { this.border = border; }
        @Override public Border border() { return border; }
        @Override public List<Contact> blocks(Aabb area) {
            List<Contact> out = new ArrayList<>();
            boolean nearFloor = area.minY() <= 1.0001;
            if (nearFloor) {
                for (int z = (int) Math.floor(area.minZ() - .01); z <= (int) Math.floor(area.maxZ() + .01); z++) {
                    for (int x = (int) Math.floor(area.minX() - .01); x <= (int) Math.floor(area.maxX() + .01); x++) {
                        out.add(new Contact(new BlockPos(x, 0, z), ShapeCollision.Shape.of(new Aabb(x, 0, z, x + 1, 1, z + 1))));
                    }
                }
            }
            var added = new Aabb(1, 1, 0, 2, 1.5, 1);
            if (slab && added.intersects(area.inflate(.0001, .0001, .0001))) {
                out.add(new Contact(new BlockPos(1, 1, 0), ShapeCollision.Shape.of(added)));
            }
            return out;
        }
    }

    private static void near(double expected, double actual, String context) {
        if (Math.abs(expected - actual) > 1E-12) throw new AssertionError(context + ": expected " + expected + ", got " + actual);
    }

    private static void equal(Object expected, Object actual, String context) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(context + ": expected " + expected + ", got " + actual);
    }
}
