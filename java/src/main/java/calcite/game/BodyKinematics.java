package calcite.game;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.TreeSet;

/** Pure movement resolution and selected entity effects from world/body.calx. */
public final class BodyKinematics {
    private static final double EPSILON = 1.0E-7, MOVEMENT_EQUAL = 1.0E-5F;
    private BodyKinematics() {}

    public record Contact(BlockPos block, ShapeCollision.Shape shape) {}

    public interface Collisions {
        /** Only shapes relevant to the requested area, in the level's collision order. */
        List<Contact> blocks(Aabb area);
        default BlockRaycast.Border border() { return null; }
    }

    public record Move(Vec3 displacement, boolean updatePosition, boolean hitX, boolean hitZ,
                       boolean verticalCollision, boolean verticalBelow, boolean onGround, BlockPos support) {}

    public static Move resolve(Collisions world, List<Aabb> otherEntities, Aabb body, Vec3 feet, Vec3 requested,
                               float step, boolean wasOnGround, boolean owned, boolean noPhysics,
                               boolean blocklessSupport, boolean priorVerticalCollision,
                               boolean priorVerticalBelow, BlockPos priorSupport) {
        if (noPhysics) return new Move(requested, true, false, false, false, false, wasOnGround, priorSupport);
        double requestedLength = lengthSq(requested);
        Vec3 moved = requested;
        if (requestedLength != 0) {
            Aabb area = sweep(body, requested);
            Aabb nearArea = area.sweep(0, step, 0).inflate(EPSILON, EPSILON, EPSILON);
            List<Aabb> near = new ArrayList<>();
            for (Aabb other : otherEntities)
                if (other.intersects(nearArea) && other.foundFrom(nearArea)) near.add(other);
            moved = ShapeCollision.clip(gather(world, near, area, feet), body, requested);
            if (step > 0) moved = step(world, near, body, feet, requested, moved, step, wasOnGround);
        }
        double resolvedLength = lengthSq(moved);
        boolean updatePosition = resolvedLength > EPSILON || requestedLength - resolvedLength < EPSILON;
        boolean hitX = !equivalent(requested.x(), moved.x());
        boolean hitZ = !equivalent(requested.z(), moved.z());
        if (requested.y() == 0 && !owned) {
            return new Move(moved, updatePosition, hitX, hitZ, priorVerticalCollision,
                    priorVerticalBelow, wasOnGround, priorSupport);
        }
        boolean vertical = requested.y() != moved.y(), below = vertical && requested.y() < 0;
        BlockPos support = null;
        if (below) {
            Vec3 position = updatePosition ? new Vec3(feet.x() + moved.x(), feet.y() + moved.y(), feet.z() + moved.z()) : feet;
            Aabb at = updatePosition ? body.move(moved.x(), moved.y(), moved.z()) : body;
            support = support(world, at, position, moved.x(), moved.z(), blocklessSupport).orElse(null);
        }
        return new Move(moved, updatePosition, hitX, hitZ, vertical, below, below, support);
    }

    private static Vec3 step(Collisions world, List<Aabb> near, Aabb body, Vec3 feet, Vec3 ask,
                             Vec3 moved, float highestStep, boolean wasOnGround) {
        boolean landing = ask.y() != moved.y() && ask.y() < 0;
        if (!(landing || wasOnGround) || (ask.x() == moved.x() && ask.z() == moved.z())) return moved;
        Aabb grounded = landing ? body.move(0, moved.y(), 0) : body;
        Aabb area = grounded.sweep(ask.x(), highestStep, ask.z());
        if (!landing) area = area.sweep(0, -MOVEMENT_EQUAL, 0);
        List<ShapeCollision.Shape> shapes = gather(world, near, area, feet);
        var heights = new TreeSet<Float>();
        for (var shape : shapes) {
            for (Aabb part : shape.boxes()) {
                add(heights, (float) (part.minY() - grounded.minY()), (float) moved.y(), highestStep);
                add(heights, (float) (part.maxY() - grounded.minY()), (float) moved.y(), highestStep);
            }
        }
        double got = moved.x() * moved.x() + moved.z() * moved.z();
        for (float height : heights) {
            Vec3 candidate = ShapeCollision.clip(shapes, grounded, new Vec3(ask.x(), height, ask.z()));
            if (candidate.x() * candidate.x() + candidate.z() * candidate.z() > got) {
                return new Vec3(candidate.x(), candidate.y() - (body.minY() - grounded.minY()), candidate.z());
            }
        }
        return moved;
    }

    private static void add(TreeSet<Float> heights, float h, float skip, float most) {
        if (h < 0 || h == skip || h > most) return;
        heights.add(h == 0 ? 0 : h);
    }

    private static List<ShapeCollision.Shape> gather(Collisions world, List<Aabb> near, Aabb area, Vec3 feet) {
        List<ShapeCollision.Shape> shapes = new ArrayList<>();
        for (Aabb e : near) shapes.add(ShapeCollision.Shape.of(e));
        var border = world.border();
        if (border != null) {
            List<Aabb> outer = border.shape(feet.x(), feet.z(), area);
            if (!outer.isEmpty()) shapes.add(new ShapeCollision.Shape(outer));
        }
        for (Contact c : world.blocks(area)) shapes.add(c.shape());
        return shapes;
    }

