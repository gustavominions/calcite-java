package calcite.world;

import java.util.Locale;

/** Measures actual End-islands sampler initialization, not terrain generation. */
public final class EndSamplerInitBench {
    private static volatile DirectDensitySlice.Root[] retain;

    public static void main(String[] args) {
        int iterations = Integer.parseInt(args[0]);
        long hash = 1;
        for (int round = 0; round < 18; round++) {
            var samplers = new DirectDensitySlice.Root[iterations];
            long start = System.nanoTime();
            for (int i = 0; i < iterations; i++) samplers[i] = DensityEndIslands.root(i - 42);
            long elapsed = System.nanoTime() - start;
            retain = samplers;
            if (round >= 8) System.out.printf(Locale.ROOT, "%.3f%n", (double) elapsed / iterations);
            for (int i = 0; i < iterations; i += 16) {
                float sample = samplers[i].sampler().sample(8072 + i, 57, -354 * (i + 1));
                hash = 31 * hash + Float.floatToIntBits(sample);
            }
        }
        System.out.println(Long.toUnsignedString(hash, 16));
    }
}
