package calcite.world;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/** Seed mechanics and random streams ported from the Calx random/* implementation. */
public final class WorldgenRandom extends WorldgenRandomBits {
    private final WorldRandomBits source;

    public WorldgenRandom(WorldRandomBits source) { this.source = Objects.requireNonNull(source, "source"); }

    WorldRandomBits underlyingSource() { return source; }
    public static WorldgenRandom legacy(long seed) { return new WorldgenRandom(new Legacy(seed)); }
    public static WorldgenRandom xoroshiro(long seed) { return new WorldgenRandom(new Xoroshiro(seed)); }

    /** Like WorldgenRandom, changing the inner seed does not clear this wrapper's Gaussian cache. */
    @Override public void setSeed(long seed) { source.setSeed(seed); }
    @Override public int nextBits(int n) { return source.nextBits(n); }
    @Override public void consume(int count) {
        if (source instanceof Legacy legacy) legacy.consume(count);
        else if (source instanceof Xoroshiro xoroshiro) xoroshiro.consume(count);
        else super.consume(count);
    }

    public long setDecorationSeed(long levelSeed, int x, int z) {
        setSeed(levelSeed);
        long sx = nextLong() | 1, sz = nextLong() | 1;
        long value = (x * sx + z * sz) ^ levelSeed;
        setSeed(value);
        return value;
    }
    public void setFeatureSeed(long seed, int index, int step) { setSeed(seed + index + (10000 * step)); }
    public void setLargeFeatureSeed(long seed, int chunkX, int chunkZ) {
        setSeed(seed);
        long sx = nextLong(), sz = nextLong();
        setSeed((chunkX * sx) ^ (chunkZ * sz) ^ seed);
    }
    public void setLargeFeatureWithSalt(long seed, int x, int z, int salt) {
        setSeed(x * 341873128712L + z * 132897987541L + seed + salt);
    }
    public static long positionSeed(int x, int y, int z) {
        long s = (x * 3129871) ^ (z * 116129781L) ^ y;
        return (s * s * 42317861L + s * 11) >> 16;
    }

    public static final class Legacy extends WorldgenRandomBits {
        private static final long MULT = 0x5deece66dL, MASK = (1L << 48) - 1;
        private long seed;
        public Legacy(long seed) { setSeed(seed); }
        public static Legacy fromRaw(long seed) {
            if ((seed & ~MASK) != 0) throw new IllegalArgumentException("raw legacy seed is not 48 bits");
            Legacy source = new Legacy(0);
            source.seed = seed;
            return source;
        }
        public long rawSeed() { return seed; }
        @Override public void setSeed(long seed) { this.seed = (seed ^ MULT) & MASK; clearGaussian(); }
        @Override public int nextBits(int bits) {
            requireIntBits(bits);
            seed = (seed * MULT + 11) & MASK;
            return (int) (seed >>> (48 - bits));
        }
        /** Discard draws without touching the independent Gaussian cache. */
        @Override public void consume(int count) {
            if (count <= 0) return;
            long next = seed;
            if (count < 5) {
                for (int i = 0; i < count; i++) next = next * MULT + 11;
            } else {
                // Compose the selected powers of the affine LCG update modulo 2^48.
                // The low 48 bits are unchanged by Java's 64-bit overflow.
                while (count != 0) {
                    int step = Integer.numberOfTrailingZeros(count);
                    next = next * Skip.MULTIPLIERS[step] + Skip.INCREMENTS[step];
                    count &= count - 1;
                }
            }
            seed = next & MASK;
        }
        private static final class Skip {
            private static final long[] MULTIPLIERS = new long[31], INCREMENTS = new long[31];
            static {
                long multiplier = MULT, increment = 11;
                for (int i = 0; i < MULTIPLIERS.length; i++) {
                    MULTIPLIERS[i] = multiplier;
                    INCREMENTS[i] = increment;
                    increment = (increment * (multiplier + 1)) & MASK;
                    multiplier = (multiplier * multiplier) & MASK;
                }
            }
        }
        public Legacy fork() { return new Legacy(nextLong()); }
        public LegacyPositions forkPositional() { return new LegacyPositions(nextLong()); }
    }
    public record LegacyPositions(long seed) {
        public Legacy at(int x, int y, int z) { return new Legacy(positionSeed(x, y, z) ^ seed); }
        public Legacy fromHashOf(String name) { return new Legacy((long) name.hashCode() ^ seed); }
        public static Legacy fromSeed(long seed) { return new Legacy(seed); }
    }

