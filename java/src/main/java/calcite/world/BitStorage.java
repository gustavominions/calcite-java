package calcite.world;

import java.util.Arrays;
import java.util.Objects;

/** Fixed-width non-straddling slots, matching the layout of vanilla SimpleBitStorage. */
public final class BitStorage {
    private final int bits, capacity, perWord;
    private final long mask;
    private final long[] words;

    public BitStorage(int bits, int capacity) { this(bits, capacity, null); }
    public BitStorage(int bits, int capacity, long[] data) {this(bits,capacity,data,false);}
    /** Fresh private packed words, never a caller's retained disk/input array. */
    static BitStorage take(int bits,int capacity,long[] owned){return new BitStorage(bits,capacity,Objects.requireNonNull(owned),true);}
    private BitStorage(int bits, int capacity, long[] data,boolean take) {
        if (bits < 1 || bits > 32) throw new IllegalArgumentException("bits must be from 1 to 32");
        if (capacity < 0) throw new IllegalArgumentException("negative storage capacity");
        this.bits = bits;
        this.capacity = capacity;
        this.perWord = 64 / bits;
        this.mask = (1L << bits) - 1;
        int length = (int) ((capacity + (long) perWord - 1) / perWord);
        if (data != null && data.length != length)
            throw new IllegalArgumentException("Invalid length given for storage, got: " + data.length + " but expected: " + length);
        words = data == null ? new long[length] : take?data:data.clone();
    }
    public int capacity() { return capacity; }
    public int bits() { return bits; }
    public long mask() { return mask; }
    public long[] words() { return words.clone(); }
    long wordAt(int index){return words[index];}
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
    /** Native local index kernel for the controlled generated Sub4 path.
     * Existing generic storage callers retain their original path. */
    private int sub4Word(int index){
        return switch(bits){case 1->index>>>6;case 2->index>>>5;case 3->(index*3121)>>>16;
            default->throw new IllegalStateException("not a Sub4 storage");};
    }
    private int sub4Shift(int index,int word){
        return switch(bits){case 1->index&63;case 2->(index&31)<<1;case 3->(index-word*21)*3;
            default->throw new IllegalStateException("not a Sub4 storage");};
    }
    int getSub4(int index){
        Objects.checkIndex(index,capacity);int word=sub4Word(index);
        return (int)((words[word]>>>sub4Shift(index,word))&mask);
    }
    void setSub4(int index,int value){
        Objects.checkIndex(index,capacity);long v=fits(value);int word=sub4Word(index),shift=sub4Shift(index,word);
        words[word]=(words[word]&~(mask<<shift))|(v<<shift);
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
