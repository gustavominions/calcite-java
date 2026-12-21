import calcite.world.WorldgenRandom;

/** Hot-path benchmark for the number of draws discarded during legacy octave/End initialization. */
public final class RandomConsumeBench {
    public static void main(String[] args) {
        int count = Integer.parseInt(args[0]);
        int iterations = Integer.parseInt(args[1]);
        String kind = args.length > 2 ? args[2] : "legacy";
        long hash = 1;
        var legacy = new WorldgenRandom.Legacy(42);
        var xoroshiro = new WorldgenRandom.Xoroshiro(42);
        for (int round = 0; round < 18; round++) {
            long start = System.nanoTime();
            if (kind.equals("legacy")) {
                for (int i = 0; i < iterations; i++) {
                    legacy.consume(count);
                    hash = 31 * hash + legacy.nextInt();
                }
            } else if (kind.equals("xoroshiro")) {
                for (int i = 0; i < iterations; i++) {
                    xoroshiro.consume(count);
                    hash = 31 * hash + xoroshiro.nextInt();
                }
            } else throw new IllegalArgumentException("unknown stream " + kind);
            long elapsed = System.nanoTime() - start;
            if (round >= 8) System.out.printf(java.util.Locale.ROOT, "%.3f%n", (double) elapsed / iterations);
        }
        System.out.println(Long.toUnsignedString(hash,16));
    }
}
