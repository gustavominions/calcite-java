package calcite.world;

import java.util.Random;

public final class BitStorageWordIndexTest {
    public static void main(String[] args) {
        var random = new Random(11);
        for (int bits = 1; bits <= 32; bits++) {
            var storage = new BitStorage(bits, 0);
            int entriesPerWord = 64 / bits;
            for (int i = 0; i < 4096; i++) {
                check(storage, i, entriesPerWord);
                check(storage, Integer.MAX_VALUE - i, entriesPerWord);
                check(storage, random.nextInt() & Integer.MAX_VALUE, entriesPerWord);
            }
        }
        System.out.println("BitStorage word selection: all 32 widths match integer division");
    }

    private static void check(BitStorage storage, int index, int entriesPerWord) {
        if (storage.wordIndex(index) != index / entriesPerWord) {
            throw new AssertionError("wrong word at " + index + " for width " + storage.bits());
        }
    }
}
