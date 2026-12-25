package calcite.game;

/** Java port of the Aabb value operations from Calcite's world/collision.calx (MIT). */
public record Aabb(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
    public Aabb {
        final double x0 = Math.min(minX, maxX), y0 = Math.min(minY, maxY), z0 = Math.min(minZ, maxZ);
        maxX = Math.max(minX, maxX);
        maxY = Math.max(minY, maxY);
        maxZ = Math.max(minZ, maxZ);
        minX = x0;
        minY = y0;
        minZ = z0;
    }

    public Vec3 center() {
        return new Vec3(minX + 0.5 * (maxX - minX), minY + 0.5 * (maxY - minY), minZ + 0.5 * (maxZ - minZ));
    }

    public boolean intersects(Aabb other) {
        return minX < other.maxX && maxX > other.minX
                && minY < other.maxY && maxY > other.minY
                && minZ < other.maxZ && maxZ > other.minZ;
    }

    /** CAL-3059: a collision search scans entity feet sections, expanding the query
     * two blocks on X/Z and four blocks below. Small boxes that actually intersect
     * are always in range; large boxes need the section test as well. */
    public boolean foundFrom(Aabb area) {
        if (maxX-minX<=4.0 && maxZ-minZ<=4.0 && maxY-minY<=4.0) return true;
        int sx=sectionOf(minX+0.5*(maxX-minX)),sy=sectionOf(minY),sz=sectionOf(minZ+0.5*(maxZ-minZ));
        return sx>=sectionOf(area.minX-2.0) && sx<=sectionOf(area.maxX+2.0)
                && sy>=sectionOf(area.minY-4.0) && sy<=sectionOf(area.maxY)
                && sz>=sectionOf(area.minZ-2.0) && sz<=sectionOf(area.maxZ+2.0);
    }

    private static int sectionOf(double value) { return (int)Math.floor(value)>>4; }

    public boolean contains(Vec3 p) {
        return p.x() >= minX && p.x() < maxX && p.y() >= minY && p.y() < maxY
                && p.z() >= minZ && p.z() < maxZ;
    }

    public Aabb inflate(double x, double y, double z) {
        return new Aabb(minX - x, minY - y, minZ - z, maxX + x, maxY + y, maxZ + z);
    }

    public Aabb deflate(double distance) { return inflate(-distance, -distance, -distance); }

    public Aabb withMinY(double y) { return new Aabb(minX, y, minZ, maxX, maxY, maxZ); }

    public Aabb union(Aabb other) {
        return new Aabb(Math.min(minX, other.minX), Math.min(minY, other.minY), Math.min(minZ, other.minZ),
                Math.max(maxX, other.maxX), Math.max(maxY, other.maxY), Math.max(maxZ, other.maxZ));
    }

    public Aabb move(double x, double y, double z) {
        return new Aabb(minX + x, minY + y, minZ + z, maxX + x, maxY + y, maxZ + z);
    }

    public Aabb sweep(double x, double y, double z) {
        return new Aabb(x < 0 ? minX + x : minX, y < 0 ? minY + y : minY, z < 0 ? minZ + z : minZ,
                x > 0 ? maxX + x : maxX, y > 0 ? maxY + y : maxY, z > 0 ? maxZ + z : maxZ);
    }

    public double lo(int axis) {
        return switch (axis) { case 0 -> minX; case 1 -> minY; case 2 -> minZ; default -> throw new IllegalArgumentException("axis"); };
    }

    public double hi(int axis) {
        return switch (axis) { case 0 -> maxX; case 1 -> maxY; case 2 -> maxZ; default -> throw new IllegalArgumentException("axis"); };
    }
}
