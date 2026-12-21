package calcite.world;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Random;

public final class RuntimePalettePackingTest {
    public static void main(String[] args) {
        for (var kind : RuntimePalette.Kind.values()) {
            for (int distinct : new int[]{1, 2, 16, 64, 256, 2048, 4096}) {
                var palette = new RuntimePalette(kind, 1 << 20, 123);
                var random = new Random(distinct * 19L + kind.ordinal());
                for (int i = 0; i < kind.entries(); i++)
                    palette.set(i, 7 + random.nextInt(distinct) * 241);
                assertOrderedPack(palette);
            }
        }
        var words = new BitStorage(4, 4096);
        for (int i = 0; i < words.capacity(); i++) words.set(i, i % 3);
        var duplicate = RuntimePalette.unpack(RuntimePalette.Kind.BLOCK_STATES, 1024,
                new RuntimePalette.DiskData(new int[]{901, 131, 901}, words.words()));
        assertOrderedPack(duplicate);
        System.out.println("RuntimePalettePackingTest: exact first-seen order and words, wide IDs, duplicates and uniform storage");
    }

    private static void assertOrderedPack(RuntimePalette palette) {
        var expectedIds = new LinkedHashMap<Integer, Integer>();
        int[] remapped = new int[palette.entries()];
        for (int i = 0; i < remapped.length; i++)
            remapped[i] = expectedIds.computeIfAbsent(palette.get(i), ignored -> expectedIds.size());
        int[] expectedKeys = expectedIds.keySet().stream().mapToInt(Integer::intValue).toArray();
        var packed = palette.pack();
        if (!Arrays.equals(packed.palette(), expectedKeys)) throw new AssertionError("wrong first-seen palette");
        long[] expectedWords = null;
        if (expectedKeys.length > 1) {
            int bits = Math.max(palette.kind().minBits, 32 - Integer.numberOfLeadingZeros(expectedKeys.length - 1));
            var storage = new BitStorage(bits, palette.entries());
            for (int i = 0; i < remapped.length; i++) storage.set(i, remapped[i]);
            expectedWords = storage.words();
        }
        if (!Arrays.equals(packed.data(), expectedWords)) throw new AssertionError("wrong packed bits");
        var parsed = RuntimePalette.unpack(palette.kind(), palette.registrySize(), packed);
        for (int i = 0; i < remapped.length; i++)
            if (palette.get(i) != parsed.get(i)) throw new AssertionError("wrong state at " + i);
    }
}