    public static final class Xoroshiro extends WorldgenRandomBits {
        private static final long GOLDEN = -7046029254386353131L, SILVER = 7640891576956012809L;
        private long lo, hi;
        public Xoroshiro(long seed) { setSeed(seed); }
        private Xoroshiro(long lo, long hi) { setRaw(lo, hi); }
        public static Xoroshiro of(long lo, long hi) { return new Xoroshiro(lo, hi); }
        public long lowState() { return lo; }
        public long highState() { return hi; }
        @Override public void setSeed(long seed) {
            long mixed = seed ^ SILVER;
            setRaw(mix(mixed), mix(mixed + GOLDEN));
        }
        private void setRaw(long lo, long hi) {
            if ((lo | hi) == 0) { lo = GOLDEN; hi = SILVER; }
            this.lo = lo; this.hi = hi; clearGaussian();
        }
        private static long mix(long s) {
            s = (s ^ (s >>> 30)) * -4658895280553007687L;
            s = (s ^ (s >>> 27)) * -7723592293110705685L;
            return s ^ (s >>> 31);
        }
        public long nextRaw() {
            long s0 = lo, s1 = hi;
            long result = Long.rotateLeft(s0 + s1, 17) + s0;
            s1 ^= s0;
            lo = Long.rotateLeft(s0, 49) ^ s1 ^ (s1 << 21);
            hi = Long.rotateLeft(s1, 28);
            return result;
        }
        @Override public void consume(int count) {
            if (count <= 0) return;
            long s0 = lo, s1 = hi;
            for (int i = 0; i < count; i++) {
                s1 ^= s0;
                s0 = Long.rotateLeft(s0, 49) ^ s1 ^ (s1 << 21);
                s1 = Long.rotateLeft(s1, 28);
            }
            lo = s0;
            hi = s1;
        }
        @Override public int nextBits(int bits) {
            requireIntBits(bits);
            return (int) (nextRaw() >>> (64 - bits));
        }
        @Override public long nextLong() { return nextRaw(); }
        @Override public int nextInt() { return (int) nextRaw(); }
        @Override public int nextInt(int bound) {
            if (bound <= 0) throw new IllegalArgumentException("Bound must be positive");
            long product = Integer.toUnsignedLong(nextInt()) * bound;
            long low = product & 0xffffffffL;
            if (low < bound) {
                long threshold = Integer.remainderUnsigned(-bound, bound);
                while (low < threshold) {
                    product = Integer.toUnsignedLong(nextInt()) * bound;
                    low = product & 0xffffffffL;
                }
            }
            return (int) (product >>> 32);
        }
        @Override public boolean nextBoolean() { return (nextRaw() & 1) != 0; }
        @Override public float nextFloat() { return (nextRaw() >>> 40) * 0x1.0p-24f; }
        @Override public double nextDouble() { return (nextRaw() >>> 11) * 0x1.0p-53; }
        public Xoroshiro fork() { return of(nextRaw(), nextRaw()); }
        public XoroshiroPositions forkPositional() { return new XoroshiroPositions(nextRaw(), nextRaw()); }
    }
    public record XoroshiroPositions(long lo, long hi) {
        public Xoroshiro at(int x, int y, int z) { return Xoroshiro.of(positionSeed(x, y, z) ^ lo, hi); }
        public Xoroshiro fromSeed(long seed) { return Xoroshiro.of(seed ^ lo, seed ^ hi); }
        public Xoroshiro fromHashOf(String name) {
            try {
                ByteBuffer digest = ByteBuffer.wrap(MessageDigest.getInstance("MD5")
                        .digest(name.getBytes(StandardCharsets.UTF_8)));
                return Xoroshiro.of(digest.getLong() ^ lo, digest.getLong() ^ hi);
            } catch (NoSuchAlgorithmException impossible) {
                throw new AssertionError("the standard JDK must provide the seed hash", impossible);
            }
        }
    }
}
