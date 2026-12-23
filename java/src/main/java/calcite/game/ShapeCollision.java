package calcite.game;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Voxel shape motion clipping translated from world/movement.calx. This class does not fetch world blocks. */
public final class ShapeCollision {
    public static final double EPSILON = 1.0E-7;
    private ShapeCollision() {}

    /** All boxes and optional grid lines must already be in world coordinates. */
    public static final class Shape {
        private final List<Aabb> boxes;
        private final double[][] grid;

        public Shape(List<Aabb> boxes) {
            this.boxes = List.copyOf(boxes);
            this.grid = null;
        }

        public Shape(List<Aabb> boxes, double[] xLines, double[] yLines, double[] zLines) {
            this.boxes = List.copyOf(boxes);
            this.grid = new double[][] { xLines.clone(), yLines.clone(), zLines.clone() };
        }

        public static Shape of(Aabb box) { return new Shape(List.of(box)); }

        public Shape move(double x, double y, double z) {
            List<Aabb> out = new ArrayList<>(boxes.size());
            for (Aabb box : boxes) out.add(box.move(x, y, z));
            if (grid == null) return new Shape(out);
            double[][] moved = { grid[0].clone(), grid[1].clone(), grid[2].clone() };
            for (int a = 0; a < 3; a++) {
                double d = a == 0 ? x : a == 1 ? y : z;
                for (int i = 0; i < moved[a].length; i++) moved[a][i] += d;
            }
            return new Shape(out, moved[0], moved[1], moved[2]);
        }

        public List<Aabb> boxes() { return boxes; }

        private Double gridLine(int axis, double value, boolean up) {
            boolean found = false;
            double best = 0;
            if (grid != null) {
                for (double line : grid[axis]) {
                    if ((up ? line > value : line <= value) &&
                            (!found || (up ? line < best : line > best))) {
                        best = line;
                        found = true;
                    }
                }
                return found ? best : null;
            }
            for (Aabb box : boxes) {
                double lo = box.lo(axis), hi = box.hi(axis);
                if ((up ? lo > value : lo <= value) && (!found || (up ? lo < best : lo > best))) {
                    best = lo;
                    found = true;
                }
                if ((up ? hi > value : hi <= value) && (!found || (up ? hi < best : hi > best))) {
                    best = hi;
                    found = true;
                }
            }
            return found ? best : null;
        }
    }

    public static boolean meets(Aabb a, Aabb b) {
        return overlap(a, b, 0) && overlap(a, b, 1) && overlap(a, b, 2);
    }

    /** Full blocks use exact swept-box intersection; partial voxel shapes use voxel epsilon. */
    public static boolean meetsBlock(Shape shape, BlockPos at, Aabb area) {
        var boxes = shape.boxes();
        if (boxes.size() == 1) {
            Aabb box = boxes.getFirst();
            if (box.minX() == at.x() && box.minY() == at.y() && box.minZ() == at.z()
                    && box.maxX() == at.x()+1.0 && box.maxY() == at.y()+1.0 && box.maxZ() == at.z()+1.0)
                return area.intersects(box);
        }
        for (Aabb box : boxes) if (meets(box,area)) return true;
        return false;
    }

    private static boolean overlap(Aabb a, Aabb b, int axis) {
        return Math.min(a.hi(axis), b.hi(axis)) - Math.max(a.lo(axis), b.lo(axis)) > EPSILON;
    }

    public static Vec3 clipBoxes(List<Aabb> boxes, Aabb moving, Vec3 wanted) {
        var shapes = new ArrayList<Shape>(boxes.size());
        for (Aabb box : boxes) shapes.add(Shape.of(box));
        return clip(shapes, moving, wanted);
    }

    /** Resolve Y first, then the greater horizontal requested magnitude, with X winning a tie. */
    public static Vec3 clip(List<Shape> shapes, Aabb moving, Vec3 wanted) {
        Objects.requireNonNull(moving, "moving");
        Objects.requireNonNull(wanted, "wanted");
        if (shapes.isEmpty()) return wanted;
        double dx = wanted.x(), dy = wanted.y(), dz = wanted.z();
        double y = dy == 0 ? 0 : clipAlong(shapes, 1, moving, dy);
        Aabb lifted = moving.move(0, y, 0);
        double x, z;
        if (Math.abs(dx) < Math.abs(dz)) {
            z = dz == 0 ? 0 : clipAlong(shapes, 2, lifted, dz);
            x = dx == 0 ? 0 : clipAlong(shapes, 0, lifted.move(0, 0, z), dx);
        } else {
            x = dx == 0 ? 0 : clipAlong(shapes, 0, lifted, dx);
            z = dz == 0 ? 0 : clipAlong(shapes, 2, lifted.move(x, 0, 0), dz);
        }
        return new Vec3(x, y, z);
    }

    private static double clipAlong(List<Shape> shapes, int axis, Aabb moving, double distance) {
        double d = distance;
        for (Shape shape : shapes) {
            if (Math.abs(d) < EPSILON) return 0;
            d = clipShape(shape, axis, moving, d);
        }
        return d;
    }

    private static boolean across(Aabb shape, Aabb moving, int axis) {
        return shape.lo(axis) <= moving.hi(axis) - EPSILON && shape.hi(axis) > moving.lo(axis) + EPSILON;
    }


    /** Port of the individual shape query, kept public for exact upstream fixture comparison. */
    public static double clipShape(Shape shape, int axis, Aabb moving, double d) {
        if (axis < 0 || axis > 2) throw new IllegalArgumentException("axis");
        if (shape.boxes.isEmpty()) return d;
        if (Math.abs(d) < EPSILON) return 0;
        int p = (axis + 1) % 3, q = (axis + 2) % 3;
        boolean positive = d > 0;
        double face = positive ? moving.hi(axis) : moving.lo(axis);
        boolean found = false;
        double nearest = 0;
        for (Aabb part : shape.boxes) {
            if (!across(part, moving, p) || !across(part, moving, q)) continue;
            double stop = positive ? part.lo(axis) : part.hi(axis);
            if (positive ? stop <= face - EPSILON : stop > face + EPSILON) {
                Double line = shape.gridLine(axis, face + (positive ? -EPSILON : EPSILON), positive);
                if (line == null || (positive ? part.hi(axis) <= line + EPSILON : part.lo(axis) >= line - EPSILON))
                    continue;
                stop = line;
            }
            if (!found || (positive ? stop < nearest : stop > nearest)) {
                found = true;
                nearest = stop;
            }
        }
        if (!found) return d;
        double gap = nearest - face;
        return (positive ? gap >= -EPSILON && gap < d : gap <= EPSILON && gap > d) ? gap : d;
    }
}
