package calcite.game;

import calcite.game.FlowingFluid.Direction;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Block/outline/visual/fluid clipping and world border geometry from world/clip.calx. */
public final class BlockRaycast {
    private static final double EPS = 1.0E-7, BORDER_EPS = 1.0E-5F;
    private static final Direction[] FACE_NEGATIVE = {Direction.WEST, Direction.DOWN, Direction.NORTH};
    private static final Direction[] FACE_POSITIVE = {Direction.EAST, Direction.UP, Direction.SOUTH};
    private static final Direction[] ORDINALS = Direction.values();
    private BlockRaycast() {}

    public enum ShapeKind { COLLIDER, OUTLINE, VISUAL }
    public enum FluidMode { NONE, SOURCE_ONLY, ANY }

    public record Hit(Vec3 point, Direction face, BlockPos block, boolean missed, boolean border) {
        private Hit withFace(Direction d) { return new Hit(point, d, block, missed, border); }
    }

    /** Provider returns block-local boxes; contextual shape selection belongs in the provider. */
    public interface Shapes {
        List<Aabb> boxes(BlockPos block, ShapeKind kind);
        default List<Aabb> interaction(BlockPos block) { return List.of(); }
        default double fluidHeight(BlockPos block, FluidMode mode) { return 0; }
    }

    public record Border(double west, double north, double east, double south) {
        public static Border widest() { return new Border(-29_999_984, -29_999_984, 29_999_984, 29_999_984); }

        public boolean contains(double x, double z) { return x >= west && x < east && z >= north && z < south; }

        public boolean contains(Aabb b) {
            return contains(b.minX(), b.minZ()) && contains(b.maxX() - BORDER_EPS, b.maxZ() - BORDER_EPS);
        }

        public boolean close(double x, double z, Aabb box) {
            double across = Math.max(Math.max(Math.abs(box.maxX() - box.minX()), Math.abs(box.maxZ() - box.minZ())), 1);
            double nearest = Math.min(Math.min(x - west, east - x), Math.min(z - north, south - z));
            return nearest < across * 2 && x >= west - across && x < east + across && z >= north - across && z < south + across;
        }

        public boolean collides(double x, double z, Aabb box) {
            return close(x, z, box) && (box.minX() < Math.floor(west) || box.maxX() > Math.ceil(east)
                    || box.minZ() < Math.floor(north) || box.maxZ() > Math.ceil(south));
        }

        public List<Aabb> shape(double x, double z, Aabb box) {
            if (!close(x, z, box)) return List.of();
            double w = Math.floor(west), n = Math.floor(north), e = Math.ceil(east), s = Math.ceil(south);
            double lo = Double.NEGATIVE_INFINITY, hi = Double.POSITIVE_INFINITY;
            return List.of(new Aabb(lo, lo, lo, w, hi, hi), new Aabb(e, lo, lo, hi, hi, hi),
                    new Aabb(w, lo, lo, e, hi, n), new Aabb(w, lo, s, e, hi, hi));
        }

        public Hit clamp(Hit hit, Vec3 from) {
            Vec3 p = hit.point();
            if (!contains(from.x(), from.z()) || contains(p.x(), p.z())) return hit;
            double x = p.x() < west ? west : Math.min(p.x(), east - BORDER_EPS);
            double z = p.z() < north ? north : Math.min(p.z(), south - BORDER_EPS);
            Vec3 clamped = new Vec3(x, p.y(), z);
            return new Hit(clamped, nearestDirection(p.x() - from.x(), p.y() - from.y(), p.z() - from.z()),
                    containing(clamped), false, true);
        }
    }

    public static Hit trace(Shapes shapes, Vec3 from, Vec3 to, ShapeKind kind, FluidMode fluidMode) {
        Objects.requireNonNull(shapes);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(fluidMode);
        if (!blockRange(from) || !blockRange(to)) throw new IllegalArgumentException("ray endpoints must lie within world coordinates");
        if (from.x() == to.x() && from.y() == to.y() && from.z() == to.z()) return miss(from, to);
        double startX = expand(from.x(), to.x()), startY = expand(from.y(), to.y()), startZ = expand(from.z(), to.z());
        double dx = expand(to.x(), from.x()) - startX, dy = expand(to.y(), from.y()) - startY,
                dz = expand(to.z(), from.z()) - startZ;
        int x = floor(startX), y = floor(startY), z = floor(startZ);
        int sx = sign(dx), sy = sign(dy), sz = sign(dz);
        Hit first = clipBlock(shapes, new BlockPos(x, y, z), from, to, kind, fluidMode);
        if (first != null) return first;
        double stepX = sx == 0 ? Double.MAX_VALUE : sx / dx;
        double stepY = sy == 0 ? Double.MAX_VALUE : sy / dy;
        double stepZ = sz == 0 ? Double.MAX_VALUE : sz / dz;
        double tx = stepX * (sx > 0 ? 1 - frac(startX) : frac(startX));
        double ty = stepY * (sy > 0 ? 1 - frac(startY) : frac(startY));
        double tz = stepZ * (sz > 0 ? 1 - frac(startZ) : frac(startZ));
        while (tx <= 1 || ty <= 1 || tz <= 1) {
            if (tx < ty) {
                if (tx < tz) { x += sx; tx += stepX; }
                else { z += sz; tz += stepZ; }
            } else if (ty < tz) {
                y += sy; ty += stepY;
            } else {
                z += sz; tz += stepZ;
            }
            Hit crossed = clipBlock(shapes, new BlockPos(x, y, z), from, to, kind, fluidMode);
            if (crossed != null) return crossed;
        }
        return miss(from, to);
    }

