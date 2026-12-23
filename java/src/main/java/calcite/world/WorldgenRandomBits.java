package calcite.world;

abstract class WorldgenRandomBits implements WorldRandomBits {
    private boolean hasGaussian;
    private double savedGaussian;
    protected static void requireIntBits(int n) {
        if (n < 1 || n > 32) throw new IllegalArgumentException("bit width must be in [1,32]");
    }
    protected final void clearGaussian() { hasGaussian = false; }
    protected final boolean hasCachedGaussian(){return hasGaussian;}
    protected final double cachedGaussian(){return savedGaussian;}
    protected final void restoreGaussian(boolean cached,double value){hasGaussian=cached;savedGaussian=value;}
    public int nextInt() { return nextBits(32); }
    public int nextInt(int bound) {
        if (bound <= 0) throw new IllegalArgumentException("Bound must be positive");
        if ((bound & -bound) == bound) return (int) ((bound * (long) nextBits(31)) >> 31);
        for (;;) {
            int sample = nextBits(31), result = sample % bound;
            if (sample - result + (bound - 1) >= 0) return result;
        }
    }
    public long nextLong() { return ((long) nextBits(32) << 32) + nextBits(32); }
    public boolean nextBoolean() { return nextBits(1) != 0; }
    public float nextFloat() { return nextBits(24) * 0x1.0p-24f; }
    public double nextDouble() { return (((long) nextBits(26) << 27) + nextBits(27)) * 0x1.0p-53; }
    public double nextGaussian() {
        if (hasGaussian) { hasGaussian = false; return savedGaussian; }
        for (;;) {
            double x = 2.0 * nextDouble() - 1.0, y = 2.0 * nextDouble() - 1.0;
            double r = x * x + y * y;
            if (r >= 1.0 || r == 0.0) continue;
            double factor = StrictMath.sqrt(-2.0 * StrictMath.log(r) / r);
            savedGaussian = y * factor; hasGaussian = true;
            return x * factor;
        }
    }
    public int nextIntBetween(int min, int max) { return nextInt(max - min + 1) + min; }
    public int nextIntRange(int min, int bound) {
        if (min >= bound) throw new IllegalArgumentException("bound - origin is non positive");
        return min + nextInt(bound - min);
    }
    public double triangle(double mean, double spread) { return mean + spread * (nextDouble() - nextDouble()); }
    public void consume(int count) { for (int i = 0; i < count; i++) nextInt(); }
}
