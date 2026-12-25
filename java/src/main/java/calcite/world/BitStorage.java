package calcite.world;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Objects;

/** Fixed-width non-straddling slots, matching the layout of vanilla SimpleBitStorage. */
public final class BitStorage {
    private static final VarHandle WIRE_LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);
    private final int bits, capacity, perWord, divisionShift;
    private final long divisionMultiplier;
    private final long mask;
    private final long[] words;

    public BitStorage(int bits, int capacity) { this(bits, capacity, null); }
    public BitStorage(int bits, int capacity, long[] data) { this(bits, capacity, data, false); }

    /** Retains a freshly allocated input array; all ordinary constructors still copy. */
    static BitStorage fromOwnedWords(int bits, int capacity, long[] data) {
        return new BitStorage(bits, capacity, data, true);
    }

    private BitStorage(int bits, int capacity, long[] data, boolean owned) {
        if (bits < 1 || bits > 32) throw new IllegalArgumentException("bits must be from 1 to 32");
        if (capacity < 0) throw new IllegalArgumentException("negative storage capacity");
        this.bits = bits;
        this.capacity = capacity;
        this.perWord = 64 / bits;
        this.mask = (1L << bits) - 1;
        // Round up with enough fractional bits that the error is strictly less than
        // 1/perWord for any nonnegative int. The product fits in a signed long.
        divisionShift = divisionShift(perWord);
        divisionMultiplier = divisionMultiplier(perWord, divisionShift);
        int length = (int) ((capacity + (long) perWord - 1) / perWord);
        if (data != null && data.length != length)
            throw new IllegalArgumentException("Invalid length given for storage, got: " + data.length + " but expected: " + length);
        words = data == null ? new long[length] : owned ? data : data.clone();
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
    void tally(int[] tally) {
        int at = 0;
        for (long word : words) {
            int count = Math.min(perWord, capacity - at);
            for (int slot = 0; slot < count; slot++, word >>>= bits) tally[(int) (word & mask)]++;
            at += count;
        }
    }

    /** The used local ordinals of one 64-cell noise-biome palette (one to three bits).
     * The terminal word's padding is never a cell. */
    int usedNoiseOrdinals(int paletteSize) {
        if (bits == 1) {
            long word = words[0];
            return (word == -1L ? 0 : 1) | (word == 0L ? 0 : 2);
        }
        int used = 0, all = (1 << paletteSize) - 1;
        if (bits == 2) {
            // Two full 32-cell words. Test each possible two-bit value in all lanes.
            long lanes = 0x5555555555555555L;
            for (long word : words) {
                long lo = word & lanes, hi = (word >>> 1) & lanes;
                if (((lo | hi) ^ lanes) != 0) used |= 1;
                if ((lo & ~hi) != 0) used |= 2;
                if ((hi & ~lo) != 0) used |= 4;
                if ((lo & hi) != 0) used |= 8;
                if (used == all) break;
            }
            return used;
        }
        int remaining = capacity;
        for (long word : words) {
            int count = Math.min(perWord, remaining);
            for (int i = 0; i < count; i++, word >>>= bits) used |= 1 << (int)(word & mask);
            if (used == all) break;
            remaining -= count;
        }
        return used;
    }

    /** Add the actual global IDs to an already-sized registry mask without copying storage. */
    void orUsedIds(long[] ids) {
        int remaining = capacity;
        for (long word : words) {
            int count = Math.min(perWord, remaining);
            for (int i = 0; i < count; i++, word >>>= bits) {
                int id = (int)(word & mask);
                ids[id >>> 6] |= 1L << id;
            }
            remaining -= count;
        }
    }

    int firstOutsidePalette(int paletteSize) {
        return firstOutsidePalette(bits, perWord, mask, capacity, words, paletteSize);
    }

    static int firstOutsidePalette(int bits, int perWord, long mask, int size, long[] words, int paletteSize) {
        if (paletteSize > mask) return -1;
        // Compare all packed lanes at once. Adding to the low bits of each lane
        // can set its high bit without carrying into the next lane.
        if (bits <= 16 && paletteSize > 0 && size >= perWord) {
            long high = 0, add = 0;
            int half = 1 << (bits - 1);
            long lowAdd = half - (paletteSize & (half - 1));
            for (int shift = 0; shift < perWord * bits; shift += bits) {
                high |= (long) half << shift;
                add |= lowAdd << shift;
            }
            int full = size / perWord;
            boolean requireHigh = (paletteSize & half) != 0;
            for (int w = 0; w < full; w++) {
                long word = words[w];
                long carry = ((word & ~high & laneMask(bits, perWord)) + add) & high;
                long outside = requireHigh ? word & carry & high : (word | carry) & high;
                if (outside != 0)
                    return w * perWord + Long.numberOfTrailingZeros(outside) / bits;
            }
            int at = full * perWord;
            if (at == size) return -1;
            long word = words[full];
            for (; at < size; at++, word >>>= bits) if ((word & mask) >= paletteSize) return at;
            return -1;
        }
        int at = 0;
        for (long word : words) {
            int end = at + Math.min(perWord, size - at);
            for (; at < end; at++, word >>>= bits) if ((word & mask) >= paletteSize) return at;
        }
        return -1;
    }

    private static long laneMask(int bits, int perWord) {
        int used = bits * perWord;
        return used == Long.SIZE ? -1L : (1L << used) - 1;
    }

    /** Inputs are validated palette ordinals or registry IDs known to fit the destination. */
    void copyRemappedFrom(BitStorage source, int[] remap) {
        copyRemappedFrom(source.bits, source.perWord, source.mask, source.words, remap);
    }

    void copyRemappedFrom(int sourceBits, int sourcePerWord, long sourceMask, long[] source, int[] remap) {
        int remaining = capacity, sourceSlot = sourcePerWord, sourceAt = 0;
        long input = 0;
        for (int out = 0; out < words.length; out++) {
            int count = Math.min(perWord, remaining);
            long packed = 0;
            for (int slot = 0, shift = 0; slot < count; slot++, shift += bits) {
                if (sourceSlot == sourcePerWord) {
                    input = source[sourceAt++];
                    sourceSlot = 0;
                }
                packed |= Integer.toUnsignedLong(remap[(int) (input & sourceMask)]) << shift;
                input >>>= sourceBits;
                sourceSlot++;
            }
            words[out] = packed;
            remaining -= count;
        }
    }

    /** Inputs are validated palette ordinals known to fit the destination. */
    void copyOrdinalsFrom(int[] ordinals) {
        int at = 0;
        for (int word = 0; word < words.length; word++) {
            int end = at + Math.min(perWord, capacity - at);
            long packed = 0;
            for (int shift = 0; at < end; shift += bits) packed |= Integer.toUnsignedLong(ordinals[at++]) << shift;
            words[word] = packed;
        }
    }

    int wireBytes() { return words.length * Long.BYTES; }

    int writeWords(byte[] out, int offset) {
        for (long word : words) {
            WIRE_LONG.set(out, offset, word);
            offset += Long.BYTES;
        }
        return offset;
    }

    // For block section storage widened from 5–7 bits to 8 for the wire.
    int writeAlignedBytes(byte[] out, int offset) {
        int at = 0, lane = 0;
        long target = 0;
        for (long word : words) {
            int end = at + Math.min(perWord, capacity - at);
            for (; at < end; at++, word >>>= bits) {
                target |= (word & mask) << lane;
                lane += 8;
                if (lane == Long.SIZE) {
                    WIRE_LONG.set(out, offset, target);
                    offset += Long.BYTES;
                    target = 0;
                    lane = 0;
                }
            }
        }
        return offset;
    }
    static int divisionShift(int perWord) {
        return 32 + (31 - Integer.numberOfLeadingZeros(perWord));
    }
    static long divisionMultiplier(int perWord, int shift) {
        return ((1L << shift) + perWord - 1) / perWord;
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
