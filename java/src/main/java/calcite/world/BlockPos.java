package calcite.world;

/** Vanilla's signed 26/12/26-bit block coordinates; port of world/pos.calx. */
public record BlockPos(int x, int y, int z) {
    public long pack() { return pack(x, y, z); }
    static long pack(int x, int y, int z) {
        return ((x & 0x3ffffffL) << 38) | ((z & 0x3ffffffL) << 12) | (y & 0xfffL);
    }
    public static BlockPos unpack(long bits) {
        return new BlockPos(x(bits), y(bits), z(bits));
    }
    static int x(long bits) { return (int) (bits >> 38); }
    static int y(long bits) { return (int) (bits << 52 >> 52); }
    static int z(long bits) { return (int) (bits << 26 >> 38); }
    public ChunkPos chunk() { return new ChunkPos(x >> 4, z >> 4); }
    public int sectionY() { return y >> 4; }
    @Override public int hashCode() { return (y + z * 31) * 31 + x; }
    public Point clampLocationWithin(double px, double py, double pz) {
        return new Point(clamp(px, x), clamp(py, y), clamp(pz, z));
    }
    private static double clamp(double v, int at) {
        double epsilon = 1.0e-5f;
        double lo = at + epsilon, hi = at + 1.0 - epsilon;
        return v < lo ? lo : v > hi ? hi : v;
    }
    public record Point(double x, double y, double z) {}
}
