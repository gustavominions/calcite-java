package calcite.world;

import java.util.Random;

public final class BitStoragePaletteValidationTest {
    public static void main(String[] args) {
        var random = new Random(813907L);
        for (int bits = 1; bits <= 32; bits++) {
            int perWord = 64 / bits;
            long mask = (1L << bits) - 1;
            for (int size : new int[]{0, 1, perWord - 1, perWord, perWord + 1, 127, 4096}) {
                for (int trial = 0; trial < 40; trial++) {
                    int threshold = switch (trial % 5) {
                        case 0 -> 1;
                        case 1 -> (int) Math.min(Integer.MAX_VALUE, (mask >>> 1) + 1);
                        case 2 -> (int) Math.min(Integer.MAX_VALUE, mask);
                        default -> 1 + random.nextInt(Integer.MAX_VALUE - 1);
                    };
                    long[] words = new long[(size + perWord - 1) / perWord];
                    for (int w = 0; w < words.length; w++) words[w] = random.nextLong();
                    // Include all-valid words, mixed lanes and nonzero unused padding.
                    if ((trial & 1) == 0) {
                        for (int i = 0; i < size; i++) {
                            int w = i / perWord, shift = i % perWord * bits;
                            long value = (random.nextLong() & Long.MAX_VALUE) % threshold;
                            words[w] = (words[w] & ~(mask << shift)) | (value << shift);
                        }
                    }
                    int expected = -1;
                    for (int i = 0; i < size; i++) {
                        long value = (words[i / perWord] >>> (i % perWord * bits)) & mask;
                        if (value >= threshold) { expected = i; break; }
                    }
                    int actual = BitStorage.firstOutsidePalette(bits, perWord, mask, size, words, threshold);
                    if (actual != expected) throw new AssertionError(
                            "bits=" + bits + " size=" + size + " threshold=" + threshold
                                    + " expected=" + expected + " actual=" + actual);
                }
            }
        }
        System.out.println("BitStoragePaletteValidationTest: packed validation matches scalar scan");
    }
}