    private static Hit clipBlock(Shapes shapes, BlockPos block, Vec3 from, Vec3 to, ShapeKind kind, FluidMode mode) {
        Hit dry = clipShape(shapes.boxes(block, kind), from, to, block);
        if (dry != null) {
            Hit override = clipShape(shapes.interaction(block), from, to, block);
            if (override != null && distance(override.point(), from) < distance(dry.point(), from)) dry = dry.withFace(override.face());
        }
        if (mode == FluidMode.NONE) return dry;
        double top = shapes.fluidHeight(block, mode);
        if (top <= 0) return dry;
        Hit wet = clipShape(List.of(new Aabb(0, 0, 0, 1, top, 1)), from, to, block);
        if (dry == null) return wet;
        if (wet == null || distance(dry.point(), from) <= distance(wet.point(), from)) return dry;
        return wet;
    }

    public static Optional<Hit> shape(List<Aabb> boxes, Vec3 from, Vec3 to, BlockPos block) {
        return Optional.ofNullable(clipShape(boxes, from, to, block));
    }

    private static Hit clipShape(List<Aabb> boxes, Vec3 from, Vec3 to, BlockPos block) {
        if (boxes.isEmpty()) return null;
        double dx = to.x() - from.x(), dy = to.y() - from.y(), dz = to.z() - from.z();
        if (dx * dx + dy * dy + dz * dz < EPS) return null;
        Vec3 slightlyIn = new Vec3(from.x() + dx * .001, from.y() + dy * .001, from.z() + dz * .001);
        Vec3 localPoint = new Vec3(slightlyIn.x() - block.x(), slightlyIn.y() - block.y(), slightlyIn.z() - block.z());
        for (Aabb b : boxes) {
            if (b.contains(localPoint)) return new Hit(slightlyIn, nearestDirection(dx, dy, dz).opposite(), block, false, false);
        }
        double scale = 1;
        Direction face = null;
        for (Aabb part : boxes) {
            Aabb world = part.move(block.x(), block.y(), block.z());
            for (int a = 0; a < 3; a++) {
                int b = (a + 1) % 3, c = (a + 2) % 3;
                double da = a == 0 ? dx : a == 1 ? dy : dz;
                if (Math.abs(da) <= EPS) continue;
                double db = b == 0 ? dx : b == 1 ? dy : dz, dc = c == 0 ? dx : c == 1 ? dy : dz;
                double t = ((da > EPS ? world.lo(a) : world.hi(a)) - along(from, a)) / da;
                double pb = along(from, b) + t * db, pc = along(from, c) + t * dc;
                if (t > 0 && t < scale && world.lo(b) - EPS < pb && pb < world.hi(b) + EPS
                        && world.lo(c) - EPS < pc && pc < world.hi(c) + EPS) {
                    scale = t;
                    face = da > EPS ? FACE_NEGATIVE[a] : FACE_POSITIVE[a];
                }
            }
        }
        if (face == null) return null;
        return new Hit(new Vec3(from.x() + scale * dx, from.y() + scale * dy, from.z() + scale * dz),
                face, block, false, false);
    }

    public static Direction nearestDirection(double dx, double dy, double dz) {
        float x = (float) dx, y = (float) dy, z = (float) dz;
        float[] dots = {-y, y, -z, z, -x, x};
        float highest = Float.MIN_VALUE;
        Direction best = Direction.NORTH;
        for (int i = 0; i < dots.length; i++) {
            if (dots[i] > highest) {
                highest = dots[i];
                best = ORDINALS[i];
            }
        }
        return best;
    }

    private static Hit miss(Vec3 from, Vec3 to) {
        return new Hit(to, nearestDirection(from.x() - to.x(), from.y() - to.y(), from.z() - to.z()), containing(to), true, false);
    }

    private static boolean blockRange(Vec3 p) { return blockRange(p.x()) && blockRange(p.y()) && blockRange(p.z()); }
    private static boolean blockRange(double d) { return d >= -33_554_432 && d <= 33_554_431; }
    private static BlockPos containing(Vec3 p) { return new BlockPos(floor(p.x()), floor(p.y()), floor(p.z())); }
    private static int floor(double d) { return (int) Math.floor(d); }
    private static double frac(double d) { return d - Math.floor(d); }
    private static int sign(double d) { return d > 0 ? 1 : d < 0 ? -1 : 0; }
    private static double expand(double a, double b) { return a + -EPS * (b - a); }
    private static double along(Vec3 p, int a) { return a == 0 ? p.x() : a == 1 ? p.y() : p.z(); }
    private static double distance(Vec3 a, Vec3 b) {
        double x = a.x() - b.x(), y = a.y() - b.y(), z = a.z() - b.z();
        return x * x + y * y + z * z;
    }
}