    public static Optional<BlockPos> support(Collisions world, Aabb body, Vec3 feet, double mx, double mz,
                                             boolean blockless) {
        Aabb test = new Aabb(body.minX(), body.minY() - 1.0E-6, body.minZ(), body.maxX(), body.minY(), body.maxZ());
        BlockPos hit = supportAt(world, test, feet);
        if (hit != null || blockless) return Optional.ofNullable(hit);
        return Optional.ofNullable(supportAt(world, test.move(-mx, 0, -mz), feet));
    }

    private static BlockPos supportAt(Collisions world, Aabb test, Vec3 feet) {
        BlockPos nearest = null;
        double best = Double.MAX_VALUE;
        for (Contact c : world.blocks(test)) {
            boolean overlaps = false;
            BlockPos b = c.block();
            List<Aabb> boxes = c.shape().boxes();
            for (Aabb part : boxes) {
                boolean fullCube = boxes.size() == 1 && part.minX() == b.x() && part.minY() == b.y() && part.minZ() == b.z()
                        && part.maxX() == b.x() + 1.0 && part.maxY() == b.y() + 1.0 && part.maxZ() == b.z() + 1.0;
                if (fullCube ? test.intersects(part) : ShapeCollision.meets(test, part)) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) continue;
            double dx = b.x() + .5 - feet.x(), dy = b.y() + .5 - feet.y(), dz = b.z() + .5 - feet.z();
            double distance = dx * dx + dy * dy + dz * dz;
            if (nearest == null || distance < best || distance == best && compare(b, nearest) > 0) {
                best = distance;
                nearest = b;
            }
        }
        return nearest;
    }

    private static int compare(BlockPos a, BlockPos b) {
        if (a.y() != b.y()) return Integer.compare(a.y(), b.y());
        if (a.z() != b.z()) return Integer.compare(a.z(), b.z());
        return Integer.compare(a.x(), b.x());
    }

    public record Fall(double pendingDistance, OptionalDouble landedDistance) {}

    public static Fall fall(double prior, double dy, boolean inWater, boolean inLava, boolean onGround) {
        double distance = dy < 0 ? prior - dy : prior;
        distance *= inWater ? 0 : inLava ? .5 : 1;
        if (!onGround) return new Fall(distance, OptionalDouble.empty());
        return new Fall(0, distance > 0 ? OptionalDouble.of(distance) : OptionalDouble.empty());
    }

    public static double effectiveGravity(double base, boolean noGravity, boolean slowFalling, double vy) {
        double g = noGravity ? 0 : base;
        return slowFalling && vy <= 0 ? (g <= .01 ? g : .01) : g;
    }

    public record Bubble(double verticalVelocity, boolean resetFall) {}

    public static Bubble bubble(double vy, boolean drag, boolean above, boolean still, boolean projectile) {
        if (projectile) return new Bubble(vy + (drag ? -.03 : above ? .1 : .06), !above);
        if (still) return new Bubble(vy, !above);
        if (above) return new Bubble(drag ? Math.max(vy - .03, -.9) : Math.min(vy + .1, 1.8), false);
        return new Bubble(drag ? Math.max(vy - .03, -.3) : Math.min(vy + .06, .7), true);
    }

    public static Optional<Vec3> honeySlide(BlockPos block, Vec3 feet, float width, Vec3 vel, boolean onGround) {
        if (onGround || feet.y() > block.y() + .9375 - EPSILON) return Optional.empty();
        double old = vel.y() / (double) .98F + .08;
        if (old >= -.08) return Optional.empty();
        double dx = Math.abs(block.x() + .5 - feet.x()), dz = Math.abs(block.z() + .5 - feet.z());
        double reach = .4375 + (double) (width / 2F);
        if (!(dx + EPSILON > reach || dz + EPSILON > reach)) return Optional.empty();
        double slowed = old < -.13 ? -.05 / old : 1;
        // A positive result means the caller also holds the body still and resets fall distance.
        return Optional.of(new Vec3(vel.x() * slowed, (-.05 - .08) * (double) .98F, vel.z() * slowed));
    }

    /** The per-body, per-axis cap for piston displacement, scoped to the current game time. */
    public static final class PistonLimiter {
        private long time = Long.MIN_VALUE;
        private final double[] pushed = new double[3];

        public Optional<Vec3> limit(Vec3 request, long now) {
            if (lengthSq(request) <= EPSILON) return Optional.of(request);
            if (now != time) {
                java.util.Arrays.fill(pushed, 0);
                time = now;
            }
            int axis = request.x() != 0 ? 0 : request.y() != 0 ? 1 : request.z() != 0 ? 2 : -1;
            if (axis < 0) return Optional.empty();
            double step = axis == 0 ? request.x() : axis == 1 ? request.y() : request.z();
            double total = Math.max(-.51, Math.min(.51, pushed[axis] + step));
            double move = total - pushed[axis];
            pushed[axis] = total;
            if (Math.abs(move) <= MOVEMENT_EQUAL) return Optional.empty();
            return Optional.of(new Vec3(axis == 0 ? move : 0, axis == 1 ? move : 0, axis == 2 ? move : 0));
        }
    }

    private static double lengthSq(Vec3 v) { return v.x() * v.x() + v.y() * v.y() + v.z() * v.z(); }
    private static Aabb sweep(Aabb b, Vec3 d) { return b.sweep(d.x(), d.y(), d.z()); }
    private static boolean equivalent(double a, double b) { return Math.abs(b - a) < MOVEMENT_EQUAL; }
}
