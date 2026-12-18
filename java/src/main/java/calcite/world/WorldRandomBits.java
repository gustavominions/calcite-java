package calcite.world;

/** Minimal random source consumed by a world-generation wrapper. */
public interface WorldRandomBits {
    void setSeed(long seed);
    int nextBits(int bits);
}
