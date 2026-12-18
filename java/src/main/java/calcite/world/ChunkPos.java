package calcite.world;

/** Chunk key, with x in the low bits; region coordinates use floor division. */
public record ChunkPos(int x, int z) {
    public long pack() { return (x & 0xffffffffL) | ((long) z << 32); }
    public static ChunkPos unpack(long bits) { return new ChunkPos((int) bits, (int) (bits >> 32)); }
    public static ChunkPos containing(double x, double z) {
        return new ChunkPos((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4);
    }
    public int regionX() { return x >> 5; }
    public int regionZ() { return z >> 5; }
    public int regionIndex() { return (x & 31) | ((z & 31) << 5); }
    public String regionFilename() { return "r." + regionX() + "." + regionZ() + ".mca"; }
    public String externalFilename() { return "c." + x + "." + z + ".mcc"; }
    public int distanceSquared(ChunkPos other) {
        int dx = x - other.x, dz = z - other.z;
        return dx * dx + dz * dz;
    }
}
