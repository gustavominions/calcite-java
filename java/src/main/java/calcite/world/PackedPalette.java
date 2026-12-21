package calcite.world;

import java.util.Arrays;
import java.util.Objects;

/** Standalone vanilla no-straddle words used in disk block-state and biome section palettes. */
public final class PackedPalette {
    private final int size, bits, perWord, divisionShift;
    private final long mask, divisionMultiplier;
    private final int[] palette;
    private final long[] words;

    private PackedPalette(int size, int bits, int[] palette, long[] words) {
        this.size = size; this.bits = bits; this.palette = palette; this.words = words;
        perWord = bits > 0 && bits <= 31 ? Long.SIZE / bits : 1; // read validates width below
        mask = (1L << bits) - 1;
        divisionShift = BitStorage.divisionShift(perWord);
        divisionMultiplier = BitStorage.divisionMultiplier(perWord, divisionShift);
    }
    private void validate() {
        if (size < 1 || palette.length < 1 || palette.length > size || bits < 0 || bits > 31)
            throw new IllegalArgumentException("invalid palette dimensions");
        if ((bits == 0) != (palette.length == 1) || (long) palette.length > (1L << bits))
            throw new IllegalArgumentException("palette does not fit bit width");
        for (int value : palette) if (value < 0) throw new IllegalArgumentException("negative registry ID");
        if (palette.length > 1 && Arrays.stream(palette).distinct().count() != palette.length)
            throw new IllegalArgumentException("repeated palette entry");
        if (words.length != (bits == 0 ? 0 : (int) ((size + (long) perWord - 1) / perWord)))
            throw new IllegalArgumentException("wrong packed word count");
        if (bits != 0 && BitStorage.firstOutsidePalette(bits, perWord, mask, size, words, palette.length) >= 0)
            throw new IllegalArgumentException("packed index is not in palette");
    }
    public static PackedPalette read(int size, int bits, int[] palette, long[] words) {
        var result = new PackedPalette(size, bits, palette.clone(), words.clone());
        result.validate();
        return result;
    }
    public static PackedPalette blocks(int[] stateIds) {
        if (stateIds.length != 4096) throw new IllegalArgumentException("block section must have 4096 entries");
        return build(stateIds, 4);
    }
    public static PackedPalette biomes(int[] biomeIds) {
        if (biomeIds.length != 64) throw new IllegalArgumentException("biome section must have 64 entries");
        return build(biomeIds, 1);
    }
    static PackedPalette blocks(int[] stateIds, int start) {
        Objects.checkFromIndexSize(start, 4096, stateIds.length);
        return build(stateIds, start, 4096, 4);
    }
    public static PackedPalette build(int[] entries, int minimumBits) {
        return build(entries, 0, entries.length, minimumBits);
    }
    private static PackedPalette build(int[] entries, int start, int length, int minimumBits) {
        if (length == 0 || minimumBits < 1 || minimumBits > 31)
            throw new IllegalArgumentException("invalid size or minimum width");
        int first = entries[start], i = 1;
        if (first < 0) throw new IllegalArgumentException("negative registry ID");
        while (i < length && entries[start + i] == first) i++;
        if (i == length) return new PackedPalette(length, 0, new int[]{first}, new long[0]);

        // A generated section owns its palette and words. Assign ordinals in scan
        // order; consecutive equal cells commonly share an ID in terrain layers.
        var index = new RuntimePalette.OrderedIds(8);
        int previous = first, ordinal = index.id(first);
        int[] values = new int[length];
        for (; i < length; i++) {
            int value = entries[start + i];
            if (value != previous) {
                if (value < 0) throw new IllegalArgumentException("negative registry ID");
                ordinal = index.id(value);
                previous = value;
            }
            values[i] = ordinal;
        }
        int[] palette = index.toArray();
        int bits = Math.max(minimumBits, Integer.SIZE - Integer.numberOfLeadingZeros(palette.length - 1));
        int group = 64 / bits;
        long[] words = new long[(int) ((length + (long) group - 1) / group)];
        int at = 0;
        for (int word = 0; word < words.length; word++) {
            int end = at + Math.min(group, length - at);
            long packed = 0;
            for (int shift = 0; at < end; shift += bits) packed |= (long) values[at++] << shift;
            words[word] = packed;
        }
        return new PackedPalette(length, bits, palette, words);
    }
    /** Copy a generated block section by source ordinal, never resolving IDs per voxel. */
    void copyOrdinalsTo(BitStorage target, int[] remap) {
        target.copyRemappedFrom(bits, perWord, mask, words, remap);
    }

    BitStorage copyStorage() { return new BitStorage(bits, size, words); }

    private int indexAt(int index) {
        if (bits == 0) return 0;
        int word = (int) ((index * divisionMultiplier) >>> divisionShift);
        return (int) ((words[word] >>> ((index - word * perWord) * bits)) & mask);
    }
    public int get(int index) { return palette[indexAt(Objects.checkIndex(index, size))]; }
    public int size() { return size; }
    public int bits() { return bits; }
    public int[] palette() { return palette.clone(); }
    public long[] words() { return words.clone(); }
}
