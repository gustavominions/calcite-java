package calcite.game;

/** Coordinate packing and hashing translated from Calcite's world/pos.calx. */
public record BlockPos(int x, int y, int z) {
    private static final double CLAMP_STEP = 1.0E-5F;

    public long pack() {
        return ((x & 0x3FFFFFFL) << 38) | ((z & 0x3FFFFFFL) << 12) | (y & 0xFFFL);
    }

    public static BlockPos unpack(long packed) {
        return new BlockPos((int) (packed >> 38), (int) (packed << 52 >> 52), (int) (packed << 26 >> 38));
    }

    public ChunkPos chunk() { return new ChunkPos(x >> 4, z >> 4); }
    public BlockPos offset(int dx, int dy, int dz) { return new BlockPos(x + dx, y + dy, z + dz); }

    public Vec3 clampLocationWithin(Vec3 p) {
        return new Vec3(clamp(p.x(), x), clamp(p.y(), y), clamp(p.z(), z));
    }

    private static double clamp(double value, int block) {
        double low = block + CLAMP_STEP;
        double high = block + 1.0 - CLAMP_STEP;
        return value < low ? low : value > high ? high : value;
    }

    @Override
    public int hashCode() { return (y + z * 31) * 31 + x; }

    public record ChunkPos(int x, int z) {
        public long pack() { return (x & 0xFFFFFFFFL) | ((long) z << 32); }

        public static ChunkPos unpack(long packed) {
            return new ChunkPos((int) packed, (int) (packed >> 32));
        }

        public static ChunkPos containing(double x, double z) {
            return new ChunkPos((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4);
        }

        public int distanceSquared(ChunkPos other) {
            int dx = x - other.x, dz = z - other.z;
            return dx * dx + dz * dz;
        }
    }
}
