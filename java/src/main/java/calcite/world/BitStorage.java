package calcite.world;

import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;

/** Fixed-width non-straddling slots, matching the layout of vanilla SimpleBitStorage. */
public final class BitStorage {
    private final int bits, capacity, perWord, divisionShift;
    private final long divisionMultiplier;
    private final long mask;
    private final long[] words;

    public BitStorage(int bits, int capacity) { this(bits, capacity, null); }
    public BitStorage(int bits, int capacity, long[] data) {
        if (bits < 1 || bits > 32) throw new IllegalArgumentException("bits must be from 1 to 32");
        if (capacity < 0) throw new IllegalArgumentException("negative storage capacity");
        this.bits = bits;
        this.capacity = capacity;
        this.perWord = 64 / bits;
        this.mask = (1L << bits) - 1;
        // Round up with enough fractional bits that the error is strictly less than
        // 1/perWord for any nonnegative int. The product fits in a signed long.
        divisionShift = 32 + (31 - Integer.numberOfLeadingZeros(perWord));
        divisionMultiplier = ((1L << divisionShift) + perWord - 1) / perWord;
        int length = (int) ((capacity + (long) perWord - 1) / perWord);
        if (data != null && data.length != length)
            throw new IllegalArgumentException("Invalid length given for storage, got: " + data.length + " but expected: " + length);
        words = data == null ? new long[length] : data.clone();
    }
    public int capacity() { return capacity; }
    public int bits() { return bits; }
    public long mask() { return mask; }
    public long[] words() { return words.clone(); }
    public int get(int index) {
        Objects.checkIndex(index, capacity);
        int word = wordIndex(index), shift = (index - word * perWord) * bits;
        return (int) ((words[word] >>> shift) & mask);
    }
    public int getAndSet(int index, int value) {
        Objects.checkIndex(index, capacity);
        long v = fits(value);
        int word = wordIndex(index), shift = (index - word * perWord) * bits;
        long last = words[word];
        words[word] = (last & ~(mask << shift)) | (v << shift);
        return (int) ((last >>> shift) & mask);
    }
    public void set(int index, int value) { getAndSet(index, value); }
    public void fill(int value) {
        long v = fits(value), packed = 0;
        for (int shift = 0; shift < Long.SIZE; shift += bits) packed |= v << shift;
        Arrays.fill(words, packed);
    }
    public int[] values() {
        int[] result = new int[capacity];
        int at = 0;
        for (long word : words) {
            int end = Math.min(at + perWord, capacity);
            for (; at < end; at++, word >>>= bits) result[at] = (int) (word & mask);
        }
        return result;
    }
    void writeWords(DataOutputStream out) throws IOException {
        for (long word : words) out.writeLong(word);
    }
    int wordIndex(int index) {
        return (int) ((index * divisionMultiplier) >>> divisionShift);
    }
    private long fits(int value) {
        long unsigned = Integer.toUnsignedLong(value);
        if (unsigned > mask) throw new IllegalArgumentException("value does not fit " + bits + " bits");
        return unsigned;
    }
}
