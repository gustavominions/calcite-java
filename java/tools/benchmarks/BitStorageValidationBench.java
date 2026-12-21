package calcite.world;

import java.util.Random;

/** Compare scalar and packed ordinal validation on valid section data. */
public final class BitStorageValidationBench {
    private static volatile int sink;

    public static void main(String[] args) {
        var random = new Random(4561);
        for (int count : new int[]{3, 13, 19, 31, 63, 97, 193, 255}) {
            int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(count - 1));
            int lanes = 64 / bits;
            long mask = (1L << bits) - 1;
            long[][] data = new long[16][(4096 + lanes - 1) / lanes];
            for (long[] row : data) for (int i = 0; i < 4096; i++)
                row[i / lanes] |= (long) random.nextInt(count) << ((i % lanes) * bits);
            for (int round = 0; round < 8; round++) {
                for (int step = 0; step < 2; step++) {
                    boolean packed = ((round + step) & 1) != 0;
                    long start = System.nanoTime();
                    int sum = 0;
                    for (int i = 0; i < 20000; i++) {
                        long[] row = data[i & 15];
                        sum += packed ? BitStorage.firstOutsidePalette(bits, lanes, mask, 4096, row, count)
                                : scalar(bits, lanes, mask, 4096, row, count);
                    }
                    sink = sum;
                    double ns = (System.nanoTime() - start) / 20000.0;
                    if (round >= 3) System.out.printf("count=%d %s %.1f ns%n", count, packed ? "packed" : "scalar", ns);
                }
            }
        }
    }

    private static int scalar(int bits, int perWord, long mask, int size, long[] words, int paletteSize) {
        if (paletteSize > mask) return -1;
        int at = 0;
        for (long word : words) {
            int end = at + Math.min(perWord, size - at);
            for (; at < end; at++, word >>>= bits) if ((word & mask) >= paletteSize) return at;
        }
        return -1;
    }
}
