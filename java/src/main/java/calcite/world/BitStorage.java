package calcite.world;

import java.util.Arrays;
import java.util.Objects;

/** Fixed-width non-straddling slots, matching the layout of vanilla SimpleBitStorage. */
public final class BitStorage {
    private final int bits, capacity, perWord;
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
        int length = (int) ((capacity + (long) perWord - 1) / perWord);
        if (data != null && data.length != length)
            throw new IllegalArgumentException("Invalid length given for storage, got: " + data.length + " but expected: " + length);
        words = data == null ? new long[length] : data.clone();
    }
    public int capacity() { return capacity; }
    public int bits() { return bits; }
    public long mask() { return mask; }
    public long[] words() { return words.clone(); }
    boolean sameWords(BitStorage other){
        return other!=null&&bits==other.bits&&capacity==other.capacity&&Arrays.equals(words,other.words);
    }
    public int get(int index) {
        Objects.checkIndex(index, capacity);
        if (bits == 4) return (int) (words[index >>> 4] >>> ((index & 15) << 2)) & 15;
        int word = index / perWord, shift = (index - word * perWord) * bits;
        return (int) ((words[word] >>> shift) & mask);
    }
    public int getAndSet(int index, int value) {
        Objects.checkIndex(index, capacity);
        long v = fits(value);
        int word = index / perWord, shift = (index - word * perWord) * bits;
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
        for (int i = 0; i < capacity; i++) result[i] = get(i);
        return result;
    }
    private long fits(int value) {
        long unsigned = Integer.toUnsignedLong(value);
        if (unsigned > mask) throw new IllegalArgumentException("value does not fit " + bits + " bits");
        return unsigned;
    }
}
