package calcite.world;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Objects;

/** Standalone vanilla no-straddle words used in disk block-state and biome section palettes. */
public final class PackedPalette {
    private final int size, bits;
    private final int[] palette;
    private final long[] words;

    private PackedPalette(int size, int bits, int[] palette, long[] words) {
        this.size = size; this.bits = bits; this.palette = palette.clone(); this.words = words.clone();
        if (size < 1 || palette.length < 1 || palette.length > size || bits < 0 || bits > 31)
            throw new IllegalArgumentException("invalid palette dimensions");
        if ((bits == 0) != (palette.length == 1) || (long) palette.length > (1L << bits))
            throw new IllegalArgumentException("palette does not fit bit width");
        for (int value : palette) if (value < 0) throw new IllegalArgumentException("negative registry ID");
        if (Arrays.stream(palette).distinct().count() != palette.length)
            throw new IllegalArgumentException("repeated palette entry");
        int entriesPerWord = bits == 0 ? 1 : 64 / bits;
        if (words.length != (bits == 0 ? 0 : (int) ((size + (long) entriesPerWord - 1) / entriesPerWord)))
            throw new IllegalArgumentException("wrong packed word count");
        for (int i = 0; bits != 0 && i < size; i++)
            if (indexAt(i) >= palette.length) throw new IllegalArgumentException("packed index is not in palette");
    }
    public static PackedPalette read(int size, int bits, int[] palette, long[] words) {
        return new PackedPalette(size, bits, palette, words);
    }
    public static PackedPalette blocks(int[] stateIds) {
        if (stateIds.length != 4096) throw new IllegalArgumentException("block section must have 4096 entries");
        return build(stateIds, 4);
    }
    public static PackedPalette biomes(int[] biomeIds) {
        if (biomeIds.length != 64) throw new IllegalArgumentException("biome section must have 64 entries");
        return build(biomeIds, 1);
    }
    public static PackedPalette build(int[] entries, int minimumBits) {
        if (entries.length == 0 || minimumBits < 1 || minimumBits > 31)
            throw new IllegalArgumentException("invalid size or minimum width");
        var index = new LinkedHashMap<Integer, Integer>();
        int[] values = new int[entries.length];
        for (int i = 0; i < entries.length; i++) {
            int value = entries[i];
            values[i] = index.computeIfAbsent(value, ignored -> index.size());
        }
        int[] palette = index.keySet().stream().mapToInt(Integer::intValue).toArray();
        if (palette.length == 1) return new PackedPalette(entries.length, 0, palette, new long[0]);
        int bits = Math.max(minimumBits, Integer.SIZE - Integer.numberOfLeadingZeros(palette.length - 1));
        int group = 64 / bits;
        long[] words = new long[(int) ((entries.length + (long) group - 1) / group)];
        for (int i = 0; i < values.length; i++) words[i / group] |= (long) values[i] << ((i % group) * bits);
        return new PackedPalette(entries.length, bits, palette, words);
    }
    private int indexAt(int index) {
        if (bits == 0) return 0;
        if (bits == 4) return (int) (words[index >>> 4] >>> ((index & 15) << 2)) & 15;
        int group = 64 / bits;
        return (int) ((words[index / group] >>> ((index % group) * bits)) & ((1L << bits) - 1));
    }
    public int get(int index) { return palette[indexAt(Objects.checkIndex(index, size))]; }
    public int size() { return size; }
    public int bits() { return bits; }
    public int[] palette() { return palette.clone(); }
    public long[] words() { return words.clone(); }
}
