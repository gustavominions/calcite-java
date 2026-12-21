package calcite.world;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Random;

public final class TerrainDiskPaletteTest {
    public static void main(String[] args) {
        var rng = new Random(5419182L);
        for (int n : new int[]{1, 2, 63, 64, 83, 4096}) {
            for (int distinct : new int[]{1, 2, 3, 15, 16, 17, 127, 256, 257, 4093}) {
                int[] ids = new int[n];
                for (int i=0; i<n; i++) ids[i] = rng.nextInt(distinct) * 204911;
                for (int min : new int[]{1, 4, 5, 8, 15, 31}) compare(ids, min);
            }
        }
        int[] layers = new int[8192];
        for (int i = 4096; i < layers.length; i++) layers[i] = (i >>> 8) * 71;
        var section = PackedPalette.blocks(layers, 4096);
        for (int i = 0; i < 4096; i++) check(section.get(i) == layers[4096+i]);
        var extreme = new int[]{Integer.MAX_VALUE, 10, Integer.MAX_VALUE, 3};
        compare(extreme, 1);
        int[] palette = {7, 99}; long[] words = {2};
        var read = PackedPalette.read(2, 1, palette, words);
        palette[0] = 8; words[0] = 0; read.words()[0] = 0; read.palette()[1] = 0;
        check(read.get(0) == 7 && read.get(1) == 99);
        reject(() -> PackedPalette.build(new int[]{7, -1, 6}, 4));
        reject(() -> PackedPalette.build(new int[]{-1, -1}, 4));
        reject(() -> PackedPalette.read(3, 2, new int[]{9,8}, new long[]{3}));
        reject(() -> PackedPalette.read(2, 2, new int[]{9,9}, new long[]{0}));
        reject(() -> PackedPalette.read(1, 0, new int[]{-1}, new long[]{}));
        System.out.println("TerrainDiskPaletteTest ok");
    }
    private static void compare(int[] ids, int min) {
        var index = new LinkedHashMap<Integer,Integer>();
        for (int id : ids) index.computeIfAbsent(id, key -> index.size());
        int[] pal = index.keySet().stream().mapToInt(Integer::intValue).toArray();
        int bits = pal.length == 1 ? 0 : Math.max(min, 32 - Integer.numberOfLeadingZeros(pal.length - 1));
        int group = bits == 0 ? 1 : 64/bits;
        long[] words = new long[bits == 0 ? 0 : (ids.length + group - 1)/group];
        for (int i=0; bits != 0 && i<ids.length; i++)
            words[i/group] |= (long) index.get(ids[i]) << ((i % group) * bits);
        var actual = PackedPalette.build(ids.clone(), min);
        check(actual.size() == ids.length && actual.bits() == bits &&
              Arrays.equals(actual.palette(), pal) && Arrays.equals(actual.words(), words));
        for (int i=0; i<ids.length; i++) check(actual.get(i) == ids[i]);
    }
    private static void check(boolean b) { if (!b) throw new AssertionError(); }
    private static void reject(Runnable r) {
        try { r.run(); throw new AssertionError("invalid input accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
